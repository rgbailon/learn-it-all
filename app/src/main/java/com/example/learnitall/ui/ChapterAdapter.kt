package com.example.learnitall.ui

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.example.learnitall.R
import com.example.learnitall.app.AppState
import com.example.learnitall.data.BookPlaylist
import com.example.learnitall.data.ChapterVideo
import com.example.learnitall.data.ContentRepository

/**
 * Chapter playlist rows (mockup page 4): number · title · duration ·
 * DONE / IN PROGRESS %, with the yellow focus ring and a filled number
 * circle while focused.
 */
class ChapterAdapter(
    private val book: BookPlaylist,
    private val onPlay: (Int) -> Unit,
    private val onDetails: (ChapterVideo) -> Unit,
) : RecyclerView.Adapter<ChapterAdapter.Holder>() {

    private val profileId: String
        get() = AppState.profiles.active().id

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val view = LayoutInflater.from(parent.context).inflate(R.layout.item_chapter, parent, false)
        return Holder(view)
    }

    override fun getItemCount(): Int = book.chapters.size

    override fun onBindViewHolder(holder: Holder, position: Int) {
        holder.bind(book.chapters[position])
    }

    inner class Holder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val root: FrameLayout = itemView.findViewById(R.id.chapter_root)
        private val num: TextView = itemView.findViewById(R.id.chapter_num)
        private val title: TextView = itemView.findViewById(R.id.chapter_title)
        private val duration: TextView = itemView.findViewById(R.id.chapter_duration)
        private val status: TextView = itemView.findViewById(R.id.chapter_status)
        private val progress: FrameLayout = itemView.findViewById(R.id.chapter_progress)
        private val progressFill: View = itemView.findViewById(R.id.chapter_progress_fill)

        init {
            FocusFx.bind(
                root,
                radiusDp = 12f,
                lift = false,
            ) { focused ->
                // Filled shelf-colour number circle while focused (page 4)
                val shelf = ContentRepository.book(book.id)?.first
                if (focused && shelf != null) {
                    num.background = android.graphics.drawable.GradientDrawable().apply {
                        shape = android.graphics.drawable.GradientDrawable.OVAL
                        setColor(shelf.color)
                    }
                    num.setTextColor(android.graphics.Color.WHITE)
                } else {
                    num.background = null
                    num.setTextColor(
                        androidx.core.content.ContextCompat.getColor(
                            itemView.context, R.color.text_primary
                        )
                    )
                }
            }
        }

        fun bind(chapter: ChapterVideo) {
            num.text = chapter.number.toString()
            title.text = chapter.title
            duration.text = itemView.context.getString(R.string.minutes_short, chapter.minutes)

            val context = itemView.context
            val done = AppState.progress.isDone(profileId, chapter.id)
            val percent = AppState.progress.position(profileId, chapter.id)
            val inProgress = !done && percent > 0

            when {
                done -> {
                    status.visibility = View.VISIBLE
                    status.text = context.getString(R.string.status_done)
                    status.setTextColor(
                        androidx.core.content.ContextCompat.getColor(context, R.color.done_teal)
                    )
                    progress.visibility = View.GONE
                }

                inProgress -> {
                    status.visibility = View.VISIBLE
                    status.text = context.getString(R.string.status_progress, percent)
                    status.setTextColor(
                        androidx.core.content.ContextCompat.getColor(
                            context, R.color.progress_yellow
                        )
                    )
                    progress.visibility = View.VISIBLE
                    progress.post {
                        val fill = progressFill.layoutParams
                        fill.width = progress.width * percent / 100
                        progressFill.layoutParams = fill
                    }
                }

                else -> {
                    status.visibility = View.GONE
                    progress.visibility = View.GONE
                }
            }

            root.setOnClickListener { onPlay(bindingAdapterPosition) }
            root.setOnLongClickListener {
                onDetails(chapter)
                true
            }
        }
    }
}
