package com.tohsoft.music.audio

import android.content.Context
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheWriter
import androidx.media3.datasource.cache.ContentMetadata
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import com.tohsoft.music.data.model.Song
import java.io.File

@UnstableApi
object StreamCacheManager {

    private const val PREFS_NAME = "mp3_player_pro_prefs"
    private const val KEY_CACHE_LIMIT_MB = "streamCacheLimitMb"
    const val DEFAULT_LIMIT_MB = 1536 // 1.5 ГБ по умолчанию (диапазон 1–2 ГБ)
    private const val PREFETCH_MAX_BYTES = 14L * 1024L * 1024L // До 14 МБ на трек (целый MP3 320 kbps)

    @Volatile
    private var simpleCache: SimpleCache? = null
    @Volatile
    private var cacheDataSourceFactory: CacheDataSource.Factory? = null

    fun getLimitMb(context: Context): Int {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getInt(KEY_CACHE_LIMIT_MB, DEFAULT_LIMIT_MB).coerceIn(512, 2048)
    }

    fun setLimitMb(context: Context, limitMb: Int): Int {
        val clamped = limitMb.coerceIn(512, 2048)
        val appCtx = context.applicationContext
        appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putInt(KEY_CACHE_LIMIT_MB, clamped)
            .apply()
        // Если текущий объём кэша превышает новый лимит — аккуратно подрезаем старые записи без сброса инстанса
        try {
            val cache = getOrCreateCache(appCtx)
            val maxBytes = clamped.toLong() * 1024L * 1024L
            if (cache.cacheSpace > maxBytes) {
                for (key in cache.keys.toList()) {
                    if (cache.cacheSpace <= maxBytes) break
                    cache.removeResource(key)
                }
            }
        } catch (_: Exception) {
        }
        return clamped
    }

    @Synchronized
    fun getOrCreateCache(context: Context): SimpleCache {
        simpleCache?.let { return it }
        val appCtx = context.applicationContext
        val cacheDir = File(appCtx.cacheDir, "stream_audio_cache").apply {
            if (!exists()) mkdirs()
        }
        val limitBytes = getLimitMb(appCtx).toLong() * 1024L * 1024L
        val evictor = LeastRecentlyUsedCacheEvictor(limitBytes)
        val dbProvider = StandaloneDatabaseProvider(appCtx)
        return SimpleCache(cacheDir, evictor, dbProvider).also {
            simpleCache = it
        }
    }

    @Synchronized
    fun buildCacheDataSourceFactory(context: Context): DataSource.Factory {
        cacheDataSourceFactory?.let { return it }
        val appCtx = context.applicationContext
        val httpFactory = DefaultHttpDataSource.Factory()
            .setUserAgent("MP3PlayerPro-Android/1.1.0")
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(15_000)
            .setReadTimeoutMs(25_000)
        val upstreamFactory = DefaultDataSource.Factory(appCtx, httpFactory)
        return CacheDataSource.Factory()
            .setCache(getOrCreateCache(appCtx))
            .setUpstreamDataSourceFactory(upstreamFactory)
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
            .also { cacheDataSourceFactory = it }
    }

    /**
     * Постоянный ключ кэша для потокового трека (не зависит от истекающей подписанной CDN-ссылки).
     * Для локальных файлов (content://, file://) возвращает null, чтобы не дублировать их в кэше.
     */
    fun cacheKeyForSong(song: Song): String? {
        val uri = song.contentUri
        val scheme = uri.scheme?.lowercase() ?: return null
        return when (scheme) {
            "yandex" -> {
                val trackId = uri.lastPathSegment?.takeIf { it.isNotBlank() }
                    ?: uri.toString().substringAfter("yandex://track/", "").trim()
                if (trackId.isNotBlank()) "ym_track_$trackId" else null
            }
            "vk" -> {
                val key = uri.lastPathSegment?.takeIf { it.isNotBlank() } ?: song.id.toString()
                "vk_track_$key"
            }
            "soundcloud" -> {
                val key = uri.lastPathSegment?.takeIf { it.isNotBlank() } ?: song.id.toString()
                "sc_track_$key"
            }
            "streamquery" -> "sq_track_${Math.abs((song.artist + "_" + song.title).hashCode())}"
            "http", "https" -> "http_track_${Math.abs(song.id)}"
            else -> null
        }
    }

    /**
     * Проверяет, полностью ли трек уже лежит в дисковом кэше (можно воспроизвести без сети на трассе).
     */
    fun isTrackFullyCached(context: Context, cacheKey: String?): Boolean {
        if (cacheKey.isNullOrBlank()) return false
        return try {
            val cache = getOrCreateCache(context)
            val contentLength = ContentMetadata.getContentLength(cache.getContentMetadata(cacheKey))
            if (contentLength != C.LENGTH_UNSET.toLong() && contentLength > 0L) {
                val cached = cache.getCachedBytes(cacheKey, 0L, contentLength)
                cached >= contentLength
            } else {
                false
            }
        } catch (_: Exception) {
            false
        }
    }

    fun getUsedBytes(context: Context): Long {
        return try {
            getOrCreateCache(context).cacheSpace
        } catch (_: Exception) {
            0L
        }
    }

    fun clearCache(context: Context): Boolean {
        return try {
            val cache = getOrCreateCache(context)
            for (key in cache.keys.toList()) {
                cache.removeResource(key)
            }
            true
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Предбуферизация следующего потокового трека на диск в фоне, чтобы при пропадании сети
     * воспроизведение не прерывалось.
     */
    fun prefetchTrack(context: Context, directUrl: String, cacheKey: String) {
        if (directUrl.isBlank() || cacheKey.isBlank()) return
        if (isTrackFullyCached(context, cacheKey)) return
        try {
            val factory = buildCacheDataSourceFactory(context) as CacheDataSource.Factory
            val dataSource = factory.createDataSourceForDownloading()
            val dataSpec = DataSpec.Builder()
                .setUri(directUrl)
                .setKey(cacheKey)
                .setPosition(0L)
                .setLength(PREFETCH_MAX_BYTES)
                .build()
            val writer = CacheWriter(dataSource, dataSpec, null, null)
            writer.cache()
        } catch (_: Exception) {
            // Прерывание при смене трека или отсутствии сети — штатная ситуация
        }
    }
}
