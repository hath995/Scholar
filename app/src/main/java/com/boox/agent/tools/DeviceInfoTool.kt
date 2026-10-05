package com.boox.agent.tools

import android.content.Context
import com.boox.agent.agent.Tool
import com.boox.agent.boox.Onyx
import org.json.JSONObject

class DeviceInfoTool(private val ctx: Context) : Tool {
    override val name = "device_info"
    override val description = "Return device model, Android version, battery, storage and memory."
    override val parametersSchema = JSONObject().put("type", "object").put("properties", JSONObject())

    override suspend fun run(argumentsJson: String): String = Onyx.deviceInfo(ctx)
}
