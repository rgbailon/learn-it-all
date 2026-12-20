package com.example.learnitall.data

import android.content.Context
import org.json.JSONObject

/**
 * Per-profile playback progress: completed chapters, in-progress positions,
 * the continue-watching bookmark and My Shelf saves.
 *
 * On first run the default Sprouts profile is seeded with the demo state
 * shown in the mockup (page 2/4: chapters 1-3 DONE, chapter 4 IN PROGRESS 62%).
 */
class ProgressStore(context: Context) {

    private val prefs = context.getSharedPreferences("wondershelf_progress", Context.MODE_PRIVATE)

    private data class State(
        val done: MutableSet<String> = mutableSetOf(),
        val positions: MutableMap<String, Int> = mutableMapOf(),
        var current: ContinueBookmark? = null,
        val saved: MutableSet<String> = mutableSetOf(),
    )

    private val states = HashMap<String, State>()

    private fun state(profileId: String): State =
        states.getOrPut(profileId) {
            val raw = prefs.getString(profileId, null)
            if (raw != null) deserialize(raw) else {
                val fresh = State()
                if (profileId == DEFAULT_PROFILE) seedDemo(fresh)
                fresh
            }
        }

    private fun persist(profileId: String) {
        val state = state(profileId)
        val json = JSONObject()
            .put("done", state.done.toSet().fold(org.json.JSONArray()) { a, v -> a.put(v) })
            .put(
                "positions",
                org.json.JSONArray().also { arr ->
                    state.positions.forEach { (k, v) ->
                        arr.put(JSONObject().put("id", k).put("pct", v))
                    }
                }
            )
            .put(
                "current",
                state.current?.let {
                    JSONObject().put("bookId", it.bookId).put("chapterIndex", it.chapterIndex)
                } ?: JSONObject.NULL
            )
            .put("saved", state.saved.toSet().fold(org.json.JSONArray()) { a, v -> a.put(v) })
        prefs.edit().putString(profileId, json.toString()).apply()
    }

    private fun deserialize(raw: String): State {
        val json = JSONObject(raw)
        val state = State()
        val doneArray = json.optJSONArray("done")
        if (doneArray != null) for (i in 0 until doneArray.length()) state.done.add(doneArray.getString(i))
        val posArray = json.optJSONArray("positions")
        if (posArray != null) for (i in 0 until posArray.length()) {
            val o = posArray.getJSONObject(i)
            state.positions[o.getString("id")] = o.getInt("pct")
        }
        val current = json.optJSONObject("current")
        if (current != null) {
            state.current = ContinueBookmark(current.getString("bookId"), current.getInt("chapterIndex"))
        }
        val savedArray = json.optJSONArray("saved")
        if (savedArray != null) for (i in 0 until savedArray.length()) state.saved.add(savedArray.getString(i))
        return state
    }

    /** Demo progress mirroring the mockup's continue-watching strip. */
    private fun seedDemo(state: State) {
        if (!ContentRepository.isLoaded) return
        val book = ContentRepository.shelves.firstOrNull()?.books?.firstOrNull() ?: return
        book.chapters.take(3).forEach {
            state.done.add(it.id)
            state.positions[it.id] = 100
        }
        if (book.chapters.size >= 4) {
            val inProgress = book.chapters[3]
            state.positions[inProgress.id] = 62
            state.current = ContinueBookmark(book.id, 3)
        }
    }

    fun isDone(profileId: String, chapterId: String): Boolean = state(profileId).done.contains(chapterId)

    fun position(profileId: String, chapterId: String): Int =
        state(profileId).positions[chapterId] ?: 0

    fun current(profileId: String): ContinueBookmark? = state(profileId).current

    fun markProgress(profileId: String, chapterId: String, percent: Int, bookmark: ContinueBookmark) {
        val s = state(profileId)
        if (percent >= 95) {
            s.done.add(chapterId)
            s.positions[chapterId] = 100
        } else if (percent > 0) {
            s.positions[chapterId] = percent
        }
        s.current = bookmark
        persist(profileId)
    }

    fun markDone(profileId: String, chapterId: String, bookmark: ContinueBookmark) {
        val s = state(profileId)
        s.done.add(chapterId)
        s.positions[chapterId] = 100
        s.current = bookmark
        persist(profileId)
    }

    fun isSaved(profileId: String, bookId: String): Boolean = state(profileId).saved.contains(bookId)

    fun toggleSaved(profileId: String, bookId: String): Boolean {
        val s = state(profileId)
        val added = if (s.saved.contains(bookId)) {
            s.saved.remove(bookId)
            false
        } else {
            s.saved.add(bookId)
            true
        }
        persist(profileId)
        return added
    }

    fun savedBooks(profileId: String): List<String> = state(profileId).saved.toList()

    companion object {
        /** First-run demo state lives on the default Sprouts profile. */
        const val DEFAULT_PROFILE = "s1"
    }
}
