package com.example.learnitall.data

import android.content.Context
import org.json.JSONObject
import java.io.File

/**
 * Caches resolved yt-dlp stream URLs per chapter so replaying a chapter
 * does not hit the resolver again. Entries expire after [MAX_AGE_MS].
 */
class PlaybackCache(context: Context) {

    data class Entry(
        val url: String,
        val title: String?,
        val videoId: String?,
        val subtitleUrl: String?,
        val savedAt: Long,
    )

    private val file = File(context.filesDir, "playback_cache.json")
    private val entries = HashMap<String, Entry>()

    init {
        runCatching {
            val json = JSONObject(file.readText())
            for (key in json.keys()) {
                val o = json.getJSONObject(key)
                entries[key] = Entry(
                    url = o.getString("url"),
                    title = o.optString("title").takeUnless { it.isEmpty() || it == "null" },
                    videoId = o.optString("videoId").takeUnless { it.isEmpty() || it == "null" },
                    subtitleUrl = o.optString("subtitleUrl").takeUnless { it.isEmpty() || it == "null" },
                    savedAt = o.optLong("savedAt", 0L),
                )
            }
        }
    }

    @Synchronized
    fun get(chapterId: String): Entry? {
        val entry = entries[chapterId] ?: return null
        if (System.currentTimeMillis() - entry.savedAt > MAX_AGE_MS) {
            entries.remove(chapterId)
            return null
        }
        return entry
    }

    @Synchronized
    fun put(chapterId: String, entry: Entry) {
        entries[chapterId] = entry
        save()
    }

    @Synchronized
    private fun save() {
        val json = JSONObject()
        for ((k, v) in entries) {
            json.put(
                k,
                JSONObject()
                    .put("url", v.url)
                    .put("title", v.title ?: "")
                    .put("videoId", v.videoId ?: "")
                    .put("subtitleUrl", v.subtitleUrl ?: "")
                    .put("savedAt", v.savedAt),
            )
        }
        runCatching { file.writeText(json.toString()) }
    }

    companion object {
        /** Six hours: long enough for a binge, short enough to stay fresh. */
        private const val MAX_AGE_MS = 6L * 60L * 60L * 1000L
    }
}
