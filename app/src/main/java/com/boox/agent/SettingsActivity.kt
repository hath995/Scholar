package com.boox.agent

import android.os.Bundle
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.boox.agent.config.LlmConfig
import com.boox.agent.config.Settings
import com.boox.agent.databinding.ActivitySettingsBinding

class SettingsActivity : AppCompatActivity() {

    private lateinit var binding: ActivitySettingsBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivitySettingsBinding.inflate(layoutInflater)
        setContentView(binding.root)

        val settings = Settings(this)
        val cfg = settings.config
        binding.baseUrl.setText(cfg.baseUrl)
        binding.apiKey.setText(cfg.apiKey)
        binding.model.setText(cfg.model)
        binding.systemPrompt.setText(cfg.systemPrompt)
        binding.contextWindow.setText(cfg.contextWindowTokens.toString())
        binding.maxOutput.setText(cfg.maxOutputTokens.toString())
        binding.maxIterations.setText(cfg.maxIterations.toString())
        binding.temperature.setText(cfg.temperature.toString())
        binding.trimHistory.isChecked = cfg.trimHistory

        binding.save.setOnClickListener {
            settings.config = cfg.copy(
                baseUrl = binding.baseUrl.text.toString().trim(),
                apiKey = binding.apiKey.text.toString().trim(),
                model = binding.model.text.toString().trim(),
                systemPrompt = binding.systemPrompt.text.toString().trim(),
                contextWindowTokens = binding.contextWindow.text.toString().toIntOrNull()
                    ?: LlmConfig().contextWindowTokens,
                maxOutputTokens = binding.maxOutput.text.toString().toIntOrNull() ?: 0,
                maxIterations = binding.maxIterations.text.toString().toIntOrNull()?.coerceIn(1, 32)
                    ?: LlmConfig().maxIterations,
                temperature = binding.temperature.text.toString().toDoubleOrNull() ?: 0.7,
                trimHistory = binding.trimHistory.isChecked,
            )
            Toast.makeText(this, "Saved", Toast.LENGTH_SHORT).show()
            finish()
        }
    }
}
