package com.tohsoft.music.domain.voice

import org.junit.Assert.assertEquals
import org.junit.Test

class CarVoiceCommandParserTest {

    @Test
    fun parse_playbackAndNavigationCommands_ruAndEn() {
        assertEquals(CarVoiceCommand.Play, CarVoiceCommandParser.parse("Играй"))
        assertEquals(CarVoiceCommand.Play, CarVoiceCommandParser.parse("Пожалуйста, продолжи"))
        assertEquals(CarVoiceCommand.Play, CarVoiceCommandParser.parse("play"))
        assertEquals(CarVoiceCommand.Pause, CarVoiceCommandParser.parse("Пауза"))
        assertEquals(CarVoiceCommand.Pause, CarVoiceCommandParser.parse("Стоп"))
        assertEquals(CarVoiceCommand.Pause, CarVoiceCommandParser.parse("pause"))
        assertEquals(CarVoiceCommand.Next, CarVoiceCommandParser.parse("Слушай, дальше"))
        assertEquals(CarVoiceCommand.Next, CarVoiceCommandParser.parse("Следующий трек"))
        assertEquals(CarVoiceCommand.Next, CarVoiceCommandParser.parse("skip"))
        assertEquals(CarVoiceCommand.Previous, CarVoiceCommandParser.parse("Предыдущая"))
        assertEquals(CarVoiceCommand.Previous, CarVoiceCommandParser.parse("назад"))
    }

    @Test
    fun parse_volumeAndBassAndModes() {
        assertEquals(CarVoiceCommand.VolumeUp, CarVoiceCommandParser.parse("Громче!"))
        assertEquals(CarVoiceCommand.VolumeDown, CarVoiceCommandParser.parse("Сделай тише"))
        assertEquals(CarVoiceCommand.Mute, CarVoiceCommandParser.parse("без звука"))
        assertEquals(CarVoiceCommand.Unmute, CarVoiceCommandParser.parse("верни звук"))
        assertEquals(CarVoiceCommand.BassMore, CarVoiceCommandParser.parse("больше баса"))
        assertEquals(CarVoiceCommand.BassLess, CarVoiceCommandParser.parse("убери бас"))
        assertEquals(CarVoiceCommand.OpenEqualizer, CarVoiceCommandParser.parse("открой эквалайзер"))
        assertEquals(CarVoiceCommand.ShuffleOn, CarVoiceCommandParser.parse("перемешай треки"))
        assertEquals(CarVoiceCommand.ShuffleOff, CarVoiceCommandParser.parse("по порядку"))
        assertEquals(CarVoiceCommand.RepeatOne, CarVoiceCommandParser.parse("повтори трек"))
        assertEquals(CarVoiceCommand.RepeatOff, CarVoiceCommandParser.parse("без повтора"))
    }

    @Test
    fun parse_seekWithUnitsAndDefaults() {
        assertEquals(CarVoiceCommand.SeekForward(30), CarVoiceCommandParser.parse("Перемотай вперёд на 30 секунд"))
        assertEquals(CarVoiceCommand.SeekBackward(60), CarVoiceCommandParser.parse("Перемотай назад на 1 минуту"))
        assertEquals(CarVoiceCommand.SeekForward(15), CarVoiceCommandParser.parse("перемотай вперёд"))
    }

    @Test
    fun parse_playlistsAndTrackQueries() {
        assertEquals(
            CarVoiceCommand.PlayPlaylist("плейлист дня"),
            CarVoiceCommandParser.parse("Включи плейлист дня")
        )
        assertEquals(
            CarVoiceCommand.PlayPlaylist("премьера"),
            CarVoiceCommandParser.parse("Премьера")
        )
        assertEquals(
            CarVoiceCommand.PlayPlaylist("дежавю"),
            CarVoiceCommandParser.parse("Поставь дежавю")
        )
        assertEquals(
            CarVoiceCommand.PlayQuery("midnight highway"),
            CarVoiceCommandParser.parse("Включи трек Midnight Highway")
        )
        assertEquals(
            CarVoiceCommand.PlayQuery("svist"),
            CarVoiceCommandParser.parse("Найди Svist")
        )
    }

    @Test
    fun parse_unknownPhraseReturnsUnknownWithRawText() {
        assertEquals(
            CarVoiceCommand.Unknown("Какая погода завтра"),
            CarVoiceCommandParser.parse("Какая погода завтра")
        )
    }

    @Test
    fun matchWakePhrase_supportsStandaloneOneShotAndIgnoresNormalSpeech() {
        val standalone = CarVoiceCommandParser.matchWakePhrase("Эй, плеер!")
        assertEquals(true, standalone.triggered)
        assertEquals(null, standalone.trailingCommand)

        val oneShotNext = CarVoiceCommandParser.matchWakePhrase("Слушай плеер, дальше")
        assertEquals(true, oneShotNext.triggered)
        assertEquals(CarVoiceCommand.Next, oneShotNext.trailingCommand)

        val oneShotPlaylist = CarVoiceCommandParser.matchWakePhrase("Окей плеер включи плейлист дня")
        assertEquals(true, oneShotPlaylist.triggered)
        assertEquals(CarVoiceCommand.PlayPlaylist("плейлист дня"), oneShotPlaylist.trailingCommand)

        val oneShotEn = CarVoiceCommandParser.matchWakePhrase("Hey player pause")
        assertEquals(true, oneShotEn.triggered)
        assertEquals(CarVoiceCommand.Pause, oneShotEn.trailingCommand)

        val normalSpeech = CarVoiceCommandParser.matchWakePhrase("Сегодня хорошая погода на трассе")
        assertEquals(false, normalSpeech.triggered)
    }
}
