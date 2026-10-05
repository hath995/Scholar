package com.boox.agent.llm

import com.boox.agent.agent.Message
import com.boox.agent.agent.Tool
import com.boox.agent.config.LlmConfig

/**
 * Streams a chat completion. Calls [onTextDelta] for each content delta and
 * returns the assembled assistant message (text + any tool calls).
 */
interface LlmClient {
    suspend fun streamChat(
        messages: List<Message>,
        tools: List<Tool>,
        config: LlmConfig,
        onTextDelta: (String) -> Unit,
    ): Message.Assistant

    /** Single-turn vision request: [imageUrls] are data URIs (or http urls). Returns text. */
    suspend fun vision(
        prompt: String,
        imageUrls: List<String>,
        config: LlmConfig,
    ): String

    /** A 1-3 word title summarizing [text]. */
    suspend fun title(text: String, config: LlmConfig): String

    /**
     * Summarize [conversationText] into a structured context checkpoint. When
     * [previousSummary] is present it is merged/updated rather than replaced.
     */
    suspend fun summarize(
        conversationText: String,
        previousSummary: String?,
        config: LlmConfig,
    ): String
}
