package com.example.learnitall.data

import android.content.Context
import android.graphics.Color
import org.json.JSONArray
import org.json.JSONObject

/**
 * Loads `assets/shelf_content.json` (the generated 1:1 mapping of
 * learning-categories-kids-to-adults.txt) and exposes it to the UI.
 */
object ContentRepository {

    @Volatile
    private var loaded = false

    val isLoaded: Boolean get() = loaded

    lateinit var shelves: List<AgeShelf>
        private set
    lateinit var crossCutting: List<CrossCuttingItem>
        private set
    lateinit var domains: List<DomainItem>
        private set

    private var bookIndex: Map<String, Pair<AgeShelf, BookPlaylist>> = emptyMap()

    /** Parse the bundled content once per process. */
    @Synchronized
    fun load(context: Context) {
        if (loaded) return
        val json = context.assets.open("shelf_content.json")
            .bufferedReader(Charsets.UTF_8).use { it.readText() }
        parse(json)
        loaded = true
    }

    private fun parse(json: String) {
        val root = JSONObject(json)
        val shelves = mutableListOf<AgeShelf>()
        val index = HashMap<String, Pair<AgeShelf, BookPlaylist>>()

        val shelfArray = root.getJSONArray("shelves")
        for (i in 0 until shelfArray.length()) {
            val s = shelfArray.getJSONObject(i)
            val shelfId = s.getString("id")
            val color = Color.parseColor(s.getString("color"))

            val books = mutableListOf<BookPlaylist>()
            val bookArray = s.getJSONArray("books")
            for (j in 0 until bookArray.length()) {
                val b = bookArray.getJSONObject(j)
                val chapters = mutableListOf<ChapterVideo>()
                val chapterArray = b.getJSONArray("chapters")
                for (k in 0 until chapterArray.length()) {
                    val c = chapterArray.getJSONObject(k)
                    chapters.add(
                        ChapterVideo(
                            id = c.getString("id"),
                            number = c.getInt("number"),
                            title = c.getString("title"),
                            minutes = c.getInt("minutes"),
                            query = c.getString("query"),
                            youtubeUrl = c.optNullableString("youtubeUrl"),
                            videoId = c.optNullableString("videoId"),
                        )
                    )
                }
                val book = BookPlaylist(
                    id = b.getString("id"),
                    number = b.getInt("number"),
                    title = b.getString("title"),
                    skill = b.getString("skill"),
                    description = b.getString("description"),
                    skills = jsonArrayToList(b.getJSONArray("skills")),
                    decor = b.getString("decor"),
                    videoCount = b.getInt("videoCount"),
                    minutesTotal = b.getInt("minutesTotal"),
                    minutesMin = b.getInt("minutesMin"),
                    minutesMax = b.getInt("minutesMax"),
                    languages = jsonArrayToList(b.getJSONArray("languages")),
                    chapters = chapters,
                )
                books.add(book)
            }

            val profile = s.getJSONObject("profile")
            val shelf = AgeShelf(
                id = shelfId,
                stage = s.getInt("stage"),
                title = s.getString("title"),
                ageLabel = s.getString("ageLabel"),
                ageMin = s.getInt("ageMin"),
                ageMax = s.getInt("ageMax"),
                color = color,
                profileLetter = profile.getString("letter"),
                profileName = profile.getString("name"),
                profileTagline = profile.getString("tagline"),
                subtitle = s.getString("subtitle"),
                categoryCount = s.getInt("categoryCount"),
                books = books,
            )
            shelves.add(shelf)
            books.forEach { index[it.id] = shelf to it }
        }

        val cross = mutableListOf<CrossCuttingItem>()
        val crossArray = root.getJSONArray("crossCutting")
        for (i in 0 until crossArray.length()) {
            val c = crossArray.getJSONObject(i)
            cross.add(CrossCuttingItem(c.getInt("number"), c.getString("title")))
        }

        val domains = mutableListOf<DomainItem>()
        val domainArray = root.getJSONArray("domains")
        for (i in 0 until domainArray.length()) {
            val d = domainArray.getJSONObject(i)
            domains.add(
                DomainItem(d.getString("name"), jsonArrayToList(d.getJSONArray("topics")))
            )
        }

        this.shelves = shelves
        this.crossCutting = cross
        this.domains = domains
        this.bookIndex = index
    }

    private fun jsonArrayToList(array: JSONArray): List<String> =
        (0 until array.length()).map { array.getString(it) }

    /** JSON null / missing / "null" all mean absent for optional chapter fields. */
    private fun JSONObject.optNullableString(name: String): String? {
        if (!has(name) || isNull(name)) return null
        return optString(name).takeUnless { it.isEmpty() || it == "null" }
    }

    fun shelf(shelfId: String): AgeShelf? = shelves.firstOrNull { it.id == shelfId }

    fun book(bookId: String): Pair<AgeShelf, BookPlaylist>? = bookIndex[bookId]

    /** Shelves visible for a profile (kids profiles hide teen/adult shelves). */
    fun allowedShelves(profile: Profile, kidsFilter: Boolean): List<AgeShelf> {
        val kids = kidsFilter && profile.age <= 11
        return if (kids) shelves.filter { it.stage <= profile.stage } else shelves
    }

    /** Search books by title / skill / chapter text within allowed shelves. */
    fun search(query: String, allowed: List<AgeShelf>): List<SearchResult> {
        val q = query.trim()
        if (q.isEmpty()) return emptyList()
        val lower = q.lowercase()
        val results = mutableListOf<SearchResult>()
        for (shelf in allowed) {
            for (book in shelf.books) {
                val hit = book.title.lowercase().contains(lower) ||
                    book.skill.lowercase().contains(lower) ||
                    book.chapters.any { it.title.lowercase().contains(lower) }
                if (hit) results.add(SearchResult(shelf, book))
            }
        }
        return results
    }

    /** Nearest shelf stage for an arbitrary age (profile -> shelf mapping). */
    fun stageForAge(age: Int): Int {
        val match = shelves.firstOrNull { age in it.ageMin..it.ageMax }
        return match?.stage ?: when {
            age < 6 -> 1
            age < 12 -> 2
            age < 15 -> 3
            age < 19 -> 4
            age < 26 -> 5
            age < 65 -> 6
            else -> 7
        }
    }

    /** Merge `chapterId -> videoId` pairs from the yt-dlp resolver library. */
    fun applyLibrary(library: Map<String, String>) {
        for (shelf in shelves) {
            for (book in shelf.books) {
                for (chapter in book.chapters) {
                    library[chapter.id]?.let { chapter.videoId = it }
                }
            }
        }
    }
}
