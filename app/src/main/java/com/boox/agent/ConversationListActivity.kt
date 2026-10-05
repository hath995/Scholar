package com.boox.agent

import android.app.AlertDialog
import android.os.Bundle
import android.text.InputType
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.boox.agent.ui.Conversation
import com.boox.agent.ui.ConversationMeta
import com.boox.agent.ui.EinkRefresh
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class ConversationListActivity : AppCompatActivity() {

    private lateinit var recycler: RecyclerView
    private lateinit var toggle: Button
    private val scope = CoroutineScope(Dispatchers.Main)
    private var archivedMode = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = layoutInflater.inflate(R.layout.activity_conversations, null)
        setContentView(root)
        EinkRefresh.attach(root)

        recycler = root.findViewById(R.id.list)
        recycler.layoutManager = LinearLayoutManager(this)
        recycler.itemAnimator = null
        toggle = root.findViewById(R.id.toggle_archived)

        toggle.setOnClickListener {
            archivedMode = !archivedMode
            toggle.text = getString(if (archivedMode) R.string.all else R.string.archived)
            bind()
        }
        root.findViewById<View>(R.id.new_conversation).setOnClickListener {
            Conversation.newConversation()
            finish()
        }
        bind()
    }

    private fun bind() {
        recycler.adapter = Adapter(buildRows(),
            onClick = { meta ->
                if (meta.archived) Conversation.setArchived(meta.id, false)
                Conversation.switchTo(meta.id)
                finish()
            },
            onLongClick = { meta -> showActions(meta) },
        )
    }

    private sealed interface Row {
        data class Header(val label: String) : Row
        data class Item(val meta: ConversationMeta) : Row
    }

    private fun buildRows(): List<Row> {
        if (archivedMode) return Conversation.archived().map { Row.Item(it) }
        val metas = Conversation.list()
        val byFolder = metas.groupBy { it.folder }
        val namedFolders = byFolder.keys.filter { it.isNotBlank() }.sorted()
        val showHeaders = namedFolders.isNotEmpty()
        val rows = ArrayList<Row>()
        for (folder in namedFolders) rows.addAll(group(byFolder.getValue(folder), folder, showHeaders))
        byFolder[""]?.let { rows.addAll(group(it, "Unfiled", showHeaders)) }
        return rows
    }

    private fun group(metas: List<ConversationMeta>, label: String, showHeaders: Boolean): List<Row> {
        val items = metas.sortedByDescending { it.updatedAt }.map { Row.Item(it) }
        return if (showHeaders) listOf(Row.Header(label)) + items else items
    }

    private fun showActions(meta: ConversationMeta) {
        val options = ArrayList<String>()
        options.add("Rename")
        if (!meta.archived) options.add("Move to folder")
        options.add(if (meta.archived) "Unarchive" else "Archive")
        options.add("Delete")
        AlertDialog.Builder(this)
            .setTitle(meta.title)
            .setItems(options.toTypedArray()) { _, which ->
                when (options[which]) {
                    "Rename" -> promptText("Rename", meta.title) { Conversation.rename(meta.id, it); bind() }
                    "Move to folder" -> showFolderPicker(meta)
                    "Archive" -> { Conversation.setArchived(meta.id, true); bind() }
                    "Unarchive" -> { Conversation.setArchived(meta.id, false); bind() }
                    "Delete" -> confirmDelete(meta)
                }
                scope.launch { EinkRefresh.settle(full = true) }
            }
            .show()
    }

    private fun showFolderPicker(meta: ConversationMeta) {
        val folders = Conversation.folders().toMutableList()
        val labels = ArrayList(folders).apply { add("Unfiled"); add("New folder…") }
        AlertDialog.Builder(this)
            .setTitle("Move to folder")
            .setItems(labels.toTypedArray()) { _, which ->
                val choice = labels[which]
                when {
                    choice == "Unfiled" -> { Conversation.setFolder(meta.id, ""); bind() }
                    choice == "New folder…" ->
                        promptText("New folder", "") { Conversation.setFolder(meta.id, it); bind() }
                    else -> { Conversation.setFolder(meta.id, choice); bind() }
                }
                scope.launch { EinkRefresh.settle(full = true) }
            }
            .show()
    }

    private fun confirmDelete(meta: ConversationMeta) {
        AlertDialog.Builder(this)
            .setTitle(meta.title)
            .setMessage("Delete this conversation?")
            .setPositiveButton("Delete") { _, _ ->
                Conversation.delete(meta.id)
                bind()
                scope.launch { EinkRefresh.settle(full = true) }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun promptText(title: String, initial: String, onOk: (String) -> Unit) {
        val edit = EditText(this).apply {
            setText(initial)
            setSelection(text.length)
            inputType = InputType.TYPE_CLASS_TEXT
        }
        val pad = (16 * resources.displayMetrics.density).toInt()
        val container = FrameLayout(this).apply {
            setPadding(pad, pad / 2, pad, 0)
            addView(edit)
        }
        AlertDialog.Builder(this)
            .setTitle(title)
            .setView(container)
            .setPositiveButton("OK") { _, _ ->
                val v = edit.text.toString().trim()
                if (v.isNotEmpty()) onOk(v)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private class Adapter(
        val rows: List<Row>,
        val onClick: (ConversationMeta) -> Unit,
        val onLongClick: (ConversationMeta) -> Unit,
    ) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
        private val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())

        class HeaderVH(v: View) : RecyclerView.ViewHolder(v) {
            val label: TextView = v.findViewById(R.id.folder_label)
        }

        class ItemVH(v: View) : RecyclerView.ViewHolder(v) {
            val title: TextView = v.findViewById(R.id.title)
            val date: TextView = v.findViewById(R.id.date)
        }

        override fun getItemViewType(position: Int) = if (rows[position] is Row.Header) 0 else 1

        override fun getItemCount() = rows.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
            val inf = LayoutInflater.from(parent.context)
            return if (viewType == 0) HeaderVH(inf.inflate(R.layout.item_folder_header, parent, false))
            else ItemVH(inf.inflate(R.layout.item_conversation, parent, false))
        }

        override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
            when (val row = rows[position]) {
                is Row.Header -> (holder as HeaderVH).label.text = row.label
                is Row.Item -> {
                    val h = holder as ItemVH
                    h.title.text = row.meta.title
                    h.date.text = fmt.format(Date(row.meta.updatedAt))
                    h.itemView.isSelected = row.meta.id == Conversation.currentId
                    h.itemView.setOnClickListener { onClick(row.meta) }
                    h.itemView.setOnLongClickListener { onLongClick(row.meta); true }
                }
            }
        }
    }
}
