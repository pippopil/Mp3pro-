package com.tohsoft.music.data.yandex

import com.tohsoft.music.audio.StreamCacheManager
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger

class YandexMusicRepositoryTest {

    @Test
    fun sanitizeToken_stripsBearerOAuthQuotesWhitespaceAndUrlParams() {
        val repo = YandexMusicRepository()
        assertEquals("y0__abc123", repo.sanitizeToken("  OAuth y0__abc123  "))
        assertEquals("y0__abc123", repo.sanitizeToken("Bearer \"y0__abc123\""))
        assertEquals(
            "y0__fromUrl999",
            repo.sanitizeToken("https://music.yandex.ru/#access_token=y0__fromUrl999&token_type=bearer")
        )
        assertEquals("y0__clean", repo.sanitizeToken("\uFEFF'y0__clean'\u200B"))
    }

    @Test
    fun shouldRetryHttpCode_retriesOnlyTransientErrors() {
        assertTrue(YandexMusicRepository.shouldRetryHttpCode(408))
        assertTrue(YandexMusicRepository.shouldRetryHttpCode(429))
        assertTrue(YandexMusicRepository.shouldRetryHttpCode(500))
        assertTrue(YandexMusicRepository.shouldRetryHttpCode(502))
        assertTrue(YandexMusicRepository.shouldRetryHttpCode(503))
        assertTrue(YandexMusicRepository.shouldRetryHttpCode(504))

        assertFalse(YandexMusicRepository.shouldRetryHttpCode(200))
        assertFalse(YandexMusicRepository.shouldRetryHttpCode(400))
        assertFalse(YandexMusicRepository.shouldRetryHttpCode(401))
        assertFalse(YandexMusicRepository.shouldRetryHttpCode(403))
        assertFalse(YandexMusicRepository.shouldRetryHttpCode(404))
    }

    @Test
    fun retryBackoffMs_increasesExponentiallyAndCaps() {
        assertEquals(400L, YandexMusicRepository.retryBackoffMs(0))
        assertEquals(800L, YandexMusicRepository.retryBackoffMs(1))
        assertEquals(1600L, YandexMusicRepository.retryBackoffMs(2))
        assertEquals(3200L, YandexMusicRepository.retryBackoffMs(3))
        assertEquals(4000L, YandexMusicRepository.retryBackoffMs(4))
        assertEquals(4000L, YandexMusicRepository.retryBackoffMs(10))
    }

