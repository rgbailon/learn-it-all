package com.example.learnitall.ui.wall

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.example.learnitall.R
import com.example.learnitall.data.CardItem
import com.example.learnitall.ui.FocusFx

/** Rows of the library wall (mockup page 2). */
sealed class WallEntry {
    data class ContinueEntry(val title: String, val meta: String) : WallEntry()

    data class SectionEntry(
        val shelfId: String?,
        val title: String,
        val subtitle: String,
        val color: Int,
        val cards: List<CardItem>,
        val bedtime: Boolean,
        /** Pill shown above the cards, e.g. "EXPLORE ONE OR MORE DOMAINS". */
        val explore: String? = null,
    ) : WallEntry()

    data class RefEntry(
        val title: String,
        val body: String,
        val tag: String,
        val color: Int,
    ) : WallEntry()
}

/** Listener surface the wall fragment implements. */
interface WallListener {
    fun onContinuePlay()
    fun onContinueDetails()
    fun onSeeAll(shelfId: String)
    fun onBookCard(bookId: String)
    fun onRefCard(card: CardItem)
}

/**
 * Vertical adapter for Home / Library / My Shelf: continue strip, shelf
 * rails (header + cards + wood plank) and quick-reference rows.
 */
class WallAdapter(private val listener: WallListener) :
    RecyclerView.Adapter<RecyclerView.ViewHolder>() {

    private val entries = mutableListOf<WallEntry>()

    fun submit(list: List<WallEntry>) {
        entries.clear()
        entries.addAll(list)
        notifyDataSetChanged()
    }

    override fun getItemViewType(position: Int): Int = when (entries[position]) {
        is WallEntry.ContinueEntry -> TYPE_CONTINUE
        is WallEntry.SectionEntry -> TYPE_SECTION
        is WallEntry.RefEntry -> TYPE_REF
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return when (viewType) {
            TYPE_CONTINUE -> ContinueHolder(inflater.inflate(R.layout.item_continue, parent, false))
            TYPE_SECTION -> SectionHolder(inflater.inflate(R.layout.item_section, parent, false))
            else -> RefHolder(inflater.inflate(R.layout.item_ref_row, parent, false))
        }
    }

    override fun getItemCount(): Int = entries.size

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (val entry = entries[position]) {
            is WallEntry.ContinueEntry -> (holder as ContinueHolder).bind(entry, listener)
            is WallEntry.SectionEntry -> (holder as SectionHolder).bind(entry, listener)
            is WallEntry.RefEntry -> (holder as RefHolder).bind(entry, listener)
        }
    }

    class ContinueHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val title: TextView = itemView.findViewById(R.id.continue_title)
        private val meta: TextView = itemView.findViewById(R.id.continue_meta)
        private val play: TextView = itemView.findViewById(R.id.btn_continue_play)
        private val details: TextView = itemView.findViewById(R.id.btn_continue_details)

        init {
            FocusFx.bind(play, radiusDp = 23f, lift = false)
            FocusFx.bind(details, radiusDp = 23f, lift = false)
        }

        fun bind(entry: WallEntry.ContinueEntry, listener: WallListener) {
            title.text = entry.title
            meta.text = entry.meta
            play.setOnClickListener { listener.onContinuePlay() }
            details.setOnClickListener { listener.onContinueDetails() }
        }
    }

    class SectionHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val dot: View = itemView.findViewById(R.id.section_dot)
        private val title: TextView = itemView.findViewById(R.id.section_title)
        private val subtitle: TextView = itemView.findViewById(R.id.section_subtitle)
        private val explore: TextView = itemView.findViewById(R.id.section_explore)
        private val seeAll: TextView = itemView.findViewById(R.id.section_see_all)
        private val books: RecyclerView = itemView.findViewById(R.id.section_books)

        init {
            FocusFx.bind(seeAll, radiusDp = 8f, lift = false)
        }

        fun bind(entry: WallEntry.SectionEntry, listener: WallListener) {
            dot.backgroundTintList =
                android.content.res.ColorStateList.valueOf(entry.color)
            title.text = entry.title
            subtitle.text = entry.subtitle
            subtitle.visibility =
                if (entry.subtitle.isEmpty()) View.GONE else View.VISIBLE

            if (entry.explore.isNullOrEmpty()) {
                explore.visibility = View.GONE
            } else {
                explore.visibility = View.VISIBLE
                explore.text = entry.explore
                explore.backgroundTintList =
                    android.content.res.ColorStateList.valueOf(entry.color)
            }

            if (entry.shelfId != null) {
                seeAll.visibility = View.VISIBLE
                seeAll.setOnClickListener { listener.onSeeAll(entry.shelfId) }
            } else {
                seeAll.visibility = View.GONE
            }

            if (books.layoutManager == null) {
                books.layoutManager =
                    LinearLayoutManager(itemView.context, LinearLayoutManager.HORIZONTAL, false)
                books.clipChildren = false
                books.isNestedScrollingEnabled = false
            }
            val cardAdapter = books.adapter as? BookCardAdapter
                ?: BookCardAdapter().also { books.adapter = it }
            cardAdapter.onCardClick = { card ->
                val bookId = card.bookId
                if (bookId != null) listener.onBookCard(bookId) else listener.onRefCard(card)
            }
            cardAdapter.submit(entry.cards, entry.bedtime)
        }
    }

    class RefHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val title: TextView = itemView.findViewById(R.id.ref_title)
        private val body: TextView = itemView.findViewById(R.id.ref_body)
        private val tag: TextView = itemView.findViewById(R.id.ref_tag)

        init {
            FocusFx.bind(itemView, radiusDp = 12f, lift = false)
        }

        fun bind(entry: WallEntry.RefEntry, listener: WallListener) {
            title.text = entry.title
            body.text = entry.body
            body.visibility = if (entry.body.isEmpty()) View.GONE else View.VISIBLE
            tag.text = entry.tag
            tag.backgroundTintList =
                android.content.res.ColorStateList.valueOf(entry.color)
            itemView.setOnClickListener {
                listener.onRefCard(
                    CardItem(
                        id = entry.title,
                        title = entry.title,
                        skill = entry.body,
                        ageTag = entry.tag,
                        durationTag = "",
                        color = entry.color,
                        bookId = null,
                    )
                )
            }
        }
    }

    companion object {
        private const val TYPE_CONTINUE = 0
        private const val TYPE_SECTION = 1
        private const val TYPE_REF = 2
    }
}
