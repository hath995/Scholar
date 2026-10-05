package com.boox.agent.config

import android.content.Context
import androidx.core.content.edit

class Settings(ctx: Context) {
    private val prefs = ctx.applicationContext.getSharedPreferences("boox_agent", Context.MODE_PRIVATE)

    var config: LlmConfig
        get() {
            val base = LlmConfig()
            return LlmConfig(
                baseUrl = prefs.getString(KEY_BASE_URL, base.baseUrl) ?: base.baseUrl,
                apiKey = prefs.getString(KEY_API_KEY, "") ?: "",
                model = prefs.getString(KEY_MODEL, base.model) ?: base.model,
                systemPrompt = prefs.getString(KEY_SYSTEM, LlmConfig.DEFAULT_SYSTEM_PROMPT)
                    ?: LlmConfig.DEFAULT_SYSTEM_PROMPT,
                temperature = prefs.getFloat(KEY_TEMPERATURE, base.temperature.toFloat()).toDouble(),
                contextWindowTokens = prefs.getInt(KEY_CONTEXT_WINDOW, base.contextWindowTokens),
                maxOutputTokens = prefs.getInt(KEY_MAX_OUTPUT, base.maxOutputTokens),
                trimHistory = prefs.getBoolean(KEY_TRIM, base.trimHistory),
                compactionEnabled = prefs.getBoolean(KEY_COMPACTION, base.compactionEnabled),
                reserveTokens = prefs.getInt(KEY_RESERVE, base.reserveTokens),
                keepRecentTokens = prefs.getInt(KEY_KEEP, base.keepRecentTokens),
                maxIterations = prefs.getInt(KEY_MAX_ITER, base.maxIterations),
            )
        }
        set(value) = prefs.edit {
            putString(KEY_BASE_URL, value.baseUrl)
            putString(KEY_API_KEY, value.apiKey)
            putString(KEY_MODEL, value.model)
            putString(KEY_SYSTEM, value.systemPrompt)
            putFloat(KEY_TEMPERATURE, value.temperature.toFloat())
            putInt(KEY_CONTEXT_WINDOW, value.contextWindowTokens)
            putInt(KEY_MAX_OUTPUT, value.maxOutputTokens)
            putBoolean(KEY_TRIM, value.trimHistory)
            putBoolean(KEY_COMPACTION, value.compactionEnabled)
            putInt(KEY_RESERVE, value.reserveTokens)
            putInt(KEY_KEEP, value.keepRecentTokens)
            putInt(KEY_MAX_ITER, value.maxIterations)
        }

    companion object {
        private const val KEY_BASE_URL = "base_url"
        private const val KEY_API_KEY = "api_key"
        private const val KEY_MODEL = "model"
        private const val KEY_SYSTEM = "system_prompt"
        private const val KEY_TEMPERATURE = "temperature"
        private const val KEY_CONTEXT_WINDOW = "context_window"
        private const val KEY_MAX_OUTPUT = "max_output"
        private const val KEY_TRIM = "trim_history"
        private const val KEY_COMPACTION = "compaction_enabled"
        private const val KEY_RESERVE = "reserve_tokens"
        private const val KEY_KEEP = "keep_recent_tokens"
        private const val KEY_MAX_ITER = "max_iterations"
    }
}