    @Test
    fun executeWithRetry_retriesTransient503AndRecovers() {
        val calls = AtomicInteger(0)
        val recordedDelays = mutableListOf<Long>()
        val client = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                val attempt = calls.incrementAndGet()
                val code = if (attempt < 3) 503 else 200
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(code)
                    .message(if (code == 200) "OK" else "Service Unavailable")
                    .body("{\"ok\":true}".toResponseBody("application/json".toMediaType()))
                    .build()
            })
            .build()

        val repo = YandexMusicRepository(client)
        val req = Request.Builder().url("https://api.music.yandex.net/account/status").build()

        repo.executeWithRetry(req, maxAttempts = 3, sleepMs = { recordedDelays.add(it) }).use { resp ->
            assertEquals(200, resp.code)
        }
        assertEquals(3, calls.get())
        assertEquals(listOf(400L, 800L), recordedDelays)
    }

    @Test
    fun executeWithRetry_doesNotRetryAuth401() {
        val calls = AtomicInteger(0)
        val client = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                calls.incrementAndGet()
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(401)
                    .message("Unauthorized")
                    .body("{}".toResponseBody("application/json".toMediaType()))
                    .build()
            })
            .build()

        val repo = YandexMusicRepository(client)
        val req = Request.Builder().url("https://api.music.yandex.net/account/status").build()

        repo.executeWithRetry(req, maxAttempts = 3, sleepMs = {}).use { resp ->
            assertEquals(401, resp.code)
        }
        assertEquals(1, calls.get())
    }

    @Test
    fun executeWithRetry_retriesIOExceptionAndSucceeds() {
        val calls = AtomicInteger(0)
        val client = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                val attempt = calls.incrementAndGet()
                if (attempt == 1) throw IOException("Temporary socket reset")
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body("{}".toResponseBody("application/json".toMediaType()))
                    .build()
            })
            .build()

        val repo = YandexMusicRepository(client)
        val req = Request.Builder().url("https://api.music.yandex.net/tracks").build()

        repo.executeWithRetry(req, maxAttempts = 3, sleepMs = {}).use { resp ->
            assertEquals(200, resp.code)
        }
        assertEquals(2, calls.get())
    }

    @Test(expected = IOException::class)
    fun executeWithRetry_throwsAfterExhaustingAttempts() {
        val client = OkHttpClient.Builder()
            .addInterceptor(Interceptor {
                throw IOException("Offline")
            })
            .build()

        val repo = YandexMusicRepository(client)
        val req = Request.Builder().url("https://api.music.yandex.net/tracks").build()
        repo.executeWithRetry(req, maxAttempts = 2, sleepMs = {})
    }

    @Test
    fun streamCacheManager_formatsMbAndGbProperly() {
        assertEquals("32 МБ", StreamCacheManager.formatCacheSizeMb(32))
        assertEquals("512 МБ", StreamCacheManager.formatCacheSizeMb(512))
        assertEquals("1 ГБ", StreamCacheManager.formatCacheSizeMb(1024))
        assertEquals("2 ГБ", StreamCacheManager.formatCacheSizeMb(2048))
        val oneAndHalf = StreamCacheManager.formatCacheSizeMb(1536)
        assertTrue(
            "Expected 1.5 ГБ or 1,5 ГБ, got $oneAndHalf",
            oneAndHalf == "1.5 ГБ" || oneAndHalf == "1,5 ГБ"
        )
    }

    @Test
    fun mergeAccountPlaylists_deduplicatesAndOrdersCategories() {
        val personal = listOf(
            YandexPlaylistSummary(owner = "yamusic-dejavu", kind = "22", title = "Дежавю", trackCount = 30, category = YandexPlaylistCategory.PERSONAL),
            YandexPlaylistSummary(owner = "yamusic-daily", kind = "11", title = "Плейлист дня", trackCount = 35, category = YandexPlaylistCategory.PERSONAL)
        )
        val landing = listOf(
            YandexPlaylistSummary(owner = "yamusic-daily", kind = "11", title = "Плейлист дня", trackCount = 35, category = YandexPlaylistCategory.PERSONAL),
            YandexPlaylistSummary(owner = "yamusic-premiere", kind = "33", title = "Премьера", trackCount = 25, category = YandexPlaylistCategory.PERSONAL),
            YandexPlaylistSummary(owner = "album", kind = "9001", title = "Новый альбом", trackCount = 12, category = YandexPlaylistCategory.NEW_RELEASES, isAlbum = true)
        )
        val user = listOf(
            YandexPlaylistSummary(owner = "me", kind = "1001", title = "В дорогу", trackCount = 48, category = YandexPlaylistCategory.USER)
        )

        val merged = YandexMusicRepository.mergeAccountPlaylists(personal, landing, user)
        assertEquals(listOf("Плейлист дня", "Премьера", "Дежавю", "Новый альбом", "В дорогу"), merged.map { it.title })
        assertTrue(merged[3].isAlbum)
    }

    @Test
    fun playlistSummary_toPlaylistRefAndUniqueKey_handleAllTypes() {
        val album = YandexPlaylistSummary(owner = "album", kind = "9001", title = "Релиз", trackCount = 10, isAlbum = true)
        assertEquals("album:9001", album.uniqueKey)
        assertEquals(YandexPlaylistRef.Album("9001"), album.toPlaylistRef())

        val uuidOnly = YandexPlaylistSummary(owner = "", kind = "0", title = "Публичный", trackCount = 5, playlistUuid = "lk.abc-123")
        assertEquals("pl::0", uuidOnly.uniqueKey)
        assertEquals(YandexPlaylistRef.Uuid("lk.abc-123"), uuidOnly.toPlaylistRef())

        val ownerAndKind = YandexPlaylistSummary(owner = "yamusic-daily", kind = "11", title = "Плейлист дня", trackCount = 35)
        assertEquals("pl:yamusic-daily:11", ownerAndKind.uniqueKey)
        assertEquals(YandexPlaylistRef.OwnerAndKind("yamusic-daily", "11"), ownerAndKind.toPlaylistRef())
    }
}
