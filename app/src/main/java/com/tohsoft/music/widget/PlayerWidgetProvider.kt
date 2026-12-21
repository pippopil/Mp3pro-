package com.tohsoft.music.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.widget.RemoteViews
import com.tohsoft.music.MainActivity
import com.tohsoft.music.R
import com.tohsoft.music.data.model.Song
import com.tohsoft.music.service.MediaNotificationService
import com.tohsoft.music.service.MediaSessionContract
import java.io.File
import java.util.concurrent.Executors

/**
 * Чистые JVM-тестируемые правила адаптации виджета 4×1 / 4×2 и расчёта прогресса.
 */
object WidgetLayoutPolicy {
    const val EXPANDED_HEIGHT_THRESHOLD_DP = 110

    fun shouldUseExpandedLayout(minHeightDp: Int): Boolean {
        return minHeightDp >= EXPANDED_HEIGHT_THRESHOLD_DP
    }

    fun computeProgressPercent(positionMs: Long, durationMs: Long): Int {
        if (durationMs <= 0L) return 0
        return ((positionMs.coerceIn(0L, durationMs) * 100L) / durationMs).toInt().coerceIn(0, 100)
    }

    fun formatDuration(ms: Long): String {
        val totalSec = (ms.coerceAtLeast(0L)) / 1000L
        val min = totalSec / 60L
        val sec = totalSec % 60L
        return if (sec < 10L) "$min:0$sec" else "$min:$sec"
    }
}

/**
 * Виджет рабочего стола MP3 Player Pro с автоматическим переключением раскладки 4×1 / 4×2
 * при изменении размера на смартфоне и автомобильном ГУ (Android 5.1–15).
 */
class PlayerWidgetProvider : AppWidgetProvider() {

    companion object {
        const val ACTION_WIDGET_PLAY_PAUSE = "com.tohsoft.music.widget.ACTION_PLAY_PAUSE"
        const val ACTION_WIDGET_NEXT = "com.tohsoft.music.widget.ACTION_NEXT"
        const val ACTION_WIDGET_PREV = "com.tohsoft.music.widget.ACTION_PREV"
        const val EXTRA_WIDGET_COMMAND = "mp3pro_widget_command"

        private const val PREFS_NAME = "mp3_pro_widget_state"
        private const val KEY_TITLE = "title"
        private const val KEY_ARTIST = "artist"
        private const val KEY_ALBUM = "album"
        private const val KEY_IS_PLAYING = "is_playing"
        private const val KEY_POSITION_MS = "position_ms"
        private const val KEY_DURATION_MS = "duration_ms"
        private const val KEY_ARTWORK_URI = "artwork_uri"

        private val artworkExecutor = Executors.newSingleThreadExecutor()

        @Volatile
        private var cachedArtUri: String? = null

        @Volatile
        private var cachedArtBitmap: Bitmap? = null

        @Volatile
        private var lastProgressPushAtMs: Long = 0L

        fun updateAllWidgets(
            context: Context,
            song: Song?,
            isPlaying: Boolean,
            positionMs: Long,
            durationMs: Long,
            isProgressTickOnly: Boolean = false
        ) {
            val appCtx = context.applicationContext
            val manager = AppWidgetManager.getInstance(appCtx) ?: return
            val ids = manager.getAppWidgetIds(ComponentName(appCtx, PlayerWidgetProvider::class.java))
            if (ids.isEmpty()) return

            val now = System.currentTimeMillis()
            if (isProgressTickOnly && (now - lastProgressPushAtMs) < 4500L) {
                return
            }
            lastProgressPushAtMs = now

            val title = song?.title?.takeIf { it.isNotBlank() } ?: "MP3 Player Pro"
            val artist = song?.artist?.takeIf { it.isNotBlank() } ?: "Нажмите ▶ для воспроизведения"
            val album = song?.album.orEmpty()
            val artUri = song?.albumArtUri?.toString()
                ?: song?.coverUrl?.takeIf { it.isNotBlank() && !it.startsWith("http", ignoreCase = true) }

            appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_TITLE, title)
                .putString(KEY_ARTIST, artist)
                .putString(KEY_ALBUM, album)
                .putBoolean(KEY_IS_PLAYING, isPlaying)
                .putLong(KEY_POSITION_MS, positionMs.coerceAtLeast(0L))
                .putLong(KEY_DURATION_MS, durationMs.coerceAtLeast(0L))
                .putString(KEY_ARTWORK_URI, artUri)
                .apply()

            refreshWidgetsFromPrefs(appCtx, manager, ids)
        }

