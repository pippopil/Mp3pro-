package com.tohsoft.music.util

import kotlin.math.ceil
import kotlin.math.max

/**
 * Pure formatting and calculation helpers for the Sleep Timer feature.
 * Kept free of Android framework dependencies so it can be unit-tested on the JVM.
 */
object SleepTimerUtils {
    const val FADE_OUT_DURATION_SECONDS = 5
    const val MIN_CUSTOM_MINUTES = 1
    const val MAX_CUSTOM_MINUTES = 120
    const val MAX_TIMER_SECONDS = 24 * 60 * 60

    /**
     * Formats remaining seconds as `MM:SS` (under 1 hour) or `H:MM:SS` (1 hour and above).
     */
    fun formatRemaining(totalSeconds: Int): String {
        val clamped = max(0, totalSeconds)
        val hours = clamped / 3600
        val minutes = (clamped % 3600) / 60
        val seconds = clamped % 60
        return if (hours > 0) {
            String.format("%d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format("%02d:%02d", minutes, seconds)
        }
    }

    /**
     * Returns a compact label for player/settings badges, or null if no timer is active.
     */
    fun formatCompactBadge(secondsLeft: Int?, endOfTrack: Boolean): String? {
        if (endOfTrack) return "Конец трека"
        if (secondsLeft != null && secondsLeft > 0) return formatRemaining(secondsLeft)
        return null
    }

    /**
     * Computes rounded-up minutes left for legacy state consumers.
     */
    fun toDisplayMinutes(remainingSeconds: Int): Int {
        if (remainingSeconds <= 0) return 0
        return max(1, ceil(remainingSeconds / 60.0).toInt())
    }

    /**
     * Computes linear volume fade-out during the final [fadeDurationSeconds] seconds.
     */
    fun computeFadeVolume(
        originalVolume: Float,
        remainingSeconds: Int,
        fadeDurationSeconds: Int = FADE_OUT_DURATION_SECONDS
    ): Float {
        val base = originalVolume.coerceIn(0f, 1f)
        if (remainingSeconds <= 0) return 0f
        if (fadeDurationSeconds <= 0 || remainingSeconds > fadeDurationSeconds) return base
        val ratio = remainingSeconds.toFloat() / fadeDurationSeconds.toFloat()
        return (base * ratio).coerceIn(0f, 1f)
    }

    /**
     * Safely resolves the pre-fade playback volume so restarting/extending a timer
     * during the final 5-second fade never locks in a quiet volume as the baseline.
     */
    fun safeBaseVolume(currentPlayerVolume: Float, previousBaseVolume: Float): Float {
        if (currentPlayerVolume > 0.05f) {
            return currentPlayerVolume.coerceIn(0.05f, 1f)
        }
        if (previousBaseVolume > 0.05f) {
            return previousBaseVolume.coerceIn(0.05f, 1f)
        }
        return 1.0f
    }

    /**
     * Adds [extraMinutes] to the current countdown (or starts fresh from [extraMinutes] if null/0).
     */
    fun computeExtendedSeconds(currentRemainingSeconds: Int?, extraMinutes: Int): Int {
        val safeExtra = max(1, extraMinutes) * 60
        val base = max(0, currentRemainingSeconds ?: 0)
        return (base + safeExtra).coerceIn(60, MAX_TIMER_SECONDS)
    }
}
