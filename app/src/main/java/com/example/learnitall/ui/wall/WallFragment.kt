package com.example.learnitall.ui.wall

import android.app.AlertDialog
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.fragment.app.Fragment
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.example.learnitall.R
import com.example.learnitall.app.AppState
import com.example.learnitall.data.CardItem
import com.example.learnitall.data.ContentRepository
import com.example.learnitall.data.ContinueBookmark
import com.example.learnitall.playback.PlaybackActivity
import com.example.learnitall.ui.DetailsActivity
import kotlin.math.ceil

/**
 * The library wall. One fragment class, three modes:
 *   - HOME:      continue strip + allowed shelves (first 5 books per rail)
 *   - LIBRARY:   every allowed book + cross-cutting index + domains
 *   - MY_SHELF:  continue strip + books saved by the active profile
 */
class WallFragment : Fragment(), WallListener {

    enum class Mode { HOME, LIBRARY, MY_SHELF }

    private var mode: Mode = Mode.HOME
    private var shelfFilter: String? = null
    private var adapter: WallAdapter? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        mode = arguments?.getString(ARG_MODE)?.let { Mode.valueOf(it) } ?: Mode.HOME
        shelfFilter = arguments?.getString(ARG_SHELF)
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View = inflater.inflate(R.layout.fragment_wall, container, false)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val list: RecyclerView = view.findViewById(R.id.wall_list)
        list.layoutManager = LinearLayoutManager(requireContext())
        list.clipToPadding = false
        val wallAdapter = WallAdapter(this)
        adapter = wallAdapter
        list.adapter = wallAdapter

