package com.example.learnitall.playback

/**
 * Minimal WebVTT parser for yt-dlp subtitle tracks (captions default ON
 * for learning videos — mockup page 6 accessibility).
 */
object VttParser {

    data class Cue(val startMs: Long, val endMs: Long, val text: String)

    fun parse(vtt: String): List<Cue> {
        val cues = mutableListOf<Cue>()
        val blocks = vtt.replace("\r\n", "\n").split(Regex("\n\\s*\n"))
        for (block in blocks) {
            val lines = block.lines().filter { it.isNotBlank() }
            if (lines.isEmpty()) continue
            val timingIndex = lines.indexOfFirst { it.contains("-->") }
            if (timingIndex < 0) continue
            val parts = lines[timingIndex].split("-->")
            if (parts.size < 2) continue
            val start = parseTimestamp(parts[0].trim()) ?: continue
            val end = parseTimestamp(parts[1].trim().split(Regex("\\s+")).first()) ?: continue
            val text = lines.drop(timingIndex + 1)
                .joinToString(" ")
                .replace(Regex("<[^>]+>"), "") // strip inline tags like <c> <00:00:01.000>
                .trim()
            if (text.isNotEmpty()) cues.add(Cue(start, end, text))
        }
        return cues.sortedBy { it.startMs }
    }

    /** "HH:MM:SS.mmm" or "MM:SS.mmm" -> milliseconds. */
    fun parseTimestamp(ts: String): Long? {
        val clean = ts.trim()
        val parts = clean.split(":")
        if (parts.isEmpty() || parts.size > 3) return null
        return try {
            val secondsPart = parts.last().replace(",", ".")
            val seconds = secondsPart.toDouble()
            val minutes = if (parts.size >= 2) parts[parts.size - 2].toLong() else 0L
            val hours = if (parts.size == 3) parts[0].toLong() else 0L
            ((hours * 3600 + minutes * 60) * 1000 + (seconds * 1000).toLong())
        } catch (_: NumberFormatException) {
            null
        }
    }

    fun cueAt(cues: List<Cue>, positionMs: Long): String? =
        cues.firstOrNull { positionMs in it.startMs until it.endMs }?.text
}
