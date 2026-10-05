package com.boox.agent.runner

import com.boox.agent.agent.AgentEvent
import com.boox.agent.agent.AgentLoop
import com.boox.agent.agent.ContextEstimator
import com.boox.agent.agent.Message
import com.boox.agent.agent.Tool
import com.boox.agent.config.LlmConfig
import com.boox.agent.llm.OpenAiClient
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

private class CalculatorTool : Tool {
    override val name = "calculator"
    override val description = "Multiply two integers and return the product."
    override val parametersSchema = JSONObject()
        .put("type", "object")
        .put(
            "properties",
            JSONObject()
                .put("a", JSONObject().put("type", "integer"))
                .put("b", JSONObject().put("type", "integer")),
        )
        .put("required", JSONArray(listOf("a", "b")))

    override suspend fun run(argumentsJson: String): String {
        val o = JSONObject(argumentsJson)
        val r = o.getInt("a") * o.getInt("b")
        println("      [tool] calculator(${o.getInt("a")} * ${o.getInt("b")}) = $r")
        return r.toString()
    }
}

private class FrontlightStub : Tool {
    override val name = "frontlight"
    override val description = "Get or set the device frontlight brightness (0-100). action=get|set."
    override val parametersSchema = JSONObject()
        .put("type", "object")
        .put(
            "properties",
            JSONObject()
                .put("action", JSONObject().put("type", "string").put("enum", JSONArray(listOf("get", "set"))))
                .put("brightness", JSONObject().put("type", "integer")),
        )

    private var level = 40
    override suspend fun run(argumentsJson: String): String {
        val o = JSONObject(argumentsJson)
        return if (o.optString("action") == "set") {
            level = o.optInt("brightness", level)
            println("      [tool] frontlight set -> $level")
            "brightness set to $level"
        } else {
            println("      [tool] frontlight get -> $level")
            "brightness=$level"
        }
    }
}

fun main(args: Array<String>) = runBlocking {
    val baseUrl = System.getenv("LLM_BASE") ?: "http://localhost:8000/v1"
    val model = System.getenv("LLM_MODEL") ?: "Qwen3.8-Flash-Next"
    val prompt = if (args.isNotEmpty()) args.joinToString(" ") else
        "What is 12 times 9? Then set the frontlight brightness to that number divided by 2, and tell me the final brightness."

    val config = LlmConfig(
        baseUrl = baseUrl,
        model = model,
        apiKey = System.getenv("LLM_KEY") ?: "",
        contextWindowTokens = System.getenv("LLM_CONTEXT_WINDOW")?.toIntOrNull() ?: 8192,
        maxIterations = System.getenv("LLM_MAX_ITER")?.toIntOrNull() ?: 8,
    )

    println("Base: $baseUrl")
    println("Model: $model")
    println("Prompt: $prompt\n")

    val tools = listOf(CalculatorTool(), FrontlightStub())
    val loop = AgentLoop(OpenAiClient(), tools)
    val history = mutableListOf<Message>()

    val answer = StringBuilder()
    loop.run(history, prompt, config) { ev ->
        when (ev) {
            is AgentEvent.TextDelta -> { answer.append(ev.text); print(ev.text) }
            is AgentEvent.ToolCallStart -> print("\n  -> ${ev.name}\n")
            is AgentEvent.ToolCallResult -> print("  <- ${ev.name}: ${ev.result}\n")
            is AgentEvent.Done -> println("\n[DONE]")
            is AgentEvent.Error -> println("\n[ERROR] ${ev.message}")
        }
    }

    val est = ContextEstimator.estimate(history)
    val totals = ContextEstimator.totals(history)
    println("\nContext: ~${est.tokens} tokens (usage=${est.usageTokens}, trailing=${est.trailingTokens}) of ${config.contextWindowTokens}")
    println("Tokens: sent ${totals.sent} · received ${totals.received}")
    println("Final answer: ${answer.toString().trim()}")
}
