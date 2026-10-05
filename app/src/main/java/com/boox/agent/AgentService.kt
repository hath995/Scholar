package com.boox.agent

import android.app.Service
import android.content.Intent
import android.os.IBinder
import com.boox.agent.agent.AgentEvent
import com.boox.agent.agent.AgentLoop
import com.boox.agent.config.Settings
import com.boox.agent.llm.OpenAiClient
import com.boox.agent.tools.ToolRegistry
import com.boox.agent.ui.ChatItem
import com.boox.agent.ui.ChatRole
import com.boox.agent.ui.Conversation
import com.boox.agent.ui.Notifications
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/** Runs one agent turn without bringing the chat to the foreground (screen OCR). */
class AgentService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var assistant: StringBuilder? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        Notifications.ensureChannel(this)
        startForeground(Notifications.WORK_ID, Notifications.foreground(this))
        val text = intent?.getStringExtra(Notifications.EXTRA_TEXT)
        if (text.isNullOrBlank()) {
            stopSelf()
            return START_NOT_STICKY
        }
        scope.launch { runTurn(text) }
        return START_NOT_STICKY
    }

    private suspend fun runTurn(text: String) {
        Conversation.init(applicationContext)
        Notifications.work(this, "Reading screen…")
        Conversation.add(ChatItem(ChatRole.USER, text))
        val settings = Settings(applicationContext)
        val loop = AgentLoop(OpenAiClient(), ToolRegistry.build(applicationContext, settings.config))
        try {
            loop.run(Conversation.history, text, settings.config) { ev -> handle(ev) }
        } catch (t: Throwable) {
            Conversation.add(ChatItem(ChatRole.ERROR, t.message ?: "failed"))
        }
        Conversation.persist()
        val last = Conversation.history.lastOrNull {
            it is com.boox.agent.agent.Message.Assistant && it.content.isNotBlank()
        } as? com.boox.agent.agent.Message.Assistant
        Notifications.result(this, last?.content?.take(500) ?: "done")
        stopSelf()
    }

    private fun handle(ev: AgentEvent) {
        when (ev) {
            is AgentEvent.TextDelta -> {
                val sb = assistant
                if (sb == null) {
                    assistant = StringBuilder(ev.text)
                    Conversation.add(ChatItem(ChatRole.ASSISTANT, ev.text))
                } else {
                    sb.append(ev.text)
                    Conversation.replaceLast(ChatItem(ChatRole.ASSISTANT, sb.toString()))
                }
            }

            is AgentEvent.ToolCallStart -> {
                assistant = null
                Conversation.add(ChatItem(ChatRole.TOOL, "→ ${ev.name}"))
            }

            is AgentEvent.ToolCallResult ->
                Conversation.replaceLast(ChatItem(ChatRole.TOOL, "${ev.name}: ${ev.result.take(400)}"))

            is AgentEvent.Done -> assistant = null

            is AgentEvent.Compaction -> {
                assistant = null
                Conversation.add(ChatItem(ChatRole.TOOL, "Context compacted (${ev.tokensBefore} tokens summarized)"))
            }

            is AgentEvent.Error -> {
                assistant = null
                Conversation.add(ChatItem(ChatRole.ERROR, ev.message))
            }
        }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}
