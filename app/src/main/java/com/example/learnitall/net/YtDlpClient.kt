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

    /** One video inside a course (playlist). Stream resolves lazily. */
    data class CourseVideo(
        val id: String?,
        val title: String?,
        val durationSec: Long?,
        val webpageUrl: String?,
    )

    /** A full course for one topic: a playlist, or the best lesson videos. */
    data class Course(
        val title: String,
        val source: String,
        val videos: List<CourseVideo>,
    )

    private const val CONNECT_TIMEOUT = 8_000
    private const val READ_TIMEOUT = 25_000

    /** Result of a detailed connection probe (Settings → Test). */
    sealed class ProbeResult {
        data class Ok(val status: String) : ProbeResult()
        data class Failed(val reason: String) : ProbeResult()
    }

    /** Returns a human-readable status line when the resolver is reachable. */
    fun ping(base: String): String? {
        val json = get(base, "/health") ?: return null
        val service = json.optString("service", "resolver")
        val version = json.optString("yt_dlp", "")
        return if (version.isEmpty()) service else "$service (yt-dlp $version)"
    }

    /**
     * Like [ping] but explains *why* the resolver is unreachable so the
     * Settings test can say "server not running" vs "firewall" vs "wrong IP".
     */
    fun probe(base: String): ProbeResult {
        if (base.isBlank()) return ProbeResult.Failed("no address set")
        return try {
            val conn = URL(base.trimEnd('/') + "/health").openConnection() as HttpURLConnection
            conn.connectTimeout = CONNECT_TIMEOUT
            conn.readTimeout = READ_TIMEOUT
            conn.requestMethod = "GET"
            try {
                if (conn.responseCode != 200) {
                    ProbeResult.Failed(
                        "HTTP ${conn.responseCode} — something else is on this port"
                    )
                } else {
                    val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                    val json = JSONObject(body)
                    val service = json.optString("service", "resolver")
                    val version = json.optString("yt_dlp", "")
                    ProbeResult.Ok(
                        if (version.isEmpty()) service else "$service (yt-dlp $version)"
                    )
                }
            } finally {
                conn.disconnect()
            }
        } catch (e: Exception) {
            ProbeResult.Failed(explain(e))
        }
    }

    /** Map a connection exception to a one-line, actionable diagnosis. */
    private fun explain(error: Throwable): String {
        var cause: Throwable? = error
        while (cause != null) {
            when (cause) {
                is java.net.UnknownHostException ->
                    return "unknown host — check the address (real device needs your PC's LAN IP)"
                is javax.net.ssl.SSLException ->
                    return "TLS error — that port speaks HTTPS; use http:// and port 8765"
                is java.net.SocketTimeoutException ->
                    return "timed out — firewall is probably blocking port 8765"
                is java.net.ConnectException ->
                    return "connection refused — is the resolver running on that address?"
            }
            cause = cause.cause
        }
        return error.javaClass.simpleName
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

    /**
     * Load the full course for one topic: a real YouTube playlist when the
     * resolver finds one, otherwise the best course-like videos. Age-banded
     * with [ageMin]/[ageMax] so the course matches the shelf's school level.
     */
    fun fetchPlaylist(
        base: String,
        query: String,
        ageMin: Int? = null,
        ageMax: Int? = null,
        count: Int = 10,
    ): Course? {
        if (base.isBlank()) return null
        val path = buildString {
            append("/api/playlist?query=").append(URLEncoder.encode(query, "UTF-8"))
            if (ageMin != null) append("&age_min=").append(ageMin)
            if (ageMax != null) append("&age_max=").append(ageMax)
            append("&count=").append(count)
        }
        val json = get(base, path) ?: return null
        val array = json.optJSONArray("videos") ?: return null
        val videos = mutableListOf<CourseVideo>()
        for (i in 0 until array.length()) {
            val item = array.optJSONObject(i) ?: continue
            videos.add(
                CourseVideo(
                    id = item.optString("id").ifEmpty { null },
                    title = item.optString("title").ifEmpty { null },
                    durationSec = if (item.has("duration")) item.optLong("duration") else null,
                    webpageUrl = item.optString("webpageUrl").ifEmpty { null },
                )
            )
        }
        if (videos.isEmpty()) return null
        return Course(
            title = json.optString("title").ifEmpty { query },
            source = json.optString("source").ifEmpty { "course" },
            videos = videos,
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
