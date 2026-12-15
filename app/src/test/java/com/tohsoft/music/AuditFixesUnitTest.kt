package com.tohsoft.music

import com.tohsoft.music.audio.BluetoothAudioManager
import com.tohsoft.music.data.scanner.StorageScanner
import com.tohsoft.music.data.yandex.YandexMusicRepository
import com.tohsoft.music.receiver.AudioSessionBroadcastValidator
import com.tohsoft.music.util.PlaybackQueueUtils
import com.tohsoft.music.util.PlaybackSpeedPolicy
import com.tohsoft.music.util.SmartPlaylistEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AuditFixesUnitTest {

    private data class StubTrack(
        val id: Long,
        val title: String,
        val artist: String,
        val playCount: Int,
        val lastPlayedAt: Long?,
        val bitrate: String = "320 kbps MP3",
        val dataPath: String = "/Music/track.mp3"
    )

    @Test
    fun smartPlaylistEngine_buildsTopRecentForgottenAndLossless() {
        val now = 100L * 24 * 60 * 60 * 1000L
        val oldTime = now - 30L * 24 * 60 * 60 * 1000L
        val recentTime = now - 2L * 60 * 60 * 1000L

        val items = listOf(
            StubTrack(1, "Hit Song", "Artist A", playCount = 25, lastPlayedAt = recentTime),
            StubTrack(2, "Forgotten Classic", "Artist B", playCount = 9, lastPlayedAt = oldTime),
            StubTrack(3, "Audiophile Master", "Artist C", playCount = 3, lastPlayedAt = recentTime - 1000L, bitrate = "FLAC Lossless", dataPath = "/Music/master.flac"),
            StubTrack(4, "Never Played", "Artist D", playCount = 0, lastPlayedAt = null)
        )

        val top = SmartPlaylistEngine.buildSmartItems(
            smartId = SmartPlaylistEngine.ID_TOP_PLAYED,
            items = items,
            nowMs = now,
            playCountSelector = { it.playCount },
            lastPlayedSelector = { it.lastPlayedAt },
            bitrateSelector = { it.bitrate },
            pathSelector = { it.dataPath }
        )
        assertEquals(listOf(1L, 2L, 3L), top.map { it.id })

        val recent = SmartPlaylistEngine.buildSmartItems(
            smartId = SmartPlaylistEngine.ID_RECENTLY_PLAYED,
            items = items,
            nowMs = now,
            playCountSelector = { it.playCount },
            lastPlayedSelector = { it.lastPlayedAt },
            bitrateSelector = { it.bitrate },
            pathSelector = { it.dataPath }
        )
        assertEquals(listOf(1L, 3L, 2L), recent.map { it.id })

        val forgotten = SmartPlaylistEngine.buildSmartItems(
            smartId = SmartPlaylistEngine.ID_FORGOTTEN_GEMS,
            items = items,
            nowMs = now,
            playCountSelector = { it.playCount },
            lastPlayedSelector = { it.lastPlayedAt },
            bitrateSelector = { it.bitrate },
            pathSelector = { it.dataPath }
        )
        assertEquals(listOf(2L), forgotten.map { it.id })

        val lossless = SmartPlaylistEngine.buildSmartItems(
            smartId = SmartPlaylistEngine.ID_LOSSLESS_HIRES,
            items = items,
            nowMs = now,
            playCountSelector = { it.playCount },
            lastPlayedSelector = { it.lastPlayedAt },
            bitrateSelector = { it.bitrate },
            pathSelector = { it.dataPath }
        )
        assertEquals(listOf(3L), lossless.map { it.id })
    }

    @Test
    fun playbackSpeedPolicy_clampsCyclesAndFormatsSafely() {
        assertEquals(0.5f, PlaybackSpeedPolicy.clampSpeed(0.1f), 0.001f)
        assertEquals(2.5f, PlaybackSpeedPolicy.clampSpeed(5.0f), 0.001f)
        assertEquals(1.0f, PlaybackSpeedPolicy.clampSpeed(Float.NaN), 0.001f)
        assertEquals(1.25f, PlaybackSpeedPolicy.nextCycleSpeed(1.0f), 0.001f)
        assertEquals(0.5f, PlaybackSpeedPolicy.nextCycleSpeed(2.5f), 0.001f)
        assertEquals("1.0x", PlaybackSpeedPolicy.formatSpeedLabel(1.0f))
        assertEquals("1.25x", PlaybackSpeedPolicy.formatSpeedLabel(1.25f))
    }

    @Test
    fun audioSessionBroadcastValidator_blocksSpoofedInputs() {
        assertTrue(AudioSessionBroadcastValidator.isValidSessionId(0))
        assertTrue(AudioSessionBroadcastValidator.isValidSessionId(42))
        assertFalse(AudioSessionBroadcastValidator.isValidSessionId(-1))

        assertEquals("ru.yandex.music", AudioSessionBroadcastValidator.sanitizeCallerPackage("ru.yandex.music"))
        assertNull(AudioSessionBroadcastValidator.sanitizeCallerPackage(""))
        assertNull(AudioSessionBroadcastValidator.sanitizeCallerPackage("invalid package name!"))
        assertNull(AudioSessionBroadcastValidator.sanitizeCallerPackage("singleword"))
        assertNull(AudioSessionBroadcastValidator.sanitizeCallerPackage("a." + "b".repeat(140)))
    }

    @Test
    fun yandexHttpErrorClassification_detectsExpiredToken() {
        assertTrue(YandexMusicRepository.isTokenExpiredHttpCode(401))
        assertTrue(YandexMusicRepository.isTokenExpiredHttpCode(403))
        assertFalse(YandexMusicRepository.isTokenExpiredHttpCode(429))
        assertTrue(YandexMusicRepository.describeHttpError(401).contains("401"))
        assertTrue(YandexMusicRepository.describeHttpError(403).contains("403"))
        assertTrue(YandexMusicRepository.describeHttpError(429).contains("429"))
    }

    @Test
    fun playbackQueueUtils_bulkRemoveAndSearchFilterWorkCorrectly() {
        val list = listOf(
            StubTrack(1, "Neuro Pulse", "Cybernetic", 1, null),
            StubTrack(2, "Dark Matter", "Untergrund", 1, null),
            StubTrack(3, "Midnight Jazz", "Solitude", 1, null)
        )
        val afterBulk = PlaybackQueueUtils.removeIndices(list, setOf(0, 2))
        assertEquals(listOf(2L), afterBulk.map { it.id })

        val filtered = PlaybackQueueUtils.filterIndexedByQuery(
            items = list,
            query = "jazz",
            titleSelector = { it.title },
            artistSelector = { it.artist }
        )
        assertEquals(1, filtered.size)
        assertEquals(2, filtered.first().index)
        assertEquals(3L, filtered.first().value.id)
    }

    @Test
    fun bluetoothProfileKeyNormalization_andHiResExtensionsWork() {
        assertEquals("changan_uni-s_bt", BluetoothAudioManager.normalizeDeviceProfileKey("Changan UNI-S BT!"))
        assertEquals("", BluetoothAudioManager.normalizeDeviceProfileKey("   "))
        assertTrue(StorageScanner.isSupportedAudioExtension("flac"))
        assertTrue(StorageScanner.isSupportedAudioExtension("DSF"))
        assertTrue(StorageScanner.isSupportedAudioExtension("alac"))
        assertFalse(StorageScanner.isSupportedAudioExtension("txt"))
    }
}
