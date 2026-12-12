package com.tohsoft.music.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LyricsParserTest {

    @Test
    fun parse_standardAndMultiTimestampLrcLinesSortedChronologically() {
        val sample = """
            [ar:Test Artist]
            [ti:Test Song]
            [00:12.50][01:02.00]Chorus repeats twice
            [00:05.00]Opening verse
            [00:25.125]Millisecond precision
        """.trimIndent()

        val parsed = LyricsParser.parse(sample, sourceLabel = "LRCLIB")
        assertTrue(parsed.isSynced)
        assertEquals("LRCLIB", parsed.sourceLabel)
        assertEquals(4, parsed.lines.size)

        assertEquals(5_000L, parsed.lines[0].timestampMs)
        assertEquals("Opening verse", parsed.lines[0].text)

        assertEquals(12_500L, parsed.lines[1].timestampMs)
        assertEquals("Chorus repeats twice", parsed.lines[1].text)

        assertEquals(25_125L, parsed.lines[2].timestampMs)
        assertEquals("Millisecond precision", parsed.lines[2].text)

        assertEquals(62_000L, parsed.lines[3].timestampMs)
        assertEquals("Chorus repeats twice", parsed.lines[3].text)
    }

    @Test
    fun parse_appliesOffsetTagSafely() {
        val sample = """
            [offset:500]
            [00:01.00]Line one
            [00:00.20]Clamped line
        """.trimIndent()

        val parsed = LyricsParser.parse(sample)
        assertTrue(parsed.isSynced)
        assertEquals(500L, parsed.offsetMs)
        assertEquals(0L, parsed.lines[0].timestampMs)
        assertEquals("Clamped line", parsed.lines[0].text)
        assertEquals(500L, parsed.lines[1].timestampMs)
        assertEquals("Line one", parsed.lines[1].text)
    }

    @Test
    fun parse_fallsBackToPlainTextWhenNoTimestamps() {
        val plain = """
            Line one of plain lyrics
            Line two of plain lyrics
        """.trimIndent()

        val parsed = LyricsParser.parse(plain, sourceLabel = "Свой текст")
        assertFalse(parsed.isSynced)
        assertEquals(2, parsed.lines.size)
        assertEquals(-1L, parsed.lines[0].timestampMs)
        assertEquals("Line one of plain lyrics", parsed.lines[0].text)
    }

    @Test
    fun findActiveLineIndex_returnsExpectedIndexAcrossPlaybackTimeline() {
        val lines = listOf(
            LyricLine(5_000L, "First"),
            LyricLine(12_000L, "Second"),
            LyricLine(20_000L, "Third")
        )
        assertEquals(-1, LyricsParser.findActiveLineIndex(lines, 0L))
        assertEquals(-1, LyricsParser.findActiveLineIndex(lines, 4_999L))
        assertEquals(0, LyricsParser.findActiveLineIndex(lines, 5_000L))
        assertEquals(0, LyricsParser.findActiveLineIndex(lines, 11_999L))
        assertEquals(1, LyricsParser.findActiveLineIndex(lines, 12_000L))
        assertEquals(2, LyricsParser.findActiveLineIndex(lines, 99_000L))
    }

    @Test
    fun formatTimestamp_formatsMinutesAndSeconds() {
        assertEquals("00:00", LyricsParser.formatTimestamp(0L))
        assertEquals("01:05", LyricsParser.formatTimestamp(65_400L))
        assertEquals("", LyricsParser.formatTimestamp(-1L))
    }
}
