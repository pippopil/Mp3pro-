package com.tohsoft.music.viewmodel

import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.media.AudioAttributes as AndroidAudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.audiofx.AudioEffect
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import com.tohsoft.music.audio.BluetoothAudioDeviceInfo
import com.tohsoft.music.audio.BluetoothAudioManager
import com.tohsoft.music.audio.EqualizerManager
import com.tohsoft.music.audio.StreamCacheManager
import com.tohsoft.music.data.CoverArtRepository
import com.tohsoft.music.data.backup.SettingsBackupManager
import com.tohsoft.music.data.db.TrackDatabase
import com.tohsoft.music.data.model.Song
import com.tohsoft.music.data.repository.MusicRepository
import com.tohsoft.music.data.scanner.StorageScanner
import com.tohsoft.music.data.streaming.StreamingAccount
import com.tohsoft.music.data.streaming.StreamingAccountRepository
import com.tohsoft.music.data.streaming.StreamingProvider
import com.tohsoft.music.data.update.AppUpdateInfo
import com.tohsoft.music.data.update.AppUpdateManager
import com.tohsoft.music.data.yandex.YandexMusicRepository
import com.tohsoft.music.BuildConfig
import com.tohsoft.music.service.DspSessionConfig
import com.tohsoft.music.service.DynamicIslandOverlayService
import com.tohsoft.music.service.GlobalEqualizerService
import com.tohsoft.music.service.MediaNotificationService
import com.tohsoft.music.service.MediaSessionContract
import com.tohsoft.music.ui.components.CoverStyle
import com.tohsoft.music.util.CrashLogger
import java.io.File
import java.io.FileOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Request

enum class TrackSortMode(val label: String) {
    TITLE_ASC("По названию (А-Я)"),
    ARTIST("По артисту"),
    ALBUM("По альбому"),
    FOLDER("По папкам"),
    DURATION("По длительности"),
    MOST_PLAYED("По популярности")
}

data class PlayerUiState(
    val songs: List<Song> = emptyList(),
    val filteredSongs: List<Song> = emptyList(),
    val playbackQueue: List<Song> = emptyList(),
    val playbackQueueTitle: String = "Все треки",
    val currentSong: Song? = null,
    val isPlaying: Boolean = false,
    val currentPositionMs: Long = 0,
    val durationMs: Long = 0,
    val isShuffle: Boolean = false,
    val repeatMode: RepeatMode = RepeatMode.ALL,
    val sleepTimerMinutesLeft: Int? = null,
    val sleepTimerSecondsLeft: Int? = null,
    val sleepTimerEndOfTrack: Boolean = false,
    val searchQuery: String = "",
    val activeTab: Int = 0, // 0 = ПЕСНИ, 1 = ПАПКИ, 2 = ПЛЕЙЛИСТЫ, 3 = НАСТРОЙКИ
    val selectedFolder: String? = null,
    val userPlaylists: List<com.tohsoft.music.data.model.UserPlaylist> = emptyList(),
    val selectedPlaylistId: String? = null,
    val isCreatePlaylistOpen: Boolean = false,
    val isAddToPlaylistOpen: Boolean = false,
    val songToAddToPlaylist: Song? = null,
    val pendingSongForNewPlaylist: Song? = null,
    val isFullPlayerOpen: Boolean = false,
    val isQueueDrawerOpen: Boolean = false,
    val isLyricsViewOpen: Boolean = false,
    val lyricsLines: List<com.tohsoft.music.util.LyricLine> = emptyList(),
    val isLyricsSynced: Boolean = false,
    val lyricsSourceLabel: String = "",
    val isLoadingLyrics: Boolean = false,
    val lyricsRawText: String = "",
    val currentTheme: String = "cosmic",
    val isSongMenuOpen: Boolean = false,
    val selectedSongForMenu: Song? = null,
    val isSleepTimerDialogOpen: Boolean = false,
    val isHideTabsDialogOpen: Boolean = false,
    val isPropertiesDialogOpen: Boolean = false,
    val isThemePickerOpen: Boolean = false,
    val isWallpaperPickerOpen: Boolean = false,
    val isBlacklistFoldersDialogOpen: Boolean = false,
    val isLanguageDialogOpen: Boolean = false,
    val isSmartShareDialogOpen: Boolean = false,
    val blacklistedFolders: Set<String> = setOf("WhatsApp Audio", "Voice Notes", "Notifications"),
    val visibleTabs: Set<String> = setOf("Песни", "Настройки"),
    val currentLanguage: String = "Русский (Россия)",
    val isScanningStorage: Boolean = false,
    val statusToastMessage: String? = null,
    val rememberPlayback: Boolean = true,
    val songToDelete: Song? = null,
    val isDeleteDialogOpen: Boolean = false,
    val lockScreenPlayer: Boolean = false,
    val fadeInOut: Boolean = false,
    val shakeToSkip: Boolean = false,
    val gridAlbumView: Boolean = false,
    val hideShortSongs: Boolean = false,
    val isLoading: Boolean = true,
    // Equalizer & Audio FX State (Poweramp Pro Dual-Mode)
    val isEqualizerOpen: Boolean = false,
    val isEqEnabled: Boolean = true,
    val isParametricMode: Boolean = false,
    val isAutoEqEnabled: Boolean = false,
    val eqPreampDb: Float = 0.0f,
    val isLimiterEnabled: Boolean = true,
    val trebleLevel: Int = 35,
    val activeEqPreset: String = "Harman Target 2024",
    val eqBands: List<Int> = listOf(0, 0, 0, 0, 0, 0, 0, 0, 0, 0),
    val eqBandFreqsHz: List<Int> = listOf(31, 63, 125, 250, 500, 1000, 2000, 4000, 8000, 16000),
    val eqBandQFactors: List<Float> = listOf(0.70f, 1.41f, 1.41f, 1.41f, 1.41f, 1.41f, 1.41f, 1.41f, 1.41f, 0.70f),
    val bassBoost: Int = com.tohsoft.music.util.EqBassPolicy.DEFAULT_BASS_PERCENT,
    val virtualizer: Int = 15,
    val loudnessGain: Int = 0,
    val reverbPreset: Short = 0,
    val audioSessionId: Int = 0,
    val isGlobalEqForExternalEnabled: Boolean = false,
    val globalEqServiceRunning: Boolean = false,
    val globalEqStatusText: String = "Глобальный микс (Session 0)",
    val detectedExternalEqName: String? = null,
    val isExternalEqSafeModeEnabled: Boolean = BuildConfig.CAR_AUDIO_BYPASS_DEFAULT || true,
    val isExternalEqSafeModeActive: Boolean = BuildConfig.CAR_AUDIO_BYPASS_DEFAULT,
    val isCarAudioInterceptorSupported: Boolean = BuildConfig.ENABLE_CAR_AUDIO_INTERCEPTOR,
    val isLegacyAndroidHeadUnit: Boolean = com.tohsoft.music.audio.FlavorAudioSessionPolicy.isLegacyHeadUnitApi(),
    val isManifestAudioReceiverSuppressed: Boolean = BuildConfig.CAR_AUDIO_BYPASS_DEFAULT && com.tohsoft.music.audio.FlavorAudioSessionPolicy.shouldSuppressManifestReceiverWhenBypassed(),
    val carAudioInterceptedCount: Int = 0,
    val carAudioLastInterceptedPackage: String? = null,
    // Visual Cover Art & Online Integration State
    val coverStyle: CoverStyle = CoverStyle.VINYL_RECORD,
    val isYandexModalOpen: Boolean = false,
    val isYandexSyncing: Boolean = false,
    val yandexSyncProgress: Int = 0,
    val yandexSyncStatus: String = "",
    val yandexUserPlaylists: List<com.tohsoft.music.data.yandex.YandexPlaylistSummary> = emptyList(),
    val isLoadingYandexPlaylists: Boolean = false,
    val isDownloadingYandexPlaylist: Boolean = false,
    val yandexPlaylistDownloadProgress: Int = 0,
    val yandexPlaylistDownloadStatus: String = "",
    val isSearchingCover: Boolean = false,
    val coverSearchMessage: String = "",
    val activeGenreFilter: String = "Все",
    val activeTagFilter: String = "",
    val availableTags: List<String> = emptyList(),
    val sortMode: TrackSortMode = TrackSortMode.TITLE_ASC,
    val isOnlineSearchOpen: Boolean = false,
    val onlineSearchQuery: String = "",
    val isSearchingOnline: Boolean = false,
    val onlineSearchResults: List<CoverArtRepository.OnlineMusicTrack> = emptyList(),
    val onlineSearchError: String? = null,
    val onlineDownloadProgress: Int = 0,
    val onlineDownloadMessage: String = "",
    // StorageScanner UI Bridge & Permission State
    val isStorageScannerOpen: Boolean = false,
    val storageHasAudioPermission: Boolean = false,
    val storageHasAllFilesPermission: Boolean = false,
    val lastScanSyncedCount: Int = 0,
    val lastScanDirectories: List<String> = emptyList(),
    // Free Multi-Provider Streaming Accounts (Audius, Spotify, Yandex, SoundCloud, VK)
    val isAccountsModalOpen: Boolean = false,
    val isConnectingAccount: Boolean = false,
    val accountConnectStatus: String = "",
    val streamingAccounts: List<StreamingAccount> = emptyList(),
    val activeAccountId: String? = null,
    // Car Navigator Audio Focus ("duck" = приглушать, "pause" = ставить на паузу с автопродолжением)
    val navAudioFocusMode: String = "duck",
    // Smart Disk Cache for Streaming (Car: 16–128 MB anti-brick, Standard: 512–2048 MB)
    val streamCacheLimitMb: Int = StreamCacheManager.DEFAULT_LIMIT_MB,
    val streamCacheUsedMb: Int = 0,
    val totalCacheUsedMb: Int = 0,
    val availableStorageMb: Long = -1L,
    // In-App Update via GitHub Releases
    val isCheckingUpdate: Boolean = false,
    val availableUpdate: AppUpdateInfo? = null,
    val isDownloadingUpdate: Boolean = false,
    val updateDownloadProgress: Int = 0,
    val updateStatusText: String = "",
    val pendingInstallApkPath: String? = null,
    // Crash Logs in Download/
    val crashLogSummary: String = "",
    // Выборочное скачивание отдельных треков Яндекс Музыки в MP3
    val downloadingSongIds: Set<Long> = emptySet(),
    val downloadProgressBySongId: Map<Long, Int> = emptyMap(),
    // Вывод звука на Яндекс Станцию и Bluetooth-колонки
    val isBluetoothDialogOpen: Boolean = false,
    val activeAudioOutputLabel: String = "Динамик устройства",
    val isBluetoothOutputActive: Boolean = false,
    val isYandexStationOutputActive: Boolean = false,
    val isBluetoothEnabled: Boolean = false,
    val hasBluetoothPermission: Boolean = true,
    val pairedBluetoothDevices: List<BluetoothAudioDeviceInfo> = emptyList(),
    val isConnectingBluetooth: Boolean = false,
    val savedBluetoothEqPreset: String? = null,
    // Скорость воспроизведения (подкасты/аудиокниги 0.5x–2.5x) и пропуск тишины
    val playbackSpeed: Float = 1.0f,
    val skipSilenceEnabled: Boolean = false
)

enum class RepeatMode {
    NONE, ALL, ONE
}

class MusicPlayerViewModel(application: Application) : AndroidViewModel(application) {

    companion object {
        private val DEFAULT_BAND_FREQS_HZ = listOf(31, 63, 125, 250, 500, 1000, 2000, 4000, 8000, 16000)
        private val DEFAULT_BAND_Q_FACTORS = listOf(0.70f, 1.41f, 1.41f, 1.41f, 1.41f, 1.41f, 1.41f, 1.41f, 1.41f, 0.70f)
        private val IO_EXCEPTION_REGEX = Regex("\\b(IOException|SocketTimeoutException|ConnectException|UnknownHostException|EOFException)\\b", RegexOption.IGNORE_CASE)
        private val HTTP_5XX_REGEX = Regex("\\bHTTP\\s*5\\d\\d\\b", RegexOption.IGNORE_CASE)

        fun isLikelyNetworkError(errorCode: Int?, reason: String): Boolean {
            if (errorCode != null && errorCode in 2000..2999) return true
            if (reason.isBlank()) return false
            return reason.contains("Unable to resolve host", ignoreCase = true) ||
                reason.contains("timeout", ignoreCase = true) ||
                reason.contains("timed out", ignoreCase = true) ||
                reason.contains("connect", ignoreCase = true) ||
                reason.contains("network", ignoreCase = true) ||
                reason.contains("socket", ignoreCase = true) ||
                reason.contains("no route", ignoreCase = true) ||
                reason.contains("сети", ignoreCase = true) ||
                reason.contains("интернет", ignoreCase = true) ||
                IO_EXCEPTION_REGEX.containsMatchIn(reason) ||
                HTTP_5XX_REGEX.containsMatchIn(reason)
        }
    }

