package com.tohsoft.music.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.CommandButton
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.tohsoft.music.BuildConfig
import com.tohsoft.music.MainActivity
import com.tohsoft.music.R
import com.tohsoft.music.audio.AudiophileDSPProcessor
import com.tohsoft.music.audio.EqualizerManager
import com.tohsoft.music.audio.StreamCacheManager
import com.tohsoft.music.data.model.Song
import com.tohsoft.music.data.model.UserPlaylist
import com.tohsoft.music.data.streaming.StreamingAccount
import com.tohsoft.music.util.PlaybackSpeedPolicy

class MediaNotificationService : MediaLibraryService() {

    interface MediaCallbacks {
        fun onPlay()
        fun onPause()
        fun onTogglePlayPause()
        fun onNext()
        fun onPrev()
        fun onCloseApp()
        fun onPlaySongFromAuto(songId: Long, contextType: String?, contextId: String?) {}
    }

    private val audiophileDspProcessor = AudiophileDSPProcessor()
    private var ownedExoPlayer: ExoPlayer? = null
    private var mediaSession: MediaLibrarySession? = null
    private val mainHandler = Handler(Looper.getMainLooper())

    private val ownedPlayerListener = object : Player.Listener {
        override fun onAudioSessionIdChanged(audioSessionId: Int) {
            publishAudioSessionExtras(audioSessionId)
        }
    }

    companion object {
        const val CHANNEL_ID = "mp3_pro_media_session_channel"
        const val NOTIFICATION_ID = 1002
        const val ACTION_START_FOREGROUND = MediaSessionContract.ACTION_START_FOREGROUND
        const val COMMAND_CLOSE_PLAYER = MediaSessionContract.COMMAND_CLOSE_PLAYER

        // Идентификаторы узлов дерева каталога Android Auto
        const val ROOT_ID = "mp3pro_root"
        const val CAT_PLAYLISTS = "cat_playlists"
        const val CAT_SONGS = "cat_songs"
        const val CAT_ALBUMS = "cat_albums"
        const val CAT_GENRES = "cat_genres"
        const val CAT_FOLDERS = "cat_folders"
        const val CAT_ACCOUNTS = "cat_accounts"
        const val PREFIX_PLAYLIST = "pl:"
        const val PREFIX_PLAYLIST_YANDEX = "pl:yandex_liked"
        const val PREFIX_ALBUM = "alb:"
        const val PREFIX_GENRE = "gen:"
        const val PREFIX_FOLDER = "fld:"
        const val PREFIX_ACCOUNT = "acc:"
        const val ACCOUNT_LOCAL = "local"
        const val PREFIX_SONG = "song:"

        fun normalizeAlbumName(rawAlbum: String): String {
            val trimmed = rawAlbum.trim()
            return if (trimmed.isBlank()) "Неизвестный альбом" else trimmed
        }

        fun normalizeGenreName(rawGenre: String): String {
            val trimmed = rawGenre.trim()
            return if (trimmed.isBlank()) "Музыка" else trimmed
        }

        fun <T> groupItemsByAlbum(items: List<T>, albumSelector: (T) -> String): List<Pair<String, List<T>>> {
            return items
                .groupBy { normalizeAlbumName(albumSelector(it)) }
                .entries
                .sortedBy { it.key.lowercase() }
                .map { it.key to it.value }
        }

        fun <T> groupItemsByGenre(items: List<T>, genreSelector: (T) -> String): List<Pair<String, List<T>>> {
            return items
                .groupBy { normalizeGenreName(genreSelector(it)) }
                .entries
                .sortedWith(compareByDescending<Map.Entry<String, List<T>>> { it.value.size }.thenBy { it.key.lowercase() })
                .map { it.key to it.value }
        }

        fun groupSongsByAlbum(songs: List<Song>): List<Pair<String, List<Song>>> =
            groupItemsByAlbum(songs) { it.album }

        fun groupSongsByGenre(songs: List<Song>): List<Pair<String, List<Song>>> =
            groupItemsByGenre(songs) { it.genre }

        @Volatile
        var mediaCallbacks: MediaCallbacks? = null

        @Volatile
        private var activeInstance: MediaNotificationService? = null

        @Volatile
        private var cachedSongs: List<Song> = emptyList()

        @Volatile
        private var cachedPlaylists: List<UserPlaylist> = emptyList()

        @Volatile
        private var cachedAccounts: List<StreamingAccount> = emptyList()

        @Volatile
        private var lastAutoContextType: String? = null

        @Volatile
        private var lastAutoContextId: String? = null

        /**
         * Синхронизирует каталог треков, плейлистов и аккаунтов с Android Auto MediaLibrarySession.
         */
        fun syncLibraryCatalog(
            songs: List<Song>,
            playlists: List<UserPlaylist>,
            accounts: List<StreamingAccount>
        ) {
            cachedSongs = songs
            cachedPlaylists = playlists
            cachedAccounts = accounts
            activeInstance?.notifyLibraryUpdated()
        }
    }

    private fun notifyLibraryUpdated() {
        mainHandler.post {
            val session = mediaSession ?: return@post
            try {
                val allSongs = findAllKnownSongs()
                session.notifyChildrenChanged(ROOT_ID, 6, null)
                session.notifyChildrenChanged(CAT_PLAYLISTS, cachedPlaylists.size + 1, null)
                session.notifyChildrenChanged(CAT_SONGS, cachedSongs.size, null)
                session.notifyChildrenChanged(CAT_ALBUMS, groupSongsByAlbum(allSongs).size, null)
                session.notifyChildrenChanged(CAT_GENRES, groupSongsByGenre(allSongs).size, null)
                session.notifyChildrenChanged(CAT_FOLDERS, cachedSongs.map { it.folderName }.distinct().size, null)
                session.notifyChildrenChanged(CAT_ACCOUNTS, cachedAccounts.size + 1, null)
            } catch (_: Exception) {}
        }
    }

