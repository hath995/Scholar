package com.boox.agent.llm

import com.boox.agent.agent.Compaction
import com.boox.agent.agent.Message
import com.boox.agent.agent.Tool
import com.boox.agent.agent.ToolCall
import com.boox.agent.agent.Usage
import com.boox.agent.config.LlmConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL

class OpenAiClient : LlmClient {

    override suspend fun streamChat(
        messages: List<Message>,
        tools: List<Tool>,
        config: LlmConfig,
        onTextDelta: (String) -> Unit,
    ): Message.Assistant = withContext(Dispatchers.IO) {
        val emitted = java.util.concurrent.atomic.AtomicBoolean(false)
        for (attempt in 1..MAX_ATTEMPTS) {
            try {
                return@withContext doStream(messages, tools, config) { d ->
                    emitted.set(true)
                    onTextDelta(d)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (!currentCoroutineContext().isActive) throw CancellationException("stream cancelled", e)
                if (emitted.get() || attempt >= MAX_ATTEMPTS || !isRetryable(e)) throw e
                delay(RETRY_BASE_MS * attempt)
            }
        }
        throw IllegalStateException("LLM stream failed after $MAX_ATTEMPTS attempts")
    }

    private suspend fun doStream(
        messages: List<Message>,
        tools: List<Tool>,
        config: LlmConfig,
        onTextDelta: (String) -> Unit,
    ): Message.Assistant {
        val body = buildRequestBody(messages, tools, config)
        val conn = URL(config.chatCompletionsUrl()).openConnection() as HttpURLConnection
        val cancelHook = currentCoroutineContext()[Job]!!.invokeOnCompletion { conn.disconnect() }
        return try {
            conn.requestMethod = "POST"
            conn.connectTimeout = 30_000
            conn.readTimeout = 120_000
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json")
            conn.setRequestProperty("Accept", "text/event-stream")
            if (config.apiKey.isNotBlank()) {
                conn.setRequestProperty("Authorization", "Bearer ${config.apiKey}")
            }
            conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }

            val status = conn.responseCode
            if (status !in 200..299) {
                val err = conn.errorStream?.bufferedReader()?.use { it.readText() } ?: "no body"
                throw HttpException(status, "HTTP $status from LLM: ${err.take(500)}")
            }

            val content = StringBuilder()
            var usage: Usage? = null
            // index -> partial tool call
            val partial = LinkedHashMap<Int, PartialToolCall>()
            BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { reader ->
                var line = reader.readLine()
                while (line != null) {
                    currentCoroutineContext().ensureActive()
                    if (line.startsWith("data:")) {
                        val data = line.substring(5).trim()
                        if (data == "[DONE]") break
                        val obj = runCatching { JSONObject(data) }.getOrNull()
                        if (obj != null) {
                            parseUsage(obj)?.let { usage = it }
                            parseDelta(obj, content, partial, onTextDelta)
                        }
                    }
                    line = reader.readLine()
                }
            }
            Message.Assistant(
                content = content.toString(),
                toolCalls = partial.values
                    .filter { it.name.isNotBlank() }
                    .map { ToolCall(it.id, it.name, it.args.toString()) },
                usage = usage,
            )
        } finally {
            cancelHook.dispose()
            conn.disconnect()
        }
    }

    private fun isRetryable(e: Throwable): Boolean = when (e) {
        is HttpException -> e.code == 408 || e.code == 409 || e.code == 425 || e.code == 429 || e.code >= 500
        is java.io.IOException -> true
        else -> false
    }

    private class HttpException(val code: Int, message: String) : Exception(message)

    companion object {
        private const val MAX_ATTEMPTS = 3
        private const val RETRY_BASE_MS = 800L
    }

