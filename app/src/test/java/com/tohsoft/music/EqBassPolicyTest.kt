package com.tohsoft.music

import com.tohsoft.music.util.EqBassPolicy
import org.junit.Assert.assertEquals
import org.junit.Test

class EqBassPolicyTest {

    @Test
    fun defaultBassPercentIsFifteen() {
        assertEquals(15, EqBassPolicy.DEFAULT_BASS_PERCENT)
    }

    @Test
    fun resolveInitialBassUsesFifteenWhenNothingStored() {
        assertEquals(
            15,
            EqBassPolicy.resolveInitialBass(
                hasStoredBass = false,
                storedBassPercent = 45,
                userCustomizedBass = false,
                alreadyMigrated = false
            )
        )
    }

    @Test
    fun resolveInitialBassMigratesLegacyUncustomizedFortyFiveToFifteen() {
        assertEquals(
            15,
            EqBassPolicy.resolveInitialBass(
                hasStoredBass = true,
                storedBassPercent = 45,
                userCustomizedBass = false,
                alreadyMigrated = false
            )
        )
    }

    @Test
    fun resolveInitialBassPreservesUserCustomizedFortyFive() {
        assertEquals(
            45,
            EqBassPolicy.resolveInitialBass(
                hasStoredBass = true,
                storedBassPercent = 45,
                userCustomizedBass = true,
                alreadyMigrated = false
            )
        )
    }

    @Test
    fun resolveInitialBassPreservesFortyFiveAfterMigrationCompleted() {
        assertEquals(
            45,
            EqBassPolicy.resolveInitialBass(
                hasStoredBass = true,
                storedBassPercent = 45,
                userCustomizedBass = false,
                alreadyMigrated = true
            )
        )
    }

    @Test
    fun resolveInitialBassPreservesCustomValueAndClampsOutOfRange() {
        assertEquals(
            30,
            EqBassPolicy.resolveInitialBass(
                hasStoredBass = true,
                storedBassPercent = 30,
                userCustomizedBass = true,
                alreadyMigrated = true
            )
        )
        assertEquals(
            100,
            EqBassPolicy.resolveInitialBass(
                hasStoredBass = true,
                storedBassPercent = 140,
                userCustomizedBass = true,
                alreadyMigrated = true
            )
        )
        assertEquals(
            0,
            EqBassPolicy.resolveInitialBass(
                hasStoredBass = true,
                storedBassPercent = -20,
                userCustomizedBass = true,
                alreadyMigrated = true
            )
        )
    }

    @Test
    fun resolveBassForAutomaticPresetUsesDefaultWhenUncustomized() {
        assertEquals(
            15,
            EqBassPolicy.resolveBassForPreset(
                currentBassPercent = 45,
                presetBassPercent = 85,
                userCustomizedBass = false,
                isAutomatic = true
            )
        )
    }

    @Test
    fun resolveBassForAutomaticPresetPreservesUserModifiedBass() {
        assertEquals(
            22,
            EqBassPolicy.resolveBassForPreset(
                currentBassPercent = 22,
                presetBassPercent = 85,
                userCustomizedBass = true,
                isAutomatic = true
            )
        )
        assertEquals(
            0,
            EqBassPolicy.resolveBassForPreset(
                currentBassPercent = 0,
                presetBassPercent = 45,
                userCustomizedBass = true,
                isAutomatic = true
            )
        )
    }

    @Test
    fun resolveBassForManualPresetAppliesPresetBassClamped() {
        assertEquals(
            45,
            EqBassPolicy.resolveBassForPreset(
                currentBassPercent = 15,
                presetBassPercent = 45,
                userCustomizedBass = true,
                isAutomatic = false
            )
        )
        assertEquals(
            100,
            EqBassPolicy.resolveBassForPreset(
                currentBassPercent = 15,
                presetBassPercent = 120,
                userCustomizedBass = false,
                isAutomatic = false
            )
        )
    }
}
