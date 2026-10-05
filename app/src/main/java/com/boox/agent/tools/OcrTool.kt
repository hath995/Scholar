package com.boox.agent.tools

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.util.Base64
import com.boox.agent.agent.Tool
import com.boox.agent.config.LlmConfig
import com.boox.agent.llm.LlmClient
import com.github.axet.pdfium.Pdfium
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File

/**
 * Turns a PDF or image file into text using the vision model. PDF pages are
 * rendered with [PdfRenderer]; images are decoded directly. Each page becomes a
 * JPEG handed to the vision model with a transcription prompt.
 */
class OcrTool(
    ctx: Context,
    private val config: LlmConfig,
    private val client: LlmClient,
) : Tool {
    private val appCtx = ctx.applicationContext

    override val name = "ocr"
    override val description =
        "Read text from a PDF or image file using the vision model (OCR). " +
            "Use for documents, PDF notes, or a note exported to PDF/image. " +
            "args: path (pdf/png/jpg), pages? ('all', '1-3', '2'; default first $MAX_PAGES pages), " +
            "prompt? (instruction; default transcribe all text in reading order)."

    override val parametersSchema = JSONObject()
        .put("type", "object")
        .put(
            "properties",
            JSONObject()
                .put("path", JSONObject().put("type", "string"))
                .put("pages", JSONObject().put("type", "string"))
                .put("prompt", JSONObject().put("type", "string")),
        )
        .put("required", JSONArray(listOf("path")))

    override suspend fun run(argumentsJson: String): String {
        val args = runCatching { JSONObject(argumentsJson) }.getOrElse { JSONObject() }
        val path = args.optString("path")
        if (path.isBlank()) return "provide path"
        val f = File(path)
        if (!f.exists()) return "no such file: $path"
        val prompt = args.optString("prompt").ifBlank { DEFAULT_PROMPT }
        return try {
            val images = renderPages(f, args.optString("pages"))
            if (images.isEmpty()) return "no pages rendered from ${f.name}"
            val text = client.vision(prompt, images, config).trim()
            if (text.isEmpty()) "no text recognized in ${f.name}" else text
        } catch (t: Throwable) {
            "failed: ${t.javaClass.simpleName}: ${t.message}"
        }
    }

    private suspend fun renderPages(f: File, pages: String): List<String> =
        withContext(Dispatchers.IO) {
            if (f.extension.equals("pdf", true)) {
                runCatching { renderPdfium(f, pages) }.getOrElse { renderPdfRenderer(f, pages) }
            } else {
                renderImage(f)
            }
        }

    private fun renderPdfium(f: File, pages: String): List<String> {
        val out = ArrayList<String>()
        ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
            val pdfium = Pdfium()
            try {
                pdfium.open(pfd.fileDescriptor)
                val range = parseRange(pages, pdfium.pagesCount)
                for (i in range) {
                    val size = pdfium.getPageSize(i)
                    val scale = (TARGET_W.toFloat() / size.width).coerceIn(1f, 4f)
                    val w = (size.width * scale).toInt().coerceAtMost(MAX_PX)
                    val h = (size.height * scale).toInt().coerceAtMost(MAX_PX)
                    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                    Canvas(bmp).apply { drawColor(Color.WHITE) }
                    val page = pdfium.openPage(i)
                    try {
                        page.render(bmp, 0, 0, w, h, Pdfium.FPDF_ANNOT)
                    } finally {
                        page.close()
                    }
                    out.add(toDataUri(bmp))
                    bmp.recycle()
                }
            } finally {
                runCatching { pdfium.close() }
            }
        }
        return out
    }

    private fun renderPdfRenderer(f: File, pages: String): List<String> {
        val out = ArrayList<String>()
        ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
            PdfRenderer(fd).use { pdf ->
                val range = parseRange(pages, pdf.pageCount)
                for (i in range) {
                    pdf.openPage(i).use { page ->
                        val scale = (TARGET_W.toFloat() / page.width).coerceIn(0.5f, 4f)
                        val w = (page.width * scale).toInt().coerceAtMost(MAX_PX)
                        val h = (page.height * scale).toInt().coerceAtMost(MAX_PX)
                        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                        Canvas(bmp).apply { drawColor(Color.WHITE) }
                        page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        out.add(toDataUri(bmp))
                        bmp.recycle()
                    }
                }
            }
        }
        return out
    }

    private fun renderImage(f: File): List<String> {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.absolutePath, opts)
        var sample = 1
        while (opts.outWidth / sample > TARGET_W) sample *= 2
        val decode = BitmapFactory.Options().apply { inSampleSize = sample }
        val bmp = BitmapFactory.decodeFile(f.absolutePath, decode) ?: return emptyList()
        val uri = toDataUri(bmp)
        bmp.recycle()
        return listOf(uri)
    }

    private fun toDataUri(bmp: Bitmap): String {
        val baos = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, baos)
        return "data:image/jpeg;base64," + Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP)
    }

    private fun parseRange(spec: String, count: Int): List<Int> {
        val s = spec.trim().lowercase()
        if (s.isEmpty() || s == "all") return (0 until minOf(count, MAX_PAGES)).toList()
        if (s.contains("-")) {
            val (a, b) = s.split("-", limit = 2).map { it.trim().toIntOrNull() ?: 0 }
            return (a.coerceIn(1, count)..b.coerceIn(a, minOf(b, count, MAX_PAGES))).map { it - 1 }
        }
        val n = s.toIntOrNull() ?: 1
        return listOf((n - 1).coerceIn(0, count - 1))
    }

    companion object {
        private const val TARGET_W = 1600
        private const val MAX_PX = 2600
        private const val MAX_PAGES = 8
        private const val JPEG_QUALITY = 85
        private const val DEFAULT_PROMPT =
            "Transcribe all text visible in these page images, in reading order. " +
                "Preserve headings, lists and tables. Output plain text only, no commentary."
    }

    private fun PdfRenderer.use(block: (PdfRenderer) -> Unit) {
        try {
            block(this)
        } finally {
            close()
        }
    }

    private fun PdfRenderer.Page.use(block: (PdfRenderer.Page) -> Unit) {
        try {
            block(this)
        } finally {
            close()
        }
    }
}
