package com.boox.agent.tools

import android.content.Context
import android.os.Environment
import com.boox.agent.agent.Tool
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Read/write files and list directories on the device. Relative paths resolve
 * against external storage (where books/notes live); absolute paths are used as-is.
 */
class FileTool(ctx: Context) : Tool {
    private val appCtx = ctx.applicationContext

    override val name = "files"
    override val description =
        "Filesystem access. action one of: list_dir {path}, read_file {path}, " +
            "write_file {path,content}, mkdir {path}, delete {path}, stat {path}, " +
            "search {query, root?, contains?} (find files by name, or by content in text files). " +
            "list_dir and stat include last-modified timestamps. " +
            "Relative paths are under external storage; absolute paths allowed. " +
            "Defaults to the external storage root."

    override val parametersSchema = JSONObject()
        .put("type", "object")
        .put(
            "properties",
            JSONObject()
                .put(
                    "action",
                    JSONObject().put("type", "string").put(
                        "enum",
                        JSONArray(listOf("list_dir", "read_file", "write_file", "mkdir", "delete", "stat", "search")),
                    ),
                )
                .put("path", JSONObject().put("type", "string"))
                .put("content", JSONObject().put("type", "string"))
                .put("query", JSONObject().put("type", "string"))
                .put("root", JSONObject().put("type", "string"))
                .put("contains", JSONObject().put("type", "boolean")),
        )
        .put("required", JSONArray(listOf("action")))

    override suspend fun run(argumentsJson: String): String {
        val args = runCatching { JSONObject(argumentsJson) }.getOrElse { JSONObject() }
        val path = args.optString("path")
        return try {
            when (args.optString("action")) {
                "list_dir" -> listDir(resolve(path))
                "read_file" -> {
                    val f = resolve(path)
                    when {
                        !f.exists() -> "no such file: ${f.path}"
                        f.isDirectory -> "is a directory: ${f.path}"
                        else -> f.readText()
                    }
                }
                "write_file" -> {
                    val f = resolve(path)
                    f.parentFile?.mkdirs()
                    f.writeText(args.optString("content"))
                    "wrote ${f.absolutePath} (${f.length()} bytes)"
                }
                "mkdir" -> {
                    val f = resolve(path)
                    "mkdir ${f.absolutePath} -> ${f.mkdirs() || f.isDirectory}"
                }
                "delete" -> {
                    val f = resolve(path)
                    val ok = if (f.isDirectory) f.deleteRecursively() else f.delete()
                    "delete ${f.path} -> $ok"
                }
                "stat" -> {
                    val f = resolve(path)
                    if (!f.exists()) "no such path: ${f.path}" else statLine(f)
                }
                "search" -> search(
                    args.optString("query"),
                    resolve(args.optString("root")),
                    args.optBoolean("contains", false),
                )
                else -> "unknown action: ${args.optString("action")}"
            }
        } catch (t: Throwable) {
            "failed: ${t.javaClass.simpleName}: ${t.message}"
        }
    }

    private fun listDir(dir: File): String {
        if (!dir.exists()) return "no such directory: ${dir.path}"
        if (!dir.isDirectory) return "not a directory: ${dir.path}"
        val entries = dir.listFiles()?.sortedWith(
            compareByDescending<File> { it.isDirectory }.thenBy { it.name.lowercase() },
        ) ?: return "cannot list: ${dir.path}"
        if (entries.isEmpty()) return "empty directory: ${dir.path}"
        return entries.joinToString("\n") { e ->
            if (e.isDirectory) "DIR  ${fmtTime(e.lastModified())}  ${e.name}/"
            else "FILE ${formatSize(e.length()).padStart(7)}  ${fmtTime(e.lastModified())}  ${e.name}"
        }
    }

    private fun statLine(f: File): String = buildString {
        append(if (f.isDirectory) "DIR" else "FILE")
        if (!f.isDirectory) append(" size=${formatSize(f.length())}")
        append("  modified=${fmtTime(f.lastModified())}")
        append("  path=${f.absolutePath}")
    }

    private fun search(query: String, root: File, contains: Boolean): String {
        if (query.isBlank()) return "provide query"
        val start = if (root.exists()) root else externalRoot()
        if (!start.isDirectory) return "not a directory: ${start.path}"
        val matches = mutableListOf<File>()
        searchWalk(start, query.lowercase(), contains, 0, matches)
        if (matches.isEmpty()) return "no match for '$query' under ${start.path}"
        val sorted = matches.sortedByDescending { it.lastModified() }.take(MAX_SEARCH_RESULTS)
        return buildString {
            append("Found ${matches.size} match(es) for '$query', showing ${sorted.size} (newest first):\n")
            for (f in sorted) append(statLine(f)).append("\n")
        }.trimEnd()
    }

    private fun searchWalk(dir: File, query: String, contains: Boolean, depth: Int, out: MutableList<File>) {
        if (depth > MAX_SEARCH_DEPTH || out.size >= MAX_SEARCH_RESULTS) return
        val children = dir.listFiles() ?: return
        for (c in children) {
            if (c.name.startsWith(".")) continue
            if (out.size >= MAX_SEARCH_RESULTS) return
            if (c.isDirectory) {
                if (c.name.equals("Android", ignoreCase = true) && depth == 0) continue
                searchWalk(c, query, contains, depth + 1, out)
            } else {
                val nameMatch = c.name.lowercase().contains(query)
                val contentMatch = contains && !nameMatch && isTextFile(c) &&
                    c.length() <= MAX_CONTENT_BYTES && runCatching {
                        c.readText().contains(query, ignoreCase = true)
                    }.getOrDefault(false)
                if (nameMatch || contentMatch) out.add(c)
            }
        }
    }

    private fun isTextFile(f: File): Boolean {
        val n = f.name.lowercase()
        return n.endsWith(".md") || n.endsWith(".txt") || n.endsWith(".csv") ||
            n.endsWith(".json") || n.endsWith(".log")
    }

    private fun resolve(path: String): File {
        if (path.isBlank()) return externalRoot()
        val f = File(path)
        return if (f.isAbsolute) f else File(externalRoot(), path)
    }

    @Suppress("DEPRECATION")
    private fun externalRoot(): File =
        Environment.getExternalStorageDirectory() ?: appCtx.getExternalFilesDir(null) ?: appCtx.filesDir

    private fun formatSize(bytes: Long): String = when {
        bytes >= 1_000_000_000 -> "%.1fG".format(bytes / 1e9)
        bytes >= 1_000_000 -> "%.1fM".format(bytes / 1e6)
        bytes >= 1_000 -> "%.1fK".format(bytes / 1e3)
        else -> "${bytes}B"
    }

    private fun fmtTime(millis: Long): String =
        SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(millis))

    companion object {
        private const val MAX_SEARCH_RESULTS = 200
        private const val MAX_SEARCH_DEPTH = 8
        private const val MAX_CONTENT_BYTES = 2_000_000L
    }
}