        val hint: TextView = view.findViewById(R.id.hint_text)
        hint.setText(
            when (mode) {
                Mode.HOME -> R.string.hint_home
                Mode.LIBRARY -> R.string.hint_library
                Mode.MY_SHELF -> R.string.hint_my_shelf
            }
        )
        reload()
    }

    /** Rebuild entries — call after profile / progress / settings changes. */
    fun reload() {
        val list = view?.findViewById<RecyclerView>(R.id.wall_list) ?: return
        adapter?.submit(buildEntries())
        list.scrollToPosition(0)
    }

    private fun buildEntries(): List<WallEntry> {
        val app = AppState
        val profile = app.profiles.active()
        val allowed = ContentRepository.allowedShelves(profile, app.settings.kidsFilter)
        val bedtime = app.settings.bedtime
        val entries = mutableListOf<WallEntry>()

        when (mode) {
            Mode.HOME -> {
                buildContinue(app.progress.current(profile.id))?.let { entries.add(it) }
                // The active age shows EVERY related topic, grouped by subject.
                val activeShelf = allowed.firstOrNull { it.stage == profile.stage }
                if (activeShelf != null) {
                    entries.addAll(groupedSections(activeShelf, limit = 0, bedtime))
                    allowed.filter { it.id != activeShelf.id }.forEach {
                        entries.addAll(groupedSections(it, limit = 5, bedtime))
                    }
                } else {
                    allowed.forEach { entries.addAll(groupedSections(it, limit = 5, bedtime)) }
                }
            }

            Mode.LIBRARY -> {
                val filter = shelfFilter
                if (filter != null) {
                    val shelf = ContentRepository.shelf(filter)
                    if (shelf != null && allowed.any { it.id == filter }) {
                        entries.addAll(groupedSections(shelf, limit = 0, bedtime))
                    }
                } else {
                    allowed.forEach { entries.addAll(groupedSections(it, limit = 0, bedtime)) }
                    entries.addAll(crossCuttingSection(bedtime))
                    entries.addAll(domainRows())
                }
            }

            Mode.MY_SHELF -> {
                buildContinue(app.progress.current(profile.id))?.let { entries.add(it) }
                val saved = app.progress.savedBooks(profile.id)
                    .mapNotNull { id -> ContentRepository.book(id) }
                if (saved.isEmpty()) {
                    entries.add(
                        WallEntry.RefEntry(
                            title = getString(R.string.tab_my_shelf),
                            body = getString(R.string.my_shelf_empty),
                            tag = "EMPTY",
                            color = ContentRepository.shelves.first().color,
                        )
                    )
                } else {
                    entries.add(
                        WallEntry.SectionEntry(
                            shelfId = null,
                            title = "MY SHELF · ${profile.name}",
                            subtitle = "${saved.size} saved books · ${profile.language}" +
                                (profile.secondLanguage?.let { " / $it" } ?: ""),
                            color = ContentRepository.shelves
                                .firstOrNull { it.stage == profile.stage }?.color
                                ?: ContentRepository.shelves.first().color,
                            cards = saved.map { (_, book) -> toCard(book) },
                            bedtime = bedtime,
                        )
                    )
                }
            }
        }
        return entries
    }

    /**
     * One section per school-subject group so an age reads like a
     * curriculum (Core Academics, STEM, Arts, …) instead of a flat list.
     */
    private fun groupedSections(
        shelf: com.example.learnitall.data.AgeShelf,
        limit: Int,
        bedtime: Boolean,
    ): List<WallEntry.SectionEntry> {
        val books = if (limit > 0) shelf.books.take(limit) else shelf.books
        val grouped = LinkedHashMap<String, MutableList<com.example.learnitall.data.BookPlaylist>>()
        for (book in books) {
            grouped.getOrPut(subjectGroup(book.title)) { mutableListOf() }.add(book)
        }
        return GROUP_ORDER.mapNotNull { name ->
            val list = grouped[name] ?: return@mapNotNull null
            WallEntry.SectionEntry(
                shelfId = shelf.id,
                title = name,
                subtitle = "AGES ${shelf.ageLabel} · ${shelf.profileName} · " +
                    "${list.size} subject${if (list.size == 1) "" else "s"}",
                color = shelf.color,
                cards = list.map { toCard(it, shelf) },
                bedtime = bedtime,
            )
        }
    }

    /** Map a book (category from the text file) to a school-subject group. */
    private fun subjectGroup(title: String): String {
        val t = title.lowercase()
        fun any(vararg keys: String) = keys.any { t.contains(it) }
        return when {
            any(
                "math", "science", "humanit", "social studies", "higher education",
                "academic", "language & literacy", "language & literature",
                "language & communication",
            ) -> "CORE ACADEMICS"

            any("technology", "coding", "computing", "digital", "computer") ->
                "STEM & TECHNOLOGY"

            any("language", "bilingual", "spanish", "french", "german", "mandarin") ->
                "LANGUAGES"

            any("art", "creativ", "media", "design", "hobby") -> "ARTS & MEDIA"

            any("health", "sport", "fitness", "physical", "wellness", "motor skills") ->
                "HEALTH & SPORTS"

            any("business", "money", "career", "financ", "entrepreneur", "professional") ->
                "BUSINESS & MONEY"

            any(
                "life skill", "life &", "social-emotional", "social & emotional",
                "character", "enrichment", "special interest", "parenting", "mental",
                "leadership", "civic", "community", "family", "personal development",
            ) -> "LIFE & PERSONAL"

            else -> "PRACTICAL & LIFE"
        }
    }

    private fun crossCuttingSection(bedtime: Boolean): List<WallEntry> {
        val color = 0xFF7B61FF.toInt()
        val cards = ContentRepository.crossCutting.map { item ->
            CardItem(
                id = "cross-${item.number}",
                title = item.title,
                skill = "All ages · depth grows with age",
                ageTag = "ALL",
                durationTag = "",
                color = color,
                bookId = null,
            )
        }
        return listOf(
            WallEntry.SectionEntry(
                shelfId = null,
                title = "CROSS-CUTTING · ALL AGES",
                subtitle = "These apply at every stage, with depth increasing with age",
                color = color,
                cards = cards,
                bedtime = bedtime,
            )
        )
    }

    private fun domainRows(): List<WallEntry> =
        ContentRepository.domains.map { domain ->
            WallEntry.RefEntry(
                title = domain.name,
                body = domain.topics.joinToString("  ·  "),
                tag = "${domain.topics.size} TOPICS",
                color = 0xFF2EC4B6.toInt(),
            )
        }

    private fun toCard(
        book: com.example.learnitall.data.BookPlaylist,
        shelf: com.example.learnitall.data.AgeShelf? = null,
    ): CardItem {
        val resolvedShelf = shelf ?: ContentRepository.book(book.id)?.first
        return CardItem(
            id = book.id,
            title = book.title,
            skill = book.skill,
            ageTag = resolvedShelf?.ageLabel ?: "",
            durationTag = "${book.minutesMin}-${book.minutesMax}m",
            color = resolvedShelf?.color ?: 0xFF4EA8FF.toInt(),
            bookId = book.id,
        )
    }

    private fun buildContinue(bookmark: ContinueBookmark?): WallEntry.ContinueEntry? {
        bookmark ?: return null
        val (shelf, book) = ContentRepository.book(bookmark.bookId) ?: return null
        val chapter = book.chapters.getOrNull(bookmark.chapterIndex) ?: return null
        val profile = AppState.profiles.active()
        val percent = AppState.progress.position(profile.id, chapter.id)
        val minutesLeft = ceil(chapter.minutes * (1 - percent / 100.0)).toInt().coerceAtLeast(1)
        val status = if (percent >= 95) "Done" else "$minutesLeft min left"
        return WallEntry.ContinueEntry(
            title = "${book.title} - ${chapter.title}",
            meta = "${shelf.profileName} ${shelf.ageLabel} · " +
                "Chapter ${chapter.number} of ${book.videoCount} · $status",
        )
    }

    // -- WallListener -----------------------------------------------------

    override fun onContinuePlay() {
        val bookmark = AppState.progress.current(AppState.profiles.active().id) ?: return
        PlaybackActivity.launch(requireContext(), bookmark.bookId, bookmark.chapterIndex)
    }

    override fun onContinueDetails() {
        val bookmark = AppState.progress.current(AppState.profiles.active().id) ?: return
        DetailsActivity.launch(requireContext(), bookmark.bookId)
    }

    override fun onSeeAll(shelfId: String) {
        (activity as? com.example.learnitall.MainActivity)?.selectTab(
            com.example.learnitall.ui.TopBarController.Tab.LIBRARY, shelfId
        )
    }

    override fun onBookCard(bookId: String) {
        DetailsActivity.launch(requireContext(), bookId)
    }

    override fun onRefCard(card: CardItem) {
        val message = if (card.id.startsWith("cross-")) {
            getString(R.string.all_ages_note)
        } else {
            card.skill
        }
        AlertDialog.Builder(requireContext())
            .setTitle(card.title)
            .setMessage(message)
            .setPositiveButton(R.string.ok, null)
            .show()
    }

    companion object {
        private const val ARG_MODE = "mode"
        private const val ARG_SHELF = "shelf"

        /** School-subject groups, in curriculum order. */
        private val GROUP_ORDER = listOf(
            "CORE ACADEMICS",
            "STEM & TECHNOLOGY",
            "LANGUAGES",
            "ARTS & MEDIA",
            "HEALTH & SPORTS",
            "BUSINESS & MONEY",
            "LIFE & PERSONAL",
            "PRACTICAL & LIFE",
        )

        fun newInstance(mode: Mode, shelfId: String? = null): WallFragment =
            WallFragment().apply {
                arguments = Bundle().apply {
                    putString(ARG_MODE, mode.name)
                    shelfId?.let { putString(ARG_SHELF, it) }
                }
            }
    }
}
