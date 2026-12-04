package com.tohsoft.music

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.graphics.Bitmap
import android.os.Build
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import coil.memory.MemoryCache
import com.tohsoft.music.audio.StreamCacheManager
import com.tohsoft.music.util.CrashLogger
import java.io.File
import kotlin.concurrent.thread

class MP3PlayerApp : Application(), ImageLoaderFactory {

    companion object {
        const val PLAYBACK_CHANNEL_ID = "music_playback_channel"
    }

    override fun onCreate() {
        super.onCreate()
        CrashLogger.install(this)
        createNotificationChannel()
        // Автоматическая защита памяти ГУ при запуске (обрезает старые кэши > лимита Car Edition)
        thread(start = true, isDaemon = true, name = "CarStorageGuard") {
            StreamCacheManager.enforceCarStorageSafety(this)
        }
    }

    override fun newImageLoader(): ImageLoader {
        val isCar = BuildConfig.IS_CAR_EDITION
        val diskCacheMaxBytes = if (isCar) 12L * 1024L * 1024L else 80L * 1024L * 1024L
        val memoryPercent = if (isCar) 0.12 else 0.22

        return ImageLoader.Builder(this)
            .memoryCache {
                MemoryCache.Builder(this)
                    .maxSizePercent(memoryPercent)
                    .build()
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(File(cacheDir, "image_cache"))
                    .maxSizeBytes(diskCacheMaxBytes)
                    .build()
            }
            .apply {
                if (isCar) {
                    // В Car-версии экономим RAM/GPU на Android 9 ГУ
                    bitmapConfig(Bitmap.Config.RGB_565)
                    allowHardware(false)
                }
            }
            .respectCacheHeaders(false)
            .build()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val notificationManager = getSystemService(NotificationManager::class.java) ?: return
            val legacyChannel = NotificationChannel(
                PLAYBACK_CHANNEL_ID,
                "Фоновое воспроизведение музыки",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Элементы управления воспроизведением аудио в шторке"
                setShowBadge(false)
            }
            val media3Channel = NotificationChannel(
                "mp3_pro_media_session_channel",
                "MP3 Player Pro",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Управление воспроизведением, обложка и перемотка для Android 14+"
                setShowBadge(false)
                lockscreenVisibility = android.app.Notification.VISIBILITY_PUBLIC
            }
            notificationManager.createNotificationChannel(legacyChannel)
            notificationManager.createNotificationChannel(media3Channel)
        }
    }
}
