package com.boox.agent

import com.boox.agent.agent.ContextEstimator
import com.boox.agent.agent.Message
import com.boox.agent.agent.ToolCall
import com.boox.agent.agent.Usage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ContextEstimatorTest {

    @Test
    fun charEstimateWhenNoUsage() {
        val msgs = listOf(Message.User("a".repeat(400)))
        val e = ContextEstimator.estimate(msgs)
        assertEquals(100, e.tokens)
        assertEquals(0, e.usageTokens)
        assertEquals(null, e.lastUsageIndex)
    }

    @Test
    fun anchorsOnUsageThenAddsTrailing() {
        val msgs = listOf(
            Message.User("hi"),
            Message.Assistant("hello", usage = Usage(promptTokens = 900, completionTokens = 100, totalTokens = 1000)),
            Message.User("b".repeat(800)),
        )
        val e = ContextEstimator.estimate(msgs)
        assertEquals(1000, e.usageTokens)
        assertEquals(200, e.trailingTokens) // 800 chars / 4
        assertEquals(1200, e.tokens)
        assertEquals(1, e.lastUsageIndex)
    }

    @Test
    fun trimKeepsToolGroupAndFinalUserTurn() {
        val history = mutableListOf<Message>()
        repeat(30) { i ->
            history.add(Message.User("u$i " + "x".repeat(400)))
            history.add(Message.Assistant("a$i", listOf(ToolCall("id$i", "t", "{}"))))
            history.add(Message.Tool("id$i", "result $i"))
        }
        history.add(Message.User("final question"))

        val before = history.size
        ContextEstimator.trimToBudget(history, 400)
        assertTrue("should have dropped turns", history.size < before)
        // last message preserved
        assertTrue(history.last() is Message.User)
        // no orphan tool message at the front
        assertTrue(history.none { it is Message.Tool && history.indexOf(it) == 0 })
        // every tool result still preceded by its assistant tool_call
        for (i in history.indices) {
            if (history[i] is Message.Tool) {
                val prev = history.getOrNull(i - 1)
                assertTrue(prev is Message.Assistant && prev.toolCalls.isNotEmpty() || prev is Message.Tool)
            }
        }
    }
}