        private fun refreshWidgetsFromPrefs(
            context: Context,
            manager: AppWidgetManager,
            widgetIds: IntArray
        ) {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val title = prefs.getString(KEY_TITLE, "MP3 Player Pro") ?: "MP3 Player Pro"
            val artist = prefs.getString(KEY_ARTIST, "Нажмите ▶ для воспроизведения") ?: ""
            val album = prefs.getString(KEY_ALBUM, "").orEmpty()
            val isPlaying = prefs.getBoolean(KEY_IS_PLAYING, false)
            val positionMs = prefs.getLong(KEY_POSITION_MS, 0L)
            val durationMs = prefs.getLong(KEY_DURATION_MS, 0L)
            val artworkUri = prefs.getString(KEY_ARTWORK_URI, null)

            val immediateBitmap = if (artworkUri != null && artworkUri == cachedArtUri) {
                cachedArtBitmap
            } else {
                null
            }

            widgetIds.forEach { widgetId ->
                val options = manager.getAppWidgetOptions(widgetId)
                val views = buildRemoteViews(
                    context = context,
                    options = options,
                    title = title,
                    artist = artist,
                    album = album,
                    isPlaying = isPlaying,
                    positionMs = positionMs,
                    durationMs = durationMs,
                    coverBitmap = immediateBitmap
                )
                try {
                    manager.updateAppWidget(widgetId, views)
                } catch (_: Throwable) {}
            }

            if (artworkUri != null && artworkUri != cachedArtUri) {
                artworkExecutor.execute {
                    val loaded = decodeSafeWidgetBitmap(context, artworkUri)
                    cachedArtUri = artworkUri
                    cachedArtBitmap = loaded
                    if (loaded != null) {
                        widgetIds.forEach { widgetId ->
                            val options = manager.getAppWidgetOptions(widgetId)
                            val views = buildRemoteViews(
                                context = context,
                                options = options,
                                title = title,
                                artist = artist,
                                album = album,
                                isPlaying = isPlaying,
                                positionMs = positionMs,
                                durationMs = durationMs,
                                coverBitmap = loaded
                            )
                            try {
                                manager.updateAppWidget(widgetId, views)
                            } catch (_: Throwable) {}
                        }
                    }
                }
            }
        }

        private fun buildRemoteViews(
            context: Context,
            options: Bundle?,
            title: String,
            artist: String,
            album: String,
            isPlaying: Boolean,
            positionMs: Long,
            durationMs: Long,
            coverBitmap: Bitmap?
        ): RemoteViews {
            val minHeightDp = options?.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 64) ?: 64
            val expanded = WidgetLayoutPolicy.shouldUseExpandedLayout(minHeightDp)
            val layoutId = if (expanded) R.layout.widget_player_4x2 else R.layout.widget_player_4x1
            val views = RemoteViews(context.packageName, layoutId)

            views.setTextViewText(R.id.widget_title, title)
            val subtitle = if (expanded && album.isNotBlank() && !album.equals("Сингл", ignoreCase = true)) {
                "$artist · $album"
            } else {
                artist
            }
            views.setTextViewText(R.id.widget_artist, subtitle)
            views.setImageViewResource(
                R.id.widget_btn_play_pause,
                if (isPlaying) R.drawable.ic_widget_pause else R.drawable.ic_widget_play
            )

            if (coverBitmap != null && !coverBitmap.isRecycled) {
                views.setImageViewBitmap(R.id.widget_cover, coverBitmap)
            } else {
                views.setImageViewResource(R.id.widget_cover, R.drawable.ic_widget_music_note)
            }

            if (expanded) {
                val pct = WidgetLayoutPolicy.computeProgressPercent(positionMs, durationMs)
                views.setProgressBar(R.id.widget_progress, 100, pct, false)
                val timeLabel = "${WidgetLayoutPolicy.formatDuration(positionMs)} / ${WidgetLayoutPolicy.formatDuration(durationMs)}"
                views.setTextViewText(R.id.widget_time, timeLabel)
            }

