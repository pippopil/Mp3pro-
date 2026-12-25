package com.tohsoft.music.util

/**
 * Pure JVM-testable policy for default bass level (15%) and preserving user-modified bass
 * across track changes, restarts, and automatic EQ preset switching.
 */
object EqBassPolicy {
    const val DEFAULT_BASS_PERCENT = 15
    const val LEGACY_BUGGY_DEFAULT_BASS = 45
    const val KEY_AUTO_EQ_ENABLED = "eq_auto_enabled"
    const val KEY_USER_CUSTOMIZED_BASS = "eq_user_customized_bass"

    /**
     * Resolves the effective bass boost when applying an EQ preset.
     * - Manual preset selection by user (`isAutomatic == false`): applies preset bass.
     * - Automatic preset switch (track change / BT auto-apply): preserves the user's current
     *   bass whenever they have modified it, and otherwise uses [DEFAULT_BASS_PERCENT] (15%)
     *   instead of jumping to heavy preset bass (e.g. 45%+).
     */
    fun resolveBassForPreset(
        currentBassPercent: Int,
        presetBassPercent: Int,
        userCustomizedBass: Boolean,
        isAutomatic: Boolean
    ): Int {
        return when {
            !isAutomatic -> presetBassPercent.coerceIn(0, 100)
            userCustomizedBass -> currentBassPercent.coerceIn(0, 100)
            else -> DEFAULT_BASS_PERCENT
        }
    }

    /**
     * Resolves initial bass on app startup, migrating users stuck on the old auto-applied 45%
     * default down to 15% only if they never manually customized bass.
     */
    fun resolveInitialBass(
        hasStoredBass: Boolean,
        storedBassPercent: Int,
        userCustomizedBass: Boolean,
        alreadyMigrated: Boolean
    ): Int {
        if (!hasStoredBass) return DEFAULT_BASS_PERCENT
        if (!alreadyMigrated && !userCustomizedBass && storedBassPercent == LEGACY_BUGGY_DEFAULT_BASS) {
            return DEFAULT_BASS_PERCENT
        }
        return storedBassPercent.coerceIn(0, 100)
    }
}
