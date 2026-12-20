package com.example.learnitall.net

import org.json.JSONObject
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.SocketTimeoutException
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
    // Uncached resolve = flat search + full extract of the best candidate,
    // which can take 10-90s+ (with fallback candidates) on a busy network.
    private const val READ_TIMEOUT = 120_000
    // Health / library probes must fail fast so discovery can try the next
    // candidate address without stalling for minutes.
    private const val PROBE_TIMEOUT = 8_000
    private const val LIBRARY_TIMEOUT = 15_000
    private const val DEFAULT_PORT = 8765
    private const val DISCOVERY_MAGIC = "WONDERSHELF_DISCOVER"
    private const val DISCOVERY_TIMEOUT_MS = 1_500

    @Volatile
    private var cachedBase: String? = null

    /** Result of a detailed connection probe (Settings → Test). */
    sealed class ProbeResult {
        data class Ok(val status: String) : ProbeResult()
        data class Failed(val reason: String) : ProbeResult()
    }

    /** Returns a human-readable status line when the resolver is reachable. */
    fun ping(base: String): String? {
        val json = get(base, "/health", PROBE_TIMEOUT) ?: return null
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
            conn.readTimeout = PROBE_TIMEOUT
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

    /**
     * Return a resolver base URL that answers /health, or null when none is
     * reachable. An explicit address is tried first; otherwise (or when it is
     * stale) the resolver is discovered on the local Wi-Fi, then the adb
     * reverse loopback and emulator host loopback are tried. Must be called
     * off the main thread (network I/O).
     */
    fun locate(configured: String): String? {
        val explicit = configured.trim().trimEnd('/')
        val hasExplicit = explicit.isNotEmpty() && !explicit.equals("auto", ignoreCase = true)
        if (hasExplicit && ping(explicit) != null) {
            cachedBase = explicit
            return explicit
        }
        cachedBase?.let { cached ->
            if (cached != explicit && ping(cached) != null) return cached
        }
        discover()?.let { found ->
            if (ping(found) != null) {
                cachedBase = found
                return found
            }
        }
        for (candidate in listOf("http://127.0.0.1:$DEFAULT_PORT", "http://10.0.2.2:$DEFAULT_PORT")) {
            if (candidate == explicit) continue
            if (ping(candidate) != null) {
                cachedBase = candidate
                return candidate
            }
        }
        return null
    }

    /**
     * Broadcast a discovery probe on the local network and return the first
     * resolver that answers (e.g. "http://192.168.1.20:8765").
     */
    fun discover(timeoutMs: Int = DISCOVERY_TIMEOUT_MS): String? {
        return try {
            DatagramSocket().use { socket ->
                socket.broadcast = true
                val request = DISCOVERY_MAGIC.toByteArray(Charsets.UTF_8)
                val targets = LinkedHashSet<InetAddress>()
                targets.add(InetAddress.getByName("255.255.255.255"))
                runCatching {
                    val interfaces = NetworkInterface.getNetworkInterfaces()
                    while (interfaces.hasMoreElements()) {
                        val iface = interfaces.nextElement()
                        if (!iface.isUp || iface.isLoopback) continue
                        for (address in iface.interfaceAddresses) {
                            val broadcast = address.broadcast
                            if (broadcast is Inet4Address) targets.add(broadcast)
                        }
                    }
                }
                for (target in targets) {
                    runCatching {
                        socket.send(DatagramPacket(request, request.size, target, DEFAULT_PORT))
                    }
                }
                val deadline = System.currentTimeMillis() + timeoutMs
                val buffer = ByteArray(1024)
                while (System.currentTimeMillis() < deadline) {
                    val packet = DatagramPacket(buffer, buffer.size)
                    socket.soTimeout = (deadline - System.currentTimeMillis()).toInt().coerceAtLeast(1)
                    try {
                        socket.receive(packet)
                    } catch (_: SocketTimeoutException) {
                        break
                    }
                    val body = String(packet.data, packet.offset, packet.length, Charsets.UTF_8)
                    val json = runCatching { JSONObject(body) }.getOrNull() ?: continue
                    if (json.optString("service") != "wondershelf-ytdlp") continue
                    val host = (packet.address as? Inet4Address)?.hostAddress ?: continue
                    val port = json.optInt("port", DEFAULT_PORT)
                    return "http://$host:$port"
                }
                null
            }
        } catch (_: Exception) {
            null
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
                !url.isNullOrBlank() && url.trim() != "null" && url.contains("://") ->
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
        val stream = json.optNullableString("url") ?: return null
        val subs = json.optJSONObject("subtitles")
        val subtitleUrl = subs?.let { pickSubtitle(it) }
        return Resolved(
            url = stream,
            title = json.optNullableString("title"),
            videoId = json.optNullableString("id"),
            subtitleUrl = subtitleUrl,
            durationSec = if (json.has("duration") && !json.isNull("duration")) {
                json.optLong("duration")
            } else null,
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
        val json = get(base, "/api/library", LIBRARY_TIMEOUT) ?: return null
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
                    return item.optNullableString("url")
                }
            }
        }
        // Fall back to any language that offers vtt
        for (lang in subs.keys()) {
            val arr = subs.optJSONArray(lang) ?: continue
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                if (item.optString("ext") == "vtt") return item.optNullableString("url")
            }
        }
        return null
    }

    private fun get(
        base: String,
        path: String,
        readTimeoutMs: Int = READ_TIMEOUT,
    ): JSONObject? {
        val target = base.trimEnd('/') + path
        return try {
            val conn = URL(target).openConnection() as HttpURLConnection
            conn.connectTimeout = CONNECT_TIMEOUT
            conn.readTimeout = readTimeoutMs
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

/** JSON null / missing / "null" all mean absent for optional resolver fields. */
private fun JSONObject.optNullableString(name: String): String? {
    if (!has(name) || isNull(name)) return null
    return optString(name).takeUnless { it.isEmpty() || it == "null" }
}
