package com.boox.agent

import com.boox.agent.agent.AgentEvent
import com.boox.agent.agent.AgentLoop
import com.boox.agent.agent.Compaction
import com.boox.agent.agent.Message
import com.boox.agent.agent.Tool
import com.boox.agent.agent.ToolCall
import com.boox.agent.config.LlmConfig
import com.boox.agent.llm.LlmClient
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentLoopTest {

    private class FakeTool(
        override val name: String,
        private val result: String,
        val onRun: (String) -> Unit,
    ) : Tool {
        override val description = "fake"
        override val parametersSchema = JSONObject().put("type", "object")
        override suspend fun run(argumentsJson: String): String {
            onRun(argumentsJson)
            return result
        }
    }

    private class FakeLlm(private val turns: List<Message.Assistant>) : LlmClient {
        var calls = 0
        override suspend fun streamChat(
            messages: List<Message>,
            tools: List<Tool>,
            config: LlmConfig,
            onTextDelta: (String) -> Unit,
        ): Message.Assistant {
            val a = turns[calls++]
            a.content.forEach { onTextDelta(it.toString()) }
            return a
        }

        override suspend fun vision(
            prompt: String,
            imageUrls: List<String>,
            config: LlmConfig,
        ): String = ""

        override suspend fun title(text: String, config: LlmConfig): String = ""

        override suspend fun summarize(
            conversationText: String,
            previousSummary: String?,
            config: LlmConfig,
        ): String = "SUMMARY"
    }

    @Test
    fun runsToolThenFinalAnswer() = runTest {
        var toolArgs: String? = null
        val tool = FakeTool("light", "brightness=50") { toolArgs = it }
        val llm = FakeLlm(
            listOf(
                Message.Assistant("", listOf(ToolCall("c1", "light", "{\"b\":50}"))),
                Message.Assistant("Done: set to 50."),
            ),
        )
        val history = mutableListOf<Message>()
        val events = mutableListOf<AgentEvent>()

        AgentLoop(llm, listOf(tool)).run(history, "set brightness to 50", LlmConfig()) { events.add(it) }

        assertEquals("{\"b\":50}", toolArgs)
        assertTrue(events.any { it is AgentEvent.ToolCallStart && it.name == "light" })
        assertTrue(events.any { it is AgentEvent.ToolCallResult && it.result == "brightness=50" })
        val done = events.last() as AgentEvent.Done
        assertEquals("Done: set to 50.", done.finalText)

        assertTrue(history.any { it is Message.User })
        assertTrue(history.any { it is Message.Tool && it.toolCallId == "c1" })
    }

    @Test
    fun stopsOnMaxIterations() = runTest {
        val tool = FakeTool("loop", "ok") {}
        val infinite = List(20) { Message.Assistant("", listOf(ToolCall("c$it", "loop", "{}"))) }
        val llm = FakeLlm(infinite)
        val events = mutableListOf<AgentEvent>()

        AgentLoop(llm, listOf(tool))
            .run(mutableListOf(), "go", LlmConfig(maxIterations = 3)) { events.add(it) }

        assertTrue(events.last() is AgentEvent.Error)
    }

    @Test
    fun compactsWhenOverBudget() = runTest {
        val history = mutableListOf<Message>()
        repeat(8) {
            history.add(Message.User("q".repeat(200)))
            history.add(Message.Assistant("a".repeat(200)))
        }
        val llm = FakeLlm(listOf(Message.Assistant("final answer")))
        val events = mutableListOf<AgentEvent>()
        val cfg = LlmConfig(contextWindowTokens = 200, reserveTokens = 50, keepRecentTokens = 40)

        AgentLoop(llm, emptyList()).run(history, "latest question", cfg) { events.add(it) }

        assertTrue(events.any { it is AgentEvent.Compaction })
        val first = history.first()
        assertTrue(first is Message.System && first.content.startsWith(Compaction.SUMMARY_MARKER))
        assertTrue(history.any { it is Message.User && it.content == "latest question" })
    }
}
