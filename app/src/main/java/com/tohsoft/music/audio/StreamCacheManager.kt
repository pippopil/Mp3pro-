package com.tohsoft.music.audio

import android.content.Context
import android.os.StatFs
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
import com.tohsoft.music.BuildConfig
import com.tohsoft.music.data.model.Song
import java.io.File

@UnstableApi
object StreamCacheManager {

    private const val PREFS_NAME = "mp3_player_pro_prefs"
    private const val KEY_CACHE_LIMIT_MB = "streamCacheLimitMb"

    // Безопасные пределы для автомобильных ГУ (Android 9, ограниченный объём eMMC)
    const val CAR_MIN_LIMIT_MB = 16
    const val CAR_DEFAULT_LIMIT_MB = 64
    const val CAR_MAX_LIMIT_MB = 128
    private const val CAR_LOW_STORAGE_GUARD_MB = 512L
    private const val CAR_CRITICAL_STORAGE_GUARD_MB = 300L
    const val CAR_COVERS_CACHE_MAX_BYTES = 10L * 1024L * 1024L // 10 МБ на обложки в Car-версии

    // Пределы для смартфонов и планшетов (Standard) — включая компактные лимиты в МБ
    const val STANDARD_MIN_LIMIT_MB = 64
    const val STANDARD_DEFAULT_LIMIT_MB = 1536
    const val STANDARD_MAX_LIMIT_MB = 2048
    const val STANDARD_COVERS_CACHE_MAX_BYTES = 60L * 1024L * 1024L

    val MIN_LIMIT_MB: Int
        get() = if (BuildConfig.IS_CAR_EDITION) CAR_MIN_LIMIT_MB else STANDARD_MIN_LIMIT_MB

    val MAX_LIMIT_MB: Int
        get() = if (BuildConfig.IS_CAR_EDITION) CAR_MAX_LIMIT_MB else STANDARD_MAX_LIMIT_MB

    val DEFAULT_LIMIT_MB: Int
        get() = if (BuildConfig.IS_CAR_EDITION) CAR_DEFAULT_LIMIT_MB else STANDARD_DEFAULT_LIMIT_MB

    val SELECTABLE_LIMITS_MB: List<Int>
        get() = if (BuildConfig.IS_CAR_EDITION) listOf(32, 64, 128) else listOf(64, 128, 512, 1024, 2048)

    private val PREFETCH_MAX_BYTES: Long
        get() = if (BuildConfig.IS_CAR_EDITION) 6L * 1024L * 1024L else 14L * 1024L * 1024L

    @Volatile
    private var simpleCache: SimpleCache? = null
    @Volatile
    private var cacheDataSourceFactory: CacheDataSource.Factory? = null

    fun formatCacheSizeMb(mb: Int): String {
        return if (mb >= 1024) {
            val gb = mb / 1024f
            if (mb % 1024 == 0) "${mb / 1024} ГБ" else String.format("%.1f ГБ", gb)
        } else {
            "$mb МБ"
        }
    }

    fun getAvailableStorageMb(context: Context): Long {
        return try {
            val stat = StatFs(context.applicationContext.cacheDir.absolutePath)
            stat.availableBytes / (1024L * 1024L)
        } catch (_: Exception) {
            -1L
        }
    }

    fun getLimitMb(context: Context): Int {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val saved = prefs.getInt(KEY_CACHE_LIMIT_MB, DEFAULT_LIMIT_MB)
        var effective = saved.coerceIn(MIN_LIMIT_MB, MAX_LIMIT_MB)
        if (BuildConfig.IS_CAR_EDITION) {
            val freeMb = getAvailableStorageMb(context)
            if (freeMb in 0 until CAR_CRITICAL_STORAGE_GUARD_MB) {
                effective = CAR_MIN_LIMIT_MB
            } else if (freeMb in CAR_CRITICAL_STORAGE_GUARD_MB until CAR_LOW_STORAGE_GUARD_MB) {
                effective = effective.coerceAtMost(32)
            }
        }
        return effective
    }

    fun setLimitMb(context: Context, limitMb: Int): Int {
        val clamped = limitMb.coerceIn(MIN_LIMIT_MB, MAX_LIMIT_MB)
        val appCtx = context.applicationContext
        appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putInt(KEY_CACHE_LIMIT_MB, clamped)
            .apply()
        trimStreamCacheToBytes(appCtx, clamped.toLong() * 1024L * 1024L)
        return clamped
    }

