package com.boox.agent.tools

import com.boox.agent.agent.Tool
import com.boox.agent.boox.Onyx
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

class EpdRefreshTool : Tool {
    override val name = "epd_refresh"
    override val description =
        "Force an e-ink screen refresh of the app. type=full (GC, clears ghosting) " +
            "or type=partial (DU, quick incremental)."

    override val parametersSchema = JSONObject()
        .put("type", "object")
        .put(
            "properties",
            JSONObject().put(
                "type",
                JSONObject().put("type", "string").put("enum", JSONArray(listOf("full", "partial"))),
            ),
        )

    override suspend fun run(argumentsJson: String): String {
        val args = runCatching { JSONObject(argumentsJson) }.getOrElse { JSONObject() }
        val full = args.optString("type", "partial") == "full"
        return withContext(Dispatchers.Main) { Onyx.refresh(full) }
    }
}
