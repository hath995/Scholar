package com.boox.agent.ui

import android.content.Context
import com.boox.agent.agent.Message

/**
 * The active conversation, shared between the UI and background runs. Backed by
 * a file store so multiple conversations persist and can be revisited.
 */
object Conversation {
    private lateinit var store: ConversationStore

    val history = mutableListOf<Message>()
    val items = mutableListOf<ChatItem>()

    @Volatile
    var refresh: (() -> Unit)? = null

    var currentId: String = ""
        private set

    fun init(ctx: Context) {
        if (::store.isInitialized) return
        store = ConversationStore(ctx)
        val saved = store.activeId
        currentId = when {
            saved.isNotEmpty() && store.exists(saved) -> saved
            store.list().isNotEmpty() -> store.list().first().id
            else -> store.create().id
        }
        reload()
    }

    fun list(): List<ConversationMeta> = store.list(false)

    fun archived(): List<ConversationMeta> = store.list(true).filter { it.archived }

    fun folders(): List<String> = store.folders()

    fun isArchived(id: String): Boolean = store.list(true).firstOrNull { it.id == id }?.archived ?: false

    fun rename(title: String) {
        if (::store.isInitialized && title.isNotBlank()) {
            store.rename(currentId, title)
            refresh?.invoke()
        }
    }

    fun rename(id: String, title: String) {
        if (::store.isInitialized && title.isNotBlank()) {
            store.rename(id, title)
            if (id == currentId) refresh?.invoke()
        }
    }

    fun setFolder(id: String, folder: String) {
        if (::store.isInitialized) store.setFolder(id, folder.trim())
    }

    fun setArchived(id: String, archived: Boolean) {
        if (!::store.isInitialized) return
        store.setArchived(id, archived)
        if (archived && id == currentId) {
            // Move out of the archived conversation so the active one stays visible.
            currentId = store.list(false).firstOrNull()?.id ?: store.create().id
            reload()
        }
    }

    fun newConversation() {
        persist()
        currentId = store.create().id
        reload()
    }

    fun switchTo(id: String) {
        if (id == currentId || !store.exists(id)) return
        persist()
        currentId = id
        reload()
    }

    fun delete(id: String) {
        store.delete(id)
        if (id == currentId) {
            currentId = store.list().firstOrNull()?.id ?: store.create().id
            reload()
        }
    }

    fun persist() {
        if (::store.isInitialized) store.save(currentId, history)
    }

    fun title(): String = if (::store.isInitialized) store.titleOf(currentId) else "Conversation"

    /** True if the conversation still has a default/empty title. */
    fun needsTitle(): Boolean = title() == "New conversation"

    private fun reload() {
        history.clear()
        history.addAll(store.load(currentId))
        items.clear()
        items.addAll(messagesToItems(history))
        store.activeId = currentId
        refresh?.invoke()
    }

    fun add(item: ChatItem) {
        items.add(item)
        refresh?.invoke()
    }

    fun replaceLast(item: ChatItem) {
        if (items.isNotEmpty()) {
            items[items.size - 1] = item
            refresh?.invoke()
        } else {
            add(item)
        }
    }

    private fun messagesToItems(messages: List<Message>): List<ChatItem> {
        val out = ArrayList<ChatItem>()
        for (m in messages) when (m) {
            is Message.User -> out.add(ChatItem(ChatRole.USER, m.content))
            is Message.Assistant -> {
                if (m.content.isNotBlank()) out.add(ChatItem(ChatRole.ASSISTANT, m.content))
                m.toolCalls.forEach { out.add(ChatItem(ChatRole.TOOL, "→ ${it.name}")) }
            }
            is Message.Tool -> out.add(ChatItem(ChatRole.TOOL, m.content.take(400)))
            is Message.System -> Unit
        }
        return out
    }
}