    private fun trimStreamCacheToBytes(context: Context, maxBytes: Long) {
        try {
            val cache = getOrCreateCache(context) ?: return
            if (cache.cacheSpace > maxBytes) {
                for (key in cache.keys.toList()) {
                    if (cache.cacheSpace <= maxBytes) break
                    cache.removeResource(key)
                }
            }
        } catch (_: Throwable) {
        }
    }

    /**
     * Защита флеш-памяти ГУ от переполнения (anti-brick):
     * вызывается при старте приложения — обрезает старый большой кэш (например после обновления с 1.5 ГБ),
     * удаляет устаревшие APK установщики и лишние файлы обложек, а при нехватке свободного места (< 512 МБ)
     * агрессивно освобождает кэш.
     */
    fun enforceCarStorageSafety(context: Context) {
        val appCtx = context.applicationContext
        try {
            // 1. Всегда чистим временные файлы загрузок и старые APK обновления старше 12 часов
            cleanupStaleDir(File(appCtx.cacheDir, "dl_tmp"), maxAgeMs = 60L * 60L * 1000L)
            cleanupStaleDir(File(appCtx.cacheDir, "updates"), maxAgeMs = 12L * 60L * 60L * 1000L)

            // 2. Ограничиваем папку сгенерированных/скачанных обложек
            val maxCoversBytes = if (BuildConfig.IS_CAR_EDITION) CAR_COVERS_CACHE_MAX_BYTES else STANDARD_COVERS_CACHE_MAX_BYTES
            trimDirectoryLru(File(appCtx.cacheDir, "covers"), maxCoversBytes)

            if (!BuildConfig.IS_CAR_EDITION) return

            // 3. Для Car-версии: если в преференсах остался гигабайтный лимит от старой версии — сразу понижаем
            val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val saved = prefs.getInt(KEY_CACHE_LIMIT_MB, CAR_DEFAULT_LIMIT_MB)
            if (saved > CAR_MAX_LIMIT_MB) {
                prefs.edit().putInt(KEY_CACHE_LIMIT_MB, CAR_DEFAULT_LIMIT_MB).apply()
            }

            // 4. Проверяем реальное свободное место на разделе /data ГУ
            val freeMb = getAvailableStorageMb(appCtx)
            when {
                freeMb in 0 until CAR_CRITICAL_STORAGE_GUARD_MB -> {
                    // Критически мало памяти на ГУ (< 300 МБ): полностью очищаем аудио- и медиа-кэш
                    clearAllAppCaches(appCtx)
                }
                freeMb in CAR_CRITICAL_STORAGE_GUARD_MB until CAR_LOW_STORAGE_GUARD_MB -> {
                    trimStreamCacheToBytes(appCtx, 16L * 1024L * 1024L)
                    trimDirectoryLru(File(appCtx.cacheDir, "covers"), 4L * 1024L * 1024L)
                    trimDirectoryLru(File(appCtx.cacheDir, "image_cache"), 6L * 1024L * 1024L)
                }
                else -> {
                    val limitBytes = getLimitMb(appCtx).toLong() * 1024L * 1024L
                    trimStreamCacheToBytes(appCtx, limitBytes)
                }
            }
        } catch (_: Exception) {
        }
    }

    fun trimDirectoryLru(dir: File, maxBytes: Long) {
        try {
            if (!dir.exists() || !dir.isDirectory) return
            val files = dir.listFiles()?.filter { it.isFile } ?: return
            var total = files.sumOf { it.length() }
            if (total <= maxBytes) return
            val sortedOldestFirst = files.sortedBy { it.lastModified() }
            for (file in sortedOldestFirst) {
                if (total <= maxBytes) break
                val len = file.length()
                if (file.delete()) {
                    total -= len
                }
            }
        } catch (_: Exception) {}
    }

    private fun cleanupStaleDir(dir: File, maxAgeMs: Long) {
        try {
            if (!dir.exists() || !dir.isDirectory) return
            val cutoff = System.currentTimeMillis() - maxAgeMs
            dir.listFiles()?.forEach { file ->
                if (file.isFile && file.lastModified() < cutoff) {
                    file.delete()
                }
            }
        } catch (_: Exception) {}
    }

    @Synchronized
    fun resetCorruptedCache(context: Context) {
        val appCtx = context.applicationContext
        try {
            simpleCache?.release()
        } catch (_: Throwable) {
        }
        simpleCache = null
        cacheDataSourceFactory = null
        try {
            val cacheDir = File(appCtx.cacheDir, "stream_audio_cache")
            if (cacheDir.exists()) {
                cacheDir.deleteRecursively()
            }
        } catch (_: Throwable) {
        }
        try {
            appCtx.deleteDatabase("exoplayer_internal.db")
            File(appCtx.cacheDir.parentFile, "databases").listFiles()?.forEach { f ->
                if (f.name.startsWith("exoplayer_internal.db")) {
                    f.delete()
                }
            }
        } catch (_: Throwable) {
        }
    }

