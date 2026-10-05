package com.boox.agent.ui

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.boox.agent.R

enum class ChatRole { USER, ASSISTANT, TOOL, ERROR }

data class ChatItem(val role: ChatRole, val text: String)

class ChatAdapter(private val items: MutableList<ChatItem>) :
    RecyclerView.Adapter<ChatAdapter.VH>() {

    class VH(view: View) : RecyclerView.ViewHolder(view) {
        val text: TextView = view.findViewById(R.id.message_text)
        val label: TextView = view.findViewById(R.id.message_label)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val v = LayoutInflater.from(parent.context).inflate(R.layout.item_message, parent, false)
        return VH(v)
    }

    override fun getItemCount() = items.size

    override fun onBindViewHolder(holder: VH, position: Int) {
        val item = items[position]
        holder.text.text = item.text
        holder.label.text = when (item.role) {
            ChatRole.USER -> "You"
            ChatRole.ASSISTANT -> "Agent"
            ChatRole.TOOL -> "Tool"
            ChatRole.ERROR -> "Error"
        }
        // Invert (white-on-black) for the user's own message; everything else black-on-white.
        val userMsg = item.role == ChatRole.USER
        holder.itemView.setBackgroundColor(
            if (userMsg) holder.itemView.context.getColor(R.color.eink_black)
            else holder.itemView.context.getColor(R.color.eink_white),
        )
        val fg = if (userMsg) R.color.eink_white else R.color.eink_black
        holder.text.setTextColor(holder.itemView.context.getColor(fg))
        holder.label.setTextColor(holder.itemView.context.getColor(if (userMsg) R.color.eink_gray_light else R.color.eink_gray_mid))
    }

    fun add(item: ChatItem) {
        items.add(item)
        notifyItemInserted(items.size - 1)
    }

    fun replaceLast(item: ChatItem) {
        items[items.size - 1] = item
        notifyItemChanged(items.size - 1)
    }
}
