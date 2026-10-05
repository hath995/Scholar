package com.boox.agent.config

data class LlmConfig(
    val baseUrl: String = "https://api.openai.com/v1",
    val apiKey: String = "",
    val model: String = "gpt-4o-mini",
    val temperature: Double = 0.7,
    val systemPrompt: String = DEFAULT_SYSTEM_PROMPT,
    /** Model context window in tokens, used for the usage readout and trimming. */
    val contextWindowTokens: Int = 8192,
    /** Cap on completion tokens per request (max_tokens). 0 = do not send. */
    val maxOutputTokens: Int = 0,
    /** Drop oldest turns when the estimate nears the context window. */
    val trimHistory: Boolean = true,
    /** Summarize old turns into a checkpoint when context nears the window (pi-style compaction). */
    val compactionEnabled: Boolean = true,
    /** Tokens to leave free for the model's reply before compaction triggers. */
    val reserveTokens: Int = 1024,
    /** Recent tokens kept verbatim (not summarized) when compacting. */
    val keepRecentTokens: Int = 2000,
    /** Max tool-calling iterations per user turn. */
    val maxIterations: Int = 8,
) {
    fun chatCompletionsUrl(): String {
        val trimmed = baseUrl.trimEnd('/')
        return if (trimmed.endsWith("/chat/completions")) trimmed else "$trimmed/chat/completions"
    }

    companion object {
        const val DEFAULT_SYSTEM_PROMPT =
            "You are Boox Agent, an assistant running on an Onyx Boox e-ink tablet. " +
                "Use the provided tools to read device state and control the device when asked. " +
                "Keep replies short and plain text; the screen is black and white with no animation."
    }
}
