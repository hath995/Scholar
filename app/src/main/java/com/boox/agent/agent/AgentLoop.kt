package com.boox.agent.agent

import com.boox.agent.config.LlmConfig
import com.boox.agent.llm.LlmClient
import com.boox.agent.skills.Skill
import com.boox.agent.skills.SkillsStore
import kotlinx.coroutines.CancellationException

class AgentLoop(
    private val client: LlmClient,
    private val tools: List<Tool>,
    private val skills: List<Skill> = emptyList(),
) {
    suspend fun run(
        history: MutableList<Message>,
        userText: String,
        config: LlmConfig,
        onEvent: (AgentEvent) -> Unit,
    ) {
        history.add(Message.User(userText))
        val catalog = SkillsStore.catalog(skills)
        val runConfig = if (catalog.isEmpty()) config else config.copy(systemPrompt = config.systemPrompt + catalog)
        val byName = tools.associateBy { it.name }
        val budget = (runConfig.contextWindowTokens - if (runConfig.maxOutputTokens > 0) runConfig.maxOutputTokens else 512)
            .coerceAtLeast(512)
        var iteration = 0

        while (iteration < runConfig.maxIterations) {
            iteration++
            if (runConfig.compactionEnabled) {
                val before = runCatching { Compaction.maybeCompact(client, history, runConfig) }.getOrNull()
                if (before != null) onEvent(AgentEvent.Compaction(before))
                else if (runConfig.trimHistory) ContextEstimator.trimToBudget(history, budget)
            } else if (runConfig.trimHistory) {
                ContextEstimator.trimToBudget(history, budget)
            }
            val assistantText = StringBuilder()
            val assistant = try {
                client.streamChat(history, tools, runConfig) { delta ->
                    assistantText.append(delta)
                    onEvent(AgentEvent.TextDelta(delta))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                onEvent(AgentEvent.Error(e.message ?: "LLM request failed"))
                return
            }

            history.add(assistant)

            if (assistant.toolCalls.isEmpty()) {
                onEvent(AgentEvent.Done(assistantText.toString()))
                return
            }

            for (call in assistant.toolCalls) {
                onEvent(AgentEvent.ToolCallStart(call.id, call.name))
                val result = try {
                    byName[call.name]?.run(call.argumentsJson)
                        ?: "Unknown tool: ${call.name}"
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    "Tool ${call.name} failed: ${e.message}"
                }
                onEvent(AgentEvent.ToolCallResult(call.id, call.name, result))
                history.add(Message.Tool(call.id, truncateToolResult(result)))
            }
        }

        onEvent(AgentEvent.Error("Stopped: reached max tool iterations (${runConfig.maxIterations})."))
    }

    private fun truncateToolResult(result: String): String =
        if (result.length <= MAX_TOOL_RESULT_CHARS || result.startsWith("<skill_content")) result
        else result.take(MAX_TOOL_RESULT_CHARS) +
            "\n\n[... ${result.length - MAX_TOOL_RESULT_CHARS} characters truncated]"

    companion object {
        private const val MAX_TOOL_RESULT_CHARS = 8000
    }
}
