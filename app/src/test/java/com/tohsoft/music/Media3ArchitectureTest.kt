package com.tohsoft.music

import com.tohsoft.music.service.DspSessionConfig
import com.tohsoft.music.service.MediaSessionContract
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Media3ArchitectureTest {

    @Test
    fun dspConfigSanitizedClampsOutOfRangeAndInvalidValues() {
        val raw = DspSessionConfig(
            isEqEnabled = true,
            isLimiterEnabled = true,
            isParametricMode = true,
            preampDb = Float.NaN,
            bandsDb = listOf(-30, 25, 4), // short + out of bounds
            bandFreqsHz = listOf(5, 50_000),
            bandQFactors = listOf(0.05f, 99f, Float.POSITIVE_INFINITY),
            bassBoostPercent = 180,
            treblePercent = -10,
            crossfeedEnabled = true
        )

        val clean = raw.sanitized()
        assertEquals(0.0f, clean.preampDb, 0.0001f)
        assertEquals(DspSessionConfig.BAND_COUNT, clean.bandsDb.size)
        assertEquals(-12, clean.bandsDb[0])
        assertEquals(12, clean.bandsDb[1])
        assertEquals(4, clean.bandsDb[2])
        assertEquals(0, clean.bandsDb[9])

        assertEquals(DspSessionConfig.BAND_COUNT, clean.bandFreqsHz.size)
        assertEquals(DspSessionConfig.MIN_FREQ_HZ, clean.bandFreqsHz[0])
        assertEquals(DspSessionConfig.MAX_FREQ_HZ, clean.bandFreqsHz[1])
        assertEquals(DspSessionConfig.DEFAULT_BAND_FREQS_HZ[5], clean.bandFreqsHz[5])

        assertEquals(DspSessionConfig.BAND_COUNT, clean.bandQFactors.size)
        assertEquals(DspSessionConfig.MIN_Q_FACTOR, clean.bandQFactors[0], 0.0001f)
        assertEquals(DspSessionConfig.MAX_Q_FACTOR, clean.bandQFactors[1], 0.0001f)
        assertEquals(1.4f, clean.bandQFactors[2], 0.0001f)

        assertEquals(100, clean.bassBoostPercent)
        assertEquals(0, clean.treblePercent)
        assertTrue(clean.crossfeedEnabled)
    }

    @Test
    fun dspConfigSanitizedPreservesValidPreampAndBands() {
        val valid = DspSessionConfig(
            isEqEnabled = false,
            preampDb = -6.5f,
            bandsDb = listOf(3, 2, 1, 0, -1, -2, 0, 1, 2, 4),
            bassBoostPercent = 45,
            treblePercent = 60,
            crossfeedEnabled = false
        ).sanitized()

        assertFalse(valid.isEqEnabled)
        assertEquals(-6.5f, valid.preampDb, 0.0001f)
        assertEquals(listOf(3, 2, 1, 0, -1, -2, 0, 1, 2, 4), valid.bandsDb)
        assertEquals(45, valid.bassBoostPercent)
        assertEquals(60, valid.treblePercent)
    }

    @Test
    fun forwardingPlayerDelegationPreventsUiControllerRecursion() {
        // Internal UI MediaController MUST execute directly on ExoPlayer (never loop into mediaCallbacks)
        assertFalse(
            MediaSessionContract.shouldDelegateToExternalCallbacks(
                isInternalUiController = true,
                hasActiveCallbacks = true
            )
        )
        assertFalse(
            MediaSessionContract.shouldDelegateToExternalCallbacks(
                isInternalUiController = true,
                hasActiveCallbacks = false
            )
        )

        // External controllers (Android Auto, Bluetooth, Notification) delegate when UI callbacks are alive
        assertTrue(
            MediaSessionContract.shouldDelegateToExternalCallbacks(
                isInternalUiController = false,
                hasActiveCallbacks = true
            )
        )

        // When Activity is swiped away (callbacks == null), external controllers fall back to ExoPlayer directly
        assertFalse(
            MediaSessionContract.shouldDelegateToExternalCallbacks(
                isInternalUiController = false,
                hasActiveCallbacks = false
            )
        )
    }

    @Test
    fun customCommandRegistryIncludesAllRequiredServiceCommands() {
        val commands = MediaSessionContract.ALL_CUSTOM_COMMAND_ACTIONS
        assertTrue(MediaSessionContract.COMMAND_CLOSE_PLAYER in commands)
        assertTrue(MediaSessionContract.COMMAND_APPLY_DSP_CONFIG in commands)
        assertTrue(MediaSessionContract.COMMAND_SET_SKIP_SILENCE in commands)
        assertTrue(MediaSessionContract.COMMAND_GET_AUDIO_SESSION_ID in commands)
        assertEquals(4, commands.size)
    }

    @Test
    fun releaseTagPolicyAcceptsOnlyStrictSemanticVTags() {
        assertEquals("1.1.3", MediaSessionContract.parseReleaseTagVersion("v1.1.3"))
        assertEquals("1.2.0", MediaSessionContract.parseReleaseTagVersion("refs/tags/v1.2.0"))
        assertEquals("2.0.0-beta.1", MediaSessionContract.parseReleaseTagVersion("refs/tags/v2.0.0-beta.1"))

        assertNull(MediaSessionContract.parseReleaseTagVersion("refs/heads/main"))
        assertNull(MediaSessionContract.parseReleaseTagVersion("main"))
        assertNull(MediaSessionContract.parseReleaseTagVersion("1.1.3"))
        assertNull(MediaSessionContract.parseReleaseTagVersion("v1.1.3-car"))
        assertNull(MediaSessionContract.parseReleaseTagVersion("refs/tags/v1.1.3-car"))
        assertNull(MediaSessionContract.parseReleaseTagVersion("v1.1"))
        assertNull(MediaSessionContract.parseReleaseTagVersion("release-1.1.3"))
    }

    @Test
    fun resolvedUriPolicyPreservesPlayableStreamsAndRejectsVirtualSchemes() {
        assertTrue(MediaSessionContract.shouldPreserveResolvedUri("https://storage.yandex.net/get-mp3/abc"))
        assertTrue(MediaSessionContract.shouldPreserveResolvedUri("http://example.com/track.mp3"))
        assertTrue(MediaSessionContract.shouldPreserveResolvedUri("https://cache.local/ym_track_123"))
        assertTrue(MediaSessionContract.shouldPreserveResolvedUri("content://media/external/audio/media/42"))
        assertTrue(MediaSessionContract.shouldPreserveResolvedUri("file:///storage/emulated/0/Music/song.mp3"))

        assertFalse(MediaSessionContract.shouldPreserveResolvedUri("yandex://track/123"))
        assertFalse(MediaSessionContract.shouldPreserveResolvedUri("vk://audio/123"))
        assertFalse(MediaSessionContract.shouldPreserveResolvedUri("soundcloud://track/123"))
        assertFalse(MediaSessionContract.shouldPreserveResolvedUri("streamquery://artist/title"))
        assertFalse(MediaSessionContract.shouldPreserveResolvedUri(""))
        assertFalse(MediaSessionContract.shouldPreserveResolvedUri(null))
    }
}
