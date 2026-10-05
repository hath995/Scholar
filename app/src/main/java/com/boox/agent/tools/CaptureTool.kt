package com.boox.agent.tools

import android.graphics.Bitmap
import android.util.Base64
import com.boox.agent.agent.Tool
import com.boox.agent.capture.ScreenCapture
import com.boox.agent.config.LlmConfig
import com.boox.agent.llm.LlmClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream

/**
 * OCRs whatever is currently on screen (e.g. a note the user opened in the
 * native app) using the vision model. Requires the Capture button to have
 * granted a screen-capture session.
 */
class CaptureTool(
    private val config: LlmConfig,
    private val client: LlmClient,
) : Tool {
    override val name = "screen_ocr"
    override val description =
        "Read the text from the current screen using the vision model. Use this to OCR a note " +
            "or page the user has opened in another app (they open it, then you read it). " +
            "args: prompt? (instruction; default transcribe all visible text). " +
            "If it reports no capture session, ask the user to tap Capture and open the note."

    override val parametersSchema = JSONObject()
        .put("type", "object")
        .put(
            "properties",
            JSONObject().put("prompt", JSONObject().put("type", "string")),
        )

    override suspend fun run(argumentsJson: String): String {
        if (!ScreenCapture.active) return "no screen capture session; ask the user to tap Capture"
        val prompt = runCatching { JSONObject(argumentsJson).optString("prompt") }
            .getOrNull()?.ifBlank { null } ?: DEFAULT_PROMPT
        val bmp = ScreenCapture.capture() ?: return "no frame captured yet; tap the screen or reopen the note"
        return try {
            val uri = withContext(Dispatchers.IO) { downscale(bmp) }
            val text = client.vision(prompt, listOf(uri), config).trim()
            if (text.isEmpty()) "no text recognized on screen" else text
        } catch (t: Throwable) {
            "failed: ${t.javaClass.simpleName}: ${t.message}"
        } finally {
            bmp.recycle()
        }
    }

    private fun downscale(src: Bitmap): String {
        val scale = TARGET_W.toFloat() / src.width
        val scaled = if (scale < 1f) {
            Bitmap.createScaledBitmap(src, TARGET_W, (src.height * scale).toInt(), true)
        } else {
            src
        }
        val baos = ByteArrayOutputStream()
        scaled.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, baos)
        if (scaled !== src) scaled.recycle()
        return "data:image/jpeg;base64," + Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP)
    }

    companion object {
        private const val TARGET_W = 1400
        private const val JPEG_QUALITY = 82
        private const val DEFAULT_PROMPT =
            "Transcribe all visible text in this screen image, top to bottom, in reading order. " +
                "Ignore status bars and toolbars. Output plain text only."
    }
}