    override suspend fun vision(
        prompt: String,
        imageUrls: List<String>,
        config: LlmConfig,
    ): String = withContext(Dispatchers.IO) {
        val content = JSONArray()
        content.put(JSONObject().put("type", "text").put("text", prompt))
        for (u in imageUrls) {
            content.put(
                JSONObject()
                    .put("type", "image_url")
                    .put("image_url", JSONObject().put("url", u)),
            )
        }
        val msgs = JSONArray()
        if (config.systemPrompt.isNotBlank()) {
            msgs.put(JSONObject().put("role", "system").put("content", config.systemPrompt))
        }
        msgs.put(JSONObject().put("role", "user").put("content", content))

        val body = JSONObject()
            .put("model", config.model)
            .put("stream", false)
            .put("temperature", config.temperature)
            .put("messages", msgs)
        if (config.maxOutputTokens > 0) body.put("max_tokens", config.maxOutputTokens)

        val conn = URL(config.chatCompletionsUrl()).openConnection() as HttpURLConnection
        try {
            conn.requestMethod = "POST"
            conn.connectTimeout = 30_000
            conn.readTimeout = 180_000
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json")
            if (config.apiKey.isNotBlank()) {
                conn.setRequestProperty("Authorization", "Bearer ${config.apiKey}")
            }
            conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val status = conn.responseCode
            if (status !in 200..299) {
                val err = conn.errorStream?.bufferedReader()?.use { it.readText() } ?: "no body"
                throw RuntimeException("HTTP $status from LLM (vision): ${err.take(500)}")
            }
            val resp = conn.inputStream.bufferedReader().use { it.readText() }
            val msg = JSONObject(resp).optJSONArray("choices")?.optJSONObject(0)
                ?.optJSONObject("message")
            // Reasoning models may return the answer in "reasoning" with content null.
            msg?.optString("content").orEmpty().ifBlank { msg?.optString("reasoning").orEmpty() }
        } finally {
            conn.disconnect()
        }
    }

    override suspend fun title(text: String, config: LlmConfig): String = withContext(Dispatchers.IO) {
        val instruction = "Summarize the following request as a title of 1 to 3 words. " +
            "Reply with ONLY the title, no quotes, punctuation, or explanation.\n\n" + text.take(600)
        // First try with thinking disabled (clean short output on Qwen3/vLLM);
        // retry without the hint for providers that reject the extra field.
        for (disableThinking in listOf(true, false)) {
            val out = requestTitle(instruction, config, disableThinking)
            if (out.isNotBlank()) return@withContext out
        }
        ""
    }

        override suspend fun summarize(
        conversationText: String,
        previousSummary: String?,
        config: LlmConfig,
    ): String = withContext(Dispatchers.IO) {
        val budget = (0.8 * config.reserveTokens).toInt().coerceAtLeast(512)
        val maxTokens = if (config.maxOutputTokens > 0) minOf(budget, config.maxOutputTokens) else budget
        var prompt = "<conversation>\n$conversationText\n</conversation>\n\n"
        if (previousSummary != null) prompt += "<previous-summary>\n$previousSummary\n</previous-summary>\n\n"
        prompt += if (previousSummary != null) Compaction.UPDATE_SUMMARIZATION_PROMPT else Compaction.SUMMARIZATION_PROMPT

        val msgs = JSONArray()
            .put(JSONObject().put("role", "system").put("content", Compaction.SUMMARIZATION_SYSTEM_PROMPT))
            .put(JSONObject().put("role", "user").put("content", prompt))

        // Prefer thinking disabled for clean output on reasoning models; retry without the hint.
        for (disableThinking in listOf(true, false)) {
            val out = requestSummary(msgs, maxTokens, config, disableThinking)
            if (out.isNotBlank()) return@withContext out
        }
        ""
    }

    private fun requestSummary(
        msgs: JSONArray,
        maxTokens: Int,
        config: LlmConfig,
        disableThinking: Boolean,
    ): String {
        val body = JSONObject()
            .put("model", config.model)
            .put("stream", false)
            .put("temperature", 0.2)
            .put("max_tokens", maxTokens)
            .put("messages", msgs)
        if (disableThinking) body.put("chat_template_kwargs", JSONObject().put("enable_thinking", false))
        return try {
            val conn = URL(config.chatCompletionsUrl()).openConnection() as HttpURLConnection
            try {
                conn.requestMethod = "POST"
                conn.connectTimeout = 30_000
                conn.readTimeout = 120_000
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/json")
                if (config.apiKey.isNotBlank()) conn.setRequestProperty("Authorization", "Bearer ${config.apiKey}")
                conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
                if (conn.responseCode !in 200..299) return ""
                val resp = conn.inputStream.bufferedReader().use { it.readText() }
                val msg = JSONObject(resp).optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("message")
                msg?.optString("content").orEmpty().ifBlank { msg?.optString("reasoning").orEmpty() }.trim()
            } finally {
                conn.disconnect()
            }
        } catch (_: Throwable) {
            ""
        }
    }

