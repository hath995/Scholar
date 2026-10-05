package com.boox.agent.agent

import org.json.JSONObject

/**
 * A capability the agent can invoke. [parametersSchema] is an OpenAI function
 * parameter schema (JSON Schema object).
 */
interface Tool {
    val name: String
    val description: String
    val parametersSchema: JSONObject
    suspend fun run(argumentsJson: String): String
}
