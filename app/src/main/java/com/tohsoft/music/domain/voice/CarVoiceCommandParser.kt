package com.tohsoft.music.domain.voice

/**
 * Pure Kotlin model and parser for hands-free voice commands on car head units.
 * Free of Android framework dependencies so every phrase variation is JVM unit-tested.
 */
sealed class CarVoiceCommand {
    object Play : CarVoiceCommand()
    object Pause : CarVoiceCommand()
    object Next : CarVoiceCommand()
    object Previous : CarVoiceCommand()
    object VolumeUp : CarVoiceCommand()
    object VolumeDown : CarVoiceCommand()
    object Mute : CarVoiceCommand()
    object Unmute : CarVoiceCommand()
    object ToggleShuffle : CarVoiceCommand()
    object ShuffleOn : CarVoiceCommand()
    object ShuffleOff : CarVoiceCommand()
    object CycleRepeat : CarVoiceCommand()
    object RepeatOne : CarVoiceCommand()
    object RepeatAll : CarVoiceCommand()
    object RepeatOff : CarVoiceCommand()
    data class SeekForward(val seconds: Int = 15) : CarVoiceCommand()
    data class SeekBackward(val seconds: Int = 15) : CarVoiceCommand()
    object OpenEqualizer : CarVoiceCommand()
    object BassMore : CarVoiceCommand()
    object BassLess : CarVoiceCommand()
    data class PlayPlaylist(val query: String) : CarVoiceCommand()
    data class PlayQuery(val query: String) : CarVoiceCommand()
    data class Unknown(val rawText: String) : CarVoiceCommand()
}

data class WakeMatchResult(
    val triggered: Boolean,
    val wakePhraseMatched: String = "",
    val trailingCommand: CarVoiceCommand? = null
)

object CarVoiceCommandParser {

    private val FILLER_PREFIX_REGEX = Regex(
        "^(?:эй|слушай|окей|ок|пожалуйста|плеер|музыка|ассистент|hey|ok|please|player)\\s+"
    )
    private val SEEK_NUMBER_REGEX = Regex("(\\d+)\\s*(минут\\w*|мин|min|секунд\\w*|сек|sec)?")
    private val PLAYLIST_KEYWORDS = listOf(
        "плейлист дня",
        "премьера",
        "дежавю",
        "новые релизы",
        "мне нравится",
        "любимые",
        "любимая музыка"
    )
    private val PLAY_PREFIXES = listOf(
        "включи трек ",
        "включи песню ",
        "включи музыку ",
        "включи ",
        "поставь трек ",
        "поставь песню ",
        "поставь ",
        "найди трек ",
        "найди песню ",
        "найди ",
        "сыграй ",
        "запусти ",
        "play track ",
        "play song ",
        "play "
    )
    private val PLAYLIST_PREFIXES = listOf(
        "включи плейлист ",
        "открой плейлист ",
        "поставь плейлист ",
        "запусти плейлист ",
        "плейлист ",
        "play playlist ",
        "playlist "
    )

    private val WAKE_PHRASES = listOf(
        "эй плеер",
        "слушай плеер",
        "окей плеер",
        "ок плеер",
        "привет плеер",
        "алло плеер",
        "эй музыка",
        "слушай музыка",
        "окей музыка",
        "hey player",
        "ok player",
        "okay player"
    )

