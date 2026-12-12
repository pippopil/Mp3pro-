package com.tohsoft.music.data.repository

import android.content.Context
import com.tohsoft.music.data.model.Song
import com.tohsoft.music.util.LyricsParser
import com.tohsoft.music.util.ParsedLyrics
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

data class LyricsLoadResult(
    val parsed: ParsedLyrics,
    val rawText: String
)

/**
 * Multi-source lyrics loader supporting:
 * 1. Local cached/user-edited `.lrc` files in app storage
 * 2. Local sidecar `.lrc` files next to audio tracks on disk
 * 3. Live synced lyrics lookup from LRCLIB (cached offline after first fetch)
 */
class LyricsRepository(private val context: Context) {

    private val cacheDir: File by lazy {
        File(context.filesDir, "lyrics_cache").apply {
            if (!exists()) mkdirs()
        }
    }

    private fun cacheFileFor(songId: Long): File = File(cacheDir, "song_$songId.lrc")

    suspend fun loadLyrics(song: Song, forceOnlineRefresh: Boolean = false): LyricsLoadResult =
        withContext(Dispatchers.IO) {
            val cachedFile = cacheFileFor(song.id)

            // 1. Cached or user-saved lyrics (instant offline load)
            if (!forceOnlineRefresh && cachedFile.exists() && cachedFile.length() > 0L) {
                runCatching {
                    val raw = cachedFile.readText(Charsets.UTF_8)
                    val parsed = LyricsParser.parse(raw, sourceLabel = "Сохранено")
                    if (parsed.lines.isNotEmpty()) {
                        return@withContext LyricsLoadResult(parsed, raw)
                    }
                }
            }

            // 2. Local sidecar `.lrc` file alongside the audio file
            if (!forceOnlineRefresh && song.dataPath.isNotBlank()) {
                val sidecarRaw = readSidecarLrc(song.dataPath)
                if (!sidecarRaw.isNullOrBlank()) {
                    val parsed = LyricsParser.parse(sidecarRaw, sourceLabel = "Файл .lrc")
                    if (parsed.lines.isNotEmpty()) {
                        return@withContext LyricsLoadResult(parsed, sidecarRaw)
                    }
                }
            }

            // 3. Online synced lyrics lookup via LRCLIB
            val onlineRaw = fetchFromLrcLib(song)
            if (!onlineRaw.isNullOrBlank()) {
                runCatching { cachedFile.writeText(onlineRaw, Charsets.UTF_8) }
                val parsed = LyricsParser.parse(onlineRaw, sourceLabel = "LRCLIB")
                if (parsed.lines.isNotEmpty()) {
                    return@withContext LyricsLoadResult(parsed, onlineRaw)
                }
            }

            LyricsLoadResult(
                parsed = ParsedLyrics(emptyList(), isSynced = false, sourceLabel = ""),
                rawText = ""
            )
        }

    suspend fun saveCustomLyrics(songId: Long, rawText: String): LyricsLoadResult =
        withContext(Dispatchers.IO) {
            val file = cacheFileFor(songId)
            val trimmed = rawText.trim()
            if (trimmed.isEmpty()) {
                runCatching { if (file.exists()) file.delete() }
                return@withContext LyricsLoadResult(
                    parsed = ParsedLyrics(emptyList(), isSynced = false, sourceLabel = ""),
                    rawText = ""
                )
            }
            runCatching { file.writeText(trimmed, Charsets.UTF_8) }
            val parsed = LyricsParser.parse(trimmed, sourceLabel = "Свой текст")
            LyricsLoadResult(parsed, trimmed)
        }

    private fun readSidecarLrc(audioPath: String): String? {
        return runCatching {
            val audioFile = File(audioPath)
            val parent = audioFile.parentFile ?: return null
            val baseName = audioFile.nameWithoutExtension
            val candidates = listOf(
                File(parent, "$baseName.lrc"),
                File(parent, "$baseName.LRC"),
                File(parent, "$baseName.txt")
            )
            candidates.firstOrNull { it.exists() && it.canRead() && it.length() in 1..512_000 }
                ?.readText(Charsets.UTF_8)
        }.getOrNull()
    }

