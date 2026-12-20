package com.example.learnitall.net

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Client for the bundled yt-dlp resolver server (tools/ytdlp-server).
 *
 * The TV never scrapes YouTube itself: it asks the resolver, which runs
 * yt-dlp on your computer / LAN and returns a direct stream URL plus
 * optional subtitle (VTT) URLs.
 *
 *   GET {base}/health                -> { "service": "...", "yt_dlp": "..." }
 *   GET {base}/api/resolve?query=... -> { url, title, videoId, subtitleUrl }
 *   GET {base}/api/resolve?url=...   -> same, for a known video URL
 *   GET {base}/api/library           -> { "chapterId": "videoId", ... }
 *   GET {base}/api/search?query=...  -> { results: [ {id,title,duration} ] }
 */
object YtDlpClient {

    data class Resolved(
        val url: String,
        val title: String?,
        val videoId: String?,
        val subtitleUrl: String?,
        val durationSec: Long?,
    )

    private const val CONNECT_TIMEOUT = 8_000
    private const val READ_TIMEOUT = 25_000

    /** Returns a human-readable status line when the resolver is reachable. */
    fun ping(base: String): String? {
        val json = get(base, "/health") ?: return null
        val service = json.optString("service", "resolver")
        val version = json.optString("yt_dlp", "")
        return if (version.isEmpty()) service else "$service (yt-dlp $version)"
    }

    /**
     * Resolve a chapter search query (or a known URL) to a playable stream.
     * [ageMin]/[ageMax] age-band the search so yt-dlp finds courses/lessons
     * for that shelf's level instead of songs.
     */
    fun resolve(
        base: String,
        query: String? = null,
        url: String? = null,
        ageMin: Int? = null,
        ageMax: Int? = null,
    ): Resolved? {
        if (base.isBlank()) return null
        val path = buildString {
            append("/api/resolve?")
            when {
                !url.isNullOrBlank() ->
                    append("url=").append(URLEncoder.encode(url, "UTF-8"))
                !query.isNullOrBlank() -> {
                    append("query=").append(URLEncoder.encode(query, "UTF-8"))
                    if (ageMin != null) append("&age_min=").append(ageMin)
                    if (ageMax != null) append("&age_max=").append(ageMax)
                }
                else -> return null
            }
        }
        val json = get(base, path) ?: return null
        val stream = json.optString("url").ifEmpty { return null }
        val subs = json.optJSONObject("subtitles")
        val subtitleUrl = subs?.let { pickSubtitle(it) }
        return Resolved(
            url = stream,
            title = json.optString("title").ifEmpty { null },
            videoId = json.optString("id").ifEmpty { null },
            subtitleUrl = subtitleUrl,
            durationSec = if (json.has("duration")) json.optLong("duration") else null,
        )
    }

    /** Pre-resolved library overlay: chapterId -> videoId. */
    fun library(base: String): Map<String, String>? {
        if (base.isBlank()) return null
        val json = get(base, "/api/library") ?: return null
        val map = HashMap<String, String>()
        val chapters = json.optJSONObject("chapters") ?: return map
        for (key in chapters.keys()) {
            map[key] = chapters.getString(key)
        }
        return map
    }

    private fun pickSubtitle(subs: JSONObject): String? {
        for (lang in listOf("en", "en-US", "en-GB")) {
            val arr = subs.optJSONArray(lang) ?: continue
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                if (item.optString("ext") == "vtt") {
                    return item.optString("url").ifEmpty { null }
                }
            }
        }
        // Fall back to any language that offers vtt
        for (lang in subs.keys()) {
            val arr = subs.optJSONArray(lang) ?: continue
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                if (item.optString("ext") == "vtt") return item.optString("url").ifEmpty { null }
            }
        }
        return null
    }

    private fun get(base: String, path: String): JSONObject? {
        val target = base.trimEnd('/') + path
        return try {
            val conn = URL(target).openConnection() as HttpURLConnection
            conn.connectTimeout = CONNECT_TIMEOUT
            conn.readTimeout = READ_TIMEOUT
            conn.requestMethod = "GET"
            try {
                if (conn.responseCode != 200) return null
                val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                JSONObject(body)
            } finally {
                conn.disconnect()
            }
        } catch (_: Exception) {
            null
        }
    }
}