    @Synchronized
    fun getOrCreateCache(context: Context): SimpleCache? {
        simpleCache?.let { return it }
        val appCtx = context.applicationContext
        val limitBytes = getLimitMb(appCtx).toLong() * 1024L * 1024L

        fun tryOpen(): SimpleCache {
            val cacheDir = File(appCtx.cacheDir, "stream_audio_cache").apply {
                if (!exists()) mkdirs()
            }
            val evictor = LeastRecentlyUsedCacheEvictor(limitBytes)
            val dbProvider = StandaloneDatabaseProvider(appCtx)
            return SimpleCache(cacheDir, evictor, dbProvider)
        }

        return try {
            tryOpen().also { simpleCache = it }
        } catch (_: Throwable) {
            // Самовосстановление после аварийного завершения: сбрасываем повреждённый индекс/БД кэша и пробуем снова
            resetCorruptedCache(appCtx)
            try {
                tryOpen().also { simpleCache = it }
            } catch (_: Throwable) {
                null
            }
        }
    }

    @Synchronized
    private fun buildResolvedCacheDataSourceFactory(appCtx: Context): DataSource.Factory {
        cacheDataSourceFactory?.let { return it }
        val httpFactory = DefaultHttpDataSource.Factory()
            .setUserAgent("MP3PlayerPro-Android/${BuildConfig.VERSION_NAME}")
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(15_000)
            .setReadTimeoutMs(25_000)
        val upstreamFactory = DefaultDataSource.Factory(appCtx, httpFactory)
        val cache = getOrCreateCache(appCtx) ?: return upstreamFactory
        return CacheDataSource.Factory()
            .setCache(cache)
            .setUpstreamDataSourceFactory(upstreamFactory)
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
            .also { cacheDataSourceFactory = it }
    }

    /**
     * Безопасный маршрутизирующий DataSource:
     * - Локальные файлы (file://, content://, asset://, android.resource://) идут НАПРЯМУЮ
     *   через DefaultDataSource в обход SimpleCache/SQLite (исключает вылеты и блокировки eMMC на ГУ).
     * - Сетевые потоки (http://, https://) используют SimpleCache с автоматическим откатом
     *   на прямой DefaultHttpDataSource при любой ошибке кэша.
     */
    private class SafeRoutingDataSource(
        private val appCtx: Context
    ) : DataSource {
        private var activeSource: DataSource? = null
        private val transferListeners = mutableListOf<androidx.media3.datasource.TransferListener>()

        private fun createDirectUpstream(): DataSource {
            val httpFactory = DefaultHttpDataSource.Factory()
                .setUserAgent("MP3PlayerPro-Android/${BuildConfig.VERSION_NAME}")
                .setAllowCrossProtocolRedirects(true)
                .setConnectTimeoutMs(15_000)
                .setReadTimeoutMs(25_000)
            return DefaultDataSource.Factory(appCtx, httpFactory).createDataSource()
        }

        private fun attachListeners(ds: DataSource) {
            for (l in transferListeners) {
                try {
                    ds.addTransferListener(l)
                } catch (_: Throwable) {}
            }
        }

        override fun addTransferListener(transferListener: androidx.media3.datasource.TransferListener) {
            transferListeners.add(transferListener)
            activeSource?.addTransferListener(transferListener)
        }

        override fun open(dataSpec: DataSpec): Long {
            val scheme = dataSpec.uri.scheme?.lowercase()
            val isRemoteHttp = scheme == "http" || scheme == "https"
            val chosen: DataSource = if (!isRemoteHttp) {
                createDirectUpstream()
            } else {
                try {
                    buildResolvedCacheDataSourceFactory(appCtx).createDataSource()
                } catch (_: Throwable) {
                    createDirectUpstream()
                }
            }
            attachListeners(chosen)
            activeSource = chosen
            return try {
                chosen.open(dataSpec)
            } catch (firstErr: Throwable) {
                if (isRemoteHttp && chosen is CacheDataSource) {
                    try { chosen.close() } catch (_: Throwable) {}
                    val fallback = createDirectUpstream()
                    attachListeners(fallback)
                    activeSource = fallback
                    fallback.open(dataSpec)
                } else {
                    throw firstErr
                }
            }
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            return activeSource?.read(buffer, offset, length) ?: C.RESULT_END_OF_INPUT
        }

        override fun getUri(): android.net.Uri? = activeSource?.uri

        override fun getResponseHeaders(): Map<String, List<String>> {
            return activeSource?.responseHeaders ?: emptyMap()
        }

        override fun close() {
            try {
                activeSource?.close()
            } finally {
                activeSource = null
            }
        }
    }

