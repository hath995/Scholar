package com.boox.agent.agent

import com.boox.agent.config.LlmConfig
import com.boox.agent.llm.LlmClient

/**
 * Context compaction adapted from pi's compaction.ts. When the estimated context
 * nears the model window, the oldest turns (up to a cut point) are summarized into a
 * single structured checkpoint that replaces them, keeping recent turns verbatim.
 */
object Compaction {

    /** Marker prefix on the synthetic System message that carries the summary. */
    const val SUMMARY_MARKER = "[Conversation summary]\n"

    private const val TOOL_RESULT_MAX_CHARS = 2000

    val SUMMARIZATION_SYSTEM_PROMPT =
        "You are a context summarization assistant. Your task is to read a conversation between a " +
            "user and an AI assistant, then produce a structured summary following the exact format " +
            "specified. Do NOT continue the conversation. Do NOT respond to any questions in the " +
            "conversation. ONLY output the structured summary."

    val SUMMARIZATION_PROMPT =
        "The messages above are a conversation to summarize. Create a structured context checkpoint " +
            "summary that another LLM will use to continue the work. Use this EXACT format:\n\n" +
            "## Goal\n[What is the user trying to accomplish?]\n\n" +
            "## Constraints & Preferences\n- [Requirements mentioned by user, or (none)]\n\n" +
            "## Progress\n### Done\n- [x] [Completed work]\n### In Progress\n- [ ] [Current work]\n" +
            "### Blocked\n- [Issues, if any]\n\n" +
            "## Key Decisions\n- **[Decision]**: [Rationale]\n\n" +
            "## Next Steps\n1. [What should happen next]\n\n" +
            "## Critical Context\n- [Data/files/paths needed to continue, or (none)]\n\n" +
            "Keep each section concise. Preserve exact file paths, tool names, and error messages."

    val UPDATE_SUMMARIZATION_PROMPT =
        "The messages above are NEW conversation messages to incorporate into the existing summary " +
            "provided in <previous-summary> tags. RULES: PRESERVE all existing information; ADD new " +
            "progress, decisions, and context; move items from In Progress to Done when completed; " +
            "update Next Steps; preserve exact file paths, tool names, and error messages. Use the " +
            "same EXACT format as the existing summary. Keep each section concise."

    fun shouldCompact(tokens: Int, contextWindow: Int, reserveTokens: Int): Boolean =
        tokens > contextWindow - reserveTokens

    /** Index of the first kept message, or 0 when nothing can be summarized. */
    fun findCutPoint(messages: List<Message>, keepRecentTokens: Int): Int {
        val cutPoints = messages.indices.filter {
            messages[it] is Message.User || messages[it] is Message.Assistant
        }
        if (cutPoints.isEmpty()) return 0
        var accumulated = 0
        var cut = cutPoints.first()
        for (i in messages.indices.reversed()) {
            accumulated += ContextEstimator.messageTokens(messages[i])
            if (accumulated >= keepRecentTokens) {
                cut = cutPoints.firstOrNull { it >= i } ?: cutPoints.last()
                break
            }
        }
        // Skill instructions are durable guidance: keep activated skill content verbatim.
        val lastSkill = messages.indexOfLast { it is Message.Tool && it.content.startsWith("<skill_content") }
        if (lastSkill >= 0 && cut <= lastSkill) {
            cut = cutPoints.firstOrNull { it > lastSkill } ?: cut
        }
        return cut
    }

    fun serialize(messages: List<Message>): String {
        val parts = ArrayList<String>()
        for (m in messages) when (m) {
            is Message.User -> if (m.content.isNotBlank()) parts.add("[User]: ${m.content}")
            is Message.Assistant -> {
                if (m.content.isNotBlank()) parts.add("[Assistant]: ${m.content}")
                if (m.toolCalls.isNotEmpty()) {
                    parts.add(
                        "[Assistant tool calls]: " +
                            m.toolCalls.joinToString("; ") { "${it.name}(${it.argumentsJson})" },
                    )
                }
            }
            is Message.Tool ->
                if (m.content.isNotBlank()) parts.add("[Tool result]: ${truncate(m.content)}")
            is Message.System -> Unit
        }
        return parts.joinToString("\n\n")
    }

    private fun truncate(text: String): String =
        if (text.length <= TOOL_RESULT_MAX_CHARS || text.startsWith("<skill_content")) text
        else text.take(TOOL_RESULT_MAX_CHARS) + "\n\n[... ${text.length - TOOL_RESULT_MAX_CHARS} more characters truncated]"

    /**
     * If the context is over the compaction threshold, summarize the oldest turns and
     * rewrite [history] in place as [summary] + kept messages. Returns the pre-compaction
     * token estimate, or null when no compaction was needed or possible.
     */
    suspend fun maybeCompact(
        client: LlmClient,
        history: MutableList<Message>,
        config: LlmConfig,
    ): Int? {
        val tokensBefore = ContextEstimator.estimate(history).tokens
        if (!shouldCompact(tokensBefore, config.contextWindowTokens, config.reserveTokens)) return null

        var previousSummary: String? = null
        var body: List<Message> = history
        val first = history.firstOrNull()
        if (first is Message.System && first.content.startsWith(SUMMARY_MARKER)) {
            previousSummary = first.content.removePrefix(SUMMARY_MARKER)
            body = history.drop(1)
        }

        val cut = findCutPoint(body, config.keepRecentTokens)
        if (cut <= 0) return null
        val text = serialize(body.subList(0, cut))
        if (text.isBlank()) return null

        val summary = client.summarize(text, previousSummary, config)
        if (summary.isBlank()) return null

        val kept = body.subList(cut, body.size).toMutableList()
        history.clear()
        history.add(Message.System(SUMMARY_MARKER + summary))
        history.addAll(kept)
        return tokensBefore
    }
}
