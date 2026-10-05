package com.boox.agent.agent

sealed class AgentEvent {
    /** Incremental assistant text. */
    data class TextDelta(val text: String) : AgentEvent()

    /** The assistant requested a tool call. */
    data class ToolCallStart(val id: String, val name: String) : AgentEvent()

    /** A tool finished. */
    data class ToolCallResult(val id: String, val name: String, val result: String) : AgentEvent()

    /** Old turns were summarized into a checkpoint; [tokensBefore] is the pre-compaction estimate. */
    data class Compaction(val tokensBefore: Int) : AgentEvent()

    /** The assistant produced a final answer with no tool calls. */
    data class Done(val finalText: String) : AgentEvent()

    data class Error(val message: String) : AgentEvent()
}
