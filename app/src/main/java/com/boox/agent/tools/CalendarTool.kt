package com.boox.agent.tools

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.provider.CalendarContract
import com.boox.agent.agent.Tool
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Calendar access via the standard CalendarContract provider. Alarms/timers are
 * intentionally not offered: Boox power management silently drops alarm
 * registrations for non-whitelisted apps (see docs/clock-support.md).
 */
class CalendarTool(ctx: Context) : Tool {
    private val appCtx = ctx.applicationContext

    override val name = "calendar"
    override val description =
        "Calendar. action one of: calendars (list calendars); " +
            "events {days?} (upcoming events, recurring included); " +
            "event_add {title, start, calendar_id?, duration_min?} where start is 'YYYY-MM-DD HH:MM' local " +
            "or epoch ms. Needs calendar permission.";

    override val parametersSchema = JSONObject()
        .put("type", "object")
        .put(
            "properties",
            JSONObject()
                .put(
                    "action",
                    JSONObject().put("type", "string").put(
                        "enum",
                        JSONArray(listOf("calendars", "events", "event_add")),
                    ),
                )
                .put("days", JSONObject().put("type", "integer"))
                .put("title", JSONObject().put("type", "string"))
                .put("start", JSONObject().put("type", "string"))
                .put("calendar_id", JSONObject().put("type", "integer"))
                .put("duration_min", JSONObject().put("type", "integer")),
        )
        .put("required", JSONArray(listOf("action")))

    override suspend fun run(argumentsJson: String): String {
        val args = runCatching { JSONObject(argumentsJson) }.getOrElse { JSONObject() }
        return runCatching {
            when (args.optString("action")) {
                "calendars" -> withContext(Dispatchers.IO) { calendars() }
                "events" -> withContext(Dispatchers.IO) { events(args.optInt("days", 7)) }
                "event_add" -> withContext(Dispatchers.IO) { addEvent(args) }
                else -> "unknown action: ${args.optString("action")}"
            }
        }.getOrElse {
            when {
                it is SecurityException -> "calendar permission not granted"
                else -> "failed: ${it.javaClass.simpleName}: ${it.message}"
            }
        }
    }

    private val time = SimpleDateFormat("EEE yyyy-MM-dd HH:mm", Locale.getDefault())

    private fun calendars(): String {
        val c = appCtx.contentResolver.query(
            CalendarContract.Calendars.CONTENT_URI,
            arrayOf(CalendarContract.Calendars._ID, CalendarContract.Calendars.CALENDAR_DISPLAY_NAME, CalendarContract.Calendars.OWNER_ACCOUNT),
            null, null, null,
        ) ?: return "calendar provider unavailable"
        return c.use {
            if (it.count == 0) return "no calendars found"
            buildString {
                append("Calendars:\n")
                while (it.moveToNext()) {
                    append("#").append(it.getLong(0))
                        .append("  ").append(it.getString(1))
                        .append("  (").append(it.getString(2) ?: "").append(")\n")
                }
            }.trimEnd()
        }
    }

    private fun events(days: Int): String {
        val now = System.currentTimeMillis()
        val until = now + days.coerceIn(1, 365) * 24L * 3600_000L
        val uri = CalendarContract.Instances.CONTENT_URI.buildUpon()
            .appendPath(now.toString()).appendPath(until.toString()).build()
        val c = appCtx.contentResolver.query(
            uri,
            arrayOf(
                CalendarContract.Instances.BEGIN, CalendarContract.Instances.END,
                CalendarContract.Instances.TITLE, CalendarContract.Instances.CALENDAR_ID,
            ),
            null,
            null,
            "${CalendarContract.Instances.BEGIN} ASC",
        ) ?: return "calendar provider unavailable"
        return c.use {
            if (it.count == 0) return "no events in the next $days days"
            buildString {
                append("Events in the next $days days:\n")
                var n = 0
                while (it.moveToNext() && n < 50) {
                    n++
                    append(time.format(Date(it.getLong(0))))
                        .append("  ").append(it.getString(2) ?: "(no title)")
                        .append("  [cal ").append(it.getLong(3)).append("]\n")
                }
            }.trimEnd()
        }
    }

    private fun addEvent(args: JSONObject): String {
        val title = args.optString("title")
        if (title.isBlank()) return "title required"
        val start = parseStart(args.optString("start")) ?: return "start must be 'YYYY-MM-DD HH:MM' or epoch ms"
        val calId = if (args.has("calendar_id")) args.optLong("calendar_id") else pickCalendar()
            ?: return "no writable calendar; pass calendar_id (see calendars action)"
        val duration = args.optInt("duration_min", 60).coerceAtLeast(1)
        val values = ContentValues().apply {
            put(CalendarContract.Events.CALENDAR_ID, calId)
            put(CalendarContract.Events.TITLE, title)
            put(CalendarContract.Events.DTSTART, start)
            put(CalendarContract.Events.DTEND, start + duration * 60_000L)
            put(CalendarContract.Events.EVENT_TIMEZONE, TimeZone.getDefault().id)
        }
        val uri = appCtx.contentResolver.insert(CalendarContract.Events.CONTENT_URI, values)
            ?: return "insert failed"
        return "added '$title' on ${time.format(Date(start))} (event ${ContentUris.parseId(uri)}, calendar $calId, ${duration} min)"
    }

    private fun pickCalendar(): Long? {
        val c = appCtx.contentResolver.query(
            CalendarContract.Calendars.CONTENT_URI,
            arrayOf(CalendarContract.Calendars._ID),
            // Writable, non-holiday calendars; prefer highest access level.
            "${CalendarContract.Calendars.VISIBLE}=1 AND ${CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL} IN (700, 500, 200) AND (${CalendarContract.Calendars.ACCOUNT_NAME} IS NULL OR ${CalendarContract.Calendars.ACCOUNT_NAME} NOT LIKE '%holiday%')",
            null,
            "${CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL} DESC, ${CalendarContract.Calendars._ID} ASC",
        ) ?: return null
        return c.use { if (it.moveToFirst()) it.getLong(0) else null }
    }

    companion object {
        fun parseStart(s: String): Long? {
            val t = s.trim()
            if (t.isEmpty()) return null
            t.toLongOrNull()?.let { return it }
            for (pattern in listOf("yyyy-MM-dd HH:mm", "yyyy-MM-dd'T'HH:mm")) {
                val fmt = SimpleDateFormat(pattern, Locale.US).apply {
                    timeZone = TimeZone.getDefault()
                    isLenient = false
                }
                runCatching { return fmt.parse(t)?.time }
            }
            return null
        }
    }
}