            val openIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            }
            val openPending = PendingIntent.getActivity(
                context,
                100,
                openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.widget_cover, openPending)
            views.setOnClickPendingIntent(R.id.widget_track_info, openPending)

            views.setOnClickPendingIntent(
                R.id.widget_btn_prev,
                buildBroadcastActionIntent(context, ACTION_WIDGET_PREV, 101)
            )
            views.setOnClickPendingIntent(
                R.id.widget_btn_play_pause,
                buildBroadcastActionIntent(context, ACTION_WIDGET_PLAY_PAUSE, 102)
            )
            views.setOnClickPendingIntent(
                R.id.widget_btn_next,
                buildBroadcastActionIntent(context, ACTION_WIDGET_NEXT, 103)
            )

            return views
        }

        private fun buildBroadcastActionIntent(
            context: Context,
            action: String,
            requestCode: Int
        ): PendingIntent {
            val intent = Intent(context, PlayerWidgetProvider::class.java).apply {
                this.action = action
            }
            return PendingIntent.getBroadcast(
                context,
                requestCode,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }

        private fun decodeSafeWidgetBitmap(context: Context, uriString: String): Bitmap? {
            return try {
                val uri = Uri.parse(uriString)
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                when (uri.scheme?.lowercase()) {
                    "content" -> context.contentResolver.openInputStream(uri)?.use {
                        BitmapFactory.decodeStream(it, null, bounds)
                    }
                    "file" -> uri.path?.let { BitmapFactory.decodeFile(it, bounds) }
                    else -> {
                        val file = File(uriString)
                        if (file.exists()) BitmapFactory.decodeFile(file.absolutePath, bounds)
                    }
                }
                if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
                var sample = 1
                val target = 160
                while ((bounds.outWidth / sample) > target * 2 || (bounds.outHeight / sample) > target * 2) {
                    sample *= 2
                }
                val decodeOpts = BitmapFactory.Options().apply {
                    inSampleSize = sample
                    inPreferredConfig = Bitmap.Config.RGB_565
                }
                when (uri.scheme?.lowercase()) {
                    "content" -> context.contentResolver.openInputStream(uri)?.use {
                        BitmapFactory.decodeStream(it, null, decodeOpts)
                    }
                    "file" -> uri.path?.let { BitmapFactory.decodeFile(it, decodeOpts) }
                    else -> BitmapFactory.decodeFile(uriString, decodeOpts)
                }
            } catch (_: Throwable) {
                null
            }
        }
    }

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        super.onUpdate(context, appWidgetManager, appWidgetIds)
        refreshWidgetsFromPrefs(context.applicationContext, appWidgetManager, appWidgetIds)
    }

    override fun onAppWidgetOptionsChanged(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        newOptions: Bundle
    ) {
        super.onAppWidgetOptionsChanged(context, appWidgetManager, appWidgetId, newOptions)
        refreshWidgetsFromPrefs(context.applicationContext, appWidgetManager, intArrayOf(appWidgetId))
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        val action = intent.action ?: return
        if (action == ACTION_WIDGET_PLAY_PAUSE || action == ACTION_WIDGET_NEXT || action == ACTION_WIDGET_PREV) {
            // Защита экспортированного receiver: игнорируем команды, если на рабочем столе не установлен ни один виджет
            val manager = AppWidgetManager.getInstance(context.applicationContext)
            val activeIds = manager?.getAppWidgetIds(
                ComponentName(context.applicationContext, PlayerWidgetProvider::class.java)
            ) ?: IntArray(0)
            if (activeIds.isEmpty()) return

            val cb = MediaNotificationService.mediaCallbacks
            if (cb != null) {
                when (action) {
                    ACTION_WIDGET_PLAY_PAUSE -> cb.onTogglePlayPause()
                    ACTION_WIDGET_NEXT -> cb.onNext()
                    ACTION_WIDGET_PREV -> cb.onPrev()
                }
                return
            }
            val serviceAction = when (action) {
                ACTION_WIDGET_PLAY_PAUSE -> MediaSessionContract.ACTION_SERVICE_WIDGET_PLAY_PAUSE
                ACTION_WIDGET_NEXT -> MediaSessionContract.ACTION_SERVICE_WIDGET_NEXT
                ACTION_WIDGET_PREV -> MediaSessionContract.ACTION_SERVICE_WIDGET_PREV
                else -> null
            }
            if (serviceAction != null) {
                val serviceIntent = Intent(context.applicationContext, MediaNotificationService::class.java).apply {
                    this.action = serviceAction
                }
                try {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        context.applicationContext.startForegroundService(serviceIntent)
                    } else {
                        context.applicationContext.startService(serviceIntent)
                    }
                    return
                } catch (_: Throwable) {}
            }
            val launchIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
                putExtra(EXTRA_WIDGET_COMMAND, action)
            }
            try {
                context.startActivity(launchIntent)
            } catch (_: Throwable) {}
        }
    }
}
