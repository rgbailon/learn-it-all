package com.example.learnitall.data

/**
 * WonderShelf data model — exactly the shelf data model from mockup page 6:
 *
 *     AgeShelf -> BookPlaylist -> ChapterVideo
 *
 * Generated from `data/learning-categories-kids-to-adults.txt` by
 * `tools/generate_shelf_content.py` into `assets/shelf_content.json`.
 * Every field maps 1:1 to the text file (stage -> shelf, category -> book,
 * bullet -> chapter).
 */

/** One chapter = one video in a book's playlist. */
data class ChapterVideo(
    val id: String,
    val number: Int,
    val title: String,
    val minutes: Int,
    /** yt-dlp search query sent to the companion resolver server. */
    val query: String,
    /** Optional direct YouTube URL (filled by the resolver library overlay). */
    var youtubeUrl: String? = null,
    /** Optional resolved video id (filled by the resolver library overlay). */
    var videoId: String? = null,
)

/** One book = one category from the text file; its chapters are the skills. */
data class BookPlaylist(
    val id: String,
    val number: Int,
    val title: String,
    val skill: String,
    val description: String,
    val skills: List<String>,
    val decor: String,
    val videoCount: Int,
    val minutesTotal: Int,
    val minutesMin: Int,
    val minutesMax: Int,
    val languages: List<String>,
    val chapters: List<ChapterVideo>,
)

/** One shelf = one age stage from the text file. */
data class AgeShelf(
    val id: String,
    val stage: Int,
    val title: String,
    val ageLabel: String,
    val ageMin: Int,
    val ageMax: Int,
    /** Resolved design-token colour (mockup page 6). */
    val color: Int,
    val profileLetter: String,
    val profileName: String,
    val profileTagline: String,
    val subtitle: String,
    val categoryCount: Int,
    val books: List<BookPlaylist>,
)

/** Cross-cutting category (all ages) from the text file. */
data class CrossCuttingItem(val number: Int, val title: String)

/** Quick-reference domain index entry from the text file. */
data class DomainItem(val name: String, val topics: List<String>)

/** A viewer profile. The seven shelf profiles ship as defaults (page 3). */
data class Profile(
    val id: String,
    val name: String,
    val letter: String,
    val age: Int,
    /** Age stage (1..7) this profile maps to — used for shelf filtering. */
    val stage: Int,
    val language: String = "EN",
    val secondLanguage: String? = "ES",
    /** Optional PIN guarding teen / adult shelves. */
    val pin: String? = null,
    val custom: Boolean = false,
)

/** Continue-watching bookmark (mockup page 2, strip 1). */
data class ContinueBookmark(
    val bookId: String,
    val chapterIndex: Int,
)

/** One search hit: a book plus the shelf it stands on. */
data class SearchResult(
    val shelf: AgeShelf,
    val book: BookPlaylist,
)

/** Lightweight card payload shared by shelf cards and quick-reference cards. */
data class CardItem(
    val id: String,
    val title: String,
    val skill: String,
    val ageTag: String,
    val durationTag: String,
    val color: Int,
    /** Null for non-playable reference cards (cross-cutting index). */
    val bookId: String?,
    /** Topic count shown as the flowchart's category badge (0 = no badge). */
    val topicCount: Int = 0,
)
