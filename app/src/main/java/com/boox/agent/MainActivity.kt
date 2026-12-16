package com.boox.agent

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Environment
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.LinearLayoutManager
import com.boox.agent.agent.AgentEvent
import com.boox.agent.agent.AgentLoop
import com.boox.agent.agent.ContextEstimator
import com.boox.agent.agent.Message
import com.boox.agent.capture.ScreenCapture
import com.boox.agent.config.Settings
import com.boox.agent.databinding.ActivityMainBinding
import com.boox.agent.llm.OpenAiClient
import com.boox.agent.tools.ToolRegistry
import com.boox.agent.ui.ChatAdapter
import com.boox.agent.ui.ChatItem
import com.boox.agent.ui.ChatRole
import com.boox.agent.ui.Conversation
import com.boox.agent.ui.EinkRefresh
import com.boox.agent.ui.Notifications
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var adapter: ChatAdapter
    private val items get() = Conversation.items
    private val history get() = Conversation.history

    private val settings by lazy { Settings(this) }
    private val scope = CoroutineScope(Dispatchers.Main)
    private var running: Job? = null

    private var assistantText: StringBuilder? = null

    private val requestPerms = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { }

    private val requestCapture = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        if (result.resultCode == RESULT_OK && result.data != null) {
            ScreenCapture.start(this, result.resultCode, result.data!!)
            Notifications.ensureChannel(this)
            Notifications.showCapture(this)
            adapter.add(ChatItem(ChatRole.ASSISTANT, "Screen capture on. Open a note, then tap Read screen in the notification shade."))
        } else {
            adapter.add(ChatItem(ChatRole.ASSISTANT, "Screen capture cancelled."))
        }
        scope.launch { EinkRefresh.settle(full = true) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        adapter = ChatAdapter(Conversation.items)
        binding.chatList.apply {
            layoutManager = LinearLayoutManager(this@MainActivity)
            adapter = this@MainActivity.adapter
            itemAnimator = null // e-ink: no item animations
        }

        EinkRefresh.attach(binding.root)

        Conversation.init(this)
        binding.conversationTitle.text = Conversation.title()
        binding.conversationTitle.setOnClickListener {
            startActivity(Intent(this, ConversationListActivity::class.java))
        }
        binding.newConversation.setOnClickListener {
            Conversation.newConversation()
            binding.conversationTitle.text = Conversation.title()
            adapter.notifyDataSetChanged()
            scope.launch { EinkRefresh.settle(full = true) }
        }

        binding.send.setOnClickListener {
            if (running?.isActive == true) running?.cancel() else submit()
        }
        binding.settings.setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }
        binding.screenCapture.setOnClickListener {
            if (ScreenCapture.active) {
                ScreenCapture.stop()
                Notifications.cancelCapture(this)
                adapter.add(ChatItem(ChatRole.ASSISTANT, "Screen capture off."))
                scope.launch { EinkRefresh.settle(full = true) }
            } else {
                requestCapture.launch(ScreenCapture.intentFor(this))
            }
        }

        requestStartupPermissions()
        if (items.isEmpty()) {
            adapter.add(ChatItem(ChatRole.ASSISTANT, "Ready. Configure the model in Settings, then send a message."))
        }
        updateContextStatus()
    }

    override fun onResume() {
        super.onResume()
        Notifications.ensureChannel(this)
        Conversation.refresh = {
            runOnUiThread {
                adapter.notifyDataSetChanged()
                binding.conversationTitle.text = Conversation.title()
                scrollBottom()
                updateContextStatus()
            }
        }
        Conversation.refresh?.invoke()
    }

    override fun onPause() {
        super.onPause()
        Conversation.refresh = null
    }

    private fun requestStartupPermissions() {
        val wanted = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            wanted.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.R &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED
        ) {
            wanted.add(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            wanted.add(Manifest.permission.READ_EXTERNAL_STORAGE)
        }
        for (p in listOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR)) {
            if (ContextCompat.checkSelfPermission(this, p) != PackageManager.PERMISSION_GRANTED) wanted.add(p)
        }
        if (wanted.isNotEmpty()) requestPerms.launch(wanted.toTypedArray())
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && !Environment.isExternalStorageManager()) {
            runCatching {
                startActivity(
                    Intent(
                        android.provider.Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                        android.net.Uri.parse("package:$packageName"),
                    ),
                )
            }
        }
    }

    private fun submit() {
        val text = binding.input.text.toString().trim()
        if (text.isEmpty() || running?.isActive == true) return
        binding.input.setText("")

        adapter.add(ChatItem(ChatRole.USER, text))
        scrollBottom()

        running = scope.launch {
            val skills = com.boox.agent.skills.SkillsStore.load()
            val loop = AgentLoop(OpenAiClient(), ToolRegistry.build(this@MainActivity, settings.config, skills), skills)
            try {
                loop.run(history, text, settings.config) { ev -> runOnUiThread { handle(ev) } }
            } finally {
                val cancelled = !isActive
                withContext(NonCancellable) {
                    assistantText = null
                    if (!cancelled && Conversation.needsTitle()) {
                        val firstUser = history.filterIsInstance<Message.User>()
                            .firstOrNull()?.content.orEmpty()
                        if (firstUser.isNotBlank()) {
                            val t = runCatching { OpenAiClient().title(firstUser, settings.config) }.getOrDefault("")
                            if (t.isNotBlank()) Conversation.rename(t)
                        }
                    }
                    Conversation.persist()
                    binding.conversationTitle.text = Conversation.title()
                    if (cancelled) {
                        adapter.add(ChatItem(ChatRole.ERROR, "Cancelled."))
                        scrollBottom()
                    }
                    EinkRefresh.settle(full = true)
                    updateContextStatus()
                    setBusy(false)
                }
            }
        }
        setBusy(true)
    }

    private fun setBusy(busy: Boolean) {
        val label = if (busy) "Stop" else getString(R.string.send)
        if (binding.send.text.toString() != label) {
            binding.send.text = label
            scope.launch { EinkRefresh.settle(full = false) }
        }
    }

    private fun handle(ev: AgentEvent) {
        when (ev) {
            is AgentEvent.TextDelta -> {
                val sb = assistantText
                if (sb == null) {
                    assistantText = StringBuilder(ev.text)
                    adapter.add(ChatItem(ChatRole.ASSISTANT, ev.text))
                } else {
                    sb.append(ev.text)
                    adapter.replaceLast(ChatItem(ChatRole.ASSISTANT, sb.toString()))
                }
                scrollBottom()
            }

            is AgentEvent.ToolCallStart -> {
                assistantText = null
                adapter.add(ChatItem(ChatRole.TOOL, "→ ${ev.name}"))
                scrollBottom()
            }

            is AgentEvent.ToolCallResult -> {
                adapter.replaceLast(ChatItem(ChatRole.TOOL, "${ev.name}: ${ev.result.take(400)}"))
                scope.launch { EinkRefresh.settle(full = false) }
                scrollBottom()
            }

            is AgentEvent.Done -> {
                assistantText = null
            }

            is AgentEvent.Compaction -> {
                assistantText = null
                adapter.add(ChatItem(ChatRole.TOOL, "Context compacted (${ev.tokensBefore} tokens summarized)"))
                scrollBottom()
            }

            is AgentEvent.Error -> {
                assistantText = null
                adapter.add(ChatItem(ChatRole.ERROR, ev.message))
                scrollBottom()
            }
        }
    }

    private fun scrollBottom() {
        if (items.isNotEmpty()) binding.chatList.scrollToPosition(items.size - 1)
    }

    private fun updateContextStatus() {
        val cfg = settings.config
        val used = ContextEstimator.estimate(history).tokens
        val totals = ContextEstimator.totals(history)
        binding.contextStatus.text =
            "context ~$used / ${cfg.contextWindowTokens} tok  ·  sent ${totals.sent}  ·  recv ${totals.received}"
    }
}
