package com.boox.agent.ui

import android.content.Context
import com.boox.agent.agent.Message
import com.boox.agent.agent.ToolCall
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/** Summary of a stored conversation for the list screen. */
data class ConversationMeta(
    val id: String,
    val title: String,
    val createdAt: Long,
    val updatedAt: Long,
    val archived: Boolean = false,
    val folder: String = "",
)

/**
 * File-backed store of conversations. Each conversation is one JSON file under
 * filesDir/conversations; the active id is kept in SharedPreferences.
 */
class ConversationStore(ctx: Context) {
    private val dir = File(ctx.filesDir, "conversations").apply { mkdirs() }
    private val prefs = ctx.applicationContext.getSharedPreferences("boox_agent", Context.MODE_PRIVATE)

    var activeId: String
        get() = prefs.getString(KEY_ACTIVE, "") ?: ""
        set(value) = prefs.edit().putString(KEY_ACTIVE, value).apply()

    fun exists(id: String) = file(id).exists()

    fun list(includeArchived: Boolean = false): List<ConversationMeta> =
        dir.listFiles { f -> f.extension == "json" }
            ?.mapNotNull(::metaOf)
            ?.filter { includeArchived || !it.archived }
            ?.sortedByDescending { it.updatedAt } ?: emptyList()

    /** Distinct non-empty folder names across all conversations. */
    fun folders(): List<String> =
        dir.listFiles { f -> f.extension == "json" }
            ?.mapNotNull(::metaOf)
            ?.map { it.folder }
            ?.filter { it.isNotBlank() }
            ?.distinct()
            ?.sorted() ?: emptyList()

    fun create(): ConversationMeta {
        val id = UUID.randomUUID().toString()
        val now = System.currentTimeMillis()
        write(id, "New conversation", now, now, emptyList(), false, "")
        return ConversationMeta(id, "New conversation", now, now)
    }

    fun load(id: String): List<Message> = runCatching {
        val arr = JSONObject(file(id).readText()).optJSONArray("messages") ?: JSONArray()
        (0 until arr.length()).mapNotNull { messageFrom(arr.getJSONObject(it)) }
    }.getOrDefault(emptyList())

    fun save(id: String, messages: List<Message>) {
        val f = file(id)
        val existing = if (f.exists()) runCatching { JSONObject(f.readText()) }.getOrNull() else null
        val createdAt = existing?.optLong("createdAt") ?: System.currentTimeMillis()
        val title = deriveTitle(messages, existing?.optString("title"))
        write(id, title, createdAt, System.currentTimeMillis(), messages,
            existing?.optBoolean("archived") ?: false, existing?.optString("folder") ?: "")
    }

    fun delete(id: String) {
        file(id).delete()
        if (activeId == id) activeId = ""
    }

    fun rename(id: String, title: String) = patch(id) { it.put("title", title.take(40)) }

    fun setArchived(id: String, archived: Boolean) = patch(id) { it.put("archived", archived) }

    fun setFolder(id: String, folder: String) = patch(id) { it.put("folder", folder.take(40)) }

    fun titleOf(id: String): String = runCatching {
        JSONObject(file(id).readText()).optString("title", "Conversation")
    }.getOrDefault("Conversation")

    private fun patch(id: String, block: (JSONObject) -> Unit) {
        val f = file(id)
        if (!f.exists()) return
        runCatching {
            val o = JSONObject(f.readText())
            block(o)
            f.writeText(o.toString())
        }
    }

    private fun metaOf(f: File): ConversationMeta? = runCatching {
        val o = JSONObject(f.readText())
        ConversationMeta(
            o.getString("id"), o.optString("title", "Conversation"),
            o.optLong("createdAt"), o.optLong("updatedAt"),
            o.optBoolean("archived"), o.optString("folder", ""),
        )
    }.getOrNull()

    private fun write(
        id: String, title: String, createdAt: Long, updatedAt: Long,
        messages: List<Message>, archived: Boolean, folder: String,
    ) {
        val arr = JSONArray()
        messages.forEach { messageTo(it)?.let(arr::put) }
        val o = JSONObject()
            .put("id", id).put("title", title)
            .put("createdAt", createdAt).put("updatedAt", updatedAt)
            .put("archived", archived).put("folder", folder)
            .put("messages", arr)
        file(id).writeText(o.toString())
    }

    private fun file(id: String) = File(dir, "$id.json")

    private fun deriveTitle(messages: List<Message>, existing: String?): String {
        if (!existing.isNullOrBlank() && existing != "New conversation") return existing
        val firstUser = messages.filterIsInstance<Message.User>().firstOrNull()?.content?.trim().orEmpty()
        return if (firstUser.isEmpty()) "New conversation" else firstUser.take(40)
    }

    private fun messageTo(m: Message): JSONObject? = when (m) {
        is Message.System -> JSONObject().put("role", "system").put("content", m.content)
        is Message.User -> JSONObject().put("role", "user").put("content", m.content)
        is Message.Assistant -> {
            val o = JSONObject().put("role", "assistant").put("content", m.content)
            if (m.toolCalls.isNotEmpty()) {
                val arr = JSONArray()
                m.toolCalls.forEach {
                    arr.put(JSONObject().put("id", it.id).put("name", it.name).put("args", it.argumentsJson))
                }
                o.put("toolCalls", arr)
            }
            o
        }
        is Message.Tool -> JSONObject().put("role", "tool").put("toolCallId", m.toolCallId).put("content", m.content)
    }

    private fun messageFrom(o: JSONObject): Message? = when (o.optString("role")) {
        "system" -> Message.System(o.optString("content"))
        "user" -> Message.User(o.optString("content"))
        "assistant" -> {
            val arr = o.optJSONArray("toolCalls") ?: JSONArray()
            val calls = (0 until arr.length()).map {
                val c = arr.getJSONObject(it)
                ToolCall(c.optString("id"), c.optString("name"), c.optString("args"))
            }
            Message.Assistant(o.optString("content"), calls)
        }
        "tool" -> Message.Tool(o.optString("toolCallId"), o.optString("content"))
        else -> null
    }

    companion object {
        private const val KEY_ACTIVE = "active_conversation"
    }
}
