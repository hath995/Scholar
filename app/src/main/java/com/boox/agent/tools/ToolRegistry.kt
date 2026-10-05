package com.boox.agent.tools

import android.content.Context
import com.boox.agent.agent.Tool
import com.boox.agent.config.LlmConfig
import com.boox.agent.llm.OpenAiClient

object ToolRegistry {
    fun build(ctx: Context, config: LlmConfig): List<Tool> = listOf(
        // FrontlightTool disabled: frontlight write is blocked for non-whitelisted apps on this firmware.
        EpdRefreshTool(),
        DeviceInfoTool(ctx),
        AndroidTool(ctx),
        FileTool(ctx),
        NotesTool(ctx),
        ReaderTool(ctx),
        OpenAppTool(ctx),
        OcrTool(ctx, config, OpenAiClient()),
        CaptureTool(config, OpenAiClient()),
        ScribbleTool(ctx, config, OpenAiClient()),
    )
}
