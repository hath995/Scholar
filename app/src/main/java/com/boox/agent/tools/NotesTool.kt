package com.boox.agent.tools

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import androidx.core.content.FileProvider
import com.boox.agent.agent.Tool
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Works with the Boox integrated Notes app (package com.onyx.android.note).
 * There is no public Notes SDK, so this operates on the notebook files on storage
 * and on the app's exported activities (create quick note, open a note/PDF).
 */
class NotesTool(ctx: Context) : Tool {
    private val appCtx = ctx.applicationContext

    override val name = "notes"
    override val description =
        "Boox Notes integration (package $DEFAULT_PACKAGE). Queries the app's notes database " +
            "directly. Columns: id, title, createdAt, updatedAt (epoch ms), type (1=scribble note, " +
            "0=imported/PDF), favorite (0/1), source (Local/Cloud), pageCount, groupId (folder). " +
            "action one of: " +
            "recent {n?} (most recently updated notes, default 15); " +
            "query {where?} {sort?} {fields?} {limit?} (SQL-ish filter; sort: recent|created|title " +
            "or raw like 'updatedAt DESC'; where like \"type=1\" or \"title LIKE '%meeting%'\"; " +
            "fields is a comma list of columns); " +
            "rename {id} {title} (rename a note by id); " +
            "open {path} (open a note/PDF file), create (new quick note), " +
            "insert {path} (send a file/image into a note), " +
            "list {query?} (filesystem note files), launch (open the app). " +
            "Use 'recent'/'query' for 'most recent' or 'notes with property X'; " +
            "use files.search to find text inside note PDFs."

    override val parametersSchema = JSONObject()
        .put("type", "object")
        .put(
            "properties",
            JSONObject()
                .put(
                    "action",
                    JSONObject().put("type", "string")
                        .put(
                            "enum",
                            JSONArray(
                                listOf(
                                    "recent", "query", "rename",
                                    "list", "open", "create", "insert", "launch",
                                ),
                            ),
                        ),
                )
                .put("n", JSONObject().put("type", "integer"))
                .put("where", JSONObject().put("type", "string"))
                .put("sort", JSONObject().put("type", "string"))
                .put("fields", JSONObject().put("type", "string"))
                .put("limit", JSONObject().put("type", "integer"))
                .put("id", JSONObject().put("type", "integer"))
                .put("title", JSONObject().put("type", "string"))
                .put("query", JSONObject().put("type", "string"))
                .put("path", JSONObject().put("type", "string")),
        )
        .put("required", JSONArray(listOf("action")))

    override suspend fun run(argumentsJson: String): String {
        val args = runCatching { JSONObject(argumentsJson) }.getOrElse { JSONObject() }
        return try {
            when (args.optString("action")) {
                "recent" -> recentNotes(args.optInt("n", DEFAULT_LIMIT))
                "query" -> queryNotes(args)
                "rename" -> renameNote(args.optInt("id"), args.optString("title"))
                "list" -> listNotes(args.optString("query"))
                "open" -> openNote(args.optString("path"))
                "create" -> createQuickNote()
                "insert" -> insertIntoNote(args.optString("path"))
                "launch" -> launch()
                else -> "unknown action: ${args.optString("action")}"
            }
        } catch (t: Throwable) {
            "failed: ${t.javaClass.simpleName}: ${t.message}"
        }
    }

    private val defaultFields =
        arrayOf("id", "title", "updatedAt", "type", "favorite", "pageCount", "source")

    private fun recentNotes(n: Int): String =
        runQuery(null, "updatedAt DESC", defaultFields, n.coerceIn(1, MAX_RESULTS))

    private fun queryNotes(args: JSONObject): String {
        val where = args.optString("where").ifBlank { null }
        val limit = args.optInt("limit", DEFAULT_LIMIT).coerceIn(1, MAX_RESULTS)
        val fields = args.optString("fields")
            .split(",").map { it.trim() }.filter { it.isNotEmpty() }
            .ifEmpty { defaultFields.toList() }
            .toTypedArray()
        val sort = when (val s = args.optString("sort").lowercase()) {
            "recent", "" -> "updatedAt DESC"
            "created" -> "createdAt DESC"
            "title" -> "title COLLATE NOCASE ASC"
            else -> s
        }
        return runQuery(where, sort, fields, limit)
    }