    /**
     * Detects wake-word activation phrases for hands-free Car HU listening.
     * Supports both standalone wake ("Эй плеер") and one-shot commands ("Эй плеер, дальше").
     */
    fun matchWakePhrase(rawInput: String): WakeMatchResult {
        val original = rawInput.trim()
        if (original.isEmpty()) return WakeMatchResult(triggered = false)
        val normalized = original.lowercase()
            .replace('ё', 'е')
            .replace(Regex("[,.!?;:\"«»]+"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()

        for (wake in WAKE_PHRASES) {
            val idx = normalized.indexOf(wake)
            if (idx >= 0) {
                val beforeOk = idx == 0 || normalized[idx - 1] == ' '
                val endIdx = idx + wake.length
                val afterOk = endIdx == normalized.length || normalized[endIdx] == ' '
                if (beforeOk && afterOk) {
                    val tail = normalized.substring(endIdx).trim()
                    val trailing = if (tail.isNotEmpty()) {
                        val parsed = parse(tail)
                        if (parsed is CarVoiceCommand.Unknown) null else parsed
                    } else {
                        null
                    }
                    return WakeMatchResult(
                        triggered = true,
                        wakePhraseMatched = wake,
                        trailingCommand = trailing
                    )
                }
            }
        }
        return WakeMatchResult(triggered = false)
    }

    fun parse(rawInput: String): CarVoiceCommand {
        val original = rawInput.trim()
        if (original.isEmpty()) return CarVoiceCommand.Unknown("")

        val normalized = normalize(original)
        if (normalized.isEmpty()) return CarVoiceCommand.Unknown(original)

        // 1. Seek with optional duration (e.g. "перемотай вперёд на 30 секунд", "назад на минуту")
        if (normalized.containsAny("перемотай", "мотай", "seek", "skip ahead", "rewind")) {
            val sec = parseSeekSeconds(normalized)
            return if (normalized.containsAny("назад", "back", "rewind")) {
                CarVoiceCommand.SeekBackward(sec)
            } else {
                CarVoiceCommand.SeekForward(sec)
            }
        }
        if ((normalized.startsWith("вперед на ") || normalized.startsWith("назад на ")) &&
            (SEEK_NUMBER_REGEX.containsMatchIn(normalized) || normalized.contains("минут"))
        ) {
            val sec = parseSeekSeconds(normalized)
            return if (normalized.startsWith("назад")) {
                CarVoiceCommand.SeekBackward(sec)
            } else {
                CarVoiceCommand.SeekForward(sec)
            }
        }

        // 2. Mute / unmute & volume
        if (normalized.containsAny("верни звук", "включи звук", "разглуши", "unmute")) {
            return CarVoiceCommand.Unmute
        }
        if (normalized.containsAny("без звука", "выключи звук", "заглуши", "мут", "mute")) {
            return CarVoiceCommand.Mute
        }
        if (normalized.containsAny("громче", "погромче", "прибавь звук", "прибавь громкость", "прибавь", "volume up", "louder")) {
            return CarVoiceCommand.VolumeUp
        }
        if (normalized.containsAny("тише", "потише", "убавь звук", "убавь громкость", "убавь", "volume down", "quieter")) {
            return CarVoiceCommand.VolumeDown
        }

        // 3. Bass & equalizer
        if (normalized.containsAny("больше баса", "добавь бас", "добавь баса", "прибавь бас", "усиль бас", "bass up", "more bass")) {
            return CarVoiceCommand.BassMore
        }
        if (normalized.containsAny("меньше баса", "убери бас", "убавь бас", "снизь бас", "bass down", "less bass")) {
            return CarVoiceCommand.BassLess
        }
        if (normalized.containsAny("эквалайзер", "настройки звука", "equalizer") || normalized == "eq") {
            return CarVoiceCommand.OpenEqualizer
        }

        // 4. Shuffle & repeat
        if (normalized.containsAny("выключи перемешивание", "не перемешивай", "по порядку", "shuffle off")) {
            return CarVoiceCommand.ShuffleOff
        }
        if (normalized.containsAny("включи перемешивание", "перемешай", "вразброс", "случайно", "шаффл", "shuffle on", "shuffle")) {
            return if (normalized == "шаффл" || normalized == "shuffle") {
                CarVoiceCommand.ToggleShuffle
            } else {
                CarVoiceCommand.ShuffleOn
            }
        }
        if (normalized.containsAny("без повтора", "выключи повтор", "repeat off")) {
            return CarVoiceCommand.RepeatOff
        }
        if (normalized.containsAny("повтори трек", "повтор одного", "повторяй этот", "зацикли", "repeat one")) {
            return CarVoiceCommand.RepeatOne
        }
        if (normalized.containsAny("повтор всех", "повтор плейлиста", "repeat all")) {
            return CarVoiceCommand.RepeatAll
        }
        if (normalized.containsAny("повтор", "repeat")) {
            return CarVoiceCommand.CycleRepeat
        }

        // 5. Explicit playlist commands (check known named playlists before stripping "плейлист " prefix)
        for (kw in PLAYLIST_KEYWORDS) {
            if (normalized == kw ||
                normalized == "включи $kw" ||
                normalized == "поставь $kw" ||
                normalized == "открой $kw" ||
                normalized == "запусти $kw"
            ) {
                return CarVoiceCommand.PlayPlaylist(kw)
            }
        }
        for (prefix in PLAYLIST_PREFIXES) {
            if (normalized.startsWith(prefix)) {
                val query = originalAfterPrefix(normalized, prefix)
                if (query.isNotEmpty()) return CarVoiceCommand.PlayPlaylist(query)
            }
        }

        // 6. Navigation (next / previous)
        if (normalized.containsAny("следующий", "следующая", "дальше", "скип", "пропусти", "переключи", "вперед", "next", "skip")) {
            return CarVoiceCommand.Next
        }
        if (normalized.containsAny("предыдущий", "предыдущая", "назад", "прошлый", "прошлая", "сначала", "previous", "prev", "back")) {
            return CarVoiceCommand.Previous
        }

        // 7. Pause / stop
        if (normalized.containsAny("пауза", "на паузу", "стоп", "останови", "хватит", "выключи музыку", "pause", "stop")) {
            return CarVoiceCommand.Pause
        }

        // 8. Pure play / resume
        if (normalized in setOf("играй", "включи", "включи музыку", "продолжи", "продолжить", "старт", "плей", "пуск", "play", "resume")) {
            return CarVoiceCommand.Play
        }

        // 9. Search / play track or artist query
        for (prefix in PLAY_PREFIXES) {
            if (normalized.startsWith(prefix)) {
                val query = originalAfterPrefix(normalized, prefix)
                if (query.isNotEmpty()) {
                    // Route well-known playlist phrases straight to playlist matcher
                    if (PLAYLIST_KEYWORDS.any { query.contains(it) }) {
                        return CarVoiceCommand.PlayPlaylist(query)
                    }
                    return CarVoiceCommand.PlayQuery(query)
                }
            }
        }

        return CarVoiceCommand.Unknown(original)
    }

    private fun normalize(raw: String): String {
        var s = raw.lowercase()
            .replace('ё', 'е')
            .replace(Regex("[,.!?;:\"«»]+"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
        repeat(2) {
            s = s.replace(FILLER_PREFIX_REGEX, "").trim()
        }
        return s
    }

    private fun parseSeekSeconds(normalized: String): Int {
        val match = SEEK_NUMBER_REGEX.find(normalized)
        if (match != null) {
            val value = match.groupValues[1].toIntOrNull()?.coerceIn(1, 300) ?: 15
            val unit = match.groupValues[2]
            return if (unit.startsWith("мин") || unit.startsWith("min")) {
                (value * 60).coerceAtMost(300)
            } else {
                value
            }
        }
        if (normalized.containsAny("минут", "minute")) return 60
        return 15
    }

    private fun originalAfterPrefix(normalized: String, prefix: String): String {
        return normalized.removePrefix(prefix).trim()
    }

    private fun String.containsAny(vararg needles: String): Boolean =
        needles.any { this.contains(it) }
}