    /**
     * Возвращает безопасную фабрику DataSource.Factory:
     * локальные файлы не трогают SimpleCache/SQLite, а потоковый кэш открывается лениво
     * с защитой от ошибок повреждённого кэша или нехватки памяти на Android 9 ГУ.
     */
    fun buildCacheDataSourceFactory(context: Context): DataSource.Factory {
        val appCtx = context.applicationContext
        return DataSource.Factory {
            SafeRoutingDataSource(appCtx)
        }
    }

    /**
     * Фоновый прогрев SimpleCache после установления MediaSession (вызывается на Dispatchers.IO).
     */
    fun warmUpCacheIfNeeded(context: Context) {
        try {
            buildResolvedCacheDataSourceFactory(context.applicationContext)
        } catch (_: Throwable) {
        }
    }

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

    fun isTrackFullyCached(context: Context, cacheKey: String?): Boolean {
        if (cacheKey.isNullOrBlank()) return false
        return try {
            val cache = getOrCreateCache(context) ?: return false
            val contentLength = ContentMetadata.getContentLength(cache.getContentMetadata(cacheKey))
            if (contentLength != C.LENGTH_UNSET.toLong() && contentLength > 0L) {
                val cached = cache.getCachedBytes(cacheKey, 0L, contentLength)
                cached >= contentLength
            } else {
                false
            }
        } catch (_: Throwable) {
            false
        }
    }

    fun getUsedBytes(context: Context): Long {
        return try {
            getOrCreateCache(context)?.cacheSpace ?: 0L
        } catch (_: Throwable) {
            0L
        }
    }

    fun getTotalAppCacheBytes(context: Context): Long {
        val appCtx = context.applicationContext
        val streamBytes = getUsedBytes(appCtx)
        val coversBytes = dirSizeBytes(File(appCtx.cacheDir, "covers"))
        val coilBytes = dirSizeBytes(File(appCtx.cacheDir, "image_cache"))
        val updatesBytes = dirSizeBytes(File(appCtx.cacheDir, "updates"))
        return streamBytes + coversBytes + coilBytes + updatesBytes
    }

    private fun dirSizeBytes(dir: File): Long {
        return try {
            if (!dir.exists() || !dir.isDirectory) return 0L
            dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
        } catch (_: Exception) {
            0L
        }
    }

    fun clearCache(context: Context): Boolean {
        return try {
            val cache = getOrCreateCache(context) ?: return false
            for (key in cache.keys.toList()) {
                cache.removeResource(key)
            }
            true
        } catch (_: Throwable) {
            resetCorruptedCache(context)
            true
        }
    }

    /**
     * Полная безопасная очистка всех кэшей приложения (аудиопотоки, обложки, Coil, временные APK).
     */
    fun clearAllAppCaches(context: Context): Boolean {
        val appCtx = context.applicationContext
        val ok = clearCache(appCtx)
        listOf("covers", "image_cache", "updates", "dl_tmp").forEach { sub ->
            try {
                val dir = File(appCtx.cacheDir, sub)
                if (dir.exists()) {
                    dir.listFiles()?.forEach { it.deleteRecursively() }
                }
            } catch (_: Exception) {}
        }
        return ok
    }

    fun prefetchTrack(context: Context, directUrl: String, cacheKey: String) {
        if (directUrl.isBlank() || cacheKey.isBlank()) return
        // На автомобильных ГУ Android 9 отключаем параллельную фоновую предзагрузку, чтобы не блокировать eMMC и кэш
        if (BuildConfig.IS_CAR_EDITION) return
        if (isTrackFullyCached(context, cacheKey)) return
        try {
            val factory = buildResolvedCacheDataSourceFactory(context.applicationContext) as? CacheDataSource.Factory ?: return
            val dataSource = factory.createDataSourceForDownloading()
            val dataSpec = DataSpec.Builder()
                .setUri(directUrl)
                .setKey(cacheKey)
                .setPosition(0L)
                .setLength(PREFETCH_MAX_BYTES)
                .build()
            val writer = CacheWriter(dataSource, dataSpec, null, null)
            writer.cache()
        } catch (_: Throwable) {
        }
    }
}
