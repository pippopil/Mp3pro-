package com.tohsoft.music

import com.tohsoft.music.data.yandex.YandexMusicRepository
import com.tohsoft.music.data.yandex.YandexPlaylistRef
import com.tohsoft.music.service.MediaNotificationService
import com.tohsoft.music.widget.WidgetLayoutPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NewFeaturesUnitTest {

    @Test
    fun widgetLayoutPolicySwitchesBetween4x1And4x2() {
        assertFalse(WidgetLayoutPolicy.shouldUseExpandedLayout(56))
        assertFalse(WidgetLayoutPolicy.shouldUseExpandedLayout(109))
        assertTrue(WidgetLayoutPolicy.shouldUseExpandedLayout(110))
        assertTrue(WidgetLayoutPolicy.shouldUseExpandedLayout(150))

        assertEquals(0, WidgetLayoutPolicy.computeProgressPercent(1000L, 0L))
        assertEquals(50, WidgetLayoutPolicy.computeProgressPercent(90_000L, 180_000L))
        assertEquals(100, WidgetLayoutPolicy.computeProgressPercent(250_000L, 180_000L))
        assertEquals("0:00", WidgetLayoutPolicy.formatDuration(0L))
        assertEquals("0:09", WidgetLayoutPolicy.formatDuration(9_500L))
        assertEquals("3:12", WidgetLayoutPolicy.formatDuration(192_000L))
    }

    @Test
    fun yandexPlaylistParserHandlesAllUrlFormats() {
        val standard = YandexMusicRepository.parsePlaylistReference(
            "https://music.yandex.ru/users/yamusic-daily/playlists/12345"
        )
        assertEquals(YandexPlaylistRef.OwnerAndKind("yamusic-daily", "12345"), standard)

        val withQuery = YandexMusicRepository.parsePlaylistReference(
            "https://music.yandex.com/users/john.doe/playlists/1003?utm_source=web&from=share"
        )
        assertEquals(YandexPlaylistRef.OwnerAndKind("john.doe", "1003"), withQuery)

        val iframe = YandexMusicRepository.parsePlaylistReference(
            "https://music.yandex.ru/iframe/#playlist/car_mix/777"
        )
        assertEquals(YandexPlaylistRef.OwnerAndKind("car_mix", "777"), iframe)

        val uuid = YandexMusicRepository.parsePlaylistReference(
            "https://music.yandex.ru/playlists/lk.8b64d7c1-aaaa-bbbb-cccc-1234567890ab?utm_medium=copy_link"
        )
        assertEquals(YandexPlaylistRef.Uuid("lk.8b64d7c1-aaaa-bbbb-cccc-1234567890ab"), uuid)

        val shorthand = YandexMusicRepository.parsePlaylistReference("yamusic-daily:999")
        assertEquals(YandexPlaylistRef.OwnerAndKind("yamusic-daily", "999"), shorthand)

        assertNull(YandexMusicRepository.parsePlaylistReference(""))
        assertNull(YandexMusicRepository.parsePlaylistReference("https://example.com/music"))

        assertEquals(
            "В дорогу _ 2026_",
            YandexMusicRepository.sanitizeFolderSegment("  В дорогу / 2026? ")
        )
        assertEquals("Плейлист", YandexMusicRepository.sanitizeFolderSegment("   ...  "))
    }

    @Test
    fun androidAutoGroupingByAlbumAndGenreSortsPredictably() {
        data class StubTrack(val id: Long, val album: String, val genre: String)
        val tracks = listOf(
            StubTrack(1L, "Zeta", "Rock"),
            StubTrack(2L, "Alpha", "Electronic"),
            StubTrack(3L, "Alpha", "Rock"),
            StubTrack(4L, "   ", " ")
        )

        val albums = MediaNotificationService.groupItemsByAlbum(tracks) { it.album }
        assertEquals(listOf("Alpha", "Zeta", "Неизвестный альбом"), albums.map { it.first })
        assertEquals(2, albums.first { it.first == "Alpha" }.second.size)

        val genres = MediaNotificationService.groupItemsByGenre(tracks) { it.genre }
        assertEquals("Rock", genres.first().first)
        assertEquals(2, genres.first().second.size)
        assertTrue(genres.any { it.first == "Electronic" })
        assertTrue(genres.any { it.first == "Музыка" })
    }
}
