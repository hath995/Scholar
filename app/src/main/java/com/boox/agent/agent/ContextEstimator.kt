package com.boox.agent.agent

import kotlin.math.ceil

data class ContextEstimate(
    val tokens: Int,
    val usageTokens: Int,
    val trailingTokens: Int,
    val lastUsageIndex: Int?,
)

data class TokenTotals(val sent: Int, val received: Int)

/**
 * Mirrors pi's estimate.ts: anchor on the most recent assistant message's real
 * provider usage, then estimate the un-sent tail by characters (~4 chars/token).
 */
object ContextEstimator {
    private const val CHARS_PER_TOKEN = 4
    private const val KEEP_RECENT = 4

    fun estimateTokens(text: String): Int = ceil(text.length / CHARS_PER_TOKEN.toDouble()).toInt()

    fun messageTokens(m: Message): Int = when (m) {
        is Message.System -> estimateTokens(m.content)
        is Message.User -> estimateTokens(m.content)
        is Message.Tool -> estimateTokens(m.content)
        is Message.Assistant -> estimateTokens(m.content) +
            m.toolCalls.sumOf { estimateTokens(it.name + it.argumentsJson) }
    }

    fun estimate(messages: List<Message>): ContextEstimate {
        var usageIndex: Int? = null
        var usageTokens = 0
        for (i in messages.indices) {
            val m = messages[i]
            if (m is Message.Assistant) {
                val u = m.usage?.contextTokens() ?: 0
                if (u > 0) {
                    usageIndex = i
                    usageTokens = u
                }
            }
        }
        if (usageIndex != null) {
            var trailing = 0
            for (i in usageIndex + 1 until messages.size) trailing += messageTokens(messages[i])
            return ContextEstimate(usageTokens + trailing, usageTokens, trailing, usageIndex)
        }
        val total = messages.sumOf { messageTokens(it) }
        return ContextEstimate(total, 0, total, null)
    }

    /** Session totals: prompt tokens sent (full context per call) and completion tokens received. */
    fun totals(messages: List<Message>): TokenTotals {
        var sent = 0
        var received = 0
        for (m in messages) {
            if (m is Message.Assistant) {
                sent += m.usage?.promptTokens ?: 0
                received += m.usage?.completionTokens ?: 0
            }
        }
        return TokenTotals(sent, received)
    }

    /**
     * Drop oldest turns until [estimate] fits under [budgetTokens]. Keeps tool-call
     * groups intact and never drops the final user turn. Returns the number dropped.
     */
    fun trimToBudget(messages: MutableList<Message>, budgetTokens: Int): Int {
        var dropped = 0
        while (estimate(messages).tokens > budgetTokens && messages.size > KEEP_RECENT) {
            val removed = messages.removeAt(0)
            dropped++
            if (removed is Message.Assistant && removed.toolCalls.isNotEmpty()) {
                while (messages.isNotEmpty() && messages[0] is Message.Tool) {
                    messages.removeAt(0)
                    dropped++
                }
            }
            while (messages.isNotEmpty() && messages[0] is Message.Tool) {
                messages.removeAt(0)
                dropped++
            }
        }
        return dropped
    }
}
