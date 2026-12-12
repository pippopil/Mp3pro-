package com.tohsoft.music.util

/**
 * A single line of song lyrics. [timestampMs] is >= 0 for LRC time-synced lines
 * and -1L for plain unsynchronized text.
 */
data class LyricLine(
    val timestampMs: Long,
    val text: String
) {
    val isSynced: Boolean get() = timestampMs >= 0L
}

/**
 * Parsed lyrics payload with sync capability flag and source metadata.
 */
data class ParsedLyrics(
    val lines: List<LyricLine>,
    val isSynced: Boolean,
    val offsetMs: Long = 0L,
    val sourceLabel: String = ""
)

/**
 * Pure LRC and plain-text lyrics parser + timestamp lookup engine.
 * Free of Android framework classes for fast JVM unit testing.
 */
object LyricsParser {

    private val TIMESTAMP_REGEX = Regex("""\[(\d{1,3}):(\d{2})(?:[.:](\d{1,3}))?]""")
    private val OFFSET_REGEX = Regex("""\[offset:\s*([+-]?\d+)\s*]""", RegexOption.IGNORE_CASE)
    private val METADATA_TAG_REGEX = Regex("""^\[[a-zA-Z]+:.*]$""")

    /**
     * Parses raw LRC or plain text into a sorted [ParsedLyrics] structure.
     * Supports multiple timestamps per line, centiseconds/milliseconds, and [offset:] tags.
     */
    fun parse(rawText: String, sourceLabel: String = ""): ParsedLyrics {
        val normalized = rawText.removePrefix("\uFEFF").trim()
        if (normalized.isEmpty()) {
            return ParsedLyrics(emptyList(), isSynced = false, offsetMs = 0L, sourceLabel = sourceLabel)
        }

        val rawLines = normalized.lines()
        var offsetMs = 0L
        val syncedEntries = mutableListOf<LyricLine>()

        for (rawLine in rawLines) {
            val trimmed = rawLine.trim()
            if (trimmed.isEmpty()) continue

            val offsetMatch = OFFSET_REGEX.find(trimmed)
            if (offsetMatch != null) {
                offsetMs = offsetMatch.groupValues[1].toLongOrNull() ?: 0L
                continue
            }

            val matches = TIMESTAMP_REGEX.findAll(trimmed).toList()
            if (matches.isNotEmpty()) {
                val lyricBody = TIMESTAMP_REGEX.replace(trimmed, "").trim()
                if (lyricBody.isEmpty()) continue
                for (match in matches) {
                    val minutes = match.groupValues[1].toLongOrNull() ?: continue
                    val seconds = match.groupValues[2].toLongOrNull() ?: continue
                    val fractionRaw = match.groupValues[3]
                    val fractionMs = when (fractionRaw.length) {
                        0 -> 0L
                        1 -> (fractionRaw.toLongOrNull() ?: 0L) * 100L
                        2 -> (fractionRaw.toLongOrNull() ?: 0L) * 10L
                        else -> fractionRaw.take(3).toLongOrNull() ?: 0L
                    }
                    val totalMs = ((minutes * 60L + seconds) * 1000L + fractionMs - offsetMs).coerceAtLeast(0L)
                    syncedEntries.add(LyricLine(timestampMs = totalMs, text = lyricBody))
                }
            }
        }

        if (syncedEntries.isNotEmpty()) {
            syncedEntries.sortBy { it.timestampMs }
            return ParsedLyrics(
                lines = syncedEntries,
                isSynced = true,
                offsetMs = offsetMs,
                sourceLabel = sourceLabel
            )
        }

        // Fallback: plain unsynced lyrics (strip LRC metadata headers if present)
        val plainEntries = rawLines
            .map { it.trim() }
            .filter { it.isNotEmpty() && !METADATA_TAG_REGEX.matches(it) }
            .map { LyricLine(timestampMs = -1L, text = it) }

        return ParsedLyrics(
            lines = plainEntries,
            isSynced = false,
            offsetMs = 0L,
            sourceLabel = sourceLabel
        )
    }

    /**
     * Finds the index of the active synced line for [positionMs] using binary search.
     * Returns -1 if lyrics are empty, unsynced, or playback hasn't reached the first timestamp yet.
     */
    fun findActiveLineIndex(lines: List<LyricLine>, positionMs: Long): Int {
        if (lines.isEmpty() || !lines.first().isSynced) return -1
        if (positionMs < lines.first().timestampMs) return -1

        var low = 0
        var high = lines.lastIndex
        var result = 0
        while (low <= high) {
            val mid = (low + high) ushr 1
            val ts = lines[mid].timestampMs
            if (ts <= positionMs) {
                result = mid
                low = mid + 1
            } else {
                high = mid - 1
            }
        }
        return result
    }

    /**
     * Formats milliseconds into `[mm:ss]` display timestamp for synced lyrics rows.
     */
    fun formatTimestamp(timestampMs: Long): String {
        if (timestampMs < 0L) return ""
        val totalSeconds = (timestampMs / 1000L).toInt()
        val minutes = totalSeconds / 60
        val seconds = totalSeconds % 60
        return String.format("%02d:%02d", minutes, seconds)
    }
}