    private fun requestTitle(
instruction: String, config: LlmConfig, disableThinking: Boolean): String {
        val body = JSONObject()
            .put("model", config.model)
            .put("stream", false)
            .put("temperature", 0.3)
            .put("max_tokens", 32)
            .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", instruction)))
        if (disableThinking) {
            body.put("chat_template_kwargs", JSONObject().put("enable_thinking", false))
        }
        return try {
            val conn = URL(config.chatCompletionsUrl()).openConnection() as HttpURLConnection
            try {
                conn.requestMethod = "POST"
                conn.connectTimeout = 20_000
                conn.readTimeout = 45_000
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/json")
                if (config.apiKey.isNotBlank()) conn.setRequestProperty("Authorization", "Bearer ${config.apiKey}")
                conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
                if (conn.responseCode !in 200..299) return ""
                val resp = conn.inputStream.bufferedReader().use { it.readText() }
                val msg = JSONObject(resp).optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("message")
                // Prefer explicit content; ignore leaked reasoning text.
                msg?.optString("content").orEmpty().trim().trim('"', '\'')
                    .split('\n').firstOrNull()?.trim()?.take(40).orEmpty()
            } finally {
                conn.disconnect()
            }
        } catch (_: Throwable) {
            ""
        }
    }

    private fun parseUsage(obj: JSONObject): Usage? {
        val u = obj.optJSONObject("usage") ?: return null
        return Usage(
            promptTokens = u.optInt("prompt_tokens", 0),
            completionTokens = u.optInt("completion_tokens", 0),
            totalTokens = u.optInt("total_tokens", 0),
        )
    }

    private fun parseDelta(
        obj: JSONObject,
        content: StringBuilder,
        partial: LinkedHashMap<Int, PartialToolCall>,
        onTextDelta: (String) -> Unit,
    ) {
        val choices = obj.optJSONArray("choices") ?: return
        if (choices.length() == 0) return
        val delta = choices.getJSONObject(0).optJSONObject("delta") ?: return

        delta.optString("content").takeIf { it.isNotEmpty() && it != "null" }?.let {
            content.append(it)
            onTextDelta(it)
        }

        val toolCalls = delta.optJSONArray("tool_calls") ?: return
        for (i in 0 until toolCalls.length()) {
            val tc = toolCalls.getJSONObject(i)
            val index = tc.optInt("index", i)
            val p = partial.getOrPut(index) { PartialToolCall() }
            tc.optString("id").takeIf { it.isNotEmpty() && it != "null" }?.let { p.id = it }
            val fn = tc.optJSONObject("function")
            fn?.optString("name")?.takeIf { it.isNotEmpty() && it != "null" }?.let { p.name = it }
            fn?.optString("arguments")?.takeIf { it.isNotEmpty() && it != "null" }?.let { p.args.append(it) }
        }
    }

    private fun buildRequestBody(messages: List<Message>, tools: List<Tool>, config: LlmConfig): JSONObject {
        val body = JSONObject()
        body.put("model", config.model)
        body.put("stream", true)
        body.put("stream_options", JSONObject().put("include_usage", true))
        body.put("temperature", config.temperature)
        if (config.maxOutputTokens > 0) body.put("max_tokens", config.maxOutputTokens)

        val msgs = JSONArray()
        if (config.systemPrompt.isNotBlank()) {
            msgs.put(JSONObject().put("role", "system").put("content", config.systemPrompt))
        }
        for (m in messages) msgs.put(messageToJson(m))
        body.put("messages", msgs)

        if (tools.isNotEmpty()) {
            val arr = JSONArray()
            for (t in tools) {
                arr.put(
                    JSONObject()
                        .put("type", "function")
                        .put(
                            "function",
                            JSONObject()
                                .put("name", t.name)
                                .put("description", t.description)
                                .put("parameters", t.parametersSchema),
                        ),
                )
            }
            body.put("tools", arr)
            body.put("tool_choice", "auto")
        }
        return body
    }

    private fun messageToJson(m: Message): JSONObject = when (m) {
        is Message.System -> JSONObject().put("role", "system").put("content", m.content)
        is Message.User -> JSONObject().put("role", "user").put("content", m.content)
        is Message.Tool -> JSONObject()
            .put("role", "tool")
            .put("tool_call_id", m.toolCallId)
            .put("content", m.content)
        is Message.Assistant -> {
            val o = JSONObject().put("role", "assistant").put("content", m.content)
            if (m.toolCalls.isNotEmpty()) {
                val calls = JSONArray()
                for (tc in m.toolCalls) {
                    calls.put(
                        JSONObject()
                            .put("id", tc.id)
                            .put("type", "function")
                            .put(
                                "function",
                                JSONObject().put("name", tc.name).put("arguments", tc.argumentsJson),
                            ),
                    )
                }
                o.put("tool_calls", calls)
            }
            o
        }
    }

    private class PartialToolCall {
        var id: String = ""
        var name: String = ""
        val args = StringBuilder()
    }
}
