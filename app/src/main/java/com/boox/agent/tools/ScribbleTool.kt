package com.boox.agent.tools

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Environment
import android.util.Base64
import com.boox.agent.agent.Tool
import com.boox.agent.boox.ScribbleStore
import com.boox.agent.config.LlmConfig
import com.boox.agent.llm.LlmClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Reads and transcribes Boox scribble-note handwriting from on-device storage
 * (/storage/emulated/0/.ksync), without opening the Notes app or exporting files.
 * Renders stroke geometry to a bitmap and sends it to the vision model for OCR.
 */
class ScribbleTool(
    ctx: Context,
    private val config: LlmConfig,
    private val client: LlmClient,
) : Tool {
    private val appCtx = ctx.applicationContext

    override val name = "scribble"
    override val description =
        "Read/transcribe handwriting from Boox scribble notes stored on-device under " +
            "/storage/emulated/0/.ksync (no export needed). action one of: " +
            "list (scribble notes that have ink, newest first); " +
            "info {id|title} (pages + stroke counts for a note); " +
            "ocr {id|title, page?} (render strokes and transcribe via vision; omit page for all pages); " +
            "render {id|title, page?} (save a PNG to Downloads and return its path). " +
            "id/title come from the notes tool. Requires All-files access."

    override val parametersSchema = JSONObject()
        .put("type", "object")
        .put(
            "properties",
            JSONObject()
                .put(
                    "action",
                    JSONObject().put("type", "string")
                        .put("enum", JSONArray(listOf("list", "info", "ocr", "render"))),
                )
                .put("id", JSONObject().put("type", "integer"))
                .put("title", JSONObject().put("type", "string"))
                .put("page", JSONObject().put("type", "integer")),
        )
        .put("required", JSONArray(listOf("action")))

    override suspend fun run(argumentsJson: String): String {
        if (!ScribbleStore.available()) return "no scribble data at /storage/emulated/0/.ksync (grant All-files access?)"
        val args = runCatching { JSONObject(argumentsJson) }.getOrElse { JSONObject() }
        return runCatching {
            when (args.optString("action")) {
                "list" -> listNotes()
                "info" -> infoNote(args)
                "ocr" -> transcribeNote(args)
                "render" -> renderNote(args)
                else -> "unknown action: ${args.optString("action")}"
            }
        }.getOrElse { "failed: ${it.javaClass.simpleName}: ${it.message}" }
    }

    private fun listNotes(): String {
        val inkIds = ScribbleStore.noteIds().map { it.replace("-", "").lowercase() }.toSet()
        val c = appCtx.contentResolver.query(
            Uri.parse("$NOTE_URI/NoteModel"),
            arrayOf("id", "title", "uniqueId", "updatedAt"),
            "type=1",
            null,
            "updatedAt DESC",
        ) ?: return "provider unavailable"
        val time = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())
        return c.use {
            val sb = StringBuilder()
            var shown = 0
            while (it.moveToNext()) {
                val uid = it.getString(it.getColumnIndexOrThrow("uniqueId")).orEmpty()
                val hasInk = uid.replace("-", "").lowercase() in inkIds
                if (!hasInk) continue
                if (shown == 0) sb.append("Scribble notes with ink (newest first):\n")
                if (shown >= MAX_LIST) break
                val id = it.getString(it.getColumnIndexOrThrow("id"))
                val title = it.getString(it.getColumnIndexOrThrow("title"))
                val at = it.getLong(it.getColumnIndexOrThrow("updatedAt"))
                sb.append("#$id  ${time.format(Date(at))}  $title\n")
                shown++
            }
            if (shown == 0) "no scribble notes with readable ink" else sb.toString().trimEnd()
        }
    }

    private fun infoNote(args: JSONObject): String {
        val uid = resolve(args) ?: return "note not found (give id or title)"
        val pages = ScribbleStore.pageDirs(uid)
        if (pages.isEmpty()) return "no ink pages for $uid"
        val sb = StringBuilder("Note $uid: ${pages.size} page(s) with ink\n")
        pages.forEachIndexed { i, dir ->
            val files = ScribbleStore.pointFiles(dir)
            val strokes = files.sumOf { ScribbleStore.parsePoints(it).size }
            val points = files.sumOf { f -> ScribbleStore.parsePoints(f).sumOf { s -> s.points.size } }
            sb.append("  page $i: ${files.size} point-file(s), $strokes strokes, $points points\n")
        }
        return sb.toString().trimEnd()
    }

    private suspend fun transcribeNote(args: JSONObject): String {
        val uid = resolve(args) ?: return "note not found (give id or title)"
        val pages = ScribbleStore.pageDirs(uid)
        if (pages.isEmpty()) return "no ink pages for $uid"
        val selected = if (args.has("page")) {
            listOf(pages[args.optInt("page").coerceIn(0, pages.size - 1)])
        } else {
            pages.take(MAX_PAGES)
        }
        val out = StringBuilder()
        for (dir in selected) {
            val idx = pages.indexOf(dir)
            val bmp = withContext(Dispatchers.IO) {
                ScribbleStore.renderBitmap(
                    ScribbleStore.pointFiles(dir), TARGET_W, ScribbleStore.PAGE_W, ScribbleStore.PAGE_H,
                )
            }
            val text = try {
                val uri = withContext(Dispatchers.IO) { toDataUri(bmp) }
                client.vision(OCR_PROMPT, listOf(uri), config).trim()
            } finally {
                bmp.recycle()
            }
            out.append("--- page $idx ---\n").append(text.ifBlank { "(no text)" }).append("\n\n")
        }
        return out.toString().trimEnd()
    }

    private fun renderNote(args: JSONObject): String {
        val uid = resolve(args) ?: return "note not found (give id or title)"
        val pages = ScribbleStore.pageDirs(uid)
        if (pages.isEmpty()) return "no ink pages for $uid"
        val idx = if (args.has("page")) args.optInt("page").coerceIn(0, pages.size - 1) else 0
        val bmp = ScribbleStore.renderBitmap(
            ScribbleStore.pointFiles(pages[idx]), TARGET_W, ScribbleStore.PAGE_W, ScribbleStore.PAGE_H,
        )
        val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "boox-agent")
        dir.mkdirs()
        val file = File(dir, "scribble-${uid.take(8)}-p$idx.png")
        FileOutputStream(file).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bmp.recycle()
        return "saved ${file.absolutePath}"
    }

    private fun resolve(args: JSONObject): String? {
        val id = if (args.has("id")) args.optInt("id") else null
        val title = args.optString("title").ifBlank { null }
        return ScribbleStore.resolveUniqueId(appCtx, id, title)
    }

    private fun toDataUri(src: Bitmap): String {
        val baos = ByteArrayOutputStream()
        src.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, baos)
        return "data:image/jpeg;base64," + Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP)
    }

    companion object {
        private const val NOTE_URI = "content://com.onyx.android.sdk.note.ContentProvider"
        private const val TARGET_W = 1400
        private const val JPEG_QUALITY = 88
        private const val MAX_LIST = 60
        private const val MAX_PAGES = 8
        private const val OCR_PROMPT =
            "This is a rendered image of handwritten ink from a Boox note. Transcribe all handwritten " +
                "text in reading order. Preserve line breaks, math, and lists. If a region is a drawing, " +
                "describe it briefly in [brackets]. Output plain text only."
    }
}