    private val snapshotIoScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.IO)
    private val prefs: SharedPreferences = application.getSharedPreferences("mp3_player_pro_prefs", Context.MODE_PRIVATE)
    // Ленивая инициализация тяжёлых репозиториев, SQLite и Tink EncryptedSharedPreferences,
    // чтобы конструктор ViewModel не блокировал Main Thread на ГУ до установления MediaSession
    private val repository by lazy(LazyThreadSafetyMode.SYNCHRONIZED) { MusicRepository(application) }
    private val trackDatabase by lazy(LazyThreadSafetyMode.SYNCHRONIZED) { TrackDatabase(application) }
    private val streamingAccountRepo by lazy(LazyThreadSafetyMode.SYNCHRONIZED) { StreamingAccountRepository(application) }
    private val coverArtRepository by lazy(LazyThreadSafetyMode.SYNCHRONIZED) { CoverArtRepository(application) }
    private val yandexRepository by lazy(LazyThreadSafetyMode.SYNCHRONIZED) { YandexMusicRepository() }
    private val appUpdateManager by lazy(LazyThreadSafetyMode.SYNCHRONIZED) { AppUpdateManager() }
    private val yandexSecurePrefs by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        com.tohsoft.music.data.security.SecureTokenStorage.getEncryptedPrefs(
            application,
            "mp3pro_yandex_secure_token"
        )
    }
    private var streamResolveJob: Job? = null
    private var prefetchJob: Job? = null
    private var loadSongsJob: Job? = null
    private var lastSkipDirection: Int = 1
    private var consecutiveStreamSkipCount: Int = 0
    private val onlineStreamSchemes = setOf("yandex", "vk", "soundcloud", "streamquery", "http", "https")
    private val settingsBackupManager by lazy(LazyThreadSafetyMode.SYNCHRONIZED) { SettingsBackupManager(application) }

    // Стандартный клиент Media3 MediaController, подключаемый к MediaNotificationService (MediaLibraryService)
    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var mediaController: MediaController? = null
    private val pendingControllerActions = ArrayDeque<(MediaController) -> Unit>()
    private var currentAudioSessionId: Int = C.AUDIO_SESSION_ID_UNSET
    @Volatile private var isViewModelCleared: Boolean = false

    private val isPlayerPlayingNow: Boolean
        get() = mediaController?.isPlaying == true

    private val currentPlayerState: Int
        get() = mediaController?.playbackState ?: Player.STATE_IDLE

    private val currentPlayerPositionMs: Long
        get() = mediaController?.currentPosition?.coerceAtLeast(0L)
            ?: _uiState.value.currentPositionMs.coerceAtLeast(0L)

    private val currentPlayerDurationMs: Long
        get() = mediaController?.duration?.coerceAtLeast(0L)
            ?: _uiState.value.durationMs.coerceAtLeast(0L)

    private val currentPlayerVolume: Float
        get() = mediaController?.volume ?: originalExoVolume

    // Явное управление Audio Focus для голосовых подсказок навигатора (приглушение / пауза)
    private val audioManager = application.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private var audioFocusRequest: AudioFocusRequest? = null
    private var hasAudioFocus: Boolean = false
    private var pausedByAudioFocus: Boolean = false
    private var isDuckedByNavigator: Boolean = false

    private val audioFocusListener = AudioManager.OnAudioFocusChangeListener { focusChange ->
        when (focusChange) {
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                val mode = _uiState.value.navAudioFocusMode
                if (mode == "pause") {
                    if (isPlayerPlayingNow) {
                        pausedByAudioFocus = true
                        withController { it.pause() }
                    }
                } else {
                    isDuckedByNavigator = true
                    withController { it.volume = 0.22f }
                }
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                if (isPlayerPlayingNow) {
                    pausedByAudioFocus = true
                    withController { it.pause() }
                }
            }
            AudioManager.AUDIOFOCUS_GAIN -> {
                hasAudioFocus = true
                if (isDuckedByNavigator) {
                    isDuckedByNavigator = false
                    withController { it.volume = 1.0f }
                }
                if (pausedByAudioFocus) {
                    pausedByAudioFocus = false
                    withController {
                        it.volume = 1.0f
                        it.play()
                    }
                }
            }
            AudioManager.AUDIOFOCUS_LOSS -> {
                hasAudioFocus = false
                pausedByAudioFocus = false
                isDuckedByNavigator = false
                withController(enqueueIfDisconnected = false) { it.pause() }
            }
        }
    }

    private fun requestNavigatorAwareAudioFocus(): Boolean {
        return try {
            val result = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val attrs = AndroidAudioAttributes.Builder()
                    .setUsage(AndroidAudioAttributes.USAGE_MEDIA)
                    .setContentType(AndroidAudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
                val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                    .setAudioAttributes(attrs)
                    .setAcceptsDelayedFocusGain(true)
                    .setWillPauseWhenDucked(_uiState.value.navAudioFocusMode == "pause")
                    .setOnAudioFocusChangeListener(audioFocusListener)
                    .build()
                audioFocusRequest = req
                audioManager.requestAudioFocus(req)
            } else {
                @Suppress("DEPRECATION")
                audioManager.requestAudioFocus(
                    audioFocusListener,
                    AudioManager.STREAM_MUSIC,
                    AudioManager.AUDIOFOCUS_GAIN
                )
            }
            hasAudioFocus = (result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED)
            hasAudioFocus
        } catch (_: Exception) {
            true
        }
    }

    private fun abandonAudioFocus() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                audioFocusRequest?.let { audioManager.abandonAudioFocusRequest(it) }
            } else {
                @Suppress("DEPRECATION")
                audioManager.abandonAudioFocus(audioFocusListener)
            }
        } catch (_: Exception) {
        }
        hasAudioFocus = false
        pausedByAudioFocus = false
        isDuckedByNavigator = false
    }

    private var equalizerManager: EqualizerManager? = null

    private val _uiState = MutableStateFlow(PlayerUiState())
    val uiState: StateFlow<PlayerUiState> = _uiState.asStateFlow()

    private var progressJob: Job? = null
    private var sleepTimerJob: Job? = null
    private var lyricsLoadJob: Job? = null
    private var loadedLyricsSongId: Long? = null
    private val lyricsRepository = com.tohsoft.music.data.repository.LyricsRepository(application)
    private var queueSaveJob: Job? = null
    private var originalExoVolume: Float = 1.0f
    private var isSleepTimerFading: Boolean = false
    private var lastBoundSessionId: Int = 0
    private var hasUserCustomizedBass: Boolean = false
    @Volatile private var isAppInForeground: Boolean = true
    private var pendingResumePositionMs: Long = 0L

    private data class SavedQueueSnapshot(
        val queueTitle: String,
        val songIds: List<Long>,
        val currentSongId: Long,
        val positionMs: Long,
        val isShuffle: Boolean,
        val repeatMode: RepeatMode,
        val fallbackCurrentSong: Song?
    )

    private val controllerListener = object : MediaController.Listener {
        override fun onExtrasChanged(controller: MediaController, extras: Bundle) {
            handleSessionExtras(extras)
        }

        override fun onDisconnected(controller: MediaController) {
            if (mediaController === controller) {
                try {
                    controller.removeListener(playerListener)
                } catch (_: Throwable) {}
                mediaController = null
                controllerFuture = null
            }
        }
    }

    private fun withController(
        enqueueIfDisconnected: Boolean = true,
        action: (MediaController) -> Unit
    ) {
        if (isViewModelCleared) return
        val controller = mediaController
        if (controller != null && controller.isConnected) {
            try {
                action(controller)
            } catch (e: Throwable) {
                CrashLogger.logNonFatal("ViewModel", "Ошибка выполнения команды MediaController", e)
            }
            return
        }
        if (enqueueIfDisconnected) {
            if (pendingControllerActions.size >= 24) {
                pendingControllerActions.removeFirst()
            }
            pendingControllerActions.addLast(action)
            if (controllerFuture == null) {
                connectMediaController()
            }
        }
    }

    private fun connectMediaController() {
        if (isViewModelCleared || controllerFuture != null) return
        val app = getApplication<Application>()
        val token = SessionToken(app, ComponentName(app, MediaNotificationService::class.java))
        val hints = Bundle().apply {
            putBoolean(MediaSessionContract.EXTRA_IS_INTERNAL_UI_CONTROLLER, true)
        }
        val future = MediaController.Builder(app, token)
            .setConnectionHints(hints)
            .setListener(controllerListener)
            .buildAsync()
        controllerFuture = future
        future.addListener({
            if (isViewModelCleared || controllerFuture !== future) {
                try {
                    MediaController.releaseFuture(future)
                } catch (_: Throwable) {}
                return@addListener
            }
            try {
                val controller = future.get()
                mediaController = controller
                controller.addListener(playerListener)
                handleSessionExtras(controller.sessionExtras)
                requestAudioSessionIdFromService(controller)
                syncControllerWithCurrentSettings(controller)

                // Выполняем отложенные команды, поступившие во время асинхронного подключения
                while (pendingControllerActions.isNotEmpty()) {
                    val pending = pendingControllerActions.removeFirst()
                    try {
                        pending(controller)
                    } catch (e: Throwable) {
                        CrashLogger.logNonFatal("ViewModel", "Ошибка отложенной команды MediaController", e)
                    }
                }

                // Подхватываем состояние уже идущего фонового воспроизведения при повторном открытии Activity
                syncUiFromConnectedController(controller)
            } catch (e: Throwable) {
                controllerFuture = null
                CrashLogger.logNonFatal("ViewModel", "Не удалось подключиться к MediaLibraryService", e)
            }
        }, ContextCompat.getMainExecutor(app))
    }

    private fun handleSessionExtras(extras: Bundle?) {
        val sessionId = extras?.getInt(MediaSessionContract.EXTRA_AUDIO_SESSION_ID, C.AUDIO_SESSION_ID_UNSET)
            ?: C.AUDIO_SESSION_ID_UNSET
        if (sessionId != C.AUDIO_SESSION_ID_UNSET && sessionId > 0) {
            currentAudioSessionId = sessionId
            _uiState.update { it.copy(audioSessionId = sessionId) }
            bindAudioSession(sessionId)
        }
    }

    private fun requestAudioSessionIdFromService(controller: MediaController) {
        if (currentAudioSessionId > 0) return
        try {
            val resultFuture = controller.sendCustomCommand(
                SessionCommand(MediaSessionContract.COMMAND_GET_AUDIO_SESSION_ID, Bundle.EMPTY),
                Bundle.EMPTY
            )
            resultFuture.addListener({
                try {
                    val result = resultFuture.get()
                    handleSessionExtras(result.extras)
                } catch (_: Throwable) {}
            }, ContextCompat.getMainExecutor(getApplication()))
        } catch (_: Throwable) {}
    }

    private fun syncControllerWithCurrentSettings(controller: MediaController) {
        val st = _uiState.value
        try {
            controller.setPlaybackSpeed(com.tohsoft.music.util.PlaybackSpeedPolicy.clampSpeed(st.playbackSpeed))
        } catch (_: Throwable) {}
        sendSkipSilenceCommand(controller, st.skipSilenceEnabled)
        sendDspConfigCommand(controller, st)
    }

    private fun syncUiFromConnectedController(controller: MediaController) {
        if (controller.playbackState == Player.STATE_IDLE && controller.mediaItemCount == 0) return
        val livePlaying = controller.isPlaying
        val livePos = controller.currentPosition.coerceAtLeast(0L)
        val liveDur = controller.duration.coerceAtLeast(0L)
        val activeMediaId = controller.currentMediaItem?.mediaId
        val activeSongId = activeMediaId?.removePrefix(MediaNotificationService.PREFIX_SONG)?.toLongOrNull()
        _uiState.update { st ->
            val matchedSong = activeSongId?.let { id ->
                st.playbackQueue.firstOrNull { it.id == id } ?: st.songs.firstOrNull { it.id == id }
            } ?: st.currentSong
            st.copy(
                currentSong = matchedSong,
                isPlaying = livePlaying,
                currentPositionMs = livePos,
                durationMs = if (liveDur > 0L) liveDur else (matchedSong?.durationMs ?: st.durationMs)
            )
        }
        if (livePlaying) {
            startProgressTracker()
        }
    }

    private fun sendDspConfigCommand(controller: MediaController, st: PlayerUiState) {
        try {
            val cfg = DspSessionConfig(
                isEqEnabled = st.isEqEnabled,
                isLimiterEnabled = st.isLimiterEnabled,
                isParametricMode = st.isParametricMode,
                preampDb = st.eqPreampDb,
                bandsDb = st.eqBands,
                bandFreqsHz = st.eqBandFreqsHz,
                bandQFactors = st.eqBandQFactors,
                bassBoostPercent = st.bassBoost,
                treblePercent = st.trebleLevel,
                crossfeedEnabled = st.virtualizer >= 25
            )
            controller.sendCustomCommand(
                SessionCommand(MediaSessionContract.COMMAND_APPLY_DSP_CONFIG, Bundle.EMPTY),
                cfg.toBundle()
            )
        } catch (e: Throwable) {
            CrashLogger.logNonFatal("ViewModel", "Ошибка синхронизации DSP с MediaLibraryService", e)
        }
    }

    private fun sendSkipSilenceCommand(controller: MediaController, enabled: Boolean) {
        try {
            val args = Bundle().apply {
                putBoolean(MediaSessionContract.EXTRA_SKIP_SILENCE_ENABLED, enabled)
            }
            controller.sendCustomCommand(
                SessionCommand(MediaSessionContract.COMMAND_SET_SKIP_SILENCE, Bundle.EMPTY),
                args
            )
        } catch (e: Throwable) {
            CrashLogger.logNonFatal("ViewModel", "Ошибка отправки skipSilence в MediaLibraryService", e)
        }
    }

    init {
        // Быстрая синхронная часть на Main Thread: базовые настройки и подключение MediaController к MediaLibraryService
        loadSavedPreferences()
        connectMediaController()
        observeGlobalEqualizerStatus()
        observeCarAudioSessionInterceptor()
        // Все ресурсоёмкие задачи (KeyStore, SimpleCache, MediaStore/SQLite, PackageManager, кэш, GlobalEQ)
        // в flavor 'car' откладываются до полного установления MediaSession
        runDeferredStartupInitialization()
    }

    private fun observeCarAudioSessionInterceptor() {
        viewModelScope.launch {
            com.tohsoft.music.audio.GlobalAudioSessionInterceptor.state.collect { st ->
                _uiState.update { cur ->
                    cur.copy(
                        isExternalEqSafeModeEnabled = st.isBypassSwitchEnabled,
                        isExternalEqSafeModeActive = st.isBypassActive,
                        isCarAudioInterceptorSupported = st.isCarFlavor,
                        isLegacyAndroidHeadUnit = st.isLegacyHeadUnitApi,
                        isManifestAudioReceiverSuppressed = st.isManifestReceiverSuppressed,
                        carAudioInterceptedCount = st.interceptedEventCount,
                        carAudioLastInterceptedPackage = st.lastInterceptedPackage,
                        detectedExternalEqName = st.detectedExternalEqName ?: cur.detectedExternalEqName
                    )
                }
            }
        }
    }

    private fun runDeferredStartupInitialization() {
        viewModelScope.launch {
            val isCar = BuildConfig.IS_CAR_EDITION
            if (isCar) {
                com.tohsoft.music.util.CarStartupCoordinator.awaitMediaSessionReadyForCar(
                    timeoutMs = 2_500L,
                    settleDelayMs = 250L
                )
            }

            // Этап 1: проверка сторонних эквалайзеров (PackageManager на IO), прав хранилища и Bluetooth-вывода
            val app = getApplication<Application>()
            val detectedExternalEq = withContext(Dispatchers.IO) {
                com.tohsoft.music.audio.ExternalEqualizerDetector.detect(app)
            }
            applyExternalEqualizerDetectionResult(detectedExternalEq, applyNow = true)
            refreshStoragePermissions()
            refreshAudioOutputState(loadPaired = false)

            // Этап 2: загрузка медиатеки, стриминг-аккаунтов (Tink/KeyStore) и восстановление очереди
            if (isCar) delay(120L)
            loadSongs()

            // Этап 3: прогрев SimpleCache, подсчёт кэша и краш-логов строго на IO после загрузки
            if (isCar) delay(600L)
            withContext(Dispatchers.IO) {
                StreamCacheManager.warmUpCacheIfNeeded(app)
            }
            refreshStreamCacheUsage()
            refreshCrashLogSummary()

            // Этап 4: отложенный запуск глобального эквалайзера (если разрешён и нет конфликта со сторонним EQ)
            if (_uiState.value.isGlobalEqForExternalEnabled &&
                _uiState.value.isEqEnabled &&
                !_uiState.value.isExternalEqSafeModeActive
            ) {
                delay(if (isCar) 2_500L else 1_500L)
                if (!isPlayerPlayingNow &&
                    _uiState.value.isGlobalEqForExternalEnabled &&
                    _uiState.value.isEqEnabled &&
                    !_uiState.value.isExternalEqSafeModeActive
                ) {
                    GlobalEqualizerService.startOrSync(app)
                }
            }
        }
    }

    fun refreshExternalEqualizerDetection(applyNow: Boolean = true) {
        val app = getApplication<Application>()
        val detected = com.tohsoft.music.audio.ExternalEqualizerDetector.detect(app)
        applyExternalEqualizerDetectionResult(detected, applyNow)
    }

    private fun applyExternalEqualizerDetectionResult(
        detected: com.tohsoft.music.audio.DetectedExternalEq?,
        applyNow: Boolean
    ) {
        val app = getApplication<Application>()
        com.tohsoft.music.audio.GlobalAudioSessionInterceptor.updateDetectedExternalEq(app, detected)
        val interceptorState = com.tohsoft.music.audio.GlobalAudioSessionInterceptor.state.value
        val safePref = interceptorState.isBypassSwitchEnabled
        val safeActive = interceptorState.isBypassActive

        if (safeActive || !_uiState.value.isEqEnabled) {
            // Полностью освобождаем аппаратные AudioEffect и Session 0 — оставляем чистый программный DSP,
            // чтобы не конфликтовать с Poweramp Equalizer / Wavelet / JamesDSP / DSP ГУ в AudioFlinger
            try {
                equalizerManager?.release()
            } catch (_: Throwable) {}
            equalizerManager = null
            unbindAudioSession()
            if (safeActive) {
                GlobalEqualizerService.stop(app)
            }
        } else if (equalizerManager == null && currentAudioSessionId > 0) {
            try {
                equalizerManager = EqualizerManager(currentAudioSessionId, manageGlobalSessionZero = false)
            } catch (_: Throwable) {
                equalizerManager = null
            }
        }

        val effectiveGlobalEq = if (safeActive) false else GlobalEqualizerService.isGlobalEqEnabledInPrefs(app)
        _uiState.update { st ->
            st.copy(
                detectedExternalEqName = detected?.displayName ?: interceptorState.detectedExternalEqName,
                isExternalEqSafeModeEnabled = safePref,
                isExternalEqSafeModeActive = safeActive,
                isGlobalEqForExternalEnabled = effectiveGlobalEq,
                isCarAudioInterceptorSupported = interceptorState.isCarFlavor,
                isLegacyAndroidHeadUnit = interceptorState.isLegacyHeadUnitApi,
                isManifestAudioReceiverSuppressed = interceptorState.isManifestReceiverSuppressed,
                carAudioInterceptedCount = interceptorState.interceptedEventCount,
                carAudioLastInterceptedPackage = interceptorState.lastInterceptedPackage
            )
        }

        if (applyNow) {
            applyCurrentEqStateToProcessors(persistAndSyncGlobal = false)
        }
    }

    fun toggleExternalEqSafeMode(enabled: Boolean) {
        val app = getApplication<Application>()
        com.tohsoft.music.audio.GlobalAudioSessionInterceptor.setBypassEnabled(app, enabled)
        refreshExternalEqualizerDetection(applyNow = true)
        val eqName = _uiState.value.detectedExternalEqName
        _uiState.update { st ->
            st.copy(
                statusToastMessage = if (enabled && st.isExternalEqSafeModeActive) {
                    if (st.isCarAudioInterceptorSupported) {
                        "🛡️ Car Audio Bypass включён — сторонние эквалайзеры изолированы (чистый программный DSP)"
                    } else if (eqName != null) {
                        "🛡️ Безопасный режим с $eqName включён (чистый программный DSP без конфликта звука)"
                    } else {
                        "🛡️ Безопасный режим обхода сторонних эквалайзеров включён (чистый программный DSP)"
                    }
                } else {
                    "⚠️ Обход конфликта эквалайзеров отключён — системные эффекты AudioEffect снова активны"
                }
            )
        }
        if (!enabled && _uiState.value.isEqEnabled && currentAudioSessionId > 0) {
            lastBoundSessionId = 0
            bindAudioSession(currentAudioSessionId)
        }
    }

    fun setAppForeground(inForeground: Boolean) {
        isAppInForeground = inForeground
        if (inForeground) {
            refreshExternalEqualizerDetection(applyNow = false)
            refreshAudioOutputState(loadPaired = _uiState.value.isBluetoothDialogOpen)
            if (currentPlayerState != Player.STATE_IDLE) {
                val pos = currentPlayerPositionMs
                val dur = currentPlayerDurationMs
                _uiState.update { st ->
                    st.copy(
                        currentPositionMs = pos,
                        durationMs = if (dur > 0L) dur else st.durationMs
                    )
                }
            }
        } else {
            persistPlaybackSnapshotNow(forceSync = true)
        }
    }

    fun persistPlaybackSnapshotNow(forceSync: Boolean = false) {
        val state = _uiState.value
        val curSong = state.currentSong ?: return
        val livePos = if (currentPlayerState != Player.STATE_IDLE) {
            currentPlayerPositionMs
        } else {
            state.currentPositionMs.coerceAtLeast(0L)
        }
        val queue = state.playbackQueue.ifEmpty { state.filteredSongs.ifEmpty { state.songs } }
        val queueIds = queue.take(2000).map { it.id }
        val queueTitle = state.playbackQueueTitle.ifBlank { "Все треки" }

        prefs.edit()
            .putLong("lastSongId", curSong.id)
            .putLong("lastPositionMs", livePos)
            .putBoolean("saved_is_shuffle", state.isShuffle)
            .putString("saved_repeat_mode", state.repeatMode.name)
            .putString("saved_queue_title", queueTitle)
            .apply()

        val writeAction = {
            try {
                val json = org.json.JSONObject().apply {
                    put("queueTitle", queueTitle)
                    put("currentSongId", curSong.id)
                    put("positionMs", livePos)
                    put("isShuffle", state.isShuffle)
                    put("repeatMode", state.repeatMode.name)
                    put("songIds", org.json.JSONArray().apply {
                        queueIds.forEach { put(it) }
                    })
                    put("currentSong", org.json.JSONObject().apply {
                        put("id", curSong.id)
                        put("title", curSong.title)
                        put("artist", curSong.artist)
                        put("album", curSong.album)
                        put("durationMs", curSong.durationMs)
                        put("uri", curSong.contentUri.toString())
                        put("coverUrl", curSong.coverUrl ?: "")
                        put("genre", curSong.genre)
                        put("year", curSong.year)
                        put("bitrate", curSong.bitrate)
                        put("folder", curSong.folder)
                        put("dataPath", curSong.dataPath)
                        put("streamingProvider", curSong.streamingProvider ?: "")
                    })
                }
                val targetFile = File(getApplication<Application>().filesDir, "mp3_player_pro_queue.json")
                targetFile.writeText(json.toString(), Charsets.UTF_8)
            } catch (_: Exception) {
            }
        }

        queueSaveJob?.cancel()
        if (forceSync) {
            // Записываем JSON-снимок на выделенном IO-пуле, не блокируя Main Thread (защита от ANR на ГУ)
            // и не обрывая запись при уничтожении viewModelScope в onCleared().
            snapshotIoScope.launch {
                writeAction()
            }
        } else {
            queueSaveJob = viewModelScope.launch(Dispatchers.IO) {
                delay(250)
                writeAction()
            }
        }
    }

    private fun loadSavedQueueSnapshot(): SavedQueueSnapshot? {
        try {
            val file = File(getApplication<Application>().filesDir, "mp3_player_pro_queue.json")
            if (file.exists()) {
                val o = org.json.JSONObject(file.readText(Charsets.UTF_8))
                val idsArr = o.optJSONArray("songIds")
                val ids = mutableListOf<Long>()
                if (idsArr != null) {
                    for (i in 0 until idsArr.length()) {
                        ids.add(idsArr.optLong(i))
                    }
                }
                val repeat = try {
                    RepeatMode.valueOf(o.optString("repeatMode", RepeatMode.ALL.name))
                } catch (_: Exception) {
                    RepeatMode.ALL
                }
                val curObj = o.optJSONObject("currentSong")
                val fallbackSong = curObj?.let { s ->
                    val uriStr = s.optString("uri", "")
                    if (uriStr.isBlank()) null else Song(
                        id = s.optLong("id", -1L),
                        title = s.optString("title", "Без названия"),
                        artist = s.optString("artist", "Неизвестный исполнитель"),
                        album = s.optString("album", "Неизвестный альбом"),
                        durationMs = s.optLong("durationMs", 0L),
                        contentUri = Uri.parse(uriStr),
                        coverUrl = s.optString("coverUrl", "").takeIf { it.isNotBlank() },
                        genre = s.optString("genre", "Музыка"),
                        year = s.optInt("year", 2024),
                        bitrate = s.optString("bitrate", "320 kbps"),
                        folder = s.optString("folder", "Music"),
                        dataPath = s.optString("dataPath", ""),
                        isBuiltIn = false,
                        streamingProvider = s.optString("streamingProvider", "").takeIf { it.isNotBlank() }
                    )
                }
                return SavedQueueSnapshot(
                    queueTitle = o.optString("queueTitle", "Все треки"),
                    songIds = ids,
                    currentSongId = o.optLong("currentSongId", -1L),
                    positionMs = o.optLong("positionMs", 0L).coerceAtLeast(0L),
                    isShuffle = o.optBoolean("isShuffle", false),
                    repeatMode = repeat,
                    fallbackCurrentSong = fallbackSong
                )
            }
        } catch (_: Exception) {
        }

        val lastSongId = prefs.getLong("lastSongId", -1L)
        if (lastSongId == -1L) return null
        val repeat = try {
            RepeatMode.valueOf(prefs.getString("saved_repeat_mode", RepeatMode.ALL.name) ?: RepeatMode.ALL.name)
        } catch (_: Exception) {
            RepeatMode.ALL
        }
        return SavedQueueSnapshot(
            queueTitle = prefs.getString("saved_queue_title", "Все треки") ?: "Все треки",
            songIds = emptyList(),
            currentSongId = lastSongId,
            positionMs = prefs.getLong("lastPositionMs", 0L).coerceAtLeast(0L),
            isShuffle = prefs.getBoolean("saved_is_shuffle", false),
            repeatMode = repeat,
            fallbackCurrentSong = null
        )
    }

    private var lastAutoAppliedBtDeviceKey: String? = null

    fun refreshAudioOutputState(loadPaired: Boolean = false) {
        val app = getApplication<Application>()
        val summary = BluetoothAudioManager.getActiveOutputSummary(app)
        val hasPerm = BluetoothAudioManager.hasBluetoothConnectPermission(app)
        val btOn = BluetoothAudioManager.isBluetoothEnabled(app)
        val savedPresetForDevice = if (summary.isBluetooth) {
            BluetoothAudioManager.getSavedEqPresetForDevice(app, summary.label)
        } else null
        _uiState.update {
            it.copy(
                activeAudioOutputLabel = summary.label,
                isBluetoothOutputActive = summary.isBluetooth,
                isYandexStationOutputActive = summary.isYandexStation,
                isBluetoothEnabled = btOn,
                hasBluetoothPermission = hasPerm,
                savedBluetoothEqPreset = savedPresetForDevice
            )
        }
        // Автоматически применяем сохранённый профиль EQ при подключении к запомненному Bluetooth-устройству / ГУ
        if (summary.isBluetooth && savedPresetForDevice != null) {
            val devKey = BluetoothAudioManager.normalizeDeviceProfileKey(summary.label)
            if (devKey.isNotBlank() && devKey != lastAutoAppliedBtDeviceKey) {
                lastAutoAppliedBtDeviceKey = devKey
                if (_uiState.value.activeEqPreset != savedPresetForDevice) {
                    applyEqPreset(savedPresetForDevice, isAutomatic = true)
                    _uiState.update {
                        it.copy(statusToastMessage = "🎧 Профиль «${summary.label}»: применён EQ «$savedPresetForDevice»")
                    }
                }
            }
        } else if (!summary.isBluetooth) {
            lastAutoAppliedBtDeviceKey = null
        }
        if (loadPaired && hasPerm && btOn) {
            BluetoothAudioManager.loadPairedAudioDevices(app) { devices ->
                _uiState.update { it.copy(pairedBluetoothDevices = devices) }
            }
        } else if (loadPaired) {
            _uiState.update { it.copy(pairedBluetoothDevices = emptyList()) }
        }
    }

    fun saveCurrentEqPresetForActiveBluetoothDevice() {
        val state = _uiState.value
        val label = state.activeAudioOutputLabel
        if (!state.isBluetoothOutputActive || label.isBlank()) {
            _uiState.update { it.copy(statusToastMessage = "Подключите Bluetooth-устройство или ГУ для сохранения профиля EQ") }
            return
        }
        val preset = state.activeEqPreset
        BluetoothAudioManager.saveEqPresetForDevice(getApplication(), label, preset)
        _uiState.update {
            it.copy(
                savedBluetoothEqPreset = preset,
                statusToastMessage = "✓ Для «$label» сохранён профиль EQ «$preset»"
            )
        }
    }

    fun openBluetoothDialog(isOpen: Boolean) {
        _uiState.update { it.copy(isBluetoothDialogOpen = isOpen) }
        if (isOpen) {
            refreshAudioOutputState(loadPaired = true)
        }
    }

    fun connectToBluetoothDevice(device: BluetoothAudioDeviceInfo) {
        val app = getApplication<Application>()
        _uiState.update { it.copy(isConnectingBluetooth = true) }
        BluetoothAudioManager.connectToBluetoothSpeaker(app, device) { _, msg ->
            viewModelScope.launch {
                _uiState.update {
                    it.copy(
                        isConnectingBluetooth = false,
                        statusToastMessage = msg
                    )
                }
                delay(1800)
                refreshAudioOutputState(loadPaired = true)
            }
        }
    }

    fun openSystemAudioOutputSwitcher() {
        val ok = BluetoothAudioManager.openSystemOutputSwitcher(getApplication())
        if (!ok) {
            _uiState.update { it.copy(statusToastMessage = "Откройте настройки Bluetooth в системе Android") }
        }
    }

    fun openSystemBluetoothSettings() {
        val ok = BluetoothAudioManager.openBluetoothSettings(getApplication())
        if (!ok) {
            _uiState.update { it.copy(statusToastMessage = "Не удалось открыть системные настройки Bluetooth") }
        }
    }

    private fun observeGlobalEqualizerStatus() {
        viewModelScope.launch {
            GlobalEqualizerService.statusFlow.collect { status ->
                val text = when {
                    !status.isServiceRunning -> "Выключен (только встроенный плеер)"
                    status.isGlobalMixActive -> "Активен: ${status.attachedPackage} (Сессия #${status.attachedSessionId})"
                    else -> "В ожидании (играет встроенный DSP)"
                }
                _uiState.update {
                    it.copy(
                        globalEqServiceRunning = status.isServiceRunning,
                        globalEqStatusText = text
                    )
                }
            }
        }
    }

    private fun buildRichMediaItem(song: Song, overrideUri: Uri = song.contentUri): MediaItem {
        val artUri = song.coverUrl?.takeIf { it.isNotBlank() }?.let { Uri.parse(it) } ?: song.albumArtUri
        val metadata = MediaMetadata.Builder()
            .setTitle(song.title)
            .setArtist(song.artist)
            .setAlbumTitle(song.album)
            .setGenre(song.genre)
            .apply {
                if (artUri != null) {
                    setArtworkUri(artUri)
                }
            }
            .build()
        val cacheKey = StreamCacheManager.cacheKeyForSong(song)
        val requestExtras = Bundle().apply {
            if (!cacheKey.isNullOrBlank()) {
                putString(MediaSessionContract.EXTRA_CUSTOM_CACHE_KEY, cacheKey)
            }
        }
        val requestMetadata = MediaItem.RequestMetadata.Builder()
            .setMediaUri(overrideUri)
            .setExtras(requestExtras)
            .build()
        return MediaItem.Builder()
            .setMediaId(song.id.toString())
            .setUri(overrideUri)
            .apply {
                if (!cacheKey.isNullOrBlank()) {
                    setCustomCacheKey(cacheKey)
                }
            }
            .setRequestMetadata(requestMetadata)
            .setMediaMetadata(metadata)
            .build()
    }

    private fun saveYandexStreamCache(songs: List<Song>) {
        try {
            val file = File(getApplication<Application>().filesDir, "yandex_stream_cache.json")
            val arr = org.json.JSONArray()
            songs.forEach { s ->
                arr.put(
                    org.json.JSONObject().apply {
                        put("id", s.id)
                        put("title", s.title)
                        put("artist", s.artist)
                        put("album", s.album)
                        put("durationMs", s.durationMs)
                        put("uri", s.contentUri.toString())
                        put("coverUrl", s.coverUrl ?: "")
                        put("year", s.year)
                    }
                )
            }
            file.writeText(arr.toString(), Charsets.UTF_8)
        } catch (_: Exception) {
        }
    }

    private fun loadYandexStreamCache(): List<Song> {
        return try {
            val file = File(getApplication<Application>().filesDir, "yandex_stream_cache.json")
            if (!file.exists()) return emptyList()
            val arr = org.json.JSONArray(file.readText(Charsets.UTF_8))
            val out = mutableListOf<Song>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val uriStr = o.optString("uri", "")
                if (uriStr.isBlank()) continue
                out.add(
                    Song(
                        id = o.optLong("id", -40_000L - i),
                        title = o.optString("title", "Без названия"),
                        artist = o.optString("artist", "Яндекс Музыка"),
                        album = o.optString("album", "Мне нравится"),
                        durationMs = o.optLong("durationMs", 0L),
                        contentUri = Uri.parse(uriStr),
                        coverUrl = o.optString("coverUrl", "").takeIf { it.isNotBlank() },
                        genre = "Яндекс Музыка",
                        year = o.optInt("year", 2024),
                        bitrate = "320 kbps Stream",
                        folder = "YandexMusic",
                        isBuiltIn = false,
                        streamingProvider = "yandex"
                    )
                )
            }
            out
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun ensureMediaNotificationStarted() {
        val ctrl = mediaController
        if (ctrl != null && (ctrl.currentMediaItem == null || !ctrl.playWhenReady)) return
        val app = getApplication<Application>()
        val intent = Intent(app, MediaNotificationService::class.java).apply {
            action = MediaNotificationService.ACTION_START_FOREGROUND
        }
        try {
            if (BuildConfig.IS_CAR_EDITION && isAppInForeground) {
                // На Android 9 ГУ при активном окне startService() не запускает жёсткий таймер убийства FGS
                try {
                    app.startService(intent)
                } catch (_: Throwable) {
                    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                        app.startForegroundService(intent)
                    }
                }
            } else if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                app.startForegroundService(intent)
            } else {
                app.startService(intent)
            }
        } catch (_: Throwable) {}
    }

    private fun loadSavedPreferences() {
        val savedRemember = prefs.getBoolean("rememberPlayback", true)
        val savedLockScreen = prefs.getBoolean("lockScreenPlayer", false)
        val savedFade = prefs.getBoolean("fadeInOut", false)
        val savedShake = prefs.getBoolean("shakeToSkip", false)
        val savedGrid = prefs.getBoolean("gridAlbumView", false)
        val savedHideShort = prefs.getBoolean("hideShortSongs", false)
        val savedTheme = prefs.getString("currentTheme", "cosmic") ?: "cosmic"
        val savedLang = prefs.getString("currentLanguage", "Русский (Россия)") ?: "Русский (Россия)"
        val defaultBlacklist = setOf("WhatsApp Audio", "Voice Notes", "Notifications")
        val savedBlacklist = prefs.getStringSet("blacklistedFolders", defaultBlacklist) ?: defaultBlacklist
        val defaultTabs = setOf("Песни", "Настройки")
        val savedTabs = prefs.getStringSet("visibleTabs", defaultTabs) ?: defaultTabs
        val savedNavFocus = prefs.getString("navAudioFocusMode", "duck")
            ?.takeIf { it == "duck" || it == "pause" } ?: "duck"
        val savedCacheLimit = prefs.getInt("streamCacheLimitMb", StreamCacheManager.DEFAULT_LIMIT_MB)
            .coerceIn(StreamCacheManager.MIN_LIMIT_MB, StreamCacheManager.MAX_LIMIT_MB)
        val savedGlobalEq = if (BuildConfig.IS_CAR_EDITION) {
            // На ГУ итоговое состояние определится на IO после установления MediaSession и проверки Poweramp Equalizer
            false
        } else {
            prefs.getBoolean(GlobalEqualizerService.KEY_GLOBAL_EQ_FOR_EXTERNAL, false)
        }

        val savedEqEnabled = prefs.getBoolean(GlobalEqualizerService.KEY_EQ_ENABLED, true)
        val savedEqPreset = prefs.getString(GlobalEqualizerService.KEY_EQ_PRESET, null)
            ?: if (BuildConfig.IS_CAR_EDITION) "Car Audio Punch (Для авто)" else "Harman Target 2024"
        val defaultPresetObj = EqualizerManager.PRESETS.firstOrNull { it.name == savedEqPreset }
        val savedBands = prefs.getString(GlobalEqualizerService.KEY_EQ_BANDS, null)
            ?.split(",")
            ?.mapNotNull { it.trim().toIntOrNull() }
            ?.takeIf { it.size == 10 }
            ?: defaultPresetObj?.bands
            ?: listOf(0, 0, 0, 0, 0, 0, 0, 0, 0, 0)
        val savedAutoEq = prefs.getBoolean(com.tohsoft.music.util.EqBassPolicy.KEY_AUTO_EQ_ENABLED, false)
        hasUserCustomizedBass = prefs.getBoolean(com.tohsoft.music.util.EqBassPolicy.KEY_USER_CUSTOMIZED_BASS, false)
        val hasStoredBass = prefs.contains(GlobalEqualizerService.KEY_EQ_BASS)
        val storedBassRaw = prefs.getInt(GlobalEqualizerService.KEY_EQ_BASS, com.tohsoft.music.util.EqBassPolicy.DEFAULT_BASS_PERCENT)
        val alreadyMigratedBass = prefs.getBoolean("eq_bass_default_15_migrated", false)
        val savedBass = com.tohsoft.music.util.EqBassPolicy.resolveInitialBass(
            hasStoredBass = hasStoredBass,
            storedBassPercent = storedBassRaw,
            userCustomizedBass = hasUserCustomizedBass,
            alreadyMigrated = alreadyMigratedBass
        )
        if (!alreadyMigratedBass) {
            prefs.edit()
                .putBoolean("eq_bass_default_15_migrated", true)
                .putInt(GlobalEqualizerService.KEY_EQ_BASS, savedBass)
                .apply()
        }
        val savedTreble = prefs.getInt(GlobalEqualizerService.KEY_EQ_TREBLE, defaultPresetObj?.treble ?: 35)
        val savedVirt = prefs.getInt(GlobalEqualizerService.KEY_EQ_VIRTUALIZER, defaultPresetObj?.virtualizer ?: 15)
        val savedLoudness = prefs.getInt(GlobalEqualizerService.KEY_EQ_LOUDNESS, 0)
        val savedReverb = prefs.getInt(GlobalEqualizerService.KEY_EQ_REVERB, defaultPresetObj?.reverb?.toInt() ?: 0).toShort()
        val savedPreamp = prefs.getFloat(GlobalEqualizerService.KEY_EQ_PREAMP, defaultPresetObj?.preampDb ?: 0.0f)

        val savedPlaybackSpeed = com.tohsoft.music.util.PlaybackSpeedPolicy.clampSpeed(
            prefs.getFloat("playbackSpeed", 1.0f)
        )
        val savedSkipSilence = prefs.getBoolean("skipSilenceEnabled", false)
        withController { ctrl ->
            ctrl.setPlaybackSpeed(savedPlaybackSpeed)
            sendSkipSilenceCommand(ctrl, savedSkipSilence)
        }

        _uiState.update {
            it.copy(
                rememberPlayback = savedRemember,
                lockScreenPlayer = savedLockScreen,
                fadeInOut = savedFade,
                shakeToSkip = savedShake,
                gridAlbumView = savedGrid,
                hideShortSongs = savedHideShort,
                currentTheme = savedTheme,
                currentLanguage = savedLang,
                blacklistedFolders = savedBlacklist,
                visibleTabs = savedTabs,
                navAudioFocusMode = savedNavFocus,
                streamCacheLimitMb = savedCacheLimit,
                isGlobalEqForExternalEnabled = savedGlobalEq,
                isEqEnabled = savedEqEnabled,
                isAutoEqEnabled = savedAutoEq,
                activeEqPreset = savedEqPreset,
                eqBands = savedBands,
                bassBoost = savedBass,
                trebleLevel = savedTreble,
                virtualizer = savedVirt,
                loudnessGain = savedLoudness,
                reverbPreset = savedReverb,
                eqPreampDb = savedPreamp,
                playbackSpeed = savedPlaybackSpeed,
                skipSilenceEnabled = savedSkipSilence
            )
        }
        GlobalEqualizerService.saveEqSettingsToPrefs(
            context = getApplication(),
            enabled = savedEqEnabled,
            preset = savedEqPreset,
            bands = savedBands,
            bassBoost = savedBass,
            treble = savedTreble,
            virtualizer = savedVirt,
            loudnessMb = savedLoudness,
            reverb = savedReverb,
            preampDb = savedPreamp
        )
    }

    private val playerListener: Player.Listener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            _uiState.update { it.copy(isPlaying = isPlaying) }
            GlobalEqualizerService.notifyInternalPlaybackState(getApplication(), isPlaying)
            _uiState.value.currentSong?.let { cur ->
                DynamicIslandOverlayService.updateIfShowing(
                    getApplication(),
                    cur.title,
                    cur.artist,
                    isPlaying
                )
                com.tohsoft.music.widget.PlayerWidgetProvider.updateAllWidgets(
                    context = getApplication(),
                    song = cur,
                    isPlaying = isPlaying,
                    positionMs = currentPlayerPositionMs,
                    durationMs = currentPlayerDurationMs.coerceAtLeast(cur.durationMs)
                )
            }
            if (isPlaying) {
                startProgressTracker()
                if (currentAudioSessionId > 0) {
                    bindAudioSession(currentAudioSessionId)
                } else {
                    mediaController?.let { requestAudioSessionIdFromService(it) }
                }
            } else {
                progressJob?.cancel()
                persistPlaybackSnapshotNow()
            }
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_READY) {
                if (mediaController?.playWhenReady == true) {
                    consecutiveStreamSkipCount = 0
                }
                if (currentAudioSessionId > 0) {
                    bindAudioSession(currentAudioSessionId)
                } else {
                    mediaController?.let { requestAudioSessionIdFromService(it) }
                }
            }
            if (playbackState == Player.STATE_ENDED) {
                if (_uiState.value.sleepTimerEndOfTrack) {
                    sleepTimerJob?.cancel()
                    sleepTimerJob = null
                    isSleepTimerFading = false
                    withController {
                        it.pause()
                        it.volume = originalExoVolume
                    }
                    _uiState.update {
                        it.copy(
                            isPlaying = false,
                            sleepTimerEndOfTrack = false,
                            sleepTimerSecondsLeft = null,
                            sleepTimerMinutesLeft = null,
                            statusToastMessage = "⏱ Таймер сна: воспроизведение остановлено в конце трека"
                        )
                    }
                    persistPlaybackSnapshotNow()
                    return
                }
                if (_uiState.value.repeatMode == RepeatMode.ONE) {
                    withController {
                        it.seekTo(0)
                        it.play()
                    }
                } else {
                    nextSong()
                }
            }
        }

        override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
            error.printStackTrace()
            val failedSong = _uiState.value.currentSong
            val isNetworkError = error.errorCode in 2000..2999
            if (failedSong != null && (isOnlineStreamSong(failedSong) || isNetworkError)) {
                handleStreamingPlaybackFailure(
                    failedSong = failedSong,
                    reason = error.message ?: "потеря сети",
                    errorCode = error.errorCode
                )
                return
            }
            _uiState.update {
                it.copy(
                    isPlaying = false,
                    statusToastMessage = "Ошибка воспроизведения аудио: " + (error.message ?: "формат не поддерживается")
                )
            }
        }
    }

    private fun bindAudioSession(sessionId: Int) {
        if (sessionId <= 0) return
        val app = getApplication<Application>()
        val st = _uiState.value
        val allowHardware = com.tohsoft.music.audio.GlobalAudioSessionInterceptor.shouldAllowHardwareAudioEffect(app)
        val allowBroadcast = com.tohsoft.music.audio.GlobalAudioSessionInterceptor.shouldBroadcastInternalSession(app)
        if (!allowHardware || st.isExternalEqSafeModeActive || !st.isEqEnabled) {
            // В режиме перехвата/обхода Car-версии (или когда встроенный EQ выключен):
            // 1) Не вешаем системный AudioEffect на audioSessionId плеера
            // 2) Не рассылаем ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION (иначе Poweramp/сторонний EQ перехватит и может уронить/заглушить поток)
            // Встроенный программный 10-полосный DSP работает напрямую в PCM-потоке ExoPlayer без конфликтов!
            try {
                equalizerManager?.release()
            } catch (_: Throwable) {}
            equalizerManager = null
            com.tohsoft.music.audio.GlobalAudioSessionInterceptor.closeDanglingInternalSessionIfNeeded(app)
            applyCurrentEqStateToProcessors(persistAndSyncGlobal = false)
            return
        }
        if (sessionId != lastBoundSessionId) {
            lastBoundSessionId = sessionId
            if (equalizerManager == null) {
                try {
                    equalizerManager = EqualizerManager(sessionId, manageGlobalSessionZero = false)
                } catch (_: Throwable) {}
            }
            equalizerManager?.registerAudioSessionId(sessionId, app)
            applyCurrentEqStateToProcessors(persistAndSyncGlobal = false)

            if (allowBroadcast) {
                try {
                    val intent = Intent(AudioEffect.ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION).apply {
                        putExtra(AudioEffect.EXTRA_AUDIO_SESSION, sessionId)
                        putExtra(AudioEffect.EXTRA_PACKAGE_NAME, app.packageName)
                        putExtra(AudioEffect.EXTRA_CONTENT_TYPE, AudioEffect.CONTENT_TYPE_MUSIC)
                    }
                    app.sendBroadcast(intent)
                    com.tohsoft.music.audio.GlobalAudioSessionInterceptor.recordInternalSessionBroadcasted(sessionId)
                } catch (e: Exception) {
                    e.printStackTrace()
                }
            }
        }
    }

    private fun unbindAudioSession() {
        val app = getApplication<Application>()
        if (lastBoundSessionId > 0) {
            try {
                val intent = Intent(AudioEffect.ACTION_CLOSE_AUDIO_EFFECT_CONTROL_SESSION).apply {
                    putExtra(AudioEffect.EXTRA_AUDIO_SESSION, lastBoundSessionId)
                    putExtra(AudioEffect.EXTRA_PACKAGE_NAME, app.packageName)
                }
                app.sendBroadcast(intent)
            } catch (e: Exception) {
                e.printStackTrace()
            }
            lastBoundSessionId = 0
            com.tohsoft.music.audio.GlobalAudioSessionInterceptor.clearTrackedInternalSession()
        } else {
            com.tohsoft.music.audio.GlobalAudioSessionInterceptor.closeDanglingInternalSessionIfNeeded(app)
        }
    }

    private fun startProgressTracker() {
        progressJob?.cancel()
        progressJob = viewModelScope.launch {
            var lastSaveTimeMs = 0L
            while (isActive && isPlayerPlayingNow) {
                val pos = currentPlayerPositionMs
                val dur = currentPlayerDurationMs
                if (isAppInForeground) {
                    _uiState.update { st ->
                        if (st.currentPositionMs == pos && (dur == 0L || st.durationMs == dur)) {
                            st
                        } else {
                            st.copy(
                                currentPositionMs = pos,
                                durationMs = if (dur > 0L) dur else st.durationMs
                            )
                        }
                    }
                }
                val now = System.currentTimeMillis()
                if (now - lastSaveTimeMs >= 6000L && _uiState.value.currentSong != null) {
                    lastSaveTimeMs = now
                    prefs.edit().putLong("lastPositionMs", pos).apply()
                }
                _uiState.value.currentSong?.let { cur ->
                    com.tohsoft.music.widget.PlayerWidgetProvider.updateAllWidgets(
                        context = getApplication(),
                        song = cur,
                        isPlaying = true,
                        positionMs = pos,
                        durationMs = if (dur > 0L) dur else cur.durationMs,
                        isProgressTickOnly = true
                    )
                }
                val intervalMs = when {
                    !isAppInForeground -> 5000L
                    _uiState.value.isFullPlayerOpen && _uiState.value.isLyricsViewOpen && _uiState.value.isLyricsSynced -> 250L
                    _uiState.value.isFullPlayerOpen -> 1000L
                    else -> 2500L
                }
                delay(intervalMs)
            }
        }
    }

    private fun filterAndProcessSongs(rawSongs: List<Song>, hideShort: Boolean, blacklisted: Set<String>): List<Song> {
        return rawSongs.filter { song ->
            val isDownloadedOrYandex =
                song.folder.equals("Download", ignoreCase = true) ||
                song.folder.equals("Downloaded", ignoreCase = true) ||
                song.folder.equals("YandexMusic", ignoreCase = true) ||
                song.dataPath.contains("Downloaded", ignoreCase = true)
            if (hideShort && !isDownloadedOrYandex && song.durationMs in 1..29999) {
                return@filter false
            }
            val fName = song.folderName.lowercase()
            for (bl in blacklisted) {
                if (bl.isNotBlank() && fName.contains(bl.lowercase())) {
                    return@filter false
                }
            }
            true
        }
    }

    private fun recomputeFilteredSongs(
        rawSongs: List<Song>,
        hideShort: Boolean = _uiState.value.hideShortSongs,
        blacklisted: Set<String> = _uiState.value.blacklistedFolders,
        query: String = _uiState.value.searchQuery,
        genre: String = _uiState.value.activeGenreFilter,
        tag: String = _uiState.value.activeTagFilter,
        sortMode: TrackSortMode = _uiState.value.sortMode
    ): List<Song> {
        val base = filterAndProcessSongs(rawSongs, hideShort, blacklisted)
        val byGenre = when {
            genre == "Все" -> base
            genre == "Локальные" -> base.filter { !it.isBuiltIn }
            else -> base.filter { it.genre.contains(genre, ignoreCase = true) }
        }
        val byTag = if (tag.isBlank()) byGenre else byGenre.filter { s ->
            s.tags.any { it.equals(tag, ignoreCase = true) }
        }
        val byQuery = if (query.isBlank()) byTag else byTag.filter {
            it.title.contains(query, ignoreCase = true) ||
            it.artist.contains(query, ignoreCase = true) ||
            it.album.contains(query, ignoreCase = true) ||
            it.tags.any { t -> t.contains(query, ignoreCase = true) }
        }
        return sortTrackList(byQuery, sortMode)
    }

    private fun collectUniqueTags(songs: List<Song>): List<String> {
        val set = linkedSetOf<String>()
        songs.forEach { s -> s.tags.forEach { t -> if (t.isNotBlank()) set.add(t) } }
        trackDatabase.getAllUniqueTags().forEach { t -> if (t.isNotBlank()) set.add(t) }
        return set.toList()
    }

    fun loadSongs() {
        loadSongsJob?.cancel()
        loadSongsJob = viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true) }
            try {
                val loadedData = withContext(Dispatchers.IO) {
                    val savedAccounts = streamingAccountRepo.loadSavedAccounts()
                    val activeAccId = streamingAccountRepo.getActiveAccountId()
                    val activeAccount = savedAccounts.firstOrNull { it.id == activeAccId }

                    // Если выбран стриминг-аккаунт — показываем строго его треки; иначе — локальные файлы / USB
                    val baseSongs = if (activeAccount != null) {
                        activeAccount.tracks
                    } else {
                        val rawList = repository.loadDeviceSongs()
                        val legacyYandex = if (savedAccounts.isEmpty()) loadYandexStreamCache() else emptyList()
                        (legacyYandex + rawList).distinctBy { it.id }
                    }

                    val mergedRaw = trackDatabase.applyRecordsToSongs(baseSongs)
                    val loadedPlaylists = repository.loadUserPlaylists()
                    val listWithCovers = mergedRaw.map { song ->
                        if (song.coverUrl == null && (song.albumArtUri == null || song.albumArtUri.toString().isBlank())) {
                            val gen = coverArtRepository.generateProceduralCover(song.id, song.title, song.artist)
                            song.copy(coverUrl = gen.toString())
                        } else {
                            song
                        }
                    }

                    val sortedFiltered = recomputeFilteredSongs(listWithCovers)
                    val tagsList = collectUniqueTags(listWithCovers)
                    val savedSnapshot = loadSavedQueueSnapshot()

                    // Собираем индекс всех известных треков (текущая библиотека + стриминг-аккаунты) для точного восстановления очереди
                    val allKnownById = HashMap<Long, Song>(listWithCovers.size + 64)
                    savedAccounts.forEach { acc -> acc.tracks.forEach { allKnownById[it.id] = it } }
                    listWithCovers.forEach { allKnownById[it.id] = it }

                    val restoredQueue = if (savedSnapshot != null && savedSnapshot.songIds.isNotEmpty()) {
                        savedSnapshot.songIds.mapNotNull { id -> allKnownById[id] }
                    } else {
                        emptyList()
                    }
                    val restoredSong = if (savedSnapshot != null && savedSnapshot.currentSongId != -1L) {
                        restoredQueue.firstOrNull { it.id == savedSnapshot.currentSongId }
                            ?: allKnownById[savedSnapshot.currentSongId]
                            ?: savedSnapshot.fallbackCurrentSong
                    } else {
                        null
                    }
                    val finalQueue = when {
                        restoredQueue.isNotEmpty() -> {
                            if (restoredSong != null && restoredQueue.none { it.id == restoredSong.id }) {
                                listOf(restoredSong) + restoredQueue
                            } else {
                                restoredQueue
                            }
                        }
                        else -> sortedFiltered
                    }
                    val finalQueueTitle = if (restoredQueue.isNotEmpty() && savedSnapshot != null) {
                        savedSnapshot.queueTitle.ifBlank { "Все треки" }
                    } else {
                        "Все треки"
                    }

                    object {
                        val accounts = savedAccounts
                        val activeAccountId = activeAccId
                        val songs = listWithCovers
                        val filtered = sortedFiltered
                        val playlists = loadedPlaylists
                        val tags = tagsList
                        val queue = finalQueue
                        val queueTitle = finalQueueTitle
                        val song = restoredSong
                        val snapshot = savedSnapshot
                    }
                }

                val restoredPos = if (loadedData.song != null) (loadedData.snapshot?.positionMs ?: 0L) else 0L
                pendingResumePositionMs = restoredPos

                _uiState.update {
                    it.copy(
                        songs = loadedData.songs,
                        filteredSongs = loadedData.filtered,
                        playbackQueue = loadedData.queue,
                        playbackQueueTitle = loadedData.queueTitle,
                        availableTags = loadedData.tags,
                        streamingAccounts = loadedData.accounts,
                        activeAccountId = loadedData.activeAccountId,
                        userPlaylists = loadedData.playlists,
                        currentSong = loadedData.song ?: it.currentSong ?: loadedData.queue.firstOrNull(),
                        currentPositionMs = restoredPos,
                        durationMs = loadedData.song?.durationMs ?: (loadedData.queue.firstOrNull()?.durationMs ?: 0L),
                        isShuffle = loadedData.snapshot?.isShuffle ?: it.isShuffle,
                        repeatMode = loadedData.snapshot?.repeatMode ?: it.repeatMode,
                        isLoading = false
                    )
                }
                MediaNotificationService.syncLibraryCatalog(loadedData.songs, loadedData.playlists, loadedData.accounts)

                // При запуске подготавливаем в ExoPlayer только локальные файлы (file/content).
                // Стриминг (http/https/yandex/vk/soundcloud) загружаем строго по нажатию Play,
                // чтобы сеть/кэш не могли уронить приложение сразу при старте на ГУ.
                val restoredSong = loadedData.song
                val restoredScheme = restoredSong?.contentUri?.scheme?.lowercase()
                val isLocalUri = restoredScheme == "file" || restoredScheme == "content"
                if (restoredSong != null && isLocalUri) {
                    withController { ctrl ->
                        if (ctrl.playbackState == Player.STATE_IDLE) {
                            ctrl.setMediaItem(buildRichMediaItem(restoredSong))
                            ctrl.prepare()
                            if (restoredPos > 0L) {
                                ctrl.seekTo(restoredPos)
                            }
                        }
                    }
                }
            } catch (t: Throwable) {
                t.printStackTrace()
                _uiState.update { it.copy(isLoading = false) }
            }
        }
    }

    fun refreshStoragePermissions() {
        viewModelScope.launch(Dispatchers.IO) {
            val context = getApplication<Application>()
            val scanner = StorageScanner(context)
            val hasAudio = StorageScanner.hasAudioScanPermission(context)
            val hasAll = StorageScanner.hasManageExternalStorage()
            val roots = scanner.collectPublicMusicRoots().map { it.absolutePath }
            _uiState.update {
                it.copy(
                    storageHasAudioPermission = hasAudio,
                    storageHasAllFilesPermission = hasAll,
                    lastScanDirectories = roots
                )
            }
        }
    }

    fun openStorageScanner(isOpen: Boolean) {
        if (isOpen) refreshStoragePermissions()
        _uiState.update { it.copy(isStorageScannerOpen = isOpen) }
    }

    fun rescanStorage() {
        viewModelScope.launch {
            _uiState.update { it.copy(isScanningStorage = true) }
            refreshStoragePermissions()
            val rawList = repository.loadDeviceSongs(triggerMediaScanFirst = true)
            val context = getApplication<Application>()
            val scanOut = withContext(Dispatchers.IO) {
                StorageScanner(context).scanPublicMusicDirectories()
            }
            val savedAccounts = streamingAccountRepo.loadSavedAccounts()
            val activeAcc = savedAccounts.firstOrNull { it.id == _uiState.value.activeAccountId }
            val cachedYandexSongs = withContext(Dispatchers.IO) { loadYandexStreamCache() }
            val scanSummary = withContext(Dispatchers.IO) {
                val mergedRaw = trackDatabase.applyRecordsToSongs(
                    (cachedYandexSongs + (activeAcc?.tracks ?: emptyList()) + rawList).distinctBy { it.id }
                )
                val listWithCovers = mergedRaw.map { song ->
                    if (song.coverUrl == null && (song.albumArtUri == null || song.albumArtUri.toString().isBlank())) {
                        val gen = coverArtRepository.generateProceduralCover(song.id, song.title, song.artist)
                        song.copy(coverUrl = gen.toString())
                    } else {
                        song
                    }
                }
                val sorted = recomputeFilteredSongs(listWithCovers)
                val tagsList = collectUniqueTags(listWithCovers)
                Triple(listWithCovers, sorted, tagsList)
            }
            val (listWithCovers, sorted, tagsList) = scanSummary
            val yandexCount = listWithCovers.count {
                it.folder.contains("Yandex", ignoreCase = true) ||
                it.dataPath.contains("Yandex", ignoreCase = true) ||
                it.album.contains("Мне нравится", ignoreCase = true)
            }
            val corruptSuffix = if (scanOut.skippedCorruptedCount > 0) {
                " · пропущено битых: ${scanOut.skippedCorruptedCount}"
            } else ""
            _uiState.update {
                it.copy(
                    songs = listWithCovers,
                    filteredSongs = sorted,
                    availableTags = tagsList,
                    isScanningStorage = false,
                    lastScanSyncedCount = scanOut.syncedDbCount.coerceAtLeast(listWithCovers.count { s -> !s.isBuiltIn }),
                    statusToastMessage = "Сканирование завершено: ${sorted.size} треков (Яндекс Музыка: $yandexCount$corruptSuffix)"
                )
            }
        }
    }

    private fun resolveActiveYandexToken(): String {
        val accounts = streamingAccountRepo.loadSavedAccounts()
        val activeId = _uiState.value.activeAccountId ?: streamingAccountRepo.getActiveAccountId()
        return accounts.firstOrNull { it.id == activeId && it.providerId == "yandex" }?.credential.orEmpty()
            .ifBlank { yandexSecurePrefs.getString("yandex_oauth_token", "").orEmpty() }
            .ifBlank { accounts.firstOrNull { it.providerId == "yandex" }?.credential.orEmpty() }
    }

    private fun prefetchNextStreamingTrack(currentSong: Song) {
        prefetchJob?.cancel()
        // На автомобильных ГУ (Car Edition) отключаем фоновую предзагрузку следующего трека,
        // чтобы исключить конкуренцию за SimpleCache/RAM/CPU во время потокового воспроизведения
        if (BuildConfig.IS_CAR_EDITION) return
        val list = _uiState.value.playbackQueue.ifEmpty { _uiState.value.filteredSongs }
        if (list.size < 2) return
        val curIdx = list.indexOfFirst { it.id == currentSong.id }
        val nextSong = if (curIdx != -1 && curIdx + 1 < list.size) list[curIdx + 1] else list.firstOrNull() ?: return
        if (nextSong.id == currentSong.id) return
        val cacheKey = StreamCacheManager.cacheKeyForSong(nextSong) ?: return
        val appCtx = getApplication<Application>()

        prefetchJob = viewModelScope.launch(Dispatchers.IO) {
            try {
                if (StreamCacheManager.isTrackFullyCached(appCtx, cacheKey)) return@launch
                val scheme = nextSong.contentUri.scheme?.lowercase()
                val directUrl = when (scheme) {
                    "yandex" -> {
                        val tid = nextSong.contentUri.lastPathSegment?.takeIf { it.isNotBlank() }
                            ?: nextSong.contentUri.toString().substringAfter("yandex://track/", "").trim()
                        val tok = resolveActiveYandexToken()
                        if (tok.isNotBlank() && tid.isNotBlank()) yandexRepository.getDownloadUrl(tok, tid).getOrNull() else null
                    }
                    "vk", "soundcloud", "streamquery" -> {
                        streamingAccountRepo.resolveLazyStreamUrl(nextSong).getOrNull()
                    }
                    "http", "https" -> nextSong.contentUri.toString()
                    else -> null
                }
                if (!directUrl.isNullOrBlank()) {
                    StreamCacheManager.prefetchTrack(appCtx, directUrl, cacheKey)
                    refreshStreamCacheUsage()
                }
            } catch (_: Exception) {
            }
        }
    }

    private fun isOnlineStreamSong(song: Song): Boolean {
        val scheme = song.contentUri.scheme?.lowercase() ?: return false
        return scheme in onlineStreamSchemes
    }

    private fun isOnlineOnlyTrack(song: Song): Boolean {
        if (!isOnlineStreamSong(song)) return false
        val cacheKey = StreamCacheManager.cacheKeyForSong(song)
        if (!cacheKey.isNullOrBlank() && StreamCacheManager.isTrackFullyCached(getApplication(), cacheKey)) {
            return false
        }
        return true
    }

    private fun isNetworkAvailable(): Boolean {
        return try {
            val cm = getApplication<Application>().getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return true
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                val activeNet = cm.activeNetwork ?: return false
                val caps = cm.getNetworkCapabilities(activeNet) ?: return false
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                    (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                        caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) ||
                        caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) ||
                        caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN))
            } else {
                @Suppress("DEPRECATION")
                cm.activeNetworkInfo?.isConnected == true
            }
        } catch (_: Exception) {
            true
        }
    }

    private fun findNextPlayableCandidate(
        fromSong: Song,
        direction: Int = lastSkipDirection,
        offlineOnly: Boolean = false
    ): Song? {
        val list = _uiState.value.playbackQueue.ifEmpty { _uiState.value.filteredSongs }
        if (list.isEmpty()) return null
        val step = if (direction < 0) -1 else 1
        val startIdx = list.indexOfFirst { it.id == fromSong.id }.let { if (it == -1) 0 else it }

        if (_uiState.value.isShuffle && offlineOnly) {
            val offlinePool = list.filter { it.id != fromSong.id && !isOnlineOnlyTrack(it) }
            if (offlinePool.isNotEmpty()) return offlinePool.random()
            return null
        }

        for (offset in 1 until list.size) {
            val idx = ((startIdx + offset * step) % list.size + list.size) % list.size
            val candidate = list[idx]
            if (!offlineOnly || !isOnlineOnlyTrack(candidate)) {
                return candidate
            }
        }
        return null
    }

    private fun handleStreamingPlaybackFailure(failedSong: Song, reason: String, errorCode: Int? = null) {
        val list = _uiState.value.playbackQueue.ifEmpty { _uiState.value.filteredSongs }
        consecutiveStreamSkipCount++
        val networkUp = isNetworkAvailable()
        val isRealNetworkError = !networkUp || isLikelyNetworkError(errorCode, reason)
        val looksOffline = isRealNetworkError || consecutiveStreamSkipCount >= 2

        // Сначала ищем ближайший офлайн-трек (скачанный MP3, локальный файл или трек из дискового кэша)
        val offlineCandidate = findNextPlayableCandidate(
            fromSong = failedSong,
            direction = lastSkipDirection,
            offlineOnly = true
        )
        if (looksOffline && offlineCandidate != null) {
            consecutiveStreamSkipCount = 0
            val msg = if (!networkUp || isLikelyNetworkError(errorCode, reason)) {
                "Нет сети — пропущен онлайн-трек, играет: ${offlineCandidate.title}"
            } else {
                "Сбой онлайн-потока — переключено на офлайн-трек: ${offlineCandidate.title}"
            }
            _uiState.update { it.copy(statusToastMessage = msg) }
            playSong(offlineCandidate, isAutoNavigation = true)
            return
        }

        // Если сеть ещё есть (сбой на конкретном треке) — пробуем следующий трек с защитой от бесконечного цикла
        val maxSkips = list.size.coerceAtMost(8)
        if (!looksOffline && consecutiveStreamSkipCount < maxSkips) {
            val nextCandidate = findNextPlayableCandidate(
                fromSong = failedSong,
                direction = lastSkipDirection,
                offlineOnly = false
            )
            if (nextCandidate != null && nextCandidate.id != failedSong.id) {
                _uiState.update {
                    it.copy(statusToastMessage = "Пропущен недоступный трек: ${failedSong.title}")
                }
                playSong(nextCandidate, isAutoNavigation = true)
                return
            }
        }

        // Если есть хотя бы какой-то офлайн-трек в списке — переключаемся на него вместо остановки с ошибкой
        if (offlineCandidate != null) {
            consecutiveStreamSkipCount = 0
            val msg = if (!networkUp || isLikelyNetworkError(errorCode, reason)) {
                "Нет сети — переключено на офлайн-трек: ${offlineCandidate.title}"
            } else {
                "Ошибка потока ($reason) — играет: ${offlineCandidate.title}"
            }
            _uiState.update { it.copy(statusToastMessage = msg) }
            playSong(offlineCandidate, isAutoNavigation = true)
            return
        }

        // В текущем списке вообще нет локальных/кэшированных треков — останавливаем с точным сообщением
        consecutiveStreamSkipCount = 0
        withController(enqueueIfDisconnected = false) { it.pause() }
        val finalMsg = if (!networkUp || isLikelyNetworkError(errorCode, reason)) {
            "Нет сети: все треки в списке только онлайн. Скачайте нужные (⬇) или выберите «Локальные»."
        } else {
            "Не удалось воспроизвести онлайн-трек: $reason"
        }
        _uiState.update {
            it.copy(
                isPlaying = false,
                statusToastMessage = finalMsg
            )
        }
    }

    fun playSong(
        song: Song,
        isAutoNavigation: Boolean = false,
        explicitQueue: List<Song>? = null,
        queueTitle: String? = null,
        startPositionMs: Long = 0L
    ) {
        streamResolveJob?.cancel()
        if (!isAutoNavigation) {
            consecutiveStreamSkipCount = 0
        }
        pendingResumePositionMs = startPositionMs.coerceAtLeast(0L)

        // Обновляем активную очередь воспроизведения, чтобы она точно сохранялась и восстанавливалась
        _uiState.update { st ->
            when {
                explicitQueue != null && explicitQueue.isNotEmpty() -> {
                    val normalizedQueue = if (explicitQueue.any { it.id == song.id }) explicitQueue else listOf(song) + explicitQueue
                    st.copy(
                        playbackQueue = normalizedQueue,
                        playbackQueueTitle = queueTitle ?: st.playbackQueueTitle
                    )
                }
                !isAutoNavigation && (st.playbackQueue.isEmpty() || st.playbackQueue.none { it.id == song.id }) -> {
                    val base = st.filteredSongs.ifEmpty { st.songs }
                    val normalizedQueue = if (base.any { it.id == song.id }) base else listOf(song) + base
                    st.copy(
                        playbackQueue = normalizedQueue,
                        playbackQueueTitle = queueTitle ?: "Все треки"
                    )
                }
                else -> st
            }
        }

        val appCtx = getApplication<Application>()
        val scheme = song.contentUri.scheme?.lowercase()
        val cacheKey = StreamCacheManager.cacheKeyForSong(song)

        // Если потоковый трек уже полностью закэширован на диске — запускаем мгновенно даже без интернета на трассе!
        if (scheme in setOf("yandex", "vk", "soundcloud", "streamquery") &&
            !cacheKey.isNullOrBlank() &&
            StreamCacheManager.isTrackFullyCached(appCtx, cacheKey)
        ) {
            startPlaybackWithUri(song, Uri.parse("https://cache.local/$cacheKey"), startPositionMs)
            prefetchNextStreamingTrack(song)
            return
        }

        // Автопропуск онлайн-треков при отсутствии сети: сразу прыгаем на ближайший локальный/скачанный/кэшированный трек
        if (isOnlineOnlyTrack(song) && !isNetworkAvailable()) {
            val offlineCandidate = findNextPlayableCandidate(
                fromSong = song,
                direction = lastSkipDirection,
                offlineOnly = true
            )
            if (offlineCandidate != null && offlineCandidate.id != song.id) {
                _uiState.update {
                    it.copy(statusToastMessage = "Нет сети — пропущен онлайн-трек, играет: ${offlineCandidate.title}")
                }
                playSong(offlineCandidate, isAutoNavigation = true)
            } else {
                withController(enqueueIfDisconnected = false) { it.pause() }
                _uiState.update {
                    it.copy(
                        currentSong = song,
                        isPlaying = false,
                        statusToastMessage = "Нет сети: трек только онлайн. Скачайте нужные треки (⬇) для работы без интернета."
                    )
                }
                persistPlaybackSnapshotNow()
            }
            return
        }

        if (scheme == "yandex") {
            val yandexTrackId = song.contentUri.lastPathSegment
                ?.takeIf { it.isNotBlank() }
                ?: song.contentUri.toString().substringAfter("yandex://track/", "").trim()

            _uiState.update {
                it.copy(
                    currentSong = song,
                    isPlaying = false,
                    currentPositionMs = startPositionMs.coerceAtLeast(0L),
                    durationMs = song.durationMs,
                    statusToastMessage = "Потоковая загрузка: ${song.artist} — ${song.title}..."
                )
            }
            persistPlaybackSnapshotNow()

            streamResolveJob = viewModelScope.launch {
                val savedToken = resolveActiveYandexToken()
                if (savedToken.isBlank() || yandexTrackId.isBlank()) {
                    handleStreamingPlaybackFailure(song, "нет токена Яндекс ID")
                    return@launch
                }

                val urlResult = yandexRepository.getDownloadUrl(savedToken, yandexTrackId)
                val directUrl = urlResult.getOrNull()
                if (directUrl.isNullOrBlank()) {
                    val reason = urlResult.exceptionOrNull()?.message ?: "поток недоступен"
                    handleStreamingPlaybackFailure(song, reason)
                    return@launch
                }

                startPlaybackWithUri(song, Uri.parse(directUrl), startPositionMs)
                prefetchNextStreamingTrack(song)
            }
            return
        }

        if (scheme == "vk" || scheme == "soundcloud" || scheme == "streamquery") {
            _uiState.update {
                it.copy(
                    currentSong = song,
                    isPlaying = false,
                    currentPositionMs = startPositionMs.coerceAtLeast(0L),
                    durationMs = song.durationMs,
                    statusToastMessage = "Подключение к потоку: ${song.artist} — ${song.title}..."
                )
            }
            persistPlaybackSnapshotNow()

            streamResolveJob = viewModelScope.launch {
                val resolvedResult = streamingAccountRepo.resolveLazyStreamUrl(song)
                val directUrl = resolvedResult.getOrNull()
                if (directUrl.isNullOrBlank()) {
                    val reason = resolvedResult.exceptionOrNull()?.message ?: "аудиопоток недоступен"
                    handleStreamingPlaybackFailure(song, reason)
                    return@launch
                }
                startPlaybackWithUri(song, Uri.parse(directUrl), startPositionMs)
                prefetchNextStreamingTrack(song)
            }
            return
        }

        startPlaybackWithUri(song, song.contentUri, startPositionMs)
        if (scheme == "http" || scheme == "https") {
            prefetchNextStreamingTrack(song)
        }
    }

    private fun startPlaybackWithUri(song: Song, playableUri: Uri, startPositionMs: Long = 0L) {
        try {
            // Сначала освобождаем Session 0 глобального эквалайзера ДО открытия AudioTrack на Android 9 ГУ,
            // чтобы автомобильный Audio HAL не заглушил наш поток из-за конфликта аудиоэффектов
            GlobalEqualizerService.notifyInternalPlaybackState(getApplication(), true)
            requestNavigatorAwareAudioFocus()
            isDuckedByNavigator = false
            pausedByAudioFocus = false
            val mediaItem = buildRichMediaItem(song, playableUri)
            val useFadeIn = _uiState.value.fadeInOut
            withController { ctrl ->
                ctrl.setMediaItem(mediaItem)
                ctrl.prepare()
                if (startPositionMs > 0L) {
                    ctrl.seekTo(startPositionMs)
                }
                if (useFadeIn) {
                    ctrl.volume = 0.0f
                    ctrl.play()
                    viewModelScope.launch {
                        val steps = 12
                        for (i in 1..steps) {
                            delay(100)
                            if (isDuckedByNavigator) break
                            val progress = i / steps.toFloat()
                            mediaController?.volume = (progress * progress).coerceIn(0f, 1f)
                        }
                    }
                } else {
                    ctrl.volume = 1.0f
                    ctrl.play()
                }
                requestAudioSessionIdFromService(ctrl)
            }
            pendingResumePositionMs = 0L
            ensureMediaNotificationStarted()
            refreshStreamCacheUsage()

            if (currentAudioSessionId > 0) {
                bindAudioSession(currentAudioSessionId)
            }

            val updatedSong = song.copy(playCount = song.playCount + 1, lastPlayedAt = System.currentTimeMillis())

            _uiState.update { state ->
                val updatedSongs = state.songs.map { if (it.id == song.id) updatedSong else it }
                val updatedFiltered = state.filteredSongs.map { if (it.id == song.id) updatedSong else it }
                val updatedQueue = state.playbackQueue.map { if (it.id == song.id) updatedSong else it }
                state.copy(
                    songs = updatedSongs,
                    filteredSongs = updatedFiltered,
                    playbackQueue = updatedQueue,
                    currentSong = updatedSong,
                    isPlaying = true,
                    currentPositionMs = startPositionMs.coerceAtLeast(0L),
                    durationMs = updatedSong.durationMs
                )
            }
            onTrackChangedForLyrics(updatedSong)

            // Обновляем счётчик прослушиваний в SQLite асинхронно на IO (не блокируем старт трека на Main Thread)
            viewModelScope.launch(Dispatchers.IO) {
                try {
                    trackDatabase.incrementPlayCount(song)
                } catch (_: Throwable) {}
            }

            DynamicIslandOverlayService.updateIfShowing(
                getApplication(),
                updatedSong.title,
                updatedSong.artist,
                true
            )
            com.tohsoft.music.widget.PlayerWidgetProvider.updateAllWidgets(
                context = getApplication(),
                song = updatedSong,
                isPlaying = true,
                positionMs = startPositionMs.coerceAtLeast(0L),
                durationMs = updatedSong.durationMs
            )

            persistPlaybackSnapshotNow()

            if (_uiState.value.isAutoEqEnabled && _uiState.value.isEqEnabled) {
                autoApplyEqPresetForSong(updatedSong)
            }
        } catch (e: Throwable) {
            e.printStackTrace()
            _uiState.update {
                it.copy(
                    isPlaying = false,
                    statusToastMessage = "Не удалось запустить трек: ${e.message ?: "проверьте файл или сеть"}"
                )
            }
        }
    }

    fun togglePlayPause() {
        if (isPlayerPlayingNow) {
            pausedByAudioFocus = false
            withController { it.pause() }
            persistPlaybackSnapshotNow()
        } else {
            val state = _uiState.value
            val current = state.currentSong
            if (current == null) {
                val firstTrack = state.playbackQueue.firstOrNull()
                    ?: state.filteredSongs.firstOrNull()
                    ?: state.songs.firstOrNull()
                if (firstTrack != null) {
                    playSong(firstTrack, isAutoNavigation = false)
                } else {
                    _uiState.update {
                        it.copy(statusToastMessage = "Нет треков для воспроизведения")
                    }
                }
                return
            }
            val playbackState = currentPlayerState
            if (playbackState == Player.STATE_IDLE) {
                val resumePos = pendingResumePositionMs.takeIf { it > 0L } ?: state.currentPositionMs
                playSong(current, isAutoNavigation = true, startPositionMs = resumePos)
            } else if (playbackState == Player.STATE_ENDED) {
                requestNavigatorAwareAudioFocus()
                isDuckedByNavigator = false
                withController {
                    it.volume = originalExoVolume.coerceIn(0.05f, 1.0f)
                    it.seekTo(0L)
                    it.play()
                }
                ensureMediaNotificationStarted()
            } else {
                requestNavigatorAwareAudioFocus()
                isDuckedByNavigator = false
                withController {
                    it.volume = originalExoVolume.coerceIn(0.05f, 1.0f)
                    it.play()
                }
                ensureMediaNotificationStarted()
            }
        }
    }

    fun seekTo(positionMs: Long) {
        withController { it.seekTo(positionMs) }
        _uiState.update { it.copy(currentPositionMs = positionMs) }
        persistPlaybackSnapshotNow()
    }

    fun nextSong() {
        val state = _uiState.value
        val list = state.playbackQueue.ifEmpty { state.filteredSongs }
        if (list.isEmpty()) return
        lastSkipDirection = 1

        val nextSongCandidate = if (state.isShuffle) {
            if (!isNetworkAvailable()) {
                val offlinePool = list.filter { !isOnlineOnlyTrack(it) }
                if (offlinePool.isNotEmpty()) offlinePool.random() else list.random()
            } else {
                list.random()
            }
        } else {
            val currentIdx = list.indexOfFirst { it.id == state.currentSong?.id }
            val nextIndex = if (currentIdx != -1 && currentIdx + 1 < list.size) currentIdx + 1 else 0
            list[nextIndex]
        }
        playSong(nextSongCandidate, isAutoNavigation = true)
    }

    fun prevSong() {
        val state = _uiState.value
        val list = state.playbackQueue.ifEmpty { state.filteredSongs }
        if (list.isEmpty()) return
        lastSkipDirection = -1

        if (currentPlayerPositionMs > 3000) {
            seekTo(0)
            return
        }

        val currentIdx = list.indexOfFirst { it.id == state.currentSong?.id }
        val prevIndex = if (currentIdx > 0) currentIdx - 1 else list.size - 1
        playSong(list[prevIndex], isAutoNavigation = true)
    }

    fun toggleShuffle() {
        _uiState.update { it.copy(isShuffle = !it.isShuffle) }
        persistPlaybackSnapshotNow()
    }

    fun toggleRepeat() {
        val nextMode = when (_uiState.value.repeatMode) {
            RepeatMode.NONE -> RepeatMode.ALL
            RepeatMode.ALL -> RepeatMode.ONE
            RepeatMode.ONE -> RepeatMode.NONE
        }
        _uiState.update { it.copy(repeatMode = nextMode) }
        persistPlaybackSnapshotNow()
    }

    fun onSearchQueryChanged(query: String) {
        _uiState.update { state ->
            state.copy(
                searchQuery = query,
                filteredSongs = recomputeFilteredSongs(state.songs, query = query)
            )
        }
    }

    fun setTab(index: Int) {
        _uiState.update { it.copy(activeTab = index) }
    }

    fun openFullPlayer() {
        val state = _uiState.value
        if (state.currentSong != null) {
            _uiState.update { it.copy(isFullPlayerOpen = true) }
        } else {
            val firstTrack = state.playbackQueue.firstOrNull()
                ?: state.filteredSongs.firstOrNull()
                ?: state.songs.firstOrNull()
            if (firstTrack != null) {
                playSong(firstTrack, isAutoNavigation = false)
                _uiState.update { it.copy(isFullPlayerOpen = true) }
            }
        }
    }

    fun closeFullPlayer() {
        _uiState.update { it.copy(isFullPlayerOpen = false) }
    }

    fun openQueueDrawer() {
        val state = _uiState.value
        val effectiveQueue = state.playbackQueue.ifEmpty {
            state.filteredSongs.ifEmpty { state.songs }
        }
        _uiState.update {
            it.copy(
                playbackQueue = effectiveQueue,
                isQueueDrawerOpen = true
            )
        }
    }

    fun closeQueueDrawer() {
        _uiState.update { it.copy(isQueueDrawerOpen = false) }
    }

    fun toggleLyricsView() {
        val nextOpen = !_uiState.value.isLyricsViewOpen
        setLyricsViewOpen(nextOpen)
    }

    fun setLyricsViewOpen(isOpen: Boolean) {
        _uiState.update { it.copy(isLyricsViewOpen = isOpen) }
        val song = _uiState.value.currentSong ?: return
        if (isOpen && loadedLyricsSongId != song.id) {
            loadLyricsForSong(song, forceOnlineRefresh = false)
        }
    }

    fun refreshLyricsOnline() {
        val song = _uiState.value.currentSong ?: return
        loadLyricsForSong(song, forceOnlineRefresh = true)
    }

    fun saveCustomLyrics(rawText: String) {
        val song = _uiState.value.currentSong ?: return
        lyricsLoadJob?.cancel()
        lyricsLoadJob = viewModelScope.launch {
            val result = lyricsRepository.saveCustomLyrics(song.id, rawText)
            loadedLyricsSongId = song.id
            _uiState.update {
                it.copy(
                    lyricsLines = result.parsed.lines,
                    isLyricsSynced = result.parsed.isSynced,
                    lyricsSourceLabel = result.parsed.sourceLabel,
                    lyricsRawText = result.rawText,
                    isLoadingLyrics = false,
                    statusToastMessage = if (result.parsed.lines.isNotEmpty()) {
                        if (result.parsed.isSynced) "✓ Синхронный текст (LRC) сохранён" else "✓ Текст песни сохранён"
                    } else {
                        "Текст песни очищен"
                    }
                )
            }
        }
    }

    private fun onTrackChangedForLyrics(song: Song) {
        if (loadedLyricsSongId == song.id) return
        lyricsLoadJob?.cancel()
        loadedLyricsSongId = null
        _uiState.update {
            it.copy(
                lyricsLines = emptyList(),
                isLyricsSynced = false,
                lyricsSourceLabel = "",
                lyricsRawText = "",
                isLoadingLyrics = false
            )
        }
        if (_uiState.value.isLyricsViewOpen) {
            loadLyricsForSong(song, forceOnlineRefresh = false)
        }
    }

    private fun loadLyricsForSong(song: Song, forceOnlineRefresh: Boolean) {
        lyricsLoadJob?.cancel()
        _uiState.update { it.copy(isLoadingLyrics = true) }
        lyricsLoadJob = viewModelScope.launch {
            val result = lyricsRepository.loadLyrics(song, forceOnlineRefresh = forceOnlineRefresh)
            if (_uiState.value.currentSong?.id != song.id) return@launch
            loadedLyricsSongId = song.id
            _uiState.update {
                it.copy(
                    lyricsLines = result.parsed.lines,
                    isLyricsSynced = result.parsed.isSynced,
                    lyricsSourceLabel = result.parsed.sourceLabel,
                    lyricsRawText = result.rawText,
                    isLoadingLyrics = false,
                    statusToastMessage = if (forceOnlineRefresh && result.parsed.lines.isEmpty()) {
                        "Синхронный текст не найден онлайн — можно вставить LRC вручную"
                    } else {
                        it.statusToastMessage
                    }
                )
            }
        }
    }

    fun playFromQueue(index: Int) {
        val state = _uiState.value
        val queue = state.playbackQueue
        if (index !in queue.indices) return
        playSong(
            song = queue[index],
            explicitQueue = queue,
            queueTitle = state.playbackQueueTitle,
            isAutoNavigation = false
        )
    }

    fun moveQueueItem(fromIndex: Int, toIndex: Int) {
        val state = _uiState.value
        val updated = com.tohsoft.music.util.PlaybackQueueUtils.moveItem(
            list = state.playbackQueue,
            fromIndex = fromIndex,
            toIndex = toIndex
        )
        if (updated === state.playbackQueue) return
        _uiState.update { it.copy(playbackQueue = updated) }
        persistPlaybackSnapshotNow()
    }

    fun removeQueueItem(index: Int) {
        val state = _uiState.value
        val queue = state.playbackQueue
        if (index !in queue.indices) return
        val removedSong = queue[index]
        val wasCurrent = state.currentSong?.id == removedSong.id
        val wasPlaying = isPlayerPlayingNow || state.isPlaying
        val updatedQueue = com.tohsoft.music.util.PlaybackQueueUtils.removeAt(queue, index)

        if (!wasCurrent) {
            _uiState.update {
                it.copy(
                    playbackQueue = updatedQueue,
                    statusToastMessage = "Удалено из очереди: ${removedSong.title}"
                )
            }
            persistPlaybackSnapshotNow()
            return
        }

        val replacement = com.tohsoft.music.util.PlaybackQueueUtils.nextSongAfterRemoval(
            queueBefore = queue,
            removedIndex = index,
            currentSongId = state.currentSong?.id
        )
        if (replacement == null) {
            withController {
                it.pause()
                it.stop()
                it.clearMediaItems()
            }
            _uiState.update {
                it.copy(
                    playbackQueue = emptyList(),
                    currentSong = null,
                    isPlaying = false,
                    currentPositionMs = 0L,
                    durationMs = 0L,
                    isFullPlayerOpen = false,
                    statusToastMessage = "Очередь очищена"
                )
            }
            persistPlaybackSnapshotNow()
        } else if (wasPlaying) {
            playSong(
                song = replacement,
                explicitQueue = updatedQueue,
                queueTitle = state.playbackQueueTitle,
                isAutoNavigation = true
            )
        } else {
            withController {
                it.pause()
                it.stop()
                it.clearMediaItems()
            }
            _uiState.update {
                it.copy(
                    playbackQueue = updatedQueue,
                    currentSong = replacement,
                    isPlaying = false,
                    currentPositionMs = 0L,
                    durationMs = replacement.durationMs,
                    statusToastMessage = "Удалено из очереди: ${removedSong.title}"
                )
            }
            persistPlaybackSnapshotNow()
        }
    }

    fun clearUpcomingQueue() {
        val state = _uiState.value
        if (state.playbackQueue.isEmpty()) return
        val kept = com.tohsoft.music.util.PlaybackQueueUtils.clearExceptCurrent(
            queue = state.playbackQueue,
            currentSongId = state.currentSong?.id
        )
        _uiState.update {
            it.copy(
                playbackQueue = kept,
                statusToastMessage = if (kept.isNotEmpty()) {
                    "Очередь очищена (оставлен текущий трек)"
                } else {
                    "Очередь очищена"
                }
            )
        }
        persistPlaybackSnapshotNow()
    }

    fun removeItemsFromPlaybackQueue(indices: Set<Int>) {
        if (indices.isEmpty()) return
        val state = _uiState.value
        val queue = state.playbackQueue
        if (queue.isEmpty()) return
        val validIndices = indices.filter { it in queue.indices }.toSet()
        if (validIndices.isEmpty()) return

        val updatedQueue = com.tohsoft.music.util.PlaybackQueueUtils.removeIndices(queue, validIndices)
        val currentId = state.currentSong?.id
        val currentStillPresent = currentId != null && updatedQueue.any { it.id == currentId }
        if (currentStillPresent || currentId == null) {
            _uiState.update {
                it.copy(
                    playbackQueue = updatedQueue,
                    statusToastMessage = "Удалено из очереди: ${validIndices.size}"
                )
            }
            persistPlaybackSnapshotNow()
            return
        }

        val wasPlaying = state.isPlaying
        val replacement = updatedQueue.firstOrNull()
        if (replacement == null) {
            withController {
                it.pause()
                it.stop()
                it.clearMediaItems()
            }
            _uiState.update {
                it.copy(
                    playbackQueue = emptyList(),
                    currentSong = null,
                    isPlaying = false,
                    currentPositionMs = 0L,
                    durationMs = 0L,
                    isFullPlayerOpen = false,
                    statusToastMessage = "Очередь очищена"
                )
            }
            persistPlaybackSnapshotNow()
        } else if (wasPlaying) {
            playSong(
                song = replacement,
                explicitQueue = updatedQueue,
                queueTitle = state.playbackQueueTitle,
                isAutoNavigation = true
            )
        } else {
            withController {
                it.pause()
                it.stop()
                it.clearMediaItems()
            }
            _uiState.update {
                it.copy(
                    playbackQueue = updatedQueue,
                    currentSong = replacement,
                    isPlaying = false,
                    currentPositionMs = 0L,
                    durationMs = replacement.durationMs,
                    statusToastMessage = "Удалено из очереди: ${validIndices.size}"
                )
            }
            persistPlaybackSnapshotNow()
        }
    }

    fun setPlaybackSpeed(speed: Float) {
        val clamped = com.tohsoft.music.util.PlaybackSpeedPolicy.clampSpeed(speed)
        prefs.edit().putFloat("playbackSpeed", clamped).apply()
        withController { it.setPlaybackSpeed(clamped) }
        val label = com.tohsoft.music.util.PlaybackSpeedPolicy.formatSpeedLabel(clamped)
        _uiState.update {
            it.copy(
                playbackSpeed = clamped,
                statusToastMessage = "Скорость воспроизведения: $label"
            )
        }
    }

    fun cyclePlaybackSpeed() {
        val next = com.tohsoft.music.util.PlaybackSpeedPolicy.nextCycleSpeed(_uiState.value.playbackSpeed)
        setPlaybackSpeed(next)
    }

    fun toggleSkipSilence(enabled: Boolean) {
        prefs.edit().putBoolean("skipSilenceEnabled", enabled).apply()
        withController { sendSkipSilenceCommand(it, enabled) }
        _uiState.update {
            it.copy(
                skipSilenceEnabled = enabled,
                statusToastMessage = if (enabled) "⏩ Пропуск тишины включён" else "Пропуск тишины выключен"
            )
        }
    }

    fun playSmartPlaylist(smartId: String, title: String) {
        val allSongs = _uiState.value.songs
        val tracks = com.tohsoft.music.util.SmartPlaylistEngine.buildSmartTracks(smartId, allSongs)
        if (tracks.isEmpty()) {
            _uiState.update { it.copy(statusToastMessage = "Плейлист «$title» пока пуст — послушайте несколько треков") }
            return
        }
        playSong(
            song = tracks.first(),
            explicitQueue = tracks,
            queueTitle = title
        )
    }

    fun saveQueueAsPlaylist(name: String, icon: String = "🎶", colorHex: String = "#00C996") {
        val state = _uiState.value
        val queue = state.playbackQueue.ifEmpty { state.filteredSongs }
        val songIds = queue.map { it.id }.distinct()
        if (songIds.isEmpty()) {
            _uiState.update { it.copy(statusToastMessage = "Очередь пуста — нечего сохранять") }
            return
        }
        val trimmed = name.trim().ifBlank {
            com.tohsoft.music.util.PlaybackQueueUtils.suggestPlaylistName(state.playbackQueueTitle)
        }
        val newPl = com.tohsoft.music.data.model.UserPlaylist(
            name = trimmed,
            icon = icon,
            colorHex = colorHex,
            songIds = songIds
        )
        val updated = listOf(newPl) + state.userPlaylists
        repository.saveUserPlaylists(updated)
        MediaNotificationService.syncLibraryCatalog(state.songs, updated, state.streamingAccounts)
        _uiState.update {
            it.copy(
                userPlaylists = updated,
                playbackQueueTitle = trimmed,
                statusToastMessage = "✓ Плейлист «$trimmed» сохранён (${songIds.size} треков)"
            )
        }
        persistPlaybackSnapshotNow()
    }

    fun openSongMenu(song: Song) {
        _uiState.update { it.copy(isSongMenuOpen = true, selectedSongForMenu = song) }
    }

    fun closeSongMenu() {
        _uiState.update { it.copy(isSongMenuOpen = false) }
    }

    fun openSleepTimerDialog(isOpen: Boolean) {
        _uiState.update { it.copy(isSleepTimerDialogOpen = isOpen) }
    }

    fun startSleepTimer(seconds: Int) {
        val safeSeconds = seconds.coerceIn(1, com.tohsoft.music.util.SleepTimerUtils.MAX_TIMER_SECONDS)
        sleepTimerJob?.cancel()
        sleepTimerJob = null

        if (isSleepTimerFading) {
            withController { it.volume = originalExoVolume }
            isSleepTimerFading = false
        } else {
            originalExoVolume = com.tohsoft.music.util.SleepTimerUtils.safeBaseVolume(
                currentPlayerVolume = currentPlayerVolume,
                previousBaseVolume = originalExoVolume
            )
        }

        val initialMins = com.tohsoft.music.util.SleepTimerUtils.toDisplayMinutes(safeSeconds)
        val formatted = com.tohsoft.music.util.SleepTimerUtils.formatRemaining(safeSeconds)
        _uiState.update {
            it.copy(
                sleepTimerMinutesLeft = initialMins,
                sleepTimerSecondsLeft = safeSeconds,
                sleepTimerEndOfTrack = false,
                isSleepTimerDialogOpen = false,
                statusToastMessage = "⏱ Таймер сна: $formatted"
            )
        }

        sleepTimerJob = viewModelScope.launch {
            var remaining = safeSeconds
            while (remaining > 0 && isActive) {
                delay(1000L)
                remaining--
                val minsLeft = com.tohsoft.music.util.SleepTimerUtils.toDisplayMinutes(remaining)
                _uiState.update {
                    it.copy(
                        sleepTimerMinutesLeft = if (remaining > 0) minsLeft else 0,
                        sleepTimerSecondsLeft = remaining
                    )
                }

                // Плавное снижение громкости трека за последние 5 секунд (Crossfade 5 сек)
                if (remaining in 1..com.tohsoft.music.util.SleepTimerUtils.FADE_OUT_DURATION_SECONDS) {
                    isSleepTimerFading = true
                    val fadeVol = com.tohsoft.music.util.SleepTimerUtils.computeFadeVolume(
                        originalVolume = originalExoVolume,
                        remainingSeconds = remaining
                    )
                    withController(enqueueIfDisconnected = false) { it.volume = fadeVol }
                }
            }

            if (isActive) {
                withController(enqueueIfDisconnected = false) { it.pause() }
                delay(150L)
                isSleepTimerFading = false
                withController(enqueueIfDisconnected = false) { it.volume = originalExoVolume }
                _uiState.update {
                    it.copy(
                        isPlaying = false,
                        sleepTimerMinutesLeft = null,
                        sleepTimerSecondsLeft = null,
                        sleepTimerEndOfTrack = false,
                        statusToastMessage = "⏱ Таймер сна: воспроизведение остановлено"
                    )
                }
                persistPlaybackSnapshotNow()
            }
        }
    }

    fun startSleepTimerEndOfTrack() {
        sleepTimerJob?.cancel()
        sleepTimerJob = null
        if (isSleepTimerFading) {
            withController { it.volume = originalExoVolume }
            isSleepTimerFading = false
        } else {
            originalExoVolume = com.tohsoft.music.util.SleepTimerUtils.safeBaseVolume(
                currentPlayerVolume = currentPlayerVolume,
                previousBaseVolume = originalExoVolume
            )
        }
        _uiState.update {
            it.copy(
                sleepTimerMinutesLeft = null,
                sleepTimerSecondsLeft = null,
                sleepTimerEndOfTrack = true,
                isSleepTimerDialogOpen = false,
                statusToastMessage = "⏱ Таймер сна: остановка в конце текущего трека"
            )
        }
    }

    fun extendSleepTimerByMinutes(extraMinutes: Int = 5) {
        val extendedSeconds = com.tohsoft.music.util.SleepTimerUtils.computeExtendedSeconds(
            currentRemainingSeconds = _uiState.value.sleepTimerSecondsLeft,
            extraMinutes = extraMinutes
        )
        startSleepTimer(extendedSeconds)
    }

    fun cancelSleepTimer() {
        sleepTimerJob?.cancel()
        sleepTimerJob = null
        isSleepTimerFading = false
        withController(enqueueIfDisconnected = false) { it.volume = originalExoVolume }
        _uiState.update {
            it.copy(
                sleepTimerMinutesLeft = null,
                sleepTimerSecondsLeft = null,
                sleepTimerEndOfTrack = false,
                isSleepTimerDialogOpen = false,
                statusToastMessage = "⏱ Таймер сна отключён"
            )
        }
    }

    fun openHideTabsDialog(isOpen: Boolean) {
        _uiState.update { it.copy(isHideTabsDialogOpen = isOpen) }
    }

    fun toggleVisibleTab(tabName: String) {
        val current = _uiState.value.visibleTabs.toMutableSet()
        if (current.contains(tabName)) {
            if (current.size > 1) current.remove(tabName)
        } else {
            current.add(tabName)
        }
        prefs.edit().putStringSet("visibleTabs", current).apply()
        _uiState.update { it.copy(visibleTabs = current) }
    }

    fun openPropertiesDialog(isOpen: Boolean, song: Song? = null) {
        _uiState.update { it.copy(isPropertiesDialogOpen = isOpen, selectedSongForMenu = song ?: it.currentSong) }
    }

    fun openThemePicker(isOpen: Boolean) {
        _uiState.update { it.copy(isThemePickerOpen = isOpen) }
    }

    fun setTheme(theme: String) {
        prefs.edit().putString("currentTheme", theme).apply()
        _uiState.update { it.copy(currentTheme = theme, isThemePickerOpen = false) }
    }

    fun openWallpaperPicker(isOpen: Boolean) {
        _uiState.update { it.copy(isWallpaperPickerOpen = isOpen) }
    }

    fun openBlacklistFoldersDialog(isOpen: Boolean) {
        _uiState.update { it.copy(isBlacklistFoldersDialogOpen = isOpen) }
    }

    fun toggleBlacklistFolder(folderName: String) {
        val current = _uiState.value.blacklistedFolders.toMutableSet()
        if (current.contains(folderName)) {
            current.remove(folderName)
        } else {
            current.add(folderName)
        }
        prefs.edit().putStringSet("blacklistedFolders", current).apply()
        _uiState.update { it.copy(blacklistedFolders = current) }
        val filtered = filterAndProcessSongs(_uiState.value.songs, _uiState.value.hideShortSongs, current)
        _uiState.update { it.copy(filteredSongs = sortTrackList(filtered, it.sortMode)) }
    }

    fun openLanguageDialog(isOpen: Boolean) {
        _uiState.update { it.copy(isLanguageDialogOpen = isOpen) }
    }

    fun setLanguage(language: String) {
        prefs.edit().putString("currentLanguage", language).apply()
        _uiState.update { it.copy(currentLanguage = language, isLanguageDialogOpen = false) }
    }

    fun openSmartShareDialog(isOpen: Boolean) {
        _uiState.update { it.copy(isSmartShareDialogOpen = isOpen) }
    }

    fun clearStatusToast() {
        _uiState.update { it.copy(statusToastMessage = null) }
    }

    fun toggleSetting(key: String, value: Boolean) {
        prefs.edit().putBoolean(key, value).apply()
        _uiState.update {
            when (key) {
                "rememberPlayback" -> it.copy(rememberPlayback = value)
                "lockScreenPlayer" -> it.copy(lockScreenPlayer = value)
                "fadeInOut" -> it.copy(fadeInOut = value)
                "shakeToSkip" -> it.copy(shakeToSkip = value)
                "gridAlbumView" -> it.copy(gridAlbumView = value)
                "hideShortSongs" -> {
                    val updatedFiltered = filterAndProcessSongs(it.songs, value, it.blacklistedFolders)
                    it.copy(hideShortSongs = value, filteredSongs = sortTrackList(updatedFiltered, it.sortMode))
                }
                else -> it
            }
        }
    }

    fun openEqualizer() {
        _uiState.update { it.copy(isEqualizerOpen = true) }
    }

    /**
     * Вызывается из MainActivity при запуске системной панели эквалайзера из сторонних приложений
     * (например, Яндекс Музыка внутри Яндекс Навигатора на ГУ).
     */
    fun openEqualizerForExternalSession(externalSessionId: Int, packageName: String?) {
        GlobalEqualizerService.setGlobalEqEnabledInPrefs(getApplication(), true)
        _uiState.update {
            it.copy(
                isEqualizerOpen = true,
                isEqEnabled = true,
                isGlobalEqForExternalEnabled = true
            )
        }
        applyCurrentEqStateToProcessors(persistAndSyncGlobal = true)
        GlobalEqualizerService.startOrSync(
            context = getApplication(),
            externalSessionId = externalSessionId,
            packageName = packageName
        )
        GlobalEqualizerService.notifyInternalPlaybackState(getApplication(), isPlayerPlayingNow)
    }

    fun toggleGlobalEqForExternal(enabled: Boolean) {
        val app = getApplication<Application>()
        if (enabled && _uiState.value.isExternalEqSafeModeActive) {
            // Пользователь явно включает наш системный EQ поверх стороннего — отключаем безопасный режим с предупреждением
            GlobalEqualizerService.setExternalEqSafeModePrefEnabled(app, false)
            refreshExternalEqualizerDetection(applyNow = false)
        }
        GlobalEqualizerService.setGlobalEqEnabledInPrefs(app, enabled)
        val extEq = _uiState.value.detectedExternalEqName
        _uiState.update {
            it.copy(
                isGlobalEqForExternalEnabled = enabled,
                statusToastMessage = if (enabled) {
                    if (extEq != null) {
                        "⚠️ Системный EQ включён, но активен $extEq — при пропадании звука включите безопасный режим"
                    } else {
                        "🎛️ Системный эквалайзер включён (Я.Навигатор / Я.Музыка / Session 0)"
                    }
                } else {
                    "Системный эквалайзер для сторонних приложений отключён"
                }
            )
        }
        if (enabled) {
            applyCurrentEqStateToProcessors(persistAndSyncGlobal = true)
            GlobalEqualizerService.startOrSync(app)
            GlobalEqualizerService.notifyInternalPlaybackState(app, isPlayerPlayingNow)
        } else {
            GlobalEqualizerService.stop(app)
        }
    }

    /**
     * Иерархический шаг назад для ГУ без системной панели навигации.
     * Возвращает true, если закрыт диалог/оверлей/подвкладка/вкладка внутри приложения;
     * возвращает false, если пользователь уже на корневом экране «Песни» (можно свернуть на главный экран ГУ).
     */
    fun handleBackNavigation(): Boolean {
        val st = _uiState.value
        return when {
            st.isSongMenuOpen -> { closeSongMenu(); true }
            st.isAddToPlaylistOpen -> { closeAddToPlaylistDialog(); true }
            st.isCreatePlaylistOpen -> { openCreatePlaylistDialog(false); true }
            st.isPropertiesDialogOpen -> { openPropertiesDialog(false); true }
            st.isDeleteDialogOpen -> { dismissDeleteDialog(); true }
            st.isSleepTimerDialogOpen -> { openSleepTimerDialog(false); true }
            st.isHideTabsDialogOpen -> { openHideTabsDialog(false); true }
            st.isThemePickerOpen -> { openThemePicker(false); true }
            st.isWallpaperPickerOpen -> { openWallpaperPicker(false); true }
            st.isBlacklistFoldersDialogOpen -> { openBlacklistFoldersDialog(false); true }
            st.isLanguageDialogOpen -> { openLanguageDialog(false); true }
            st.isSmartShareDialogOpen -> { openSmartShareDialog(false); true }
            st.isYandexModalOpen -> { openYandexModal(false); true }
            st.isOnlineSearchOpen -> { openOnlineSearch(false); true }
            st.isStorageScannerOpen -> { openStorageScanner(false); true }
            st.isAccountsModalOpen -> { openAccountsModal(false); true }
            st.isBluetoothDialogOpen -> { openBluetoothDialog(false); true }
            st.availableUpdate != null && !st.isDownloadingUpdate -> { dismissUpdateDialog(); true }
            st.isEqualizerOpen -> { closeEqualizer(); true }
            st.isQueueDrawerOpen -> { closeQueueDrawer(); true }
            st.isFullPlayerOpen && st.isLyricsViewOpen -> { setLyricsViewOpen(false); true }
            st.isFullPlayerOpen -> { closeFullPlayer(); true }
            st.activeTab == 1 && st.selectedFolder != null -> { selectFolder(null); true }
            st.activeTab == 2 && st.selectedPlaylistId != null -> { selectPlaylist(null); true }
            st.activeTab != 0 -> { setTab(0); true }
            st.searchQuery.isNotBlank() -> { onSearchQueryChanged(""); true }
            st.activeGenreFilter != "Все" -> { setGenreFilter("Все"); true }
            st.activeTagFilter.isNotBlank() -> { setTagFilter(""); true }
            else -> false
        }
    }

    fun closeEqualizer() {
        _uiState.update { it.copy(isEqualizerOpen = false) }
    }

    private fun applyCurrentEqStateToProcessors(persistAndSyncGlobal: Boolean = true) {
        val st = _uiState.value
        // Программный AudiophileDSPProcessor внутри MediaNotificationService — единственный авторитетный тракт
        // для 10-полосного / параметрического EQ, Preamp, Bass/Treble Shelf, Crossfeed и Soft Limiter.
        withController { ctrl ->
            sendDspConfigCommand(ctrl, st)
        }

        // Чтобы исключить двойную эквализацию (+6 dB + +6 dB и тройной BassBoost на смартфонах),
        // аппаратный EqualizerManager на сессии самого плеера получает плоский EQ/Bass/Treble/Preamp
        // и отвечает ТОЛЬКО за эффекты, которых нет в программном DSP (PresetReverb и ручной LoudnessGain).
        equalizerManager?.applyFullState(
            enabled = st.isEqEnabled && (st.loudnessGain != 0 || st.reverbPreset != 0.toShort()),
            bands = listOf(0, 0, 0, 0, 0, 0, 0, 0, 0, 0),
            bassBoostPercent = 0,
            treblePercent = 30,
            virtualizerPercent = 0,
            loudnessMb = st.loudnessGain,
            reverbPreset = st.reverbPreset,
            preamp = 0.0f
        )

        if (persistAndSyncGlobal) {
            GlobalEqualizerService.saveEqSettingsToPrefs(
                context = getApplication(),
                enabled = st.isEqEnabled,
                preset = st.activeEqPreset,
                bands = st.eqBands,
                bassBoost = st.bassBoost,
                treble = st.trebleLevel,
                virtualizer = st.virtualizer,
                loudnessMb = st.loudnessGain,
                reverb = st.reverbPreset,
                preampDb = st.eqPreampDb
            )
            GlobalEqualizerService.syncIfRunning(getApplication())
        }
    }

    fun toggleEqEnabled(enabled: Boolean) {
        _uiState.update { it.copy(isEqEnabled = enabled) }
        if (!enabled) {
            try {
                equalizerManager?.release()
            } catch (_: Throwable) {}
            equalizerManager = null
            unbindAudioSession()
        } else if (!_uiState.value.isExternalEqSafeModeActive && currentAudioSessionId > 0) {
            lastBoundSessionId = 0
            bindAudioSession(currentAudioSessionId)
        }
        applyCurrentEqStateToProcessors(persistAndSyncGlobal = true)
    }

    fun applyEqPreset(presetName: String, isAutomatic: Boolean = false) {
        val preset = EqualizerManager.PRESETS.firstOrNull { it.name == presetName }
        if (preset == null) {
            val applied = equalizerManager?.applyPreset(presetName)
            val bands = equalizerManager?.getAllBandLevels() ?: _uiState.value.eqBands
            if (!isAutomatic) {
                hasUserCustomizedBass = false
                prefs.edit().putBoolean(com.tohsoft.music.util.EqBassPolicy.KEY_USER_CUSTOMIZED_BASS, false).apply()
            }
            _uiState.update {
                val resolvedBass = com.tohsoft.music.util.EqBassPolicy.resolveBassForPreset(
                    currentBassPercent = it.bassBoost,
                    presetBassPercent = applied?.bassBoost ?: it.bassBoost,
                    userCustomizedBass = hasUserCustomizedBass,
                    isAutomatic = isAutomatic
                )
                it.copy(
                    activeEqPreset = presetName,
                    eqBands = bands,
                    eqBandFreqsHz = DEFAULT_BAND_FREQS_HZ,
                    eqBandQFactors = DEFAULT_BAND_Q_FACTORS,
                    bassBoost = resolvedBass,
                    trebleLevel = applied?.treble ?: it.trebleLevel,
                    eqPreampDb = applied?.preampDb ?: it.eqPreampDb,
                    virtualizer = applied?.virtualizer ?: it.virtualizer,
                    reverbPreset = applied?.reverb ?: it.reverbPreset
                )
            }
            applyCurrentEqStateToProcessors(persistAndSyncGlobal = true)
            return
        }

        // Если пресет задаёт параметрические полосы (EqParametricBand), маппим их реальные частоты и Q в ближайшие слоты
        val mappedFreqs = DEFAULT_BAND_FREQS_HZ.toMutableList()
        val mappedQs = DEFAULT_BAND_Q_FACTORS.toMutableList()
        if (preset.parametricBands.isNotEmpty()) {
            val usedSlots = mutableSetOf<Int>()
            for (pb in preset.parametricBands) {
                var bestIdx = -1
                var bestDist = Double.MAX_VALUE
                for (i in DEFAULT_BAND_FREQS_HZ.indices) {
                    if (i in usedSlots) continue
                    val dist = kotlin.math.abs(kotlin.math.ln(pb.freqHz.coerceAtLeast(20).toDouble() / DEFAULT_BAND_FREQS_HZ[i].toDouble()))
                    if (dist < bestDist) {
                        bestDist = dist
                        bestIdx = i
                    }
                }
                if (bestIdx in mappedFreqs.indices) {
                    usedSlots.add(bestIdx)
                    mappedFreqs[bestIdx] = pb.freqHz.coerceIn(20, 20000)
                    mappedQs[bestIdx] = pb.qFactor.coerceIn(0.3f, 5.0f)
                }
            }
        }

        // Обновляем параметры пресета в UI и DSP.
        // При автоматическом переключении на новом треке НЕ перезаписываем изменённый пользователем бас
        // и не задираем его до 45% (используем базовые 15%).
        if (!isAutomatic) {
            hasUserCustomizedBass = false
            prefs.edit().putBoolean(com.tohsoft.music.util.EqBassPolicy.KEY_USER_CUSTOMIZED_BASS, false).apply()
        }
        _uiState.update {
            val resolvedBass = com.tohsoft.music.util.EqBassPolicy.resolveBassForPreset(
                currentBassPercent = it.bassBoost,
                presetBassPercent = preset.bassBoost,
                userCustomizedBass = hasUserCustomizedBass,
                isAutomatic = isAutomatic
            )
            it.copy(
                activeEqPreset = preset.name,
                eqBands = preset.bands,
                eqBandFreqsHz = mappedFreqs,
                eqBandQFactors = mappedQs,
                bassBoost = resolvedBass,
                trebleLevel = preset.treble,
                eqPreampDb = preset.preampDb,
                virtualizer = preset.virtualizer,
                reverbPreset = preset.reverb
            )
        }
        applyCurrentEqStateToProcessors(persistAndSyncGlobal = true)
    }

    fun setEqBand(band: Int, level: Int) {
        val updated = _uiState.value.eqBands.toMutableList()
        if (band in updated.indices) {
            updated[band] = level.coerceIn(-15, 15)
        }
        _uiState.update { it.copy(eqBands = updated, activeEqPreset = "Пользовательский") }
        applyCurrentEqStateToProcessors(persistAndSyncGlobal = true)
    }

    fun setEqBandFreq(band: Int, freqHz: Int) {
        val updated = _uiState.value.eqBandFreqsHz.toMutableList()
        if (band in updated.indices) {
            updated[band] = freqHz.coerceIn(20, 20000)
        }
        _uiState.update { it.copy(eqBandFreqsHz = updated, activeEqPreset = "Пользовательский") }
        applyCurrentEqStateToProcessors(persistAndSyncGlobal = false)
    }

    fun setEqBandQ(band: Int, q: Float) {
        val updated = _uiState.value.eqBandQFactors.toMutableList()
        if (band in updated.indices) {
            updated[band] = q.coerceIn(0.3f, 5.0f)
        }
        _uiState.update { it.copy(eqBandQFactors = updated, activeEqPreset = "Пользовательский") }
        applyCurrentEqStateToProcessors(persistAndSyncGlobal = false)
    }

    fun setBassBoost(strength: Int) {
        val clamped = strength.coerceIn(0, 100)
        hasUserCustomizedBass = true
        prefs.edit()
            .putBoolean(com.tohsoft.music.util.EqBassPolicy.KEY_USER_CUSTOMIZED_BASS, true)
            .putInt(GlobalEqualizerService.KEY_EQ_BASS, clamped)
            .apply()
        _uiState.update { it.copy(bassBoost = clamped) }
        applyCurrentEqStateToProcessors(persistAndSyncGlobal = true)
    }

    fun setVirtualizer(strength: Int) {
        val clamped = strength.coerceIn(0, 100)
        _uiState.update { it.copy(virtualizer = clamped) }
        applyCurrentEqStateToProcessors(persistAndSyncGlobal = true)
    }

    fun setLoudness(gain: Int) {
        val clamped = gain.coerceIn(0, 1000)
        _uiState.update { it.copy(loudnessGain = clamped) }
        applyCurrentEqStateToProcessors(persistAndSyncGlobal = true)
    }

    fun setReverb(preset: Short) {
        _uiState.update { it.copy(reverbPreset = preset) }
        applyCurrentEqStateToProcessors(persistAndSyncGlobal = true)
    }

    fun resetEq() {
        hasUserCustomizedBass = false
        prefs.edit()
            .putBoolean(com.tohsoft.music.util.EqBassPolicy.KEY_USER_CUSTOMIZED_BASS, false)
            .putInt(GlobalEqualizerService.KEY_EQ_BASS, com.tohsoft.music.util.EqBassPolicy.DEFAULT_BASS_PERCENT)
            .apply()
        _uiState.update {
            it.copy(
                activeEqPreset = "Normal (Плоский)",
                eqBands = listOf(0, 0, 0, 0, 0, 0, 0, 0, 0, 0),
                eqBandFreqsHz = DEFAULT_BAND_FREQS_HZ,
                eqBandQFactors = DEFAULT_BAND_Q_FACTORS,
                eqPreampDb = 0.0f,
                bassBoost = com.tohsoft.music.util.EqBassPolicy.DEFAULT_BASS_PERCENT,
                trebleLevel = 30,
                virtualizer = 0,
                loudnessGain = 0,
                reverbPreset = 0
            )
        }
        applyCurrentEqStateToProcessors(persistAndSyncGlobal = true)
    }

    private fun sortTrackList(list: List<Song>, mode: TrackSortMode): List<Song> {
        return when (mode) {
            TrackSortMode.TITLE_ASC -> list.sortedBy { it.title.lowercase() }
            TrackSortMode.ARTIST -> list.sortedBy { it.artist.lowercase() }
            TrackSortMode.ALBUM -> list.sortedBy { it.album.lowercase() }
            TrackSortMode.FOLDER -> list.sortedWith(compareBy({ it.folderName.lowercase() }, { it.title.lowercase() }))
            TrackSortMode.DURATION -> list.sortedByDescending { it.durationMs }
            TrackSortMode.MOST_PLAYED -> list.sortedWith(compareByDescending<Song> { it.playCount }.thenBy { it.title.lowercase() })
        }
    }

    private fun autoApplyEqPresetForSong(song: Song) {
        val allPresets = EqualizerManager.PRESETS
        val query = (song.genre + " " + song.folder + " " + song.title + " " + song.recommendedPreset).lowercase()
        val matched = when {
            query.contains("synthwave") || query.contains("cyberpunk") || query.contains("edm") || query.contains("club") ->
                allPresets.firstOrNull { it.name.contains("Electronic") }
            query.contains("metal") || query.contains("heavy") ->
                allPresets.firstOrNull { it.name.contains("Heavy Metal") }
            query.contains("rock") ->
                allPresets.firstOrNull { it.name.contains("Rock") }
            query.contains("phonk") || query.contains("drift") ->
                allPresets.firstOrNull { it.name.contains("Phonk") }
            query.contains("drum & bass") || query.contains("dnb") ->
                allPresets.firstOrNull { it.name.contains("Drum & Bass") }
            query.contains("techno") || query.contains("acid") ->
                allPresets.firstOrNull { it.name.contains("Peak-Time Techno") }
            query.contains("trap") || query.contains("808") || query.contains("sub") ->
                allPresets.firstOrNull { it.name.contains("Deep Sub-Bass") }
            query.contains("hip-hop") || query.contains("rap") || query.contains("рэп") ->
                allPresets.firstOrNull { it.name.contains("Hip-Hop") }
            query.contains("lofi") || query.contains("chill") || query.contains("lounge") ->
                allPresets.firstOrNull { it.name.contains("Lounge") }
            query.contains("acoustic") || query.contains("vocal") ->
                allPresets.firstOrNull { it.name.contains("Acoustic") }
            query.contains("jazz") || query.contains("blues") ->
                allPresets.firstOrNull { it.name.contains("Jazz") }
            query.contains("classic") || query.contains("symphony") ->
                allPresets.firstOrNull { it.name.contains("Classical") }
            query.contains("pop") ->
                allPresets.firstOrNull { it.name.contains("Pop") }
            else -> allPresets.firstOrNull { it.name.contains("Harman") } ?: allPresets[0]
        }
        matched?.let {
            applyEqPreset(it.name, isAutomatic = true)
        }
    }

    fun toggleAutoEq(enabled: Boolean) {
        prefs.edit().putBoolean(com.tohsoft.music.util.EqBassPolicy.KEY_AUTO_EQ_ENABLED, enabled).apply()
        _uiState.update { it.copy(isAutoEqEnabled = enabled) }
        if (enabled && _uiState.value.currentSong != null) {
            autoApplyEqPresetForSong(_uiState.value.currentSong!!)
        }
    }

    fun setParametricMode(enabled: Boolean) {
        _uiState.update { it.copy(isParametricMode = enabled) }
        applyCurrentEqStateToProcessors(persistAndSyncGlobal = false)
    }

    fun setPreamp(db: Float) {
        val clamped = db.coerceIn(-12f, 12f)
        _uiState.update { it.copy(eqPreampDb = clamped) }
        applyCurrentEqStateToProcessors(persistAndSyncGlobal = true)
    }

    fun toggleLimiter(enabled: Boolean) {
        _uiState.update { it.copy(isLimiterEnabled = enabled) }
        applyCurrentEqStateToProcessors(persistAndSyncGlobal = false)
    }

    fun setTreble(level: Int) {
        val clamped = level.coerceIn(0, 100)
        _uiState.update { it.copy(trebleLevel = clamped) }
        applyCurrentEqStateToProcessors(persistAndSyncGlobal = true)
    }

    fun exportSettingsBackup(uri: Uri) {
        val state = _uiState.value
        viewModelScope.launch(Dispatchers.IO) {
            val payload = SettingsBackupManager.BackupPayload(
                eqPreset = state.activeEqPreset,
                eqBands = state.eqBands,
                preampDb = state.eqPreampDb,
                bassBoost = state.bassBoost,
                virtualizer = state.virtualizer,
                loudnessGain = state.loudnessGain,
                isLimiterEnabled = state.isLimiterEnabled,
                isEqEnabled = state.isEqEnabled,
                blacklistedFolders = state.blacklistedFolders,
                visibleTabs = state.visibleTabs,
                theme = state.currentTheme,
                rememberPlayback = state.rememberPlayback,
                fadeInOut = state.fadeInOut,
                shakeToSkip = state.shakeToSkip,
                hideShortSongs = state.hideShortSongs,
                navAudioFocusMode = state.navAudioFocusMode,
                streamCacheLimitMb = state.streamCacheLimitMb
            )
            val result = settingsBackupManager.exportToUri(uri, payload)
            _uiState.update {
                it.copy(
                    statusToastMessage = if (result.isSuccess) {
                        "✓ Настройки и пресет EQ экспортированы в JSON"
                    } else {
                        "Ошибка экспорта: ${result.exceptionOrNull()?.message ?: "нет доступа"}"
                    }
                )
            }
        }
    }

    fun importSettingsBackup(uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            val result = settingsBackupManager.importFromUri(uri)
            withContext(Dispatchers.Main) {
                result.onSuccess { data ->
                    prefs.edit()
                        .putStringSet("blacklistedFolders", data.blacklistedFolders)
                        .putStringSet("visibleTabs", data.visibleTabs)
                        .putString("currentTheme", data.theme)
                        .putBoolean("rememberPlayback", data.rememberPlayback)
                        .putBoolean("fadeInOut", data.fadeInOut)
                        .putBoolean("shakeToSkip", data.shakeToSkip)
                        .putBoolean("hideShortSongs", data.hideShortSongs)
                        .putString("navAudioFocusMode", data.navAudioFocusMode)
                        .apply()

                    StreamCacheManager.setLimitMb(getApplication(), data.streamCacheLimitMb)
                    toggleEqEnabled(data.isEqEnabled)
                    setPreamp(data.preampDb)
                    toggleLimiter(data.isLimiterEnabled)
                    data.eqBands.forEachIndexed { idx, gain -> setEqBand(idx, gain) }
                    setBassBoost(data.bassBoost)
                    setVirtualizer(data.virtualizer)
                    setLoudness(data.loudnessGain)

                    _uiState.update { state ->
                        val filtered = recomputeFilteredSongs(
                            state.songs,
                            hideShort = data.hideShortSongs,
                            blacklisted = data.blacklistedFolders
                        )
                        state.copy(
                            activeEqPreset = data.eqPreset,
                            eqBands = data.eqBands,
                            blacklistedFolders = data.blacklistedFolders,
                            visibleTabs = data.visibleTabs,
                            currentTheme = data.theme,
                            rememberPlayback = data.rememberPlayback,
                            fadeInOut = data.fadeInOut,
                            shakeToSkip = data.shakeToSkip,
                            hideShortSongs = data.hideShortSongs,
                            navAudioFocusMode = data.navAudioFocusMode,
                            streamCacheLimitMb = data.streamCacheLimitMb,
                            filteredSongs = filtered,
                            statusToastMessage = "✓ Настройки и EQ «${data.eqPreset}» импортированы"
                        )
                    }
                }.onFailure { err ->
                    _uiState.update {
                        it.copy(statusToastMessage = "Некорректный файл бэкапа: ${err.message ?: "неверный JSON"}")
                    }
                }
            }
        }
    }

    fun setGenreFilter(genre: String) {
        _uiState.update { state ->
            state.copy(
                activeGenreFilter = genre,
                filteredSongs = recomputeFilteredSongs(state.songs, genre = genre)
            )
        }
    }

    fun setTagFilter(tag: String) {
        _uiState.update { state ->
            val nextTag = if (state.activeTagFilter.equals(tag, ignoreCase = true)) "" else tag
            state.copy(
                activeTagFilter = nextTag,
                filteredSongs = recomputeFilteredSongs(state.songs, tag = nextTag)
            )
        }
    }

    fun saveTrackMetadataAndTags(
        trackId: Long,
        title: String,
        artist: String,
        album: String,
        genre: String,
        notes: String,
        tags: List<String>
    ) {
        val currentSongsSnapshot = _uiState.value.songs
        viewModelScope.launch {
            val (updatedSongs, allTags) = withContext(Dispatchers.IO) {
                trackDatabase.saveCustomMetadata(trackId, title, artist, album, genre, notes, tags)
                val merged = trackDatabase.applyRecordsToSongs(currentSongsSnapshot)
                val uniqTags = collectUniqueTags(merged)
                merged to uniqTags
            }
            _uiState.update { state ->
                val updatedCurrent = state.currentSong?.let { cur ->
                    updatedSongs.firstOrNull { it.id == cur.id } ?: cur
                }
                val updatedSelected = state.selectedSongForMenu?.let { sel ->
                    updatedSongs.firstOrNull { it.id == sel.id } ?: sel
                }
                state.copy(
                    songs = updatedSongs,
                    filteredSongs = recomputeFilteredSongs(updatedSongs),
                    currentSong = updatedCurrent,
                    selectedSongForMenu = updatedSelected,
                    availableTags = allTags,
                    isPropertiesDialogOpen = false,
                    statusToastMessage = "✓ Метаданные и теги сохранены в TrackDatabase"
                )
            }
        }
    }

    fun openAccountsModal(isOpen: Boolean) {
        _uiState.update { it.copy(isAccountsModalOpen = isOpen, accountConnectStatus = "") }
    }

    // --------------------------------------------------------------------------------------------
    // AUDIO FOCUS ДЛЯ НАВИГАТОРА, УМНЫЙ КЭШ СТРИМИНГА, IN-APP UPDATE И КРАШ-ЛОГИ
    // --------------------------------------------------------------------------------------------
    fun setNavAudioFocusMode(mode: String) {
        val normalized = if (mode == "pause") "pause" else "duck"
        prefs.edit().putString("navAudioFocusMode", normalized).apply()
        _uiState.update {
            it.copy(
                navAudioFocusMode = normalized,
                statusToastMessage = if (normalized == "pause") {
                    "🧭 Навигатор: музыка будет ставиться на паузу с автопродолжением"
                } else {
                    "🧭 Навигатор: музыка будет приглушаться (Ducking)"
                }
            )
        }
        if (isPlayerPlayingNow) {
            requestNavigatorAwareAudioFocus()
        }
    }

    fun refreshStreamCacheUsage() {
        viewModelScope.launch(Dispatchers.IO) {
            val app = getApplication<Application>()
            val usedBytes = StreamCacheManager.getUsedBytes(app)
            val totalCacheBytes = StreamCacheManager.getTotalAppCacheBytes(app)
            val usedMb = (usedBytes / (1024L * 1024L)).toInt()
            val totalUsedMb = (totalCacheBytes / (1024L * 1024L)).toInt()
            val limitMb = StreamCacheManager.getLimitMb(app)
            val freeMb = StreamCacheManager.getAvailableStorageMb(app)
            _uiState.update {
                it.copy(
                    streamCacheUsedMb = usedMb,
                    totalCacheUsedMb = totalUsedMb,
                    streamCacheLimitMb = limitMb,
                    availableStorageMb = freeMb
                )
            }
        }
    }

    fun setStreamCacheLimitMb(limitMb: Int) {
        viewModelScope.launch(Dispatchers.IO) {
            val app = getApplication<Application>()
            val applied = StreamCacheManager.setLimitMb(app, limitMb)
            val usedMb = (StreamCacheManager.getUsedBytes(app) / (1024L * 1024L)).toInt()
            val totalUsedMb = (StreamCacheManager.getTotalAppCacheBytes(app) / (1024L * 1024L)).toInt()
            val freeMb = StreamCacheManager.getAvailableStorageMb(app)
            _uiState.update {
                it.copy(
                    streamCacheLimitMb = applied,
                    streamCacheUsedMb = usedMb,
                    totalCacheUsedMb = totalUsedMb,
                    availableStorageMb = freeMb,
                    statusToastMessage = "💾 Лимит кэша стриминга: ${StreamCacheManager.formatCacheSizeMb(applied)}"
                )
            }
        }
    }

    fun clearStreamCache() {
        viewModelScope.launch(Dispatchers.IO) {
            val app = getApplication<Application>()
            if (BuildConfig.IS_CAR_EDITION) {
                StreamCacheManager.clearAllAppCaches(app)
            } else {
                StreamCacheManager.clearCache(app)
            }
            val freeMb = StreamCacheManager.getAvailableStorageMb(app)
            _uiState.update {
                it.copy(
                    streamCacheUsedMb = 0,
                    totalCacheUsedMb = 0,
                    availableStorageMb = freeMb,
                    statusToastMessage = if (BuildConfig.IS_CAR_EDITION) {
                        "✓ Весь кэш (стриминг, обложки, временные APK) очищен"
                    } else {
                        "✓ Дисковый кэш стриминга очищен"
                    }
                )
            }
        }
    }

    fun checkForAppUpdate() {
        if (_uiState.value.isCheckingUpdate || _uiState.value.isDownloadingUpdate) return
        viewModelScope.launch {
            _uiState.update {
                it.copy(isCheckingUpdate = true, updateStatusText = "Проверка релизов на GitHub...")
            }
            val result = appUpdateManager.checkForUpdate()
            result.onSuccess { updateInfo ->
                if (updateInfo != null) {
                    _uiState.update {
                        it.copy(
                            isCheckingUpdate = false,
                            availableUpdate = updateInfo,
                            updateStatusText = "Доступна версия v${updateInfo.versionName} (${updateInfo.apkFileName})"
                        )
                    }
                } else {
                    _uiState.update {
                        it.copy(
                            isCheckingUpdate = false,
                            availableUpdate = null,
                            updateStatusText = "✓ Установлена актуальная версия (${com.tohsoft.music.BuildConfig.VERSION_NAME})",
                            statusToastMessage = "✓ У вас уже установлена последняя версия"
                        )
                    }
                }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        isCheckingUpdate = false,
                        updateStatusText = "Ошибка проверки: ${err.message ?: "нет связи с GitHub"}",
                        statusToastMessage = "Не удалось проверить обновления: ${err.message ?: "проверьте интернет"}"
                    )
                }
            }
        }
    }

    fun downloadAndInstallUpdate() {
        val update = _uiState.value.availableUpdate ?: return
        if (_uiState.value.isDownloadingUpdate) return
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isDownloadingUpdate = true,
                    updateDownloadProgress = 2,
                    updateStatusText = "Загрузка ${update.apkFileName}..."
                )
            }
            val res = appUpdateManager.downloadApk(getApplication(), update) { pct ->
                _uiState.update {
                    it.copy(
                        updateDownloadProgress = pct,
                        updateStatusText = "Загрузка ${update.apkFileName}: $pct%"
                    )
                }
            }
            res.onSuccess { file ->
                _uiState.update {
                    it.copy(
                        isDownloadingUpdate = false,
                        updateDownloadProgress = 100,
                        updateStatusText = "✓ Загружено — запуск установщика...",
                        pendingInstallApkPath = file.absolutePath
                    )
                }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        isDownloadingUpdate = false,
                        updateStatusText = "Ошибка загрузки: ${err.message ?: "сбой сети"}",
                        statusToastMessage = "Ошибка загрузки обновления: ${err.message ?: "повторите позже"}"
                    )
                }
            }
        }
    }

    fun dismissUpdateDialog() {
        if (!_uiState.value.isDownloadingUpdate) {
            _uiState.update { it.copy(availableUpdate = null) }
        }
    }

    fun consumePendingInstallApk() {
        _uiState.update { it.copy(pendingInstallApkPath = null) }
    }

    fun refreshCrashLogSummary() {
        viewModelScope.launch(Dispatchers.IO) {
            val summary = CrashLogger.getLastCrashSummary(getApplication())
            _uiState.update { it.copy(crashLogSummary = summary) }
        }
    }

    fun saveDiagnosticLogToDownload() {
        viewModelScope.launch(Dispatchers.IO) {
            val state = _uiState.value
            val info = buildString {
                appendLine("Active Account: ${state.activeAccountId ?: "Local / USB"}")
                appendLine("Saved Accounts: ${state.streamingAccounts.size}")
                appendLine("Loaded Tracks: ${state.songs.size}")
                appendLine("Nav Audio Focus: ${state.navAudioFocusMode}")
                appendLine("Stream Cache: ${state.streamCacheUsedMb} MB / ${state.streamCacheLimitMb} MB")
            }
            val res = CrashLogger.saveDiagnosticSnapshot(getApplication(), info)
            res.onSuccess { path ->
                _uiState.update {
                    it.copy(
                        crashLogSummary = CrashLogger.getLastCrashSummary(getApplication()),
                        statusToastMessage = "✓ Отчёт сохранён: $path"
                    )
                }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(statusToastMessage = "Не удалось сохранить отчёт: ${err.message ?: "ошибка записи"}")
                }
            }
        }
    }

    fun connectStreamingAccount(providerId: String, credential: String, customLabel: String) {
        val provider = StreamingProvider.values().firstOrNull { it.id == providerId } ?: StreamingProvider.AUDIUS
        viewModelScope.launch {
            _uiState.update { it.copy(isConnectingAccount = true, accountConnectStatus = "Подключение к ${provider.displayName}...") }
            val result = streamingAccountRepo.connectAndSync(provider, credential, customLabel)
            result.onSuccess { account ->
                // Останавливаем текущее воспроизведение и очищаем старый список перед загрузкой треков нового аккаунта
                streamResolveJob?.cancel()
                prefetchJob?.cancel()
                withController(enqueueIfDisconnected = false) {
                    it.stop()
                    it.clearMediaItems()
                }
                _uiState.update {
                    it.copy(
                        songs = emptyList(),
                        filteredSongs = emptyList(),
                        currentSong = null,
                        isPlaying = false,
                        currentPositionMs = 0L,
                        durationMs = 0L
                    )
                }

                streamingAccountRepo.setActiveAccountId(account.id)
                if (account.providerId == "yandex") {
                    yandexSecurePrefs.edit().putString("yandex_oauth_token", account.credential).apply()
                }
                val (allAccounts, taggedTracks, allTags) = withContext(Dispatchers.IO) {
                    val accs = streamingAccountRepo.loadSavedAccounts()
                    val merged = trackDatabase.applyRecordsToSongs(account.tracks)
                    val uniq = collectUniqueTags(merged)
                    Triple(accs, merged, uniq)
                }
                _uiState.update { state ->
                    state.copy(
                        isConnectingAccount = false,
                        accountConnectStatus = "✓ Подключено: ${account.displayName} (${account.tracks.size} треков)",
                        streamingAccounts = allAccounts,
                        activeAccountId = account.id,
                        songs = taggedTracks,
                        filteredSongs = recomputeFilteredSongs(taggedTracks, query = "", genre = "Все", tag = ""),
                        searchQuery = "",
                        activeGenreFilter = "Все",
                        activeTagFilter = "",
                        selectedFolder = null,
                        availableTags = allTags,
                        currentSong = taggedTracks.firstOrNull(),
                        durationMs = taggedTracks.firstOrNull()?.durationMs ?: 0L,
                        statusToastMessage = "✓ ${account.displayName}: загружено ${taggedTracks.size} треков"
                    )
                }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        isConnectingAccount = false,
                        accountConnectStatus = "Ошибка: ${err.message ?: "не удалось подключиться"}"
                    )
                }
            }
        }
    }

    /**
     * Переключение аккаунта (в т.ч. быстрое переключение на ГУ автомобиля):
     * 1) немедленно останавливает воспроизведение и ПОЛНОСТЬЮ очищает текущий список треков,
     * 2) затем загружает строго треки выбранного аккаунта (или локальные/USB при accountId == null).
     */
    fun selectActiveAccount(accountId: String?) {
        streamResolveJob?.cancel()
        prefetchJob?.cancel()
        withController(enqueueIfDisconnected = false) {
            it.stop()
            it.clearMediaItems()
        }
        streamingAccountRepo.setActiveAccountId(accountId)

        // Шаг 1: немедленная очистка списка треков до загрузки нового аккаунта
        _uiState.update { state ->
            state.copy(
                activeAccountId = accountId,
                songs = emptyList(),
                filteredSongs = emptyList(),
                currentSong = null,
                isPlaying = false,
                currentPositionMs = 0L,
                durationMs = 0L,
                searchQuery = "",
                activeGenreFilter = "Все",
                activeTagFilter = "",
                selectedFolder = null,
                isLoading = true
            )
        }

        // Шаг 2: загрузка треков строго выбранного аккаунта или локальной памяти/USB на Dispatchers.IO (без блокировки Main)
        viewModelScope.launch {
            delay(60)
            val loaded = withContext(Dispatchers.IO) {
                val allAccounts = streamingAccountRepo.loadSavedAccounts()
                val acc = allAccounts.firstOrNull { it.id == accountId }

                val loadedSongs = if (acc != null) {
                    if (acc.providerId == "yandex" && acc.credential.isNotBlank()) {
                        yandexSecurePrefs.edit().putString("yandex_oauth_token", acc.credential).apply()
                    }
                    trackDatabase.applyRecordsToSongs(acc.tracks)
                } else {
                    val localRaw = repository.loadDeviceSongs()
                    trackDatabase.applyRecordsToSongs(localRaw)
                }

                val withCovers = loadedSongs.map { song ->
                    if (song.coverUrl == null && (song.albumArtUri == null || song.albumArtUri.toString().isBlank())) {
                        val gen = coverArtRepository.generateProceduralCover(song.id, song.title, song.artist)
                        song.copy(coverUrl = gen.toString())
                    } else song
                }
                val tagsList = collectUniqueTags(withCovers)
                Pair(Triple(allAccounts, acc, withCovers), tagsList)
            }
            val (tripleLoaded, tagsList) = loaded
            val (allAccounts, acc, withCovers) = tripleLoaded
            val sorted = recomputeFilteredSongs(withCovers, query = "", genre = "Все", tag = "")

            _uiState.update { state ->
                state.copy(
                    activeAccountId = accountId,
                    streamingAccounts = allAccounts,
                    songs = withCovers,
                    filteredSongs = sorted,
                    availableTags = tagsList,
                    currentSong = sorted.firstOrNull(),
                    durationMs = sorted.firstOrNull()?.durationMs ?: 0L,
                    isLoading = false,
                    statusToastMessage = if (acc != null) {
                        "👤 ${acc.displayName}: ${sorted.size} треков"
                    } else {
                        "💾 Локальные файлы / USB: ${sorted.size} треков"
                    }
                )
            }
            MediaNotificationService.syncLibraryCatalog(withCovers, _uiState.value.userPlaylists, allAccounts)
        }
    }

    fun removeStreamingAccount(accountId: String) {
        val wasActive = (_uiState.value.activeAccountId == accountId)
        streamingAccountRepo.removeAccount(accountId)
        val remaining = streamingAccountRepo.loadSavedAccounts()
        val nextActive = streamingAccountRepo.getActiveAccountId()
        if (wasActive) {
            selectActiveAccount(nextActive)
        } else {
            _uiState.update { state ->
                state.copy(
                    streamingAccounts = remaining,
                    activeAccountId = nextActive,
                    statusToastMessage = "Аккаунт отключён"
                )
            }
        }
    }

    fun setCoverStyle(style: CoverStyle) {
        _uiState.update { it.copy(coverStyle = style) }
    }

    fun cycleCoverStyle() {
        val styles = CoverStyle.values()
        val nextIdx = (styles.indexOf(_uiState.value.coverStyle) + 1) % styles.size
        setCoverStyle(styles[nextIdx])
    }

    fun openYandexModal(isOpen: Boolean) {
        _uiState.update { it.copy(isYandexModalOpen = isOpen) }
        if (isOpen && _uiState.value.yandexUserPlaylists.isEmpty() && !_uiState.value.isLoadingYandexPlaylists) {
            val savedToken = resolveSavedYandexToken()
            if (savedToken.isNotBlank()) {
                loadYandexUserPlaylists(savedToken)
            }
        }
    }

    fun openOnlineSearch(isOpen: Boolean) {
        _uiState.update { it.copy(isOnlineSearchOpen = isOpen) }
    }

    fun setSortMode(mode: TrackSortMode) {
        _uiState.update { state ->
            val sortedSongs = sortTrackList(state.songs, mode)
            val sortedFiltered = recomputeFilteredSongs(sortedSongs, sortMode = mode)
            state.copy(sortMode = mode, songs = sortedSongs, filteredSongs = sortedFiltered)
        }
    }

    fun searchOnlineTracks(query: String) {
        _uiState.update { it.copy(onlineSearchQuery = query) }
        val trimmed = query.trim()
        if (trimmed.isBlank()) {
            _uiState.update { it.copy(onlineSearchResults = emptyList(), isSearchingOnline = false, onlineSearchError = null) }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isSearchingOnline = true, onlineSearchError = null) }
            try {
                val results = coverArtRepository.searchOnlineMusic(trimmed)
                val notFoundMsg = "По запросу " + trimmed + " ничего не найдено. Попробуйте другой запрос."
                _uiState.update {
                    it.copy(
                        isSearchingOnline = false,
                        onlineSearchResults = results,
                        onlineSearchError = if (results.isEmpty()) notFoundMsg else null
                    )
                }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isSearchingOnline = false,
                        onlineSearchError = "Ошибка поиска: " + (e.localizedMessage ?: "не удалось связаться с сервером")
                    )
                }
            }
        }
    }

    // --------------------------------------------------------------------------------------------
    // ПАПКИ: ВЫБОР И ВОСПРОИЗВЕДЕНИЕ ТРЕКОВ ИЗ ПАПКИ (YANDEX MUSIC, DOWNLOADS, CHANGAN USB)
    // --------------------------------------------------------------------------------------------
    fun selectFolder(folderName: String?) {
        _uiState.update { it.copy(selectedFolder = folderName) }
    }

    fun playFolder(folderName: String) {
        val folderSongs = _uiState.value.songs.filter {
            val f = it.folderName
            f.equals(folderName, ignoreCase = true) ||
            it.folder.contains(folderName, ignoreCase = true) ||
            (folderName.contains("Yandex", ignoreCase = true) && (it.folder.contains("Yandex", ignoreCase = true) || it.title.contains("Yandex", ignoreCase = true)))
        }
        if (folderSongs.isNotEmpty()) {
            val first = folderSongs.first()
            playSong(first, explicitQueue = folderSongs, queueTitle = "Папка: $folderName")
            _uiState.update {
                it.copy(
                    statusToastMessage = "▶ Воспроизведение папки «$folderName» (" + folderSongs.size + " треков)",
                    isFullPlayerOpen = true
                )
            }
        } else {
            _uiState.update { it.copy(statusToastMessage = "Папка «$folderName» пока не содержит треков") }
        }
    }

    // --------------------------------------------------------------------------------------------
    // ПЛЕЙЛИСТЫ: СОЗДАНИЕ, ДОБАВЛЕНИЕ, УДАЛЕНИЕ И ВОСПРОИЗВЕДЕНИЕ
    // --------------------------------------------------------------------------------------------
    fun openCreatePlaylistDialog(open: Boolean, pendingSong: Song? = null) {
        _uiState.update {
            it.copy(
                isCreatePlaylistOpen = open,
                pendingSongForNewPlaylist = if (open) (pendingSong ?: it.pendingSongForNewPlaylist) else null
            )
        }
    }

    fun openAddToPlaylistDialog(song: Song?) {
        _uiState.update { it.copy(isAddToPlaylistOpen = song != null, songToAddToPlaylist = song) }
    }

    fun closeAddToPlaylistDialog() {
        _uiState.update { it.copy(isAddToPlaylistOpen = false, songToAddToPlaylist = null) }
    }

    fun selectPlaylist(playlistId: String?) {
        _uiState.update { it.copy(selectedPlaylistId = playlistId) }
    }

    fun createPlaylist(name: String, icon: String = "🎵", colorHex: String = "#00C996") {
        val trimmed = name.trim().ifBlank { "Мой плейлист" }
        val pendingSong = _uiState.value.pendingSongForNewPlaylist
        val initialIds = if (pendingSong != null) listOf(pendingSong.id) else emptyList()
        val newPl = com.tohsoft.music.data.model.UserPlaylist(
            name = trimmed,
            icon = icon,
            colorHex = colorHex,
            songIds = initialIds
        )
        val updated = listOf(newPl) + _uiState.value.userPlaylists
        repository.saveUserPlaylists(updated)
        MediaNotificationService.syncLibraryCatalog(_uiState.value.songs, updated, _uiState.value.streamingAccounts)
        _uiState.update {
            it.copy(
                userPlaylists = updated,
                isCreatePlaylistOpen = false,
                pendingSongForNewPlaylist = null,
                selectedPlaylistId = if (pendingSong != null) it.selectedPlaylistId else newPl.id,
                statusToastMessage = if (pendingSong != null) {
                    "✓ Плейлист «$trimmed» создан и трек «${pendingSong.title}» добавлен!"
                } else {
                    "✓ Плейлист «$trimmed» успешно создан!"
                }
            )
        }
    }

    fun addSongToPlaylist(playlistId: String, songId: Long) {
        val updated = _uiState.value.userPlaylists.map { pl ->
            if (pl.id == playlistId) {
                val songs = if (pl.songIds.contains(songId)) pl.songIds else pl.songIds + songId
                pl.copy(songIds = songs)
            } else pl
        }
        repository.saveUserPlaylists(updated)
        val plName = updated.find { it.id == playlistId }?.name ?: "Плейлист"
        _uiState.update {
            it.copy(
                userPlaylists = updated,
                isAddToPlaylistOpen = false,
                songToAddToPlaylist = null,
                statusToastMessage = "✓ Трек добавлен в «$plName»"
            )
        }
    }

    fun removeSongFromPlaylist(playlistId: String, songId: Long) {
        val updated = _uiState.value.userPlaylists.map { pl ->
            if (pl.id == playlistId) {
                pl.copy(songIds = pl.songIds.filter { it != songId })
            } else pl
        }
        repository.saveUserPlaylists(updated)
        _uiState.update {
            it.copy(
                userPlaylists = updated,
                statusToastMessage = "Трек удален из плейлиста"
            )
        }
    }

    fun deletePlaylist(playlistId: String) {
        val updated = _uiState.value.userPlaylists.filter { it.id != playlistId }
        repository.saveUserPlaylists(updated)
        _uiState.update {
            it.copy(
                userPlaylists = updated,
                selectedPlaylistId = if (it.selectedPlaylistId == playlistId) null else it.selectedPlaylistId,
                statusToastMessage = "Плейлист удален"
            )
        }
    }

    fun playPlaylist(playlistId: String) {
        val pl = _uiState.value.userPlaylists.find { it.id == playlistId } ?: return
        val plSongs = pl.songIds.mapNotNull { id -> _uiState.value.songs.find { it.id == id } }
        if (plSongs.isNotEmpty()) {
            playSong(plSongs.first(), explicitQueue = plSongs, queueTitle = "Плейлист: ${pl.name}")
            _uiState.update {
                it.copy(
                    statusToastMessage = "▶ Воспроизведение плейлиста «" + pl.name + "» (" + plSongs.size + " треков)",
                    isFullPlayerOpen = true
                )
            }
        } else {
            _uiState.update { it.copy(statusToastMessage = "Плейлист «" + pl.name + "» пуст. Добавьте треки кнопкой «+»") }
        }
    }

    // --------------------------------------------------------------------------------------------
    // СКАЧИВАНИЕ ОНЛАЙН-ТРЕКОВ (ТОЛЬКО РЕАЛЬНЫЙ АУДИОПОТОК, БЕЗ ФЕЙКОВЫХ ЗАГЛУШЕК)
    // --------------------------------------------------------------------------------------------
    fun downloadOnlineSong(title: String, artist: String, genre: String, audioUrl: String, coverUrl: String) {
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    onlineDownloadProgress = 15,
                    onlineDownloadMessage = "Подключение к источнику: $title..."
                )
            }

            val context = getApplication<Application>()
            data class DownloadedResult(
                val finalUri: Uri,
                val dataPath: String,
                val durationMs: Long,
                val songId: Long
            )

            val dlResult = withContext(Dispatchers.IO) {
                val cacheDir = File(context.cacheDir, "dl_tmp").apply { mkdirs() }
                val safeName = (artist + "_" + title).replace(Regex("[^a-zA-Z0-9а-яА-ЯёЁ_ -]"), "_").take(45)

                val candidateUrls = mutableListOf<String>()
                if (audioUrl.isNotBlank() && audioUrl.startsWith("http")) {
                    candidateUrls.add(audioUrl)
                }

                val downloadClient = coverArtRepository.httpClient.newBuilder()
                    .followRedirects(true)
                    .followSslRedirects(true)
                    .connectTimeout(10, java.util.concurrent.TimeUnit.SECONDS)
                    .readTimeout(45, java.util.concurrent.TimeUnit.SECONDS)
                    .build()

                var tempFile: File? = null
                var detectedExt = "mp3"
                var detectedMime = "audio/mpeg"

                for (url in candidateUrls) {
                    try {
                        val req = Request.Builder()
                            .url(url)
                            .header("User-Agent", "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36")
                            .header("Accept", "*/*")
                            .build()

                        downloadClient.newCall(req).execute().use { response ->
                            val ct = response.header("Content-Type")?.lowercase() ?: ""
                            if (response.isSuccessful && response.body != null && !ct.contains("text/html") && !ct.contains("application/json")) {
                                detectedExt = when {
                                    ct.contains("mp4") || ct.contains("m4a") || url.contains(".m4a", true) -> "m4a"
                                    ct.contains("ogg") || url.contains(".ogg", true) -> "ogg"
                                    ct.contains("wav") || url.contains(".wav", true) -> "wav"
                                    else -> "mp3"
                                }
                                detectedMime = when (detectedExt) {
                                    "m4a" -> "audio/mp4"
                                    "ogg" -> "audio/ogg"
                                    "wav" -> "audio/wav"
                                    else -> "audio/mpeg"
                                }

                                val tmpCandidate = File(cacheDir, "$safeName.$detectedExt")
                                val body = response.body!!
                                val contentLength = body.contentLength()
                                var totalRead = 0L
                                body.byteStream().use { input ->
                                    FileOutputStream(tmpCandidate).use { output ->
                                        val buffer = ByteArray(32 * 1024)
                                        var read: Int
                                        while (input.read(buffer).also { read = it } != -1) {
                                            output.write(buffer, 0, read)
                                            totalRead += read
                                            if (contentLength > 0) {
                                                val progress = ((totalRead * 70) / contentLength).toInt() + 20
                                                _uiState.update { it.copy(onlineDownloadProgress = progress.coerceAtMost(90), onlineDownloadMessage = "Скачивание: ${progress.coerceAtMost(90)}%") }
                                            }
                                        }
                                        output.flush()
                                    }
                                }
                                if (tmpCandidate.exists() && tmpCandidate.length() > 16384L) {
                                    tempFile = tmpCandidate
                                } else {
                                    tmpCandidate.delete()
                                }
                            }
                        }
                        if (tempFile != null) break
                    } catch (_: Exception) {
                        // Попробовать следующий источник
                    }
                }

                // Если внешний источник недоступен — честно сообщаем об ошибке вместо записи синтезированной заглушки
                val validTmp = tempFile
                if (validTmp == null || !validTmp.exists()) {
                    return@withContext null
                }

                // Измеряем реальную длительность декодированного аудиофайла
                var measuredDurationMs = 180000L
                val retriever = android.media.MediaMetadataRetriever()
                try {
                    retriever.setDataSource(validTmp.absolutePath)
                    val dur = retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
                    if (dur != null && dur >= 1000L) {
                        measuredDurationMs = dur
                    }
                } catch (_: Exception) {
                } finally {
                    try { retriever.release() } catch (_: Exception) {}
                }

                val displayFileName = "${safeName}_${System.currentTimeMillis() % 10000}.$detectedExt"
                var persistedUri: Uri? = null
                var persistedPath = ""

                // 1. Сохраняем в публичный MediaStore (Music/Downloaded) с гарантированной очисткой IS_PENDING при ошибке
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                    var inserted: Uri? = null
                    try {
                        val values = android.content.ContentValues().apply {
                            put(android.provider.MediaStore.Audio.Media.DISPLAY_NAME, displayFileName)
                            put(android.provider.MediaStore.Audio.Media.TITLE, title)
                            put(android.provider.MediaStore.Audio.Media.ARTIST, artist)
                            put(android.provider.MediaStore.Audio.Media.ALBUM, "Онлайн Загрузки")
                            put(android.provider.MediaStore.Audio.Media.MIME_TYPE, detectedMime)
                            put(android.provider.MediaStore.Audio.Media.DURATION, measuredDurationMs)
                            put(android.provider.MediaStore.Audio.Media.IS_MUSIC, 1)
                            put(android.provider.MediaStore.Audio.Media.RELATIVE_PATH, Environment.DIRECTORY_MUSIC + "/Downloaded")
                            put(android.provider.MediaStore.Audio.Media.IS_PENDING, 1)
                        }
                        inserted = context.contentResolver.insert(
                            android.provider.MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                            values
                        )
                        if (inserted != null) {
                            val outStream = context.contentResolver.openOutputStream(inserted)
                                ?: throw java.io.IOException("Не удалось открыть поток MediaStore")
                            outStream.use { out ->
                                validTmp.inputStream().use { input -> input.copyTo(out) }
                            }
                            val doneValues = android.content.ContentValues().apply {
                                put(android.provider.MediaStore.Audio.Media.IS_PENDING, 0)
                            }
                            context.contentResolver.update(inserted, doneValues, null, null)
                            persistedUri = inserted
                            persistedPath = File(
                                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC),
                                "Downloaded/$displayFileName"
                            ).absolutePath
                        }
                    } catch (_: Exception) {
                        if (inserted != null) {
                            try { context.contentResolver.delete(inserted, null, null) } catch (_: Exception) {}
                        }
                        persistedUri = null
                    }
                }

                // 2. Fallback: прямая запись в публичную папку Music/Downloaded или приватную папку приложения
                if (persistedUri == null) {
                    val publicDownloadedDir = File(
                        Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC),
                        "Downloaded"
                    )
                    val targetDir = if (publicDownloadedDir.exists() || publicDownloadedDir.mkdirs()) {
                        publicDownloadedDir
                    } else {
                        context.getExternalFilesDir(Environment.DIRECTORY_MUSIC)?.apply { mkdirs() }
                            ?: File(context.filesDir, "Music").apply { mkdirs() }
                    }
                    val destFile = File(targetDir, displayFileName)
                    validTmp.copyTo(destFile, overwrite = true)
                    persistedUri = Uri.fromFile(destFile)
                    persistedPath = destFile.absolutePath
                    try {
                        android.media.MediaScannerConnection.scanFile(
                            context,
                            arrayOf(destFile.absolutePath),
                            arrayOf(detectedMime),
                            null
                        )
                    } catch (_: Exception) {}
                }

                validTmp.delete()

                val stableId = Math.abs((persistedPath + title + artist).hashCode().toLong()) + 100_000L
                val resolvedUri = persistedUri ?: return@withContext null
                val formatLabel = detectedExt.uppercase()

                // 3. Персистим метаданные скачанного трека в SharedPreferences чтобы loadSongs()/rescanStorage() никогда не теряли его
                try {
                    val dlPrefs = context.getSharedPreferences("mp3pro_downloaded_tracks", Context.MODE_PRIVATE)
                    val existingRaw = dlPrefs.getString("tracks_json", null)
                    val rootObj = if (!existingRaw.isNullOrBlank()) org.json.JSONObject(existingRaw) else org.json.JSONObject()
                    val rec = org.json.JSONObject().apply {
                        put("id", stableId)
                        put("title", title)
                        put("artist", artist)
                        put("album", "Онлайн Загрузки")
                        put("durationMs", measuredDurationMs)
                        put("contentUri", resolvedUri.toString())
                        put("dataPath", persistedPath)
                        put("coverUrl", coverUrl)
                        put("genre", genre)
                        put("bitrate", formatLabel)
                        put("folder", "Downloaded")
                    }
                    rootObj.put(stableId.toString(), rec)
                    dlPrefs.edit().putString("tracks_json", rootObj.toString()).apply()
                } catch (_: Exception) {}

                DownloadedResult(resolvedUri, persistedPath, measuredDurationMs, stableId)
            }

            if (dlResult == null) {
                _uiState.update {
                    it.copy(
                        onlineDownloadProgress = 0,
                        onlineDownloadMessage = "Не удалось скачать: источник недоступен",
                        statusToastMessage = "Не удалось скачать «$title» — проверьте интернет или выберите другой источник"
                    )
                }
                return@launch
            }

            val newSong = Song(
                id = dlResult.songId,
                title = title,
                artist = artist,
                album = "Онлайн Загрузки",
                durationMs = dlResult.durationMs,
                contentUri = dlResult.finalUri,
                dataPath = dlResult.dataPath,
                coverUrl = coverUrl,
                genre = genre,
                bitrate = "Audio",
                folder = "Downloaded",
                isBuiltIn = false
            )

            _uiState.update { state ->
                val withoutDup = state.songs.filterNot { it.id == newSong.id }
                val updated = listOf(newSong) + withoutDup
                val sorted = sortTrackList(filterAndProcessSongs(updated, state.hideShortSongs, state.blacklistedFolders), state.sortMode)
                state.copy(
                    songs = updated,
                    filteredSongs = sorted,
                    onlineDownloadProgress = 100,
                    onlineDownloadMessage = "Успешно скачан трек: $title!",
                    statusToastMessage = "Трек $title сохранен в Music/Downloaded и готов к воспроизведению",
                    isOnlineSearchOpen = false
                )
            }
        }
    }

    // --------------------------------------------------------------------------------------------
    // УДАЛЕНИЕ ТРЕКОВ ИЗ ПЛЕЕРА И ПАМЯТИ УСТРОЙСТВА
    // --------------------------------------------------------------------------------------------
    fun promptDeleteSong(song: Song) {
        _uiState.update { it.copy(songToDelete = song, isDeleteDialogOpen = true, isSongMenuOpen = false) }
    }

    fun dismissDeleteDialog() {
        _uiState.update { it.copy(songToDelete = null, isDeleteDialogOpen = false) }
    }

    fun confirmDeleteSong() {
        val song = _uiState.value.songToDelete ?: return
        dismissDeleteDialog()

        if (_uiState.value.currentSong?.id == song.id) {
            nextSong()
        }

        viewModelScope.launch(Dispatchers.IO) {
            try {
                val context = getApplication<Application>()
                val uri = song.contentUri
                if (uri.scheme == "file" || uri.path?.startsWith("/") == true) {
                    val file = File(uri.path ?: "")
                    if (file.exists()) file.delete()
                } else {
                    try {
                        context.contentResolver.delete(uri, null, null)
                    } catch (ignored: Exception) {}
                }
                // Удаляем запись из реестра скачанных треков только по явному действию пользователя
                try {
                    val dlPrefs = context.getSharedPreferences("mp3pro_downloaded_tracks", Context.MODE_PRIVATE)
                    val existingRaw = dlPrefs.getString("tracks_json", null)
                    if (!existingRaw.isNullOrBlank()) {
                        val rootObj = org.json.JSONObject(existingRaw)
                        rootObj.remove(song.id.toString())
                        dlPrefs.edit().putString("tracks_json", rootObj.toString()).apply()
                    }
                } catch (_: Exception) {}
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }

        _uiState.update { state ->
            val updatedSongs = state.songs.filter { it.id != song.id }
            val updatedFiltered = state.filteredSongs.filter { it.id != song.id }
            val updatedPlaylists = state.userPlaylists.map { pl ->
                pl.copy(songIds = pl.songIds.filter { it != song.id })
            }
            state.copy(
                songs = updatedSongs,
                filteredSongs = updatedFiltered,
                userPlaylists = updatedPlaylists,
                statusToastMessage = "✓ Трек «" + song.title + "» удален"
            )
        }
    }

    fun searchCoverForCurrentSong() {
        val song = _uiState.value.currentSong ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(isSearchingCover = true, coverSearchMessage = "Поиск официальной HD-обложки...") }
            try {
                val results = coverArtRepository.searchCoverArt(song.artist, song.title)
                val topMatch = results.firstOrNull()
                val finalUrl = if (topMatch != null) {
                    val cachedUri = coverArtRepository.downloadAndCacheCover(song.id, topMatch.hdCoverUrl)
                    cachedUri?.toString() ?: topMatch.hdCoverUrl
                } else {
                    _uiState.update { it.copy(coverSearchMessage = "Генерация художественной обложки...") }
                    val genUri = coverArtRepository.generateProceduralCover(song.id, song.title, song.artist)
                    genUri.toString()
                }

                val updatedSong = song.copy(coverUrl = finalUrl)
                _uiState.update { state ->
                    val updatedList = state.songs.map { if (it.id == song.id) updatedSong else it }
                    val updatedFiltered = state.filteredSongs.map { if (it.id == song.id) updatedSong else it }
                    state.copy(
                        songs = updatedList,
                        filteredSongs = updatedFiltered,
                        currentSong = updatedSong,
                        isSearchingCover = false,
                        coverSearchMessage = if (topMatch != null) "Найдена обложка: " + topMatch.album else "Сгенерирована авторская обложка"
                    )
                }
            } catch (e: Exception) {
                val genUri = coverArtRepository.generateProceduralCover(song.id, song.title, song.artist)
                val updatedSong = song.copy(coverUrl = genUri.toString())
                _uiState.update { state ->
                    val updatedList = state.songs.map { if (it.id == song.id) updatedSong else it }
                    val updatedFiltered = state.filteredSongs.map { if (it.id == song.id) updatedSong else it }
                    state.copy(
                        songs = updatedList,
                        filteredSongs = updatedFiltered,
                        currentSong = updatedSong,
                        isSearchingCover = false,
                        coverSearchMessage = "Сгенерирована авторская обложка"
                    )
                }
            }
        }
    }

    fun syncYandexMusic(token: String, userId: String = "", downloadOffline: Boolean = false) {
        viewModelScope.launch {
            val rawClean = yandexRepository.sanitizeToken(token)
            if (rawClean.isBlank()) {
                _uiState.update {
                    it.copy(
                        isYandexSyncing = false,
                        yandexSyncStatus = "Токен пуст — войдите через Яндекс ID или вставьте OAuth-токен"
                    )
                }
                return@launch
            }

            _uiState.update {
                it.copy(
                    isYandexSyncing = true,
                    yandexSyncProgress = 5,
                    yandexSyncStatus = "Подключение к Яндекс ID..."
                )
            }

            try {
                val accountInfoResult = yandexRepository.fetchAccountInfoResult(rawClean)
                val accountInfo = accountInfoResult.getOrNull()
                val cleanToken = accountInfo?.effectiveToken ?: rawClean
                val resolvedUid = if (userId.isNotBlank() && userId != "me") {
                    userId
                } else {
                    if (accountInfo == null) {
                        val reason = accountInfoResult.exceptionOrNull()?.message ?: "Не удалось определить ID аккаунта"
                        _uiState.update {
                            it.copy(
                                isYandexSyncing = false,
                                yandexSyncStatus = "Ошибка подключения ID: $reason"
                            )
                        }
                        return@launch
                    }
                    accountInfo.uid
                }
                val accountDisplayName = accountInfo?.displayName?.takeIf { it.isNotBlank() } ?: "ID #$resolvedUid"

                // Сохраняем проверенный (и при необходимости исправленный y0__) токен
                yandexSecurePrefs.edit().putString("yandex_oauth_token", cleanToken).apply()

                _uiState.update {
                    it.copy(
                        yandexSyncProgress = 12,
                        yandexSyncStatus = "Яндекс ($accountDisplayName) подключён. Загрузка медиатеки..."
                    )
                }

                val idsResult = yandexRepository.getLikedTrackIds(cleanToken, resolvedUid)
                if (idsResult.isFailure) {
                    val reason = idsResult.exceptionOrNull()?.message ?: "Ошибка загрузки списка треков"
                    _uiState.update {
                        it.copy(
                            isYandexSyncing = false,
                            yandexSyncStatus = "Ошибка синхронизации: $reason"
                        )
                    }
                    return@launch
                }

                var ids = idsResult.getOrNull().orEmpty()
                if (ids.isEmpty()) {
                    _uiState.update {
                        it.copy(yandexSyncStatus = "«Мне нравится» пуст — проверяем плейлисты аккаунта $accountDisplayName...")
                    }
                    ids = yandexRepository.getPlaylistFallbackTrackIds(cleanToken, resolvedUid).getOrDefault(emptyList())
                }
                if (ids.isEmpty()) {
                    _uiState.update {
                        it.copy(
                            isYandexSyncing = false,
                            yandexSyncStatus = "На аккаунте Яндекс ($accountDisplayName) нет треков в «Мне нравится» и плейлистах. Нажмите «Войти через Яндекс ID» -> «Сменить», чтобы выбрать другой аккаунт."
                        )
                    }
                    return@launch
                }

                // Загружаем метаданные ВСЕХ треков пачками по 100 шт.
                val allTracks = mutableListOf<com.tohsoft.music.data.yandex.YandexTrack>()
                val chunks = ids.chunked(100)
                chunks.forEachIndexed { chunkIdx, chunkIds ->
                    val pct = if (downloadOffline) {
                        15 + ((chunkIdx + 1) * 15) / chunks.size.coerceAtLeast(1)
                    } else {
                        15 + ((chunkIdx + 1) * 80) / chunks.size.coerceAtLeast(1)
                    }
                    _uiState.update {
                        it.copy(
                            yandexSyncProgress = pct,
                            yandexSyncStatus = "Загрузка каталога (${allTracks.size}/${ids.size} треков)..."
                        )
                    }
                    val batch = yandexRepository.getTracksMetadata(cleanToken, chunkIds).getOrNull().orEmpty()
                    allTracks.addAll(batch)
                }

                if (!downloadOffline) {
                    val yandexAccId = "yandex-$resolvedUid"
                    // Сохраняем уже скачанные ранее одиночные MP3-треки, чтобы при повторной синхронизации они оставались офлайн
                    val existingLocalById = streamingAccountRepo.loadSavedAccounts()
                        .firstOrNull { it.id == yandexAccId }
                        ?.tracks
                        ?.filter { !isOnlineStreamSong(it) }
                        ?.associateBy { it.id }
                        ?: emptyMap()

                    val streamSongs = allTracks.map { yt ->
                        val stableId = -Math.abs(("ym_" + resolvedUid + "_" + yt.id).hashCode().toLong()) - 40_000L
                        val alreadyLocal = existingLocalById[stableId]
                        Song(
                            id = stableId,
                            title = yt.title,
                            artist = yt.artist,
                            album = "Мне нравится • ${yt.album}",
                            durationMs = yt.durationMs,
                            contentUri = alreadyLocal?.contentUri ?: Uri.parse("yandex://track/${yt.id}"),
                            coverUrl = yt.hdCoverUrl,
                            genre = "Яндекс Музыка",
                            year = yt.year ?: 2024,
                            bitrate = if (alreadyLocal != null) "320 kbps MP3" else "320 kbps Stream",
                            folder = "YandexMusic",
                            isBuiltIn = false,
                            streamingProvider = "yandex"
                        )
                    }

                    // Сохраняем аккаунт Яндекс в общий список мультиаккаунтов для быстрого переключения на ГУ
                    val yandexAccount = StreamingAccount(
                        id = yandexAccId,
                        providerId = "yandex",
                        displayName = "Яндекс: $accountDisplayName",
                        credential = cleanToken,
                        addedAt = System.currentTimeMillis(),
                        tracks = streamSongs
                    )
                    streamingAccountRepo.saveOrUpdateAccount(yandexAccount)
                    streamingAccountRepo.setActiveAccountId(yandexAccId)
                    withContext(Dispatchers.IO) { saveYandexStreamCache(streamSongs) }

                    // Очищаем старый список перед показом треков подключённого аккаунта
                    streamResolveJob?.cancel()
                    prefetchJob?.cancel()
                    withController(enqueueIfDisconnected = false) {
                        it.stop()
                        it.clearMediaItems()
                    }

                    val (allAccounts, tagged) = withContext(Dispatchers.IO) {
                        streamingAccountRepo.loadSavedAccounts() to trackDatabase.applyRecordsToSongs(streamSongs)
                    }
                    val sorted = recomputeFilteredSongs(tagged, query = "", genre = "Все", tag = "")
                    _uiState.update { state ->
                        state.copy(
                            streamingAccounts = allAccounts,
                            activeAccountId = yandexAccId,
                            songs = tagged,
                            filteredSongs = sorted,
                            currentSong = sorted.firstOrNull(),
                            isPlaying = false,
                            currentPositionMs = 0L,
                            durationMs = sorted.firstOrNull()?.durationMs ?: 0L,
                            searchQuery = "",
                            activeGenreFilter = "Все",
                            activeTagFilter = "",
                            isYandexSyncing = false,
                            yandexSyncProgress = 100,
                            yandexSyncStatus = "Успешно подключён аккаунт Яндекс ($accountDisplayName): ${sorted.size} треков!"
                        )
                    }
                    MediaNotificationService.syncLibraryCatalog(tagged, _uiState.value.userPlaylists, allAccounts)
                    return@launch
                }

                // Офлайн-режим: скачивание MP3 на устройство
                val context = getApplication<Application>()
                val downloadedSongs = mutableListOf<Song>()
                val totalToDownload = allTracks.size.coerceAtLeast(1)

                allTracks.forEachIndexed { idx, yt ->
                    val directUrl = yandexRepository.getDownloadUrl(cleanToken, yt.id).getOrNull()
                    val savedUri = if (!directUrl.isNullOrBlank()) {
                        yandexRepository.downloadTrackToLocalStorage(context, yt, directUrl).getOrNull()
                    } else null

                    val pct = 30 + ((idx + 1) * 65) / totalToDownload
                    _uiState.update {
                        it.copy(
                            yandexSyncProgress = pct,
                            yandexSyncStatus = "Скачивание «Мне нравится» (${idx + 1}/$totalToDownload): ${yt.artist} — ${yt.title}"
                        )
                    }

                    downloadedSongs.add(
                        Song(
                            id = -Math.abs(("ym_" + resolvedUid + "_" + yt.id).hashCode().toLong()) - 40_000L,
                            title = yt.title,
                            artist = yt.artist,
                            album = "Мне нравится • ${yt.album}",
                            durationMs = yt.durationMs,
                            contentUri = savedUri ?: Uri.parse("yandex://track/${yt.id}"),
                            coverUrl = yt.hdCoverUrl,
                            genre = "Яндекс Музыка",
                            year = yt.year ?: 2024,
                            bitrate = if (savedUri != null) "320 kbps MP3" else "320 kbps Stream",
                            folder = "YandexMusic",
                            isBuiltIn = false,
                            streamingProvider = "yandex"
                        )
                    )
                }

                val rescanned = repository.loadDeviceSongs(triggerMediaScanFirst = true)

                _uiState.update { state ->
                    val combined = (rescanned + downloadedSongs + state.songs).distinctBy { it.id }
                    val sorted = recomputeFilteredSongs(combined)
                    state.copy(
                        songs = combined,
                        filteredSongs = sorted,
                        isYandexSyncing = false,
                        yandexSyncProgress = 100,
                        yandexSyncStatus = "Успешно сохранено ${downloadedSongs.size} треков в /Music/YandexMusic/Мне нравится!"
                    )
                }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isYandexSyncing = false,
                        yandexSyncStatus = "Ошибка: ${e.message}"
                    )
                }
            }
        }
    }

    /**
     * Скачивает конкретно выбранный трек из «Мне нравится» Яндекс Музыки в MP3 320 kbps
     * в папку /Music/YandexMusic/Мне нравится и сразу переводит его в офлайн-режим.
     */
    fun downloadSingleYandexTrack(song: Song) {
        if (!song.contentUri.scheme.equals("yandex", ignoreCase = true)) {
            _uiState.update { it.copy(statusToastMessage = "Трек «${song.title}» уже сохранён на устройстве") }
            return
        }
        val trackId = song.contentUri.lastPathSegment?.takeIf { it.isNotBlank() } ?: run {
            _uiState.update { it.copy(statusToastMessage = "Не удалось определить ID трека Яндекс Музыки") }
            return
        }
        if (song.id in _uiState.value.downloadingSongIds) {
            return
        }
        if (!isNetworkAvailable()) {
            _uiState.update { it.copy(statusToastMessage = "Нет подключения к интернету для скачивания трека") }
            return
        }

        val activeAcc = _uiState.value.streamingAccounts.firstOrNull {
            it.id == _uiState.value.activeAccountId && it.providerId == "yandex"
        }
        val token = activeAcc?.credential?.takeIf { it.isNotBlank() }
            ?: yandexSecurePrefs.getString("yandex_oauth_token", null)
        if (token.isNullOrBlank()) {
            _uiState.update {
                it.copy(
                    statusToastMessage = "Авторизуйтесь в Яндекс Музыке, чтобы скачивать треки",
                    isYandexModalOpen = true
                )
            }
            return
        }

        viewModelScope.launch {
            _uiState.update { state ->
                state.copy(
                    downloadingSongIds = state.downloadingSongIds + song.id,
                    downloadProgressBySongId = state.downloadProgressBySongId + (song.id to 5),
                    statusToastMessage = "Скачивание MP3: ${song.artist} — ${song.title}"
                )
            }

            try {
                val directUrlResult = yandexRepository.getDownloadUrl(token, trackId)
                val directUrl = directUrlResult.getOrNull()
                if (directUrl.isNullOrBlank()) {
                    val reason = directUrlResult.exceptionOrNull()?.message ?: "ссылка на скачивание недоступна"
                    _uiState.update { it.copy(statusToastMessage = "Ошибка скачивания: $reason") }
                    return@launch
                }

                val yt = com.tohsoft.music.data.yandex.YandexTrack(
                    id = trackId,
                    title = song.title,
                    artist = song.artist,
                    album = song.album.removePrefix("Мне нравится • "),
                    durationMs = song.durationMs,
                    coverUri = song.coverUrl?.removePrefix("https://"),
                    year = if (song.year > 0) song.year else null
                )

                val savedResult = yandexRepository.downloadTrackToLocalStorage(
                    context = getApplication(),
                    track = yt,
                    directUrl = directUrl,
                    onProgress = { pct ->
                        _uiState.update { st ->
                            st.copy(
                                downloadProgressBySongId = st.downloadProgressBySongId + (song.id to pct.coerceIn(1, 99))
                            )
                        }
                    }
                )

                val savedUri = savedResult.getOrNull()
                if (savedUri == null) {
                    val reason = savedResult.exceptionOrNull()?.message ?: "не удалось сохранить файл"
                    _uiState.update { it.copy(statusToastMessage = "Ошибка сохранения MP3: $reason") }
                    return@launch
                }

                val offlineSong = song.copy(
                    contentUri = savedUri,
                    bitrate = "320 kbps MP3",
                    folder = "YandexMusic"
                )

                // Обновляем сохранённый аккаунт Яндекс, чтобы статус MP3 сохранялся после перезапуска
                val allAccounts = streamingAccountRepo.loadSavedAccounts()
                val updatedAccounts = allAccounts.map { acc ->
                    if (acc.providerId == "yandex" && acc.tracks.any { it.id == song.id }) {
                        val updatedAcc = acc.copy(
                            tracks = acc.tracks.map { if (it.id == song.id) offlineSong else it }
                        )
                        streamingAccountRepo.saveOrUpdateAccount(updatedAcc)
                        updatedAcc
                    } else {
                        acc
                    }
                }

                _uiState.update { state ->
                    val newSongs = state.songs.map { if (it.id == song.id) offlineSong else it }
                    val newFiltered = state.filteredSongs.map { if (it.id == song.id) offlineSong else it }
                    val newCurrent = if (state.currentSong?.id == song.id) offlineSong else state.currentSong
                    state.copy(
                        songs = newSongs,
                        filteredSongs = newFiltered,
                        currentSong = newCurrent,
                        streamingAccounts = updatedAccounts,
                        statusToastMessage = "Скачано в MP3: ${song.artist} — ${song.title}"
                    )
                }

                withContext(Dispatchers.IO) {
                    val yandexSongs = _uiState.value.songs.filter { it.streamingProvider == "yandex" }
                    if (yandexSongs.isNotEmpty()) {
                        saveYandexStreamCache(yandexSongs)
                    }
                }
                MediaNotificationService.syncLibraryCatalog(
                    _uiState.value.songs,
                    _uiState.value.userPlaylists,
                    updatedAccounts
                )
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(statusToastMessage = "Ошибка скачивания: ${e.message ?: "сбой сети"}")
                }
            } finally {
                _uiState.update { state ->
                    state.copy(
                        downloadingSongIds = state.downloadingSongIds - song.id,
                        downloadProgressBySongId = state.downloadProgressBySongId - song.id
                    )
                }
            }
        }
    }

    private var yandexPlaylistDownloadJob: Job? = null

    private fun resolveSavedYandexToken(explicitToken: String = ""): String {
        val fromArg = yandexRepository.sanitizeToken(explicitToken)
        if (fromArg.isNotBlank()) return fromArg
        val fromPrefs = yandexRepository.sanitizeToken(yandexSecurePrefs.getString("yandex_oauth_token", "").orEmpty())
        if (fromPrefs.isNotBlank()) return fromPrefs
        val fromAccount = _uiState.value.streamingAccounts
            .firstOrNull { it.providerId == "yandex" && it.credential.isNotBlank() }
            ?.credential
            .orEmpty()
        return yandexRepository.sanitizeToken(fromAccount)
    }

    /**
     * Загружает список пользовательских плейлистов аккаунта Яндекс Музыки для скачивания целиком.
     */
    fun loadYandexUserPlaylists(explicitToken: String = "") {
        viewModelScope.launch {
            val token = resolveSavedYandexToken(explicitToken)
            if (token.isBlank()) {
                _uiState.update {
                    it.copy(
                        isLoadingYandexPlaylists = false,
                        yandexPlaylistDownloadStatus = "Для загрузки ваших плейлистов сначала войдите через Яндекс ID или вставьте токен"
                    )
                }
                return@launch
            }
            _uiState.update { it.copy(isLoadingYandexPlaylists = true) }
            val result = yandexRepository.getUserPlaylists(token)
            if (result.isSuccess) {
                val list = result.getOrNull().orEmpty()
                _uiState.update {
                    it.copy(
                        isLoadingYandexPlaylists = false,
                        yandexUserPlaylists = list,
                        yandexPlaylistDownloadStatus = if (list.isEmpty()) {
                            "Пользовательских плейлистов не найдено — можно вставить ссылку на любой публичный плейлист ниже"
                        } else {
                            "Найдено плейлистов: ${list.size}"
                        }
                    )
                }
            } else {
                _uiState.update {
                    it.copy(
                        isLoadingYandexPlaylists = false,
                        yandexPlaylistDownloadStatus = "Не удалось загрузить плейлисты: ${result.exceptionOrNull()?.message ?: "ошибка сети"}"
                    )
                }
            }
        }
    }

    fun cancelYandexPlaylistDownload() {
        yandexPlaylistDownloadJob?.cancel()
        yandexPlaylistDownloadJob = null
        _uiState.update {
            it.copy(
                isDownloadingYandexPlaylist = false,
                yandexPlaylistDownloadStatus = "Скачивание плейлиста остановлено пользователем"
            )
        }
    }

    fun downloadYandexPlaylist(summary: com.tohsoft.music.data.yandex.YandexPlaylistSummary, explicitToken: String = "") {
        val ref = com.tohsoft.music.data.yandex.YandexPlaylistRef.OwnerAndKind(summary.owner, summary.kind)
        startYandexPlaylistDownload(ref, explicitToken, fallbackTitle = summary.title)
    }

    /**
     * Скачивает произвольный плейлист Яндекс Музыки целиком по ссылке (или owner:kind) в папку
     * /Music/YandexMusic/<Название плейлиста>/ и автоматически создаёт локальный плейлист в приложении.
     */
    fun downloadYandexPlaylistByUrl(rawUrlOrRef: String, explicitToken: String = "") {
        val ref = YandexMusicRepository.parsePlaylistReference(rawUrlOrRef)
        if (ref == null) {
            _uiState.update {
                it.copy(
                    yandexPlaylistDownloadStatus = "Неверная ссылка. Пример: https://music.yandex.ru/users/yamusic-daily/playlists/12345"
                )
            }
            return
        }
        startYandexPlaylistDownload(ref, explicitToken, fallbackTitle = null)
    }

    private fun startYandexPlaylistDownload(
        ref: com.tohsoft.music.data.yandex.YandexPlaylistRef,
        explicitToken: String,
        fallbackTitle: String?
    ) {
        val token = resolveSavedYandexToken(explicitToken)
        if (token.isBlank()) {
            _uiState.update {
                it.copy(
                    yandexPlaylistDownloadStatus = "Для скачивания 320 kbps MP3 войдите через Яндекс ID или укажите OAuth-токен"
                )
            }
            return
        }

        yandexPlaylistDownloadJob?.cancel()
        yandexPlaylistDownloadJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isDownloadingYandexPlaylist = true,
                    yandexPlaylistDownloadProgress = 3,
                    yandexPlaylistDownloadStatus = "Загружаем список треков плейлиста..."
                )
            }
            try {
                val detailsResult = yandexRepository.fetchPlaylistDetails(token, ref)
                if (detailsResult.isFailure) {
                    _uiState.update {
                        it.copy(
                            isDownloadingYandexPlaylist = false,
                            yandexPlaylistDownloadStatus = "Ошибка чтения плейлиста: ${detailsResult.exceptionOrNull()?.message}"
                        )
                    }
                    return@launch
                }
                val details = detailsResult.getOrThrow()
                val playlistTitle = details.title.ifBlank { fallbackTitle ?: "Плейлист Яндекс" }
                val tracks = details.tracks
                if (tracks.isEmpty()) {
                    _uiState.update {
                        it.copy(
                            isDownloadingYandexPlaylist = false,
                            yandexPlaylistDownloadStatus = "Плейлист «$playlistTitle» пуст или недоступен"
                        )
                    }
                    return@launch
                }

                val safeFolder = YandexMusicRepository.sanitizeFolderSegment(playlistTitle)
                val context = getApplication<Application>()
                val downloadedSongs = mutableListOf<Song>()
                var failedCount = 0
                val total = tracks.size

                tracks.forEachIndexed { idx, yt ->
                    if (!isActive) return@launch
                    _uiState.update {
                        it.copy(
                            yandexPlaylistDownloadProgress = (5 + ((idx * 90) / total.coerceAtLeast(1))).coerceIn(5, 95),
                            yandexPlaylistDownloadStatus = "«$playlistTitle» (${idx + 1}/$total): ${yt.artist} — ${yt.title}"
                        )
                    }
                    val directUrl = yandexRepository.getDownloadUrl(token, yt.id).getOrNull()
                    val savedUri = if (!directUrl.isNullOrBlank()) {
                        yandexRepository.downloadTrackToLocalStorage(
                            context = context,
                            track = yt,
                            directUrl = directUrl,
                            subFolderName = safeFolder
                        ).getOrNull()
                    } else null

                    if (savedUri != null) {
                        val stableId = -Math.abs(("ym_pl_${details.owner}_${details.kind}_${yt.id}").hashCode().toLong()) - 90_000L
                        downloadedSongs.add(
                            Song(
                                id = stableId,
                                title = yt.title,
                                artist = yt.artist,
                                album = "$safeFolder • ${yt.album}",
                                durationMs = yt.durationMs,
                                contentUri = savedUri,
                                coverUrl = yt.hdCoverUrl,
                                genre = "Яндекс Музыка",
                                year = yt.year ?: 2025,
                                bitrate = "320 kbps MP3",
                                folder = safeFolder,
                                isBuiltIn = false,
                                streamingProvider = null
                            )
                        )
                    } else {
                        failedCount++
                    }
                }

                val rescanned = withContext(Dispatchers.IO) {
                    repository.loadDeviceSongs(triggerMediaScanFirst = true)
                }

                val combinedSongs = (rescanned + downloadedSongs + _uiState.value.songs).distinctBy { it.id }
                val sortedFiltered = recomputeFilteredSongs(combinedSongs)

                // Создаём или обновляем локальный плейлист с тем же именем
                val matchedIds = if (downloadedSongs.isNotEmpty()) {
                    downloadedSongs.map { dl ->
                        rescanned.firstOrNull {
                            it.title.equals(dl.title, ignoreCase = true) &&
                                it.artist.equals(dl.artist, ignoreCase = true)
                        }?.id ?: dl.id
                    }.distinct()
                } else emptyList()

                var updatedPlaylists = _uiState.value.userPlaylists
                if (matchedIds.isNotEmpty()) {
                    val existing = updatedPlaylists.firstOrNull { it.name.equals(playlistTitle, ignoreCase = true) }
                    updatedPlaylists = if (existing != null) {
                        updatedPlaylists.map { pl ->
                            if (pl.id == existing.id) pl.copy(songIds = (pl.songIds + matchedIds).distinct()) else pl
                        }
                    } else {
                        listOf(
                            com.tohsoft.music.data.model.UserPlaylist(
                                name = playlistTitle,
                                icon = "🟡",
                                colorHex = "#FFCC00",
                                songIds = matchedIds
                            )
                        ) + updatedPlaylists
                    }
                    withContext(Dispatchers.IO) { repository.saveUserPlaylists(updatedPlaylists) }
                }

                MediaNotificationService.syncLibraryCatalog(combinedSongs, updatedPlaylists, _uiState.value.streamingAccounts)

                val summaryMsg = if (failedCount == 0) {
                    "Успешно скачан плейлист «$playlistTitle»: ${downloadedSongs.size} треков в /Music/YandexMusic/$safeFolder"
                } else {
                    "Успешно скачано ${downloadedSongs.size} из $total треков «$playlistTitle» (пропущено: $failedCount)"
                }

                _uiState.update { state ->
                    state.copy(
                        songs = combinedSongs,
                        filteredSongs = sortedFiltered,
                        userPlaylists = updatedPlaylists,
                        isDownloadingYandexPlaylist = false,
                        yandexPlaylistDownloadProgress = 100,
                        yandexPlaylistDownloadStatus = summaryMsg,
                        statusToastMessage = summaryMsg
                    )
                }
            } catch (ce: kotlinx.coroutines.CancellationException) {
                throw ce
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isDownloadingYandexPlaylist = false,
                        yandexPlaylistDownloadStatus = "Ошибка скачивания плейлиста: ${e.message}"
                    )
                }
            }
        }
    }

    /**
     * Запуск выбранного трека с экрана Android Auto (из Плейлистов, Всех треков, Альбомов, Жанров, Папок или Аккаунтов).
     */
    fun playFromAndroidAuto(songId: Long, contextType: String? = null, contextId: String? = null) {
        viewModelScope.launch {
            if (contextType == "account" && !contextId.isNullOrBlank()) {
                val targetAccountId = if (contextId == MediaNotificationService.ACCOUNT_LOCAL) null else contextId
                if (targetAccountId != _uiState.value.activeAccountId) {
                    val (allAccounts, newRaw) = withContext(Dispatchers.IO) {
                        streamingAccountRepo.setActiveAccountId(targetAccountId)
                        val loadedAccounts = streamingAccountRepo.loadSavedAccounts()
                        val acc = loadedAccounts.firstOrNull { it.id == targetAccountId }
                        val raw = if (acc != null) {
                            if (acc.providerId == "yandex" && acc.credential.isNotBlank()) {
                                yandexSecurePrefs.edit().putString("yandex_oauth_token", acc.credential).apply()
                            }
                            trackDatabase.applyRecordsToSongs(acc.tracks)
                        } else {
                            trackDatabase.applyRecordsToSongs(repository.loadDeviceSongs())
                        }
                        loadedAccounts to raw
                    }
                    val sorted = recomputeFilteredSongs(newRaw, query = "", genre = "Все", tag = "")
                    _uiState.update { st ->
                        st.copy(
                            activeAccountId = targetAccountId,
                            streamingAccounts = allAccounts,
                            songs = newRaw,
                            filteredSongs = sorted
                        )
                    }
                    MediaNotificationService.syncLibraryCatalog(newRaw, _uiState.value.userPlaylists, allAccounts)
                }
            }

            val st = _uiState.value
            val allKnown = (st.songs + st.streamingAccounts.flatMap { it.tracks }).distinctBy { it.id }
            val targetSong = allKnown.firstOrNull { it.id == songId }
                ?: withContext(Dispatchers.IO) { repository.loadDeviceSongs().firstOrNull { it.id == songId } }

            if (targetSong != null) {
                val (contextQueue, queueTitle) = when (contextType) {
                    "playlist" -> when (contextId) {
                        "yandex_liked" -> allKnown.filter { it.streamingProvider == "yandex" } to "Яндекс: Мне нравится"
                        else -> {
                            val pl = st.userPlaylists.firstOrNull { it.id == contextId }
                            val byId = allKnown.associateBy { it.id }
                            val list = pl?.songIds?.mapNotNull { byId[it] }.orEmpty()
                            list to (pl?.name ?: "Плейлист")
                        }
                    }
                    "album" -> {
                        val albumSongs = allKnown.filter {
                            MediaNotificationService.normalizeAlbumName(it.album) == contextId
                        }
                        albumSongs to (contextId ?: "Альбом")
                    }
                    "genre" -> {
                        val genreSongs = allKnown.filter {
                            MediaNotificationService.normalizeGenreName(it.genre) == contextId
                        }
                        genreSongs to (contextId ?: "Жанр")
                    }
                    "folder" -> {
                        val folderSongs = st.songs.filter { it.folderName == contextId }
                        folderSongs to (contextId ?: "Папка")
                    }
                    else -> emptyList<Song>() to null
                }
                if (contextQueue.isNotEmpty()) {
                    playSong(targetSong, explicitQueue = contextQueue, queueTitle = queueTitle)
                } else {
                    playSong(targetSong)
                }
            }
        }
    }

    override fun onCleared() {
        isViewModelCleared = true
        val keepBackgroundPlaybackAlive = isPlayerPlayingNow
        persistPlaybackSnapshotNow(forceSync = true)
        queueSaveJob?.cancel()
        streamResolveJob?.cancel()
        prefetchJob?.cancel()
        yandexPlaylistDownloadJob?.cancel()
        progressJob?.cancel()
        sleepTimerJob?.cancel()
        lyricsLoadJob?.cancel()
        if (!keepBackgroundPlaybackAlive) {
            abandonAudioFocus()
        }
        unbindAudioSession()
        equalizerManager?.release()
        equalizerManager = null

        // Отключаем UI MediaController без остановки/уничтожения ExoPlayer внутри MediaNotificationService:
        // фоновое воспроизведение надёжно продолжается, а утечки контроллера исключены.
        pendingControllerActions.clear()
        try {
            mediaController?.removeListener(playerListener)
        } catch (_: Throwable) {}
        mediaController = null
        controllerFuture?.let { future ->
            try {
                MediaController.releaseFuture(future)
            } catch (_: Throwable) {}
        }
        controllerFuture = null

        snapshotIoScope.coroutineContext[Job]?.cancel()
        super.onCleared()
    }
}