    private fun fetchFromLrcLib(song: Song): String? {
        val cleanTitle = cleanTrackMetadata(song.title)
        val cleanArtist = cleanTrackMetadata(song.artist)
        if (cleanTitle.isBlank()) return null

        val durationSec = (song.durationMs / 1000L).takeIf { it > 0L }

        // First try exact /api/get endpoint
        val exactParams = buildString {
            append("track_name=").append(encode(cleanTitle))
            if (cleanArtist.isNotBlank() && !isUnknownArtist(cleanArtist)) {
                append("&artist_name=").append(encode(cleanArtist))
            }
            if (song.album.isNotBlank() && !isUnknownArtist(song.album)) {
                append("&album_name=").append(encode(cleanTrackMetadata(song.album)))
            }
            if (durationSec != null) {
                append("&duration=").append(durationSec)
            }
        }
        val exactBody = httpGet("https://lrclib.net/api/get?$exactParams")
        if (!exactBody.isNullOrBlank()) {
            extractLyricsFromJsonObject(exactBody)?.let { return it }
        }

        // Fallback to /api/search for fuzzy match
        val query = if (cleanArtist.isNotBlank() && !isUnknownArtist(cleanArtist)) {
            "$cleanArtist $cleanTitle"
        } else {
            cleanTitle
        }
        val searchBody = httpGet("https://lrclib.net/api/search?q=${encode(query)}")
        if (!searchBody.isNullOrBlank()) {
            return extractBestLyricsFromSearchArray(searchBody, durationSec)
        }
        return null
    }

    private fun extractLyricsFromJsonObject(body: String): String? {
        return runCatching {
            val obj = JSONObject(body)
            val synced = obj.optString("syncedLyrics", "").trim()
            if (synced.isNotEmpty() && synced != "null") return synced
            val plain = obj.optString("plainLyrics", "").trim()
            if (plain.isNotEmpty() && plain != "null") return plain
            null
        }.getOrNull()
    }

    private fun extractBestLyricsFromSearchArray(body: String, targetDurationSec: Long?): String? {
        return runCatching {
            val arr = JSONArray(body)
            var bestSynced: String? = null
            var bestSyncedDiff = Long.MAX_VALUE
            var firstPlain: String? = null

            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                val synced = item.optString("syncedLyrics", "").trim()
                val plain = item.optString("plainLyrics", "").trim()
                val dur = item.optDouble("duration", -1.0).toLong()

                if (synced.isNotEmpty() && synced != "null") {
                    val diff = if (targetDurationSec != null && dur > 0L) {
                        kotlin.math.abs(dur - targetDurationSec)
                    } else {
                        i.toLong()
                    }
                    if (diff < bestSyncedDiff) {
                        bestSyncedDiff = diff
                        bestSynced = synced
                    }
                } else if (firstPlain == null && plain.isNotEmpty() && plain != "null") {
                    firstPlain = plain
                }
            }
            bestSynced ?: firstPlain
        }.getOrNull()
    }

    private fun httpGet(urlStr: String): String? {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 5000
                readTimeout = 6000
                setRequestProperty("User-Agent", "MP3PlayerPro/1.1.2 (Android)")
                setRequestProperty("Accept", "application/json")
            }
            if (conn.responseCode in 200..299) {
                conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            } else {
                null
            }
        } catch (_: Exception) {
            null
        } finally {
            conn?.disconnect()
        }
    }

    private fun encode(value: String): String = URLEncoder.encode(value, "UTF-8")

    private fun cleanTrackMetadata(raw: String): String {
        return raw
            .replace(Regex("""\s*[\[(](?:official|audio|video|lyrics|hq|hd|feat\.?[^)\]]*|ft\.?[^)\]]*)[\])]""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""\.(mp3|flac|wav|m4a|ogg|aac)$""", RegexOption.IGNORE_CASE), "")
            .trim()
    }

    private fun isUnknownArtist(value: String): Boolean {
        val lower = value.trim().lowercase()
        return lower.isEmpty() || lower == "unknown" || lower == "<unknown>" ||
            lower == "неизвестный исполнитель" || lower == "неизвестен"
    }
}