    private fun runQuery(where: String?, sort: String, fields: Array<String>, limit: Int): String {
        val cols = ArrayList(defaultFields.toList()).apply { addAll(fields.toList()) }
            .distinct().toTypedArray()
        val cursor = appCtx.contentResolver.query(
            Uri.parse("$NOTE_URI/NoteModel"), cols, where, null, sort,
        ) ?: return "provider unavailable (is $DEFAULT_PACKAGE installed and visible?)"
        val time = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())
        return cursor.use { c ->
            if (c.count == 0) return "no notes match" + (where?.let { " where $it" } ?: "")
            val sb = StringBuilder()
            sb.append("Showing ${minOf(c.count, limit)} of ${c.count} note(s):\n")
            var shown = 0
            while (c.moveToNext() && shown < limit) {
                val id = col(c, "id")
                val title = col(c, "title")
                val updated = col(c, "updatedAt").toLongOrNull()?.let { time.format(Date(it)) } ?: "?"
                val type = when (col(c, "type")) { "1" -> "note"; "0" -> "pdf"; else -> col(c, "type") }
                val fav = if (col(c, "favorite") == "1") " *fav" else ""
                val pages = col(c, "pageCount").let { if (it == "?" || it.isEmpty()) "" else " ${it}p" }
                sb.append("#$id  $updated  [$type]$fav$pages  $title\n")
                shown++
            }
            sb.toString().trimEnd()
        }
    }

    private fun renameNote(id: Int, title: String): String {
        if (id <= 0 || title.isBlank()) return "provide id and title"
        val values = ContentValues().apply { put("title", title) }
        val n = appCtx.contentResolver.update(
            Uri.parse("$NOTE_URI/NoteModel"), values, "id=?", arrayOf(id.toString()),
        )
        return if (n > 0) "renamed note #$id to '$title'" else "no note #$id updated"
    }

    private fun col(c: android.database.Cursor, name: String): String =
        runCatching {
            val i = c.getColumnIndexOrThrow(name)
            if (c.isNull(i)) "" else c.getString(i) ?: ""
        }.getOrDefault("?")


    private fun listNotes(query: String): String {
        val noteRoot = File(externalRoot(), NOTE_DIR)
        val matches = mutableListOf<File>()
        val searchRoot = if (noteRoot.isDirectory) noteRoot else externalRoot()
        walk(searchRoot, 0, matches)
        val filtered = if (query.isBlank()) matches else matches.filter {
            it.absolutePath.contains(query, ignoreCase = true)
        }
        if (filtered.isEmpty()) return "no notes found under ${searchRoot.path}" +
            if (query.isBlank()) "" else " matching '$query'"
        val sorted = filtered.sortedByDescending { it.lastModified() }.take(MAX_RESULTS)
        val time = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())
        return buildString {
            append("Found ${filtered.size} note(s) under ${searchRoot.path}, showing ${sorted.size} (newest first):\n")
            for (f in sorted) {
                val kind = if (f.isDirectory) "DIR " else "FILE"
                val size = if (f.isDirectory) "" else formatSize(f.length()).padStart(7) + "  "
                append("$kind $size${time.format(Date(f.lastModified()))}  ${f.absolutePath}\n")
            }
        }.trimEnd()
    }

    private fun walk(dir: File, depth: Int, out: MutableList<File>) {
        if (depth > MAX_DEPTH || out.size >= MAX_RESULTS * 4) return
        val children = dir.listFiles() ?: return
        for (c in children) {
            if (c.name.startsWith(".")) continue
            if (c.isDirectory) walk(c, depth + 1, out) else if (isNoteFile(c)) out.add(c)
        }
    }

    private fun isNoteFile(f: File): Boolean {
        val n = f.name.lowercase()
        return n.endsWith(".pdf") || n.endsWith(".note") || n.endsWith(".notebook")
    }

    private fun openNote(path: String): String {
        if (path.isBlank()) return "provide path"
        val f = File(path)
        if (!f.exists()) return "no such file: $path"
        val uri = FileProvider.getUriForFile(appCtx, "${appCtx.packageName}.fileprovider", f)
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, mimeFor(f))
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        appCtx.startActivity(intent)
        return "opening ${f.name}"
    }

    private fun createQuickNote(): String {
        val intent = Intent(QUICK_NOTE_ACTION).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        appCtx.startActivity(intent)
        return "created new quick note"
    }

    private fun insertIntoNote(path: String): String {
        if (path.isBlank()) return "provide path"
        val f = File(path)
        if (!f.exists()) return "no such file: $path"
        val uri = FileProvider.getUriForFile(appCtx, "${appCtx.packageName}.fileprovider", f)
        val intent = Intent(Intent.ACTION_SEND)
            .setType(mimeFor(f))
            .putExtra(Intent.EXTRA_STREAM, uri)
            .setClassName(DEFAULT_PACKAGE, INSERT_ACTIVITY_CLASS)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        appCtx.startActivity(intent)
        return "sending ${f.name} into a note"
    }

    private fun launch(): String {
        val launcher = appCtx.packageManager.getLaunchIntentForPackage(DEFAULT_PACKAGE)
        if (launcher != null) {
            launcher.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            appCtx.startActivity(launcher)
            return "launched $DEFAULT_PACKAGE"
        }
        return createQuickNote()
    }

    private fun mimeFor(f: File): String = when (f.extension.lowercase()) {
        "pdf" -> "application/pdf"
        "png" -> "image/png"
        "jpg", "jpeg" -> "image/jpeg"
        else -> "*/*"
    }

    @Suppress("DEPRECATION")
    private fun externalRoot(): File = Environment.getExternalStorageDirectory()

    private fun formatSize(bytes: Long): String = when {
        bytes >= 1_000_000_000 -> "%.1fG".format(bytes / 1e9)
        bytes >= 1_000_000 -> "%.1fM".format(bytes / 1e6)
        bytes >= 1_000 -> "%.1fK".format(bytes / 1e3)
        else -> "${bytes}B"
    }

    companion object {
        private const val DEFAULT_PACKAGE = "com.onyx.android.note"
        private const val NOTE_URI = "content://com.onyx.android.sdk.note.ContentProvider"
        private const val QUICK_NOTE_ACTION = "com.onyx.intent.action.QUICK_NOTE"
        private const val INSERT_ACTIVITY_CLASS = "com.onyx.android.note.note.ui.InsertIntoNoteActivity"
        private const val NOTE_DIR = "note"
        private const val MAX_DEPTH = 5
        private const val MAX_RESULTS = 100
        private const val DEFAULT_LIMIT = 15
    }
}
