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
        runStartupCrashLoopGuard()
        com.tohsoft.music.audio.GlobalAudioSessionInterceptor.initialize(this)
        createNotificationChannel()
        // Автоматическая защита памяти ГУ — ждём полного установления MediaSession перед обходом диска/кэша
        thread(start = true, isDaemon = true, name = "CarStorageGuard") {
            com.tohsoft.music.util.CarStartupCoordinator.waitForMediaSessionBlockingForGuard()
            StreamCacheManager.enforceCarStorageSafety(this)
        }
    }

    /**
     * Защита от бесконечного вылета при запуске на автомобильных ГУ (Android 9):
     * если предыдущий запуск оборвался в течение первых 12 секунд, автоматически сбрасываем
     * потенциально повреждённый потоковый кэш ExoPlayer ещё до старта Activity/ViewModel.
     */
    private fun runStartupCrashLoopGuard() {
        try {
            val guardPrefs = getSharedPreferences("mp3pro_boot_guard", MODE_PRIVATE)
            val prevInProgress = guardPrefs.getBoolean("boot_in_progress", false)
            val prevTs = guardPrefs.getLong("last_boot_ts", 0L)
            val prevCrashCount = guardPrefs.getInt("boot_crash_count", 0)
            val now = System.currentTimeMillis()
            val recentCrash = prevInProgress && (now - prevTs) in 0L..120_000L
            val nextCrashCount = if (recentCrash) prevCrashCount + 1 else 0

            if (recentCrash) {
                // Самовосстановление: удаляем повреждённый кэш/БД ExoPlayer до создания плеера
                StreamCacheManager.resetCorruptedCache(this)
                if (nextCrashCount >= 2) {
                    // При повторном мгновенном краше подряд также очищаем файл очереди (мог быть оборван при записи)
                    try {
                        File(filesDir, "mp3_player_pro_queue.json").delete()
                    } catch (_: Throwable) {
                    }
                }
            }

            guardPrefs.edit()
                .putBoolean("boot_in_progress", true)
                .putLong("last_boot_ts", now)
                .putInt("boot_crash_count", nextCrashCount)
                .commit()

            thread(start = true, isDaemon = true, name = "BootHealthMarker") {
                try {
                    Thread.sleep(12_000L)
                    guardPrefs.edit()
                        .putBoolean("boot_in_progress", false)
                        .putInt("boot_crash_count", 0)
                        .apply()
                } catch (_: Throwable) {
                }
            }
        } catch (_: Throwable) {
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
                getString(R.string.notification_channel_legacy_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.notification_channel_legacy_desc)
                setShowBadge(false)
            }
            val media3Channel = NotificationChannel(
                "mp3_pro_media_session_channel",
                getString(R.string.notification_channel_media3_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.notification_channel_media3_desc)
                setShowBadge(false)
                lockscreenVisibility = android.app.Notification.VISIBILITY_PUBLIC
            }
            notificationManager.createNotificationChannel(legacyChannel)
            notificationManager.createNotificationChannel(media3Channel)
        }
    }
}
