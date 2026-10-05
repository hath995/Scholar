package com.boox.agent.tools

import android.content.Context
import android.content.Intent
import android.os.Environment
import androidx.core.content.FileProvider
import com.boox.agent.agent.Tool
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Controls the Boox reader (My Library in com.onyx, engine com.onyx.kreader).
 * Uses public intents: the MAIN_ACTIVITY action to open the library, and
 * ACTION_VIEW to open a book file in the reader.
 */
class ReaderTool(ctx: Context) : Tool {
    private val appCtx = ctx.applicationContext

    override val name = "reader"
    override val description =
        "Boox reader (My Library / kreader). action one of: " +
            "library (open My Library), open {path} (open a book in the reader). " +
            "Supported book files: pdf, epub, mobi, azw3, fb2, txt, doc(x), cbz/cbr, caj, zip."

    override val parametersSchema = JSONObject()
        .put("type", "object")
        .put(
            "properties",
            JSONObject()
                .put(
                    "action",
                    JSONObject().put("type", "string").put("enum", JSONArray(listOf("library", "open"))),
                )
                .put("path", JSONObject().put("type", "string")),
        )
        .put("required", JSONArray(listOf("action")))

    override suspend fun run(argumentsJson: String): String {
        val args = runCatching { JSONObject(argumentsJson) }.getOrElse { JSONObject() }
        return try {
            when (args.optString("action")) {
                "library" -> openLibrary()
                "open" -> openBook(args.optString("path"))
                else -> "unknown action: ${args.optString("action")}"
            }
        } catch (t: Throwable) {
            "failed: ${t.javaClass.simpleName}: ${t.message}"
        }
    }

    private fun openLibrary(): String {
        val intent = Intent(MAIN_ACTION).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        appCtx.startActivity(intent)
        return "opened My Library"
    }

    private fun openBook(path: String): String {
        if (path.isBlank()) return "provide path"
        val f = if (File(path).isAbsolute) File(path) else File(externalRoot(), path)
        if (!f.exists()) return "no such file: ${f.path}"
        val uri = FileProvider.getUriForFile(appCtx, "${appCtx.packageName}.fileprovider", f)
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, mimeFor(f))
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        appCtx.startActivity(intent)
        return "opening ${f.name} in reader"
    }

    private fun mimeFor(f: File): String = when (f.extension.lowercase()) {
        "pdf" -> "application/pdf"
        "epub" -> "application/epub+zip"
        "mobi" -> "application/x-mobipocket-ebook"
        "azw", "azw3", "kfx" -> "application/vnd.amazon.ebook"
        "fb2" -> "text/xml"
        "txt" -> "text/plain"
        "doc", "docx" -> "application/msword"
        "cbz", "cbr" -> "application/x-cbz"
        "caj" -> "application/caj"
        "zip" -> "application/zip"
        else -> "*/*"
    }

    @Suppress("DEPRECATION")
    private fun externalRoot(): File = Environment.getExternalStorageDirectory()

    companion object {
        private const val MAIN_ACTION = "com.onyx.intent.action.MAIN_ACTIVITY"
    }
}
