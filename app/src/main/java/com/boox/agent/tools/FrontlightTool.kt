package com.boox.agent.tools

import android.content.Context
import com.boox.agent.agent.Tool
import com.boox.agent.boox.Onyx
import org.json.JSONArray
import org.json.JSONObject

class FrontlightTool(private val ctx: Context) : Tool {
    override val name = "frontlight"
    override val description =
        "Read or set the Boox frontlight. action=get returns current state. " +
            "action=set may include brightness (0-100), warmth (0-100), on (true/false)."

    override val parametersSchema = JSONObject()
        .put("type", "object")
        .put(
            "properties",
            JSONObject()
                .put(
                    "action",
                    JSONObject().put("type", "string").put("enum", JSONArray(listOf("get", "set"))),
                )
                .put("brightness", JSONObject().put("type", "integer"))
                .put("warmth", JSONObject().put("type", "integer"))
                .put("on", JSONObject().put("type", "boolean")),
        )
        .put("required", JSONArray(listOf("action")))

    override suspend fun run(argumentsJson: String): String {
        val args = runCatching { JSONObject(argumentsJson) }.getOrElse { JSONObject() }
        return when (args.optString("action", "get")) {
            "get" -> Onyx.getFrontLight(ctx)
            "set" -> {
                val parts = mutableListOf<String>()
                if (args.has("on")) parts.add(Onyx.setFrontLightOn(ctx, args.getBoolean("on")))
                if (args.has("brightness")) parts.add(Onyx.setBrightness(ctx, args.getInt("brightness")))
                if (args.has("warmth")) parts.add(Onyx.setWarmth(ctx, args.getInt("warmth")))
                if (parts.isEmpty()) Onyx.getFrontLight(ctx) else parts.joinToString("; ")
            }
            else -> "unknown action: ${args.optString("action")}"
        }
    }
}
