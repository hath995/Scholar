package com.boox.agent.tools

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.core.app.NotificationCompat
import com.boox.agent.R
import com.boox.agent.agent.Tool
import org.json.JSONObject

class AndroidTool(private val ctx: Context) : Tool {
    override val name = "android"
    override val description =
        "Android system actions. action one of: clipboard_get, clipboard_set {text}, " +
            "notify {title,text}, clear_notifications."

    override val parametersSchema = JSONObject()
        .put("type", "object")
        .put(
            "properties",
            JSONObject()
                .put(
                    "action",
                    JSONObject().put(
                        "type",
                        "string",
                    ).put(
                        "enum",
                        org.json.JSONArray(
                            listOf(
                                "clipboard_get", "clipboard_set", "notify",
                                "clear_notifications",
                            ),
                        ),
                    ),
                )
                .put("text", JSONObject().put("type", "string"))
                .put("title", JSONObject().put("type", "string")),
        )
        .put("required", org.json.JSONArray(listOf("action")))

    override suspend fun run(argumentsJson: String): String {
        val args = runCatching { JSONObject(argumentsJson) }.getOrElse { JSONObject() }
        return try {
            when (args.optString("action")) {
                "clipboard_get" -> clipboard().text?.toString().orEmpty()
                "clipboard_set" -> {
                    clipboard().setPrimaryClip(ClipData.newPlainText("boox-agent", args.optString("text")))
                    "clipboard set"
                }
                "notify" -> notify(args.optString("title", "Boox Agent"), args.optString("text"))
                "clear_notifications" -> {
                    notifications().cancelAll(); "notifications cleared"
                }
                else -> "unknown action: ${args.optString("action")}"
            }
        } catch (t: Throwable) {
            "failed: ${t.javaClass.simpleName}: ${t.message}"
        }
    }

    private fun clipboard() = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager

    private fun notifications() = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    private fun notify(title: String, text: String): String {
        val nm = notifications()
        val chan = NotificationChannel(CHAN, "Boox Agent", NotificationManager.IMPORTANCE_LOW)
        nm.createNotificationChannel(chan)
        val n = NotificationCompat.Builder(ctx, CHAN)
            .setSmallIcon(R.drawable.ic_stat_agent)
            .setContentTitle(title)
            .setContentText(text)
            .setAutoCancel(true)
            .build()
        nm.notify(1, n)
        return "notification posted"
    }

    companion object {
        private const val CHAN = "boox_agent"
    }
}
