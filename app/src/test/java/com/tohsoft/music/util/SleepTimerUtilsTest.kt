package com.tohsoft.music.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SleepTimerUtilsTest {

    @Test
    fun formatRemaining_formatsMinutesAndHoursCorrectly() {
        assertEquals("00:00", SleepTimerUtils.formatRemaining(-5))
        assertEquals("00:00", SleepTimerUtils.formatRemaining(0))
        assertEquals("00:09", SleepTimerUtils.formatRemaining(9))
        assertEquals("14:32", SleepTimerUtils.formatRemaining(14 * 60 + 32))
        assertEquals("1:00:00", SleepTimerUtils.formatRemaining(3600))
        assertEquals("1:05:09", SleepTimerUtils.formatRemaining(3600 + 5 * 60 + 9))
    }

    @Test
    fun formatCompactBadge_prioritizesEndOfTrackAndHidesInactive() {
        assertNull(SleepTimerUtils.formatCompactBadge(secondsLeft = null, endOfTrack = false))
        assertNull(SleepTimerUtils.formatCompactBadge(secondsLeft = 0, endOfTrack = false))
        assertEquals("Конец трека", SleepTimerUtils.formatCompactBadge(secondsLeft = null, endOfTrack = true))
        assertEquals("Конец трека", SleepTimerUtils.formatCompactBadge(secondsLeft = 300, endOfTrack = true))
        assertEquals("05:00", SleepTimerUtils.formatCompactBadge(secondsLeft = 300, endOfTrack = false))
    }

    @Test
    fun computeFadeVolume_fadesLinearlyOverFinalFiveSeconds() {
        assertEquals(0.8f, SleepTimerUtils.computeFadeVolume(0.8f, remainingSeconds = 10), 0.0001f)
        assertEquals(0.8f, SleepTimerUtils.computeFadeVolume(0.8f, remainingSeconds = 5), 0.0001f)
        assertEquals(0.48f, SleepTimerUtils.computeFadeVolume(0.8f, remainingSeconds = 3), 0.0001f)
        assertEquals(0.16f, SleepTimerUtils.computeFadeVolume(0.8f, remainingSeconds = 1), 0.0001f)
        assertEquals(0.0f, SleepTimerUtils.computeFadeVolume(0.8f, remainingSeconds = 0), 0.0001f)
    }

    @Test
    fun safeBaseVolume_avoidsLockingInFadedVolume() {
        assertEquals(0.9f, SleepTimerUtils.safeBaseVolume(currentPlayerVolume = 0.9f, previousBaseVolume = 1.0f), 0.0001f)
        assertEquals(0.85f, SleepTimerUtils.safeBaseVolume(currentPlayerVolume = 0.0f, previousBaseVolume = 0.85f), 0.0001f)
        assertEquals(1.0f, SleepTimerUtils.safeBaseVolume(currentPlayerVolume = 0.0f, previousBaseVolume = 0.0f), 0.0001f)
    }

    @Test
    fun computeExtendedSeconds_addsFiveMinutesSafely() {
        assertEquals(300, SleepTimerUtils.computeExtendedSeconds(null, 5))
        assertEquals(420, SleepTimerUtils.computeExtendedSeconds(120, 5))
        assertEquals(SleepTimerUtils.MAX_TIMER_SECONDS, SleepTimerUtils.computeExtendedSeconds(SleepTimerUtils.MAX_TIMER_SECONDS, 5))
    }
}
