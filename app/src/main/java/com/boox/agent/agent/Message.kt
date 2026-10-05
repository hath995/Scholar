package com.boox.agent.agent

data class Usage(
    val promptTokens: Int = 0,
    val completionTokens: Int = 0,
    val totalTokens: Int = 0,
) {
    fun contextTokens(): Int =
        if (totalTokens > 0) totalTokens else promptTokens + completionTokens
}

data class ToolCall(
    val id: String,
    val name: String,
    val argumentsJson: String,
)

sealed class Message {
    abstract fun role(): String

    data class System(val content: String) : Message() {
        override fun role() = "system"
    }

    data class User(val content: String) : Message() {
        override fun role() = "user"
    }

    data class Assistant(
        val content: String,
        val toolCalls: List<ToolCall> = emptyList(),
        val usage: Usage? = null,
    ) : Message() {
        override fun role() = "assistant"
    }

    data class Tool(val toolCallId: String, val content: String) : Message() {
        override fun role() = "tool"
    }
}
