package com.example.learnitall.playback

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.example.learnitall.R
import com.example.learnitall.ui.FocusFx

/**
 * One entry of the course queue in the player's side panel:
 * videos of the current course (NOW / NEXT), the next lesson, or the next
 * book on the shelf.
 */
data class QueueItem(
    val kind: Kind,
    val pill: String,
    val title: String,
    val meta: String,
    val color: Int,
    val chapterIndex: Int?,
    val bookId: String?,
    /** Index inside the current course (NOW / NEXT video entries). */
    val videoIndex: Int? = null,
) {
    enum class Kind { NOW, NEXT, LESSON, SHELF }
}

class QueueAdapter : RecyclerView.Adapter<QueueAdapter.Holder>() {

    private val items = mutableListOf<QueueItem>()
    var onItemClick: ((QueueItem) -> Unit)? = null

    fun submit(list: List<QueueItem>) {
        items.clear()
        items.addAll(list)
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val view = LayoutInflater.from(parent.context).inflate(R.layout.item_queue, parent, false)
        return Holder(view)
    }

    override fun getItemCount(): Int = items.size

    override fun onBindViewHolder(holder: Holder, position: Int) {
        holder.bind(items[position])
    }

    inner class Holder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val root: View = itemView.findViewById(R.id.queue_root)
        private val pill: TextView = itemView.findViewById(R.id.queue_pill)
        private val title: TextView = itemView.findViewById(R.id.queue_title)
        private val meta: TextView = itemView.findViewById(R.id.queue_meta)

        init {
            FocusFx.bind(root, radiusDp = 10f, lift = false)
        }

        fun bind(item: QueueItem) {
            pill.text = item.pill
            pill.backgroundTintList =
                android.content.res.ColorStateList.valueOf(item.color)
            title.text = item.title
            meta.text = item.meta
            root.setOnClickListener { onItemClick?.invoke(item) }
        }
    }
}
