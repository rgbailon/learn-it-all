package com.example.learnitall.ui.wall

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.example.learnitall.R
import com.example.learnitall.data.CardItem
import com.example.learnitall.ui.FocusFx

/**
 * Horizontal rail of paper book cards (mockup page 2, anatomy item 4):
 * spine · age tag · title · skill · duration · play.
 */
class BookCardAdapter : RecyclerView.Adapter<BookCardAdapter.Holder>() {

    private val cards = mutableListOf<CardItem>()
    var bedtime: Boolean = false
    var onCardClick: ((CardItem) -> Unit)? = null

    fun submit(list: List<CardItem>, dimForBedtime: Boolean) {
        cards.clear()
        cards.addAll(list)
        bedtime = dimForBedtime
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_book_card, parent, false)
        return Holder(view)
    }

    override fun getItemCount(): Int = cards.size

    override fun onBindViewHolder(holder: Holder, position: Int) {
        holder.bind(cards[position])
    }

    inner class Holder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val root: FrameLayout = itemView.findViewById(R.id.card_root)
        private val spine: View = itemView.findViewById(R.id.card_spine)
        private val ageTag: TextView = itemView.findViewById(R.id.card_age_tag)
        private val duration: TextView = itemView.findViewById(R.id.card_duration)
        private val title: TextView = itemView.findViewById(R.id.card_title)
        private val skill: TextView = itemView.findViewById(R.id.card_skill)
        private val topicBadge: TextView = itemView.findViewById(R.id.card_topic_badge)
        private val playCircle: View = itemView.findViewById(R.id.card_play_circle)

        init {
            FocusFx.bind(root, radiusDp = 12f, lift = true)
        }

        fun bind(card: CardItem) {
            val tint = android.content.res.ColorStateList.valueOf(card.color)
            spine.backgroundTintList = tint
            ageTag.backgroundTintList = tint
            playCircle.backgroundTintList = tint
            ageTag.text = card.ageTag
            duration.text = card.durationTag
            title.text = card.title
            skill.text = card.skill
            // Flowchart category badge: two-digit topic count in the stage colour.
            if (card.topicCount > 0) {
                topicBadge.visibility = View.VISIBLE
                topicBadge.setTextColor(card.color)
                topicBadge.text = String.format(java.util.Locale.US, "%02d", card.topicCount)
            } else {
                topicBadge.visibility = View.GONE
            }
            root.alpha = if (bedtime) 0.82f else 1f
            root.setOnClickListener { onCardClick?.invoke(card) }
        }
    }
}
