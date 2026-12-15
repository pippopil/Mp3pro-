package com.tohsoft.music.util

import com.tohsoft.music.data.model.Song

data class SmartPlaylistDescriptor(
    val id: String,
    val title: String,
    val subtitle: String,
    val icon: String,
    val accentColorHex: String
)

/**
 * Локальный движок умных офлайн-плейлистов (без облака и телеметрии)
 * на базе счётчиков прослушиваний, времени последнего запуска и формата в Room БД.
 */
object SmartPlaylistEngine {
    const val ID_TOP_PLAYED = "smart_top_played"
    const val ID_RECENTLY_PLAYED = "smart_recently_played"
    const val ID_FORGOTTEN_GEMS = "smart_forgotten_gems"
    const val ID_LOSSLESS_HIRES = "smart_lossless_hires"

    private const val DAY_MS = 24L * 60L * 60L * 1000L

    fun buildSmartTracks(
        smartId: String,
        allSongs: List<Song>,
        nowMs: Long = System.currentTimeMillis(),
        limit: Int = 50
    ): List<Song> {
        return buildSmartItems(
            smartId = smartId,
            items = allSongs,
            nowMs = nowMs,
            limit = limit,
            playCountSelector = { it.playCount },
            lastPlayedSelector = { it.lastPlayedAt },
            bitrateSelector = { it.bitrate },
            pathSelector = { it.dataPath }
        )
    }

    /**
     * Обобщённая JVM-тестируемая реализация без зависимостей от android.net.Uri.
     */
    fun <T> buildSmartItems(
        smartId: String,
        items: List<T>,
        nowMs: Long = System.currentTimeMillis(),
        limit: Int = 50,
        playCountSelector: (T) -> Int,
        lastPlayedSelector: (T) -> Long?,
        bitrateSelector: (T) -> String,
        pathSelector: (T) -> String
    ): List<T> {
        val cappedLimit = limit.coerceIn(1, 200)
        return when (smartId) {
            ID_TOP_PLAYED -> items
                .filter { playCountSelector(it) > 0 }
                .sortedWith(
                    compareByDescending<T> { playCountSelector(it) }
                        .thenByDescending { lastPlayedSelector(it) ?: 0L }
                )
                .take(cappedLimit)

            ID_RECENTLY_PLAYED -> items
                .filter { (lastPlayedSelector(it) ?: 0L) > 0L }
                .sortedByDescending { lastPlayedSelector(it) ?: 0L }
                .take(cappedLimit)

            ID_FORGOTTEN_GEMS -> {
                val threshold = nowMs - (14L * DAY_MS)
                val forgotten = items
                    .filter { playCountSelector(it) >= 1 && (lastPlayedSelector(it) ?: 0L) in 1L..threshold }
                    .sortedWith(
                        compareBy<T> { lastPlayedSelector(it) ?: 0L }
                            .thenByDescending { playCountSelector(it) }
                    )
                if (forgotten.isNotEmpty()) {
                    forgotten.take(cappedLimit)
                } else {
                    // Если библиотека новая — показываем треки, которые ещё ни разу не включали
                    items.filter { playCountSelector(it) == 0 }.take(cappedLimit)
                }
            }

            ID_LOSSLESS_HIRES -> items
                .filter { item ->
                    val b = bitrateSelector(item).lowercase()
                    val p = pathSelector(item).lowercase()
                    b.contains("flac") || b.contains("lossless") || b.contains("alac") ||
                        b.contains("dsd") || b.contains("hi-res") || b.contains("pcm") ||
                        p.endsWith(".flac") || p.endsWith(".wav") || p.endsWith(".alac") ||
                        p.endsWith(".aiff") || p.endsWith(".dsf") || p.endsWith(".wv") || p.endsWith(".ape")
                }
                .take(cappedLimit)

            else -> emptyList()
        }
    }

    fun getDescriptors(allSongs: List<Song>, nowMs: Long = System.currentTimeMillis()): List<Pair<SmartPlaylistDescriptor, List<Song>>> {
        val top = buildSmartTracks(ID_TOP_PLAYED, allSongs, nowMs)
        val recent = buildSmartTracks(ID_RECENTLY_PLAYED, allSongs, nowMs)
        val forgotten = buildSmartTracks(ID_FORGOTTEN_GEMS, allSongs, nowMs)
        val lossless = buildSmartTracks(ID_LOSSLESS_HIRES, allSongs, nowMs)
        return listOf(
            SmartPlaylistDescriptor(
                id = ID_TOP_PLAYED,
                title = "Топ любимых",
                subtitle = "${top.size} треков по счётчику прослушиваний",
                icon = "🔥",
                accentColorHex = "#F59E0B"
            ) to top,
            SmartPlaylistDescriptor(
                id = ID_RECENTLY_PLAYED,
                title = "Недавно слушали",
                subtitle = "${recent.size} последних запусков",
                icon = "🕒",
                accentColorHex = "#38BDF8"
            ) to recent,
            SmartPlaylistDescriptor(
                id = ID_FORGOTTEN_GEMS,
                title = "Забытые треки",
                subtitle = "${forgotten.size} треков — пора переслушать",
                icon = "💎",
                accentColorHex = "#A855F7"
            ) to forgotten,
            SmartPlaylistDescriptor(
                id = ID_LOSSLESS_HIRES,
                title = "Hi-Res / Lossless",
                subtitle = "${lossless.size} треков FLAC / WAV / DSD",
                icon = "🎧",
                accentColorHex = "#00C996"
            ) to lossless
        )
    }
}

/**
 * Правила скорости воспроизведения для подкастов, аудиокниг и музыки (0.5x – 2.5x).
 */
object PlaybackSpeedPolicy {
    const val MIN_SPEED = 0.5f
    const val MAX_SPEED = 2.5f
    val PRESET_SPEEDS = listOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 1.75f, 2.0f, 2.5f)

    fun clampSpeed(speed: Float): Float {
        if (speed.isNaN() || speed.isInfinite()) return 1.0f
        return (Math.round(speed.coerceIn(MIN_SPEED, MAX_SPEED) * 100f) / 100f)
    }

    fun nextCycleSpeed(currentSpeed: Float): Float {
        val clamped = clampSpeed(currentSpeed)
        return PRESET_SPEEDS.firstOrNull { it > clamped + 0.01f } ?: PRESET_SPEEDS.first()
    }

    fun formatSpeedLabel(speed: Float): String {
        val s = clampSpeed(speed)
        return if (s % 1.0f == 0f) "${s.toInt()}.0x" else "${s}x"
    }
}