    private fun createOwnedExoPlayer(): ExoPlayer {
        val isLegacyCarAudioHal = BuildConfig.IS_CAR_EDITION || Build.VERSION.SDK_INT <= Build.VERSION_CODES.P
        val useFloatAudioOutput = !isLegacyCarAudioHal && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q

        val renderersFactory = object : DefaultRenderersFactory(this) {
            override fun buildAudioSink(
                context: Context,
                enableFloatOutput: Boolean,
                enableAudioTrackPlaybackParams: Boolean
            ): AudioSink {
                // На Android 9 и автомобильных ГУ (Car Edition) используем PCM 16-bit и отключаем
                // AudioTrack PlaybackParams: многие автомобильные Audio HAL открывают PCM_FLOAT без звука
                // или падают на setPlaybackParams() при старте трека.
                return DefaultAudioSink.Builder(context)
                    .setEnableFloatOutput(useFloatAudioOutput)
                    .setEnableAudioTrackPlaybackParams(if (isLegacyCarAudioHal) false else enableAudioTrackPlaybackParams)
                    .setAudioProcessors(arrayOf(audiophileDspProcessor))
                    .build()
            }
        }.apply {
            setEnableAudioFloatOutput(useFloatAudioOutput)
            // Автоматический откат с проблемного аппаратного OMX-декодера ГУ (Allwinner/Rockchip/MTK) на программный
            setEnableDecoderFallback(true)
        }

        val streamLoadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                if (BuildConfig.IS_CAR_EDITION) 15_000 else 30_000,
                if (BuildConfig.IS_CAR_EDITION) 45_000 else 120_000,
                1_500,
                3_000
            )
            .apply {
                if (BuildConfig.IS_CAR_EDITION) {
                    // Ограничиваем буфер в RAM до 4 МБ на автомобильных ГУ с малым объёмом памяти
                    setTargetBufferBytes(4 * 1024 * 1024)
                    setPrioritizeTimeOverSizeThresholds(false)
                } else {
                    setPrioritizeTimeOverSizeThresholds(true)
                }
            }
            .build()

