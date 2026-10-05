package com.boox.agent.tools

import android.content.Context
import android.content.Intent
import android.net.Uri
import com.boox.agent.agent.Tool
import org.json.JSONObject

class OpenAppTool(private val ctx: Context) : Tool {
    override val name = "open_app"
    override val description =
        "Open an app or screen. Use package=<installed package> to launch an app, " +
            "action=<intent action e.g. android.settings.DISPLAY_SETTINGS> to open a settings page, " +
            "or url=<https url> to open a link."

    override val parametersSchema = JSONObject()
        .put("type", "object")
        .put(
            "properties",
            JSONObject()
                .put("package", JSONObject().put("type", "string"))
                .put("action", JSONObject().put("type", "string"))
                .put("url", JSONObject().put("type", "string")),
        )

    override suspend fun run(argumentsJson: String): String {
        val args = runCatching { JSONObject(argumentsJson) }.getOrElse { JSONObject() }
        return try {
            when {
                args.has("package") -> {
                    val intent = ctx.packageManager.getLaunchIntentForPackage(args.getString("package"))
                        ?: return "no launcher for package ${args.getString("package")}"
                    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    ctx.startActivity(intent)
                    "launched ${args.getString("package")}"
                }
                args.has("action") -> {
                    val intent = Intent(args.getString("action")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    ctx.startActivity(intent)
                    "opened action ${args.getString("action")}"
                }
                args.has("url") -> {
                    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(args.getString("url")))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    ctx.startActivity(intent)
                    "opened url"
                }
                else -> "provide package, action or url"
            }
        } catch (t: Throwable) {
            "failed: ${t.javaClass.simpleName}: ${t.message}"
        }
    }
}