        return ExoPlayer.Builder(this, renderersFactory)
            .setMediaSourceFactory(
                DefaultMediaSourceFactory(StreamCacheManager.buildCacheDataSourceFactory(this))
            )
            .setLoadControl(streamLoadControl)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .setUsage(C.USAGE_MEDIA)
                    .build(),
                false // Audio Focus управляется с учётом режима Навигатора (Ducking / Pause)
            )
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()
            .apply {
                // Gapless-воспроизведение между треками альбома
                pauseAtEndOfMediaItems = false
            }
    }

    private fun applyInitialAudioPreferences(player: ExoPlayer) {
        try {
            val prefs = getSharedPreferences("mp3_player_pro_prefs", Context.MODE_PRIVATE)
            val savedEqEnabled = prefs.getBoolean(GlobalEqualizerService.KEY_EQ_ENABLED, true)
            val savedEqPreset = prefs.getString(GlobalEqualizerService.KEY_EQ_PRESET, null)
                ?: if (BuildConfig.IS_CAR_EDITION) "Car Audio Punch (Для авто)" else "Harman Target 2024"
            val defaultPresetObj = EqualizerManager.PRESETS.firstOrNull { it.name == savedEqPreset }
            val savedBands = prefs.getString(GlobalEqualizerService.KEY_EQ_BANDS, null)
                ?.split(",")
                ?.mapNotNull { it.trim().toIntOrNull() }
                ?.takeIf { it.size == DspSessionConfig.BAND_COUNT }
                ?: defaultPresetObj?.bands
                ?: DspSessionConfig.DEFAULT_BANDS_DB
            val savedBass = prefs.getInt(GlobalEqualizerService.KEY_EQ_BASS, defaultPresetObj?.bassBoost ?: 35)
            val savedTreble = prefs.getInt(GlobalEqualizerService.KEY_EQ_TREBLE, defaultPresetObj?.treble ?: 35)
            val savedVirt = prefs.getInt(GlobalEqualizerService.KEY_EQ_VIRTUALIZER, defaultPresetObj?.virtualizer ?: 15)
            val savedPreamp = prefs.getFloat(GlobalEqualizerService.KEY_EQ_PREAMP, defaultPresetObj?.preampDb ?: 0.0f)

            applyDspConfig(
                DspSessionConfig(
                    isEqEnabled = savedEqEnabled,
                    isLimiterEnabled = true,
                    isParametricMode = false,
                    preampDb = savedPreamp,
                    bandsDb = savedBands,
                    bassBoostPercent = savedBass,
                    treblePercent = savedTreble,
                    crossfeedEnabled = savedVirt >= 25
                )
            )

            val savedSpeed = PlaybackSpeedPolicy.clampSpeed(prefs.getFloat("playbackSpeed", 1.0f))
            val savedSkipSilence = prefs.getBoolean("skipSilenceEnabled", false)
            player.setPlaybackSpeed(savedSpeed)
            player.skipSilenceEnabled = savedSkipSilence
        } catch (_: Throwable) {}
    }

    private fun applyDspConfig(rawConfig: DspSessionConfig) {
        val cfg = rawConfig.sanitized()
        audiophileDspProcessor.setEnabled(cfg.isEqEnabled)
        audiophileDspProcessor.setLimiterEnabled(cfg.isLimiterEnabled)
        audiophileDspProcessor.setParametricMode(cfg.isParametricMode)
        audiophileDspProcessor.setPreampDb(cfg.preampDb)
        audiophileDspProcessor.setAllBandsDb(cfg.bandsDb)
        audiophileDspProcessor.setAllBandsParametric(cfg.bandFreqsHz, cfg.bandQFactors)
        audiophileDspProcessor.setBassShelfFromPercent(cfg.bassBoostPercent)
        audiophileDspProcessor.setTrebleShelfFromPercent(cfg.treblePercent)
        audiophileDspProcessor.setCrossfeedEnabled(cfg.crossfeedEnabled)
    }

    private fun publishAudioSessionExtras(audioSessionId: Int) {
        if (audioSessionId == C.AUDIO_SESSION_ID_UNSET || audioSessionId <= 0) return
        val session = mediaSession ?: return
        try {
            val extras = Bundle().apply {
                putInt(MediaSessionContract.EXTRA_AUDIO_SESSION_ID, audioSessionId)
            }
            session.setSessionExtras(extras)
        } catch (_: Throwable) {}
    }

    private fun isInternalUiControllerRequest(): Boolean {
        val hints = mediaSession?.controllerForCurrentRequest?.connectionHints ?: return false
        return hints.getBoolean(MediaSessionContract.EXTRA_IS_INTERNAL_UI_CONTROLLER, false)
    }

    override fun onCreate() {
        super.onCreate()
        activeInstance = this
        createNotificationChannel()

        val notificationProvider = DefaultMediaNotificationProvider.Builder(this)
            .setChannelId(CHANNEL_ID)
            .setNotificationId(NOTIFICATION_ID)
            .build()
        val smallIconRes = if (BuildConfig.IS_CAR_EDITION || Build.VERSION.SDK_INT <= Build.VERSION_CODES.P) {
            android.R.drawable.ic_media_play
        } else {
            R.drawable.ic_launcher_foreground
        }
        notificationProvider.setSmallIcon(smallIconRes)
        setMediaNotificationProvider(notificationProvider)

        val basePlayer = createOwnedExoPlayer().also { player ->
            ownedExoPlayer = player
            applyInitialAudioPreferences(player)
            player.addListener(ownedPlayerListener)
        }

        val bridgedPlayer = object : ForwardingPlayer(basePlayer) {
            override fun getAvailableCommands(): Player.Commands {
                return super.getAvailableCommands()
                    .buildUpon()
                    .addAll(
                        Player.COMMAND_PLAY_PAUSE,
                        Player.COMMAND_PREPARE,
                        Player.COMMAND_STOP,
                        Player.COMMAND_SET_MEDIA_ITEM,
                        Player.COMMAND_CHANGE_MEDIA_ITEMS,
                        Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM,
                        Player.COMMAND_SEEK_TO_NEXT,
                        Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
                        Player.COMMAND_SEEK_TO_PREVIOUS,
                        Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
                        Player.COMMAND_SET_SPEED_AND_PITCH,
                        Player.COMMAND_SET_VOLUME,
                        Player.COMMAND_GET_VOLUME,
                        Player.COMMAND_GET_CURRENT_MEDIA_ITEM,
                        Player.COMMAND_GET_METADATA
                    )
                    .build()
            }

            override fun isCommandAvailable(command: Int): Boolean {
                return when (command) {
                    Player.COMMAND_PLAY_PAUSE,
                    Player.COMMAND_PREPARE,
                    Player.COMMAND_STOP,
                    Player.COMMAND_SET_MEDIA_ITEM,
                    Player.COMMAND_CHANGE_MEDIA_ITEMS,
                    Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM,
                    Player.COMMAND_SEEK_TO_NEXT,
                    Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
                    Player.COMMAND_SEEK_TO_PREVIOUS,
                    Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
                    Player.COMMAND_SET_SPEED_AND_PITCH,
                    Player.COMMAND_SET_VOLUME,
                    Player.COMMAND_GET_VOLUME,
                    Player.COMMAND_GET_CURRENT_MEDIA_ITEM,
                    Player.COMMAND_GET_METADATA -> true
                    else -> super.isCommandAvailable(command)
                }
            }

            override fun play() {
                val cb = mediaCallbacks
                if (MediaSessionContract.shouldDelegateToExternalCallbacks(isInternalUiControllerRequest(), cb != null)) {
                    cb?.onPlay()
                } else {
                    super.play()
                }
            }

            override fun pause() {
                val cb = mediaCallbacks
                if (MediaSessionContract.shouldDelegateToExternalCallbacks(isInternalUiControllerRequest(), cb != null)) {
                    cb?.onPause()
                } else {
                    super.pause()
                }
            }

            override fun seekToNext() {
                val cb = mediaCallbacks
                if (MediaSessionContract.shouldDelegateToExternalCallbacks(isInternalUiControllerRequest(), cb != null)) {
                    cb?.onNext()
                } else {
                    super.seekToNext()
                }
            }

            override fun seekToNextMediaItem() {
                val cb = mediaCallbacks
                if (MediaSessionContract.shouldDelegateToExternalCallbacks(isInternalUiControllerRequest(), cb != null)) {
                    cb?.onNext()
                } else {
                    super.seekToNextMediaItem()
                }
            }

            override fun seekToPrevious() {
                val cb = mediaCallbacks
                if (MediaSessionContract.shouldDelegateToExternalCallbacks(isInternalUiControllerRequest(), cb != null)) {
                    cb?.onPrev()
                } else {
                    super.seekToPrevious()
                }
            }

            override fun seekToPreviousMediaItem() {
                val cb = mediaCallbacks
                if (MediaSessionContract.shouldDelegateToExternalCallbacks(isInternalUiControllerRequest(), cb != null)) {
                    cb?.onPrev()
                } else {
                    super.seekToPreviousMediaItem()
                }
            }

            override fun setMediaItem(mediaItem: MediaItem) {
                val sid = mediaItem.mediaId.removePrefix(PREFIX_SONG).toLongOrNull()
                val cb = mediaCallbacks
                if (sid != null && MediaSessionContract.shouldDelegateToExternalCallbacks(isInternalUiControllerRequest(), cb != null)) {
                    cb?.onPlaySongFromAuto(sid, lastAutoContextType, lastAutoContextId)
                    return
                }
                super.setMediaItem(mediaItem)
            }

            override fun setMediaItems(mediaItems: MutableList<MediaItem>, resetPosition: Boolean) {
                val sid = mediaItems.firstOrNull()?.mediaId?.removePrefix(PREFIX_SONG)?.toLongOrNull()
                val cb = mediaCallbacks
                if (sid != null && MediaSessionContract.shouldDelegateToExternalCallbacks(isInternalUiControllerRequest(), cb != null)) {
                    cb?.onPlaySongFromAuto(sid, lastAutoContextType, lastAutoContextId)
                    return
                }
                super.setMediaItems(mediaItems, resetPosition)
            }

            override fun setMediaItems(mediaItems: MutableList<MediaItem>, startIndex: Int, startPositionMs: Long) {
                val target = mediaItems.getOrNull(startIndex.coerceAtLeast(0)) ?: mediaItems.firstOrNull()
                val sid = target?.mediaId?.removePrefix(PREFIX_SONG)?.toLongOrNull()
                val cb = mediaCallbacks
                if (sid != null && MediaSessionContract.shouldDelegateToExternalCallbacks(isInternalUiControllerRequest(), cb != null)) {
                    cb?.onPlaySongFromAuto(sid, lastAutoContextType, lastAutoContextId)
                    return
                }
                super.setMediaItems(mediaItems, startIndex, startPositionMs)
            }
        }

        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val sessionActivityIntent = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val closeButton = CommandButton.Builder()
            .setDisplayName("Закрыть")
            .setIconResId(android.R.drawable.ic_menu_close_clear_cancel)
            .setSessionCommand(SessionCommand(COMMAND_CLOSE_PLAYER, Bundle.EMPTY))
            .build()

        mediaSession = MediaLibrarySession.Builder(this, bridgedPlayer, MediaLibraryCallback())
            .setSessionActivity(sessionActivityIntent)
            .setCustomLayout(listOf(closeButton))
            .build()

        publishAudioSessionExtras(basePlayer.audioSessionId)

        // Сигнализируем координатору запуска ГУ, что MediaLibrarySession полностью установлена
        com.tohsoft.music.util.CarStartupCoordinator.markServiceMediaSessionReady()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession? {
        return mediaSession
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Немедленный синхронный перевод службы в Foreground на Android 8–15,
        // чтобы исключить ForegroundServiceDidNotStartInTimeException через ~10-30 секунд после startForegroundService()
        promoteToForegroundImmediately()

        when (intent?.action) {
            MediaSessionContract.ACTION_SERVICE_WIDGET_PLAY_PAUSE -> {
                val cb = mediaCallbacks
                if (cb != null) {
                    cb.onTogglePlayPause()
                } else {
                    ownedExoPlayer?.let { p ->
                        if (p.isPlaying) p.pause() else if (p.mediaItemCount > 0) p.play()
                    }
                }
                return START_STICKY
            }
            MediaSessionContract.ACTION_SERVICE_WIDGET_NEXT -> {
                val cb = mediaCallbacks
                if (cb != null) cb.onNext() else ownedExoPlayer?.seekToNextMediaItem()
                return START_STICKY
            }
            MediaSessionContract.ACTION_SERVICE_WIDGET_PREV -> {
                val cb = mediaCallbacks
                if (cb != null) cb.onPrev() else ownedExoPlayer?.seekToPreviousMediaItem()
                return START_STICKY
            }
        }

        return try {
            super.onStartCommand(intent, flags, startId)
        } catch (_: Throwable) {
            START_STICKY
        }
    }

    override fun onUpdateNotification(session: MediaSession, startInForegroundRequired: Boolean) {
        // На автомобильных ГУ с Android 9 (API 28) кастомный SystemUI часто падает при обновлении
        // тяжёлого Media3 MediaStyle-уведомления с CommandButton и DataSourceBitmapLoader.
        // Используем лёгкое безопасное foreground-уведомление вместо MediaStyle на Car/API<=28.
        if (BuildConfig.IS_CAR_EDITION || Build.VERSION.SDK_INT <= Build.VERSION_CODES.P) {
            promoteToForegroundImmediately()
            return
        }
        try {
            super.onUpdateNotification(session, startInForegroundRequired)
        } catch (_: Throwable) {
            promoteToForegroundImmediately()
        }
    }

    private fun promoteToForegroundImmediately() {
        createNotificationChannel()
        val player = ownedExoPlayer
        val meta = player?.currentMediaItem?.mediaMetadata
        val title = meta?.title?.toString()?.takeIf { it.isNotBlank() } ?: "MP3 Player Pro"
        val artist = meta?.artist?.toString()?.takeIf { it.isNotBlank() } ?: "Фоновое воспроизведение"
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val contentIntent = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val smallIconRes = if (BuildConfig.IS_CAR_EDITION || Build.VERSION.SDK_INT <= Build.VERSION_CODES.P) {
            android.R.drawable.ic_media_play
        } else {
            R.drawable.ic_launcher_foreground
        }
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(smallIconRes)
            .setContentTitle(title)
            .setContentText(artist)
            .setContentIntent(contentIntent)
            .setOngoing(player?.playWhenReady == true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .build()
        val fgsType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
        } else 0
        try {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, fgsType)
        } catch (_: Throwable) {
            try {
                startForeground(NOTIFICATION_ID, notification)
            } catch (_: Throwable) {}
        }
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        val player = ownedExoPlayer
        if (player == null || !player.playWhenReady || player.mediaItemCount == 0) {
            stopSelf()
        }
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        if (activeInstance === this) {
            activeInstance = null
        }
        mainHandler.removeCallbacksAndMessages(null)
        mediaSession?.run {
            release()
            mediaSession = null
        }
        ownedExoPlayer?.run {
            removeListener(ownedPlayerListener)
            release()
        }
        ownedExoPlayer = null
        super.onDestroy()
    }

    private fun shutdownFromNotification() {
        try {
            ownedExoPlayer?.pause()
            ownedExoPlayer?.stop()
        } catch (_: Exception) {}
        try {
            startService(
                Intent(this, DynamicIslandOverlayService::class.java).apply {
                    action = DynamicIslandOverlayService.ACTION_HIDE
                }
            )
        } catch (_: Exception) {}
        mediaCallbacks?.onCloseApp()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } else {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }
        stopSelf()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "MP3 Player Pro",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Управление воспроизведением, Android Auto, обложка и перемотка"
                setShowBadge(false)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }
            val nm = getSystemService(NotificationManager::class.java)
            nm?.createNotificationChannel(channel)
        }
    }

    private fun buildBrowsableItem(
        mediaId: String,
        title: String,
        subtitle: String? = null,
        mediaType: Int = MediaMetadata.MEDIA_TYPE_FOLDER_MIXED,
        artworkUri: Uri? = null
    ): MediaItem {
        val meta = MediaMetadata.Builder()
            .setTitle(title)
            .setSubtitle(subtitle)
            .setArtworkUri(artworkUri)
            .setIsBrowsable(true)
            .setIsPlayable(false)
            .setMediaType(mediaType)
            .build()
        return MediaItem.Builder()
            .setMediaId(mediaId)
            .setMediaMetadata(meta)
            .build()
    }

    private fun buildPlayableSongItem(song: Song): MediaItem {
        val artworkUri = song.coverUrl?.takeIf { it.isNotBlank() }?.let { runCatching { Uri.parse(it) }.getOrNull() }
            ?: song.albumArtUri
        val meta = MediaMetadata.Builder()
            .setTitle(song.title)
            .setArtist(song.artist)
            .setAlbumTitle(song.album)
            .setArtworkUri(artworkUri)
            .setIsBrowsable(false)
            .setIsPlayable(true)
            .setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC)
            .build()
        val cacheKey = StreamCacheManager.cacheKeyForSong(song)
        return MediaItem.Builder()
            .setMediaId(PREFIX_SONG + song.id)
            .setUri(song.contentUri)
            .apply {
                if (!cacheKey.isNullOrBlank()) {
                    setCustomCacheKey(cacheKey)
                }
            }
            .setMediaMetadata(meta)
            .build()
    }

    private fun paginate(items: List<MediaItem>, page: Int, pageSize: Int): ImmutableList<MediaItem> {
        if (items.isEmpty()) return ImmutableList.of()
        if (pageSize <= 0 || page < 0) return ImmutableList.copyOf(items)
        val from = (page * pageSize).coerceAtMost(items.size)
        val to = (from + pageSize).coerceAtMost(items.size)
        return ImmutableList.copyOf(items.subList(from, to))
    }

    private fun findAllKnownSongs(): List<Song> {
        val byId = LinkedHashMap<Long, Song>()
        cachedSongs.forEach { byId[it.id] = it }
        cachedAccounts.forEach { acc ->
            acc.tracks.forEach { t -> byId.putIfAbsent(t.id, t) }
        }
        return byId.values.toList()
    }

    private inner class MediaLibraryCallback : MediaLibrarySession.Callback {

        override fun onConnect(
            session: MediaSession,
            controller: MediaSession.ControllerInfo
        ): MediaSession.ConnectionResult {
            val sessionCommandsBuilder = MediaSession.ConnectionResult.DEFAULT_SESSION_AND_LIBRARY_COMMANDS
                .buildUpon()
            MediaSessionContract.ALL_CUSTOM_COMMAND_ACTIONS.forEach { action ->
                sessionCommandsBuilder.add(SessionCommand(action, Bundle.EMPTY))
            }
            return MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                .setAvailableSessionCommands(sessionCommandsBuilder.build())
                .build()
        }

        override fun onGetLibraryRoot(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            params: LibraryParams?
        ): ListenableFuture<LibraryResult<MediaItem>> {
            val rootExtras = Bundle().apply {
                putBoolean("android.media.browse.CONTENT_STYLE_SUPPORTED", true)
                putInt("android.media.browse.CONTENT_STYLE_BROWSABLE_HINT", 1)
                putInt("android.media.browse.CONTENT_STYLE_PLAYABLE_HINT", 1)
            }
            val rootItem = buildBrowsableItem(
                mediaId = ROOT_ID,
                title = "MP3 Player Pro",
                subtitle = "Медиатека",
                mediaType = MediaMetadata.MEDIA_TYPE_FOLDER_MIXED
            )
            val resultParams = LibraryParams.Builder().setExtras(rootExtras).build()
            return Futures.immediateFuture(LibraryResult.ofItem(rootItem, resultParams))
        }

        override fun onGetChildren(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            parentId: String,
            page: Int,
            pageSize: Int,
            params: LibraryParams?
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> {
            val children: List<MediaItem> = when {
                parentId == ROOT_ID -> {
                    val allKnown = findAllKnownSongs()
                    val yandexCount = allKnown.count { it.streamingProvider == "yandex" }
                    val playlistsTotal = cachedPlaylists.size + if (yandexCount > 0) 1 else 0
                    val albumsTotal = groupSongsByAlbum(allKnown).size
                    val genresTotal = groupSongsByGenre(allKnown).size
                    val foldersTotal = cachedSongs.map { it.folderName }.distinct().size
                    listOf(
                        buildBrowsableItem(
                            CAT_PLAYLISTS,
                            "Плейлисты",
                            "$playlistsTotal плейлистов",
                            MediaMetadata.MEDIA_TYPE_FOLDER_PLAYLISTS
                        ),
                        buildBrowsableItem(
                            CAT_SONGS,
                            "Все треки",
                            "${cachedSongs.size} треков",
                            MediaMetadata.MEDIA_TYPE_MUSIC
                        ),
                        buildBrowsableItem(
                            CAT_ALBUMS,
                            "Альбомы",
                            "$albumsTotal альбомов",
                            MediaMetadata.MEDIA_TYPE_FOLDER_ALBUMS
                        ),
                        buildBrowsableItem(
                            CAT_GENRES,
                            "Жанры",
                            "$genresTotal жанров",
                            MediaMetadata.MEDIA_TYPE_FOLDER_GENRES
                        ),
                        buildBrowsableItem(
                            CAT_FOLDERS,
                            "Папки",
                            "$foldersTotal папок",
                            MediaMetadata.MEDIA_TYPE_FOLDER_MIXED
                        ),
                        buildBrowsableItem(
                            CAT_ACCOUNTS,
                            "Аккаунты",
                            "${cachedAccounts.size + 1} источников",
                            MediaMetadata.MEDIA_TYPE_FOLDER_MIXED
                        )
                    )
                }

                parentId == CAT_PLAYLISTS -> {
                    val items = mutableListOf<MediaItem>()
                    val yandexTracks = findAllKnownSongs().filter { it.streamingProvider == "yandex" }
                    if (yandexTracks.isNotEmpty()) {
                        items.add(
                            buildBrowsableItem(
                                PREFIX_PLAYLIST_YANDEX,
                                "Яндекс: Мне нравится",
                                "${yandexTracks.size} треков",
                                MediaMetadata.MEDIA_TYPE_PLAYLIST
                            )
                        )
                    }
                    cachedPlaylists.forEach { pl ->
                        items.add(
                            buildBrowsableItem(
                                PREFIX_PLAYLIST + pl.id,
                                pl.name,
                                "${pl.songIds.size} треков",
                                MediaMetadata.MEDIA_TYPE_PLAYLIST
                            )
                        )
                    }
                    items
                }

                parentId == CAT_SONGS -> {
                    lastAutoContextType = "songs"
                    lastAutoContextId = null
                    cachedSongs.map { buildPlayableSongItem(it) }
                }

                parentId == CAT_ALBUMS -> {
                    groupSongsByAlbum(findAllKnownSongs()).map { (albumName, list) ->
                        val artistLabel = list.firstOrNull()?.artist?.takeIf { it.isNotBlank() }
                        val subtitle = if (artistLabel != null) "$artistLabel · ${list.size} треков" else "${list.size} треков"
                        val coverUri = list.firstNotNullOfOrNull { s ->
                            s.coverUrl?.takeIf { it.isNotBlank() }?.let { runCatching { Uri.parse(it) }.getOrNull() }
                                ?: s.albumArtUri
                        }
                        buildBrowsableItem(
                            mediaId = PREFIX_ALBUM + albumName,
                            title = albumName,
                            subtitle = subtitle,
                            mediaType = MediaMetadata.MEDIA_TYPE_ALBUM,
                            artworkUri = coverUri
                        )
                    }
                }

                parentId == CAT_GENRES -> {
                    groupSongsByGenre(findAllKnownSongs()).map { (genreName, list) ->
                        buildBrowsableItem(
                            mediaId = PREFIX_GENRE + genreName,
                            title = genreName,
                            subtitle = "${list.size} треков",
                            mediaType = MediaMetadata.MEDIA_TYPE_GENRE
                        )
                    }
                }

                parentId == CAT_FOLDERS -> {
                    cachedSongs
                        .groupBy { it.folderName }
                        .entries
                        .sortedBy { it.key.lowercase() }
                        .map { (folderName, list) ->
                            buildBrowsableItem(
                                PREFIX_FOLDER + folderName,
                                folderName,
                                "${list.size} треков",
                                MediaMetadata.MEDIA_TYPE_FOLDER_MIXED
                            )
                        }
                }

                parentId == CAT_ACCOUNTS -> {
                    val items = mutableListOf<MediaItem>()
                    val localCount = cachedSongs.count { it.streamingProvider.isNullOrBlank() }
                    items.add(
                        buildBrowsableItem(
                            PREFIX_ACCOUNT + ACCOUNT_LOCAL,
                            "Локальные / USB",
                            "$localCount треков",
                            MediaMetadata.MEDIA_TYPE_FOLDER_MIXED
                        )
                    )
                    cachedAccounts.forEach { acc ->
                        items.add(
                            buildBrowsableItem(
                                PREFIX_ACCOUNT + acc.id,
                                acc.displayName,
                                "${acc.tracks.size} треков",
                                MediaMetadata.MEDIA_TYPE_FOLDER_MIXED
                            )
                        )
                    }
                    items
                }

                parentId == PREFIX_PLAYLIST_YANDEX -> {
                    lastAutoContextType = "playlist"
                    lastAutoContextId = "yandex_liked"
                    findAllKnownSongs()
                        .filter { it.streamingProvider == "yandex" }
                        .map { buildPlayableSongItem(it) }
                }

                parentId.startsWith(PREFIX_PLAYLIST) -> {
                    val plId = parentId.removePrefix(PREFIX_PLAYLIST)
                    lastAutoContextType = "playlist"
                    lastAutoContextId = plId
                    val pl = cachedPlaylists.firstOrNull { it.id == plId }
                    val byId = findAllKnownSongs().associateBy { it.id }
                    pl?.songIds?.mapNotNull { byId[it] }?.map { buildPlayableSongItem(it) } ?: emptyList()
                }

                parentId.startsWith(PREFIX_ALBUM) -> {
                    val albumName = parentId.removePrefix(PREFIX_ALBUM)
                    lastAutoContextType = "album"
                    lastAutoContextId = albumName
                    findAllKnownSongs()
                        .filter { normalizeAlbumName(it.album) == albumName }
                        .map { buildPlayableSongItem(it) }
                }

                parentId.startsWith(PREFIX_GENRE) -> {
                    val genreName = parentId.removePrefix(PREFIX_GENRE)
                    lastAutoContextType = "genre"
                    lastAutoContextId = genreName
                    findAllKnownSongs()
                        .filter { normalizeGenreName(it.genre) == genreName }
                        .map { buildPlayableSongItem(it) }
                }

                parentId.startsWith(PREFIX_FOLDER) -> {
                    val folderName = parentId.removePrefix(PREFIX_FOLDER)
                    lastAutoContextType = "folder"
                    lastAutoContextId = folderName
                    cachedSongs
                        .filter { it.folderName == folderName }
                        .map { buildPlayableSongItem(it) }
                }

                parentId.startsWith(PREFIX_ACCOUNT) -> {
                    val accId = parentId.removePrefix(PREFIX_ACCOUNT)
                    lastAutoContextType = "account"
                    lastAutoContextId = accId
                    if (accId == ACCOUNT_LOCAL) {
                        cachedSongs
                            .filter { it.streamingProvider.isNullOrBlank() }
                            .map { buildPlayableSongItem(it) }
                    } else {
                        val acc = cachedAccounts.firstOrNull { it.id == accId }
                        acc?.tracks?.map { buildPlayableSongItem(it) } ?: emptyList()
                    }
                }

                else -> emptyList()
            }

            return Futures.immediateFuture(
                LibraryResult.ofItemList(paginate(children, page, pageSize), params)
            )
        }

        override fun onGetItem(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            mediaId: String
        ): ListenableFuture<LibraryResult<MediaItem>> {
            val browsable: MediaItem? = when {
                mediaId == ROOT_ID -> buildBrowsableItem(ROOT_ID, "MP3 Player Pro")
                mediaId == CAT_PLAYLISTS -> buildBrowsableItem(CAT_PLAYLISTS, "Плейлисты", mediaType = MediaMetadata.MEDIA_TYPE_FOLDER_PLAYLISTS)
                mediaId == CAT_SONGS -> buildBrowsableItem(CAT_SONGS, "Все треки", mediaType = MediaMetadata.MEDIA_TYPE_FOLDER_MIXED)
                mediaId == CAT_ALBUMS -> buildBrowsableItem(CAT_ALBUMS, "Альбомы", mediaType = MediaMetadata.MEDIA_TYPE_FOLDER_ALBUMS)
                mediaId == CAT_GENRES -> buildBrowsableItem(CAT_GENRES, "Жанры", mediaType = MediaMetadata.MEDIA_TYPE_FOLDER_GENRES)
                mediaId == CAT_FOLDERS -> buildBrowsableItem(CAT_FOLDERS, "Папки", mediaType = MediaMetadata.MEDIA_TYPE_FOLDER_MIXED)
                mediaId == CAT_ACCOUNTS -> buildBrowsableItem(CAT_ACCOUNTS, "Аккаунты", mediaType = MediaMetadata.MEDIA_TYPE_FOLDER_MIXED)
                mediaId == PREFIX_PLAYLIST_YANDEX -> buildBrowsableItem(PREFIX_PLAYLIST_YANDEX, "Яндекс: Мне нравится", mediaType = MediaMetadata.MEDIA_TYPE_PLAYLIST)
                mediaId.startsWith(PREFIX_PLAYLIST) -> {
                    val plId = mediaId.removePrefix(PREFIX_PLAYLIST)
                    cachedPlaylists.firstOrNull { it.id == plId }?.let {
                        buildBrowsableItem(mediaId, it.name, "${it.songIds.size} треков", MediaMetadata.MEDIA_TYPE_PLAYLIST)
                    }
                }
                mediaId.startsWith(PREFIX_ALBUM) -> {
                    val albumName = mediaId.removePrefix(PREFIX_ALBUM)
                    buildBrowsableItem(mediaId, albumName, mediaType = MediaMetadata.MEDIA_TYPE_ALBUM)
                }
                mediaId.startsWith(PREFIX_GENRE) -> {
                    val genreName = mediaId.removePrefix(PREFIX_GENRE)
                    buildBrowsableItem(mediaId, genreName, mediaType = MediaMetadata.MEDIA_TYPE_GENRE)
                }
                mediaId.startsWith(PREFIX_FOLDER) -> {
                    val folderName = mediaId.removePrefix(PREFIX_FOLDER)
                    buildBrowsableItem(mediaId, folderName, mediaType = MediaMetadata.MEDIA_TYPE_FOLDER_MIXED)
                }
                mediaId.startsWith(PREFIX_ACCOUNT) -> {
                    val accId = mediaId.removePrefix(PREFIX_ACCOUNT)
                    if (accId == ACCOUNT_LOCAL) {
                        buildBrowsableItem(mediaId, "Локальные / USB", mediaType = MediaMetadata.MEDIA_TYPE_FOLDER_MIXED)
                    } else {
                        cachedAccounts.firstOrNull { it.id == accId }?.let {
                            buildBrowsableItem(mediaId, it.displayName, "${it.tracks.size} треков", MediaMetadata.MEDIA_TYPE_FOLDER_MIXED)
                        }
                    }
                }
                else -> null
            }
            if (browsable != null) {
                return Futures.immediateFuture(LibraryResult.ofItem(browsable, null))
            }
            val sid = mediaId.removePrefix(PREFIX_SONG).toLongOrNull()
            if (sid != null) {
                val song = findAllKnownSongs().firstOrNull { it.id == sid }
                if (song != null) {
                    return Futures.immediateFuture(LibraryResult.ofItem(buildPlayableSongItem(song), null))
                }
            }
            return Futures.immediateFuture(LibraryResult.ofError(LibraryResult.RESULT_ERROR_BAD_VALUE))
        }

        override fun onSearch(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            query: String,
            params: LibraryParams?
        ): ListenableFuture<LibraryResult<Void>> {
            val q = query.trim()
            val count = if (q.isBlank()) {
                0
            } else {
                findAllKnownSongs().count {
                    it.title.contains(q, ignoreCase = true) ||
                        it.artist.contains(q, ignoreCase = true) ||
                        it.album.contains(q, ignoreCase = true) ||
                        it.genre.contains(q, ignoreCase = true)
                }
            }
            session.notifySearchResultChanged(browser, query, count, params)
            return Futures.immediateFuture(LibraryResult.ofVoid(params))
        }

        override fun onGetSearchResult(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            query: String,
            page: Int,
            pageSize: Int,
            params: LibraryParams?
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> {
            val q = query.trim()
            val matches = if (q.isBlank()) {
                emptyList()
            } else {
                findAllKnownSongs()
                    .filter {
                        it.title.contains(q, ignoreCase = true) ||
                            it.artist.contains(q, ignoreCase = true) ||
                            it.album.contains(q, ignoreCase = true) ||
                            it.genre.contains(q, ignoreCase = true)
                    }
                    .map { buildPlayableSongItem(it) }
            }
            return Futures.immediateFuture(
                LibraryResult.ofItemList(paginate(matches, page, pageSize), params)
            )
        }

        override fun onAddMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: MutableList<MediaItem>
        ): ListenableFuture<MutableList<MediaItem>> {
            val allById = findAllKnownSongs().associateBy { it.id }
            val resolved = mediaItems.map { item ->
                val sid = item.mediaId.removePrefix(PREFIX_SONG).toLongOrNull()
                val song = sid?.let { allById[it] }
                val reqUri = item.requestMetadata.mediaUri
                val localUri = item.localConfiguration?.uri
                val effectiveUri = when {
                    MediaSessionContract.shouldPreserveResolvedUri(reqUri?.toString()) -> reqUri
                    MediaSessionContract.shouldPreserveResolvedUri(localUri?.toString()) -> localUri
                    else -> null
                }
                if (effectiveUri != null) {
                    val reqCacheKey = item.requestMetadata.extras?.getString(MediaSessionContract.EXTRA_CUSTOM_CACHE_KEY)
                        ?.takeIf { it.isNotBlank() }
                        ?: item.localConfiguration?.customCacheKey?.takeIf { it.isNotBlank() }
                        ?: song?.let { StreamCacheManager.cacheKeyForSong(it) }
                    val meta = if (!item.mediaMetadata.title.isNullOrBlank()) {
                        item.mediaMetadata
                    } else if (song != null) {
                        buildPlayableSongItem(song).mediaMetadata
                    } else {
                        item.mediaMetadata
                    }
                    MediaItem.Builder()
                        .setMediaId(item.mediaId)
                        .setUri(effectiveUri)
                        .apply {
                            if (!reqCacheKey.isNullOrBlank()) {
                                setCustomCacheKey(reqCacheKey)
                            }
                        }
                        .setRequestMetadata(item.requestMetadata)
                        .setMediaMetadata(meta)
                        .build()
                } else if (song != null) {
                    buildPlayableSongItem(song)
                } else {
                    item
                }
            }.toMutableList()
            return Futures.immediateFuture(resolved)
        }

        override fun onCustomCommand(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            customCommand: SessionCommand,
            args: Bundle
        ): ListenableFuture<SessionResult> {
            return when (customCommand.customAction) {
                MediaSessionContract.COMMAND_CLOSE_PLAYER -> {
                    shutdownFromNotification()
                    Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                }
                MediaSessionContract.COMMAND_APPLY_DSP_CONFIG -> {
                    applyDspConfig(DspSessionConfig.fromBundle(args))
                    Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                }
                MediaSessionContract.COMMAND_SET_SKIP_SILENCE -> {
                    val enabled = args.getBoolean(MediaSessionContract.EXTRA_SKIP_SILENCE_ENABLED, false)
                    try {
                        ownedExoPlayer?.skipSilenceEnabled = enabled
                    } catch (_: Throwable) {}
                    Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                }
                MediaSessionContract.COMMAND_GET_AUDIO_SESSION_ID -> {
                    val sessionId = ownedExoPlayer?.audioSessionId ?: C.AUDIO_SESSION_ID_UNSET
                    val extras = Bundle().apply {
                        putInt(MediaSessionContract.EXTRA_AUDIO_SESSION_ID, sessionId)
                    }
                    Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS, extras))
                }
                else -> super.onCustomCommand(session, controller, customCommand, args)
            }
        }

        override fun onMediaButtonEvent(
            session: MediaSession,
            controllerInfo: MediaSession.ControllerInfo,
            intent: Intent
        ): Boolean {
            if (Intent.ACTION_MEDIA_BUTTON == intent.action) {
                val keyEvent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(Intent.EXTRA_KEY_EVENT, KeyEvent::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(Intent.EXTRA_KEY_EVENT)
                }
                if (keyEvent != null && keyEvent.action == KeyEvent.ACTION_DOWN) {
                    when (keyEvent.keyCode) {
                        KeyEvent.KEYCODE_MEDIA_NEXT -> {
                            val cb = mediaCallbacks
                            if (cb != null) cb.onNext() else ownedExoPlayer?.seekToNextMediaItem()
                            return true
                        }
                        KeyEvent.KEYCODE_MEDIA_PREVIOUS -> {
                            val cb = mediaCallbacks
                            if (cb != null) cb.onPrev() else ownedExoPlayer?.seekToPreviousMediaItem()
                            return true
                        }
                        KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> {
                            val cb = mediaCallbacks
                            if (cb != null) {
                                cb.onTogglePlayPause()
                            } else {
                                ownedExoPlayer?.let { p ->
                                    if (p.isPlaying) p.pause() else if (p.mediaItemCount > 0) p.play()
                                }
                            }
                            return true
                        }
                        KeyEvent.KEYCODE_MEDIA_PLAY -> {
                            val cb = mediaCallbacks
                            if (cb != null) cb.onPlay() else ownedExoPlayer?.play()
                            return true
                        }
                        KeyEvent.KEYCODE_MEDIA_PAUSE -> {
                            val cb = mediaCallbacks
                            if (cb != null) cb.onPause() else ownedExoPlayer?.pause()
                            return true
                        }
                        KeyEvent.KEYCODE_MEDIA_STOP -> {
                            val cb = mediaCallbacks
                            if (cb != null) cb.onPause() else ownedExoPlayer?.pause()
                            return true
                        }
                    }
                }
            }
            return super.onMediaButtonEvent(session, controllerInfo, intent)
        }
    }
}
