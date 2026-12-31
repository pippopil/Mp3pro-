package com.tohsoft.music

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import com.tohsoft.music.service.MediaNotificationService
import android.app.PendingIntent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.os.Bundle
import android.support.v4.media.MediaMetadataCompat
import android.support.v4.media.session.MediaSessionCompat
import android.support.v4.media.session.PlaybackStateCompat
import android.media.audiofx.AudioEffect
import android.view.KeyEvent
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.core.view.WindowCompat
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.material3.MaterialTheme
import com.tohsoft.music.audio.voice.CarVoiceController
import com.tohsoft.music.data.model.Song
import com.tohsoft.music.domain.voice.CarVoiceCommand
import com.tohsoft.music.service.DynamicIslandOverlayService
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.core.content.ContextCompat
import com.tohsoft.music.data.update.AppUpdateManager
import com.tohsoft.music.ui.components.CarVoiceOverlayHost
import com.tohsoft.music.ui.screens.MainPlayerScreen
import com.tohsoft.music.viewmodel.MusicPlayerViewModel
import com.tohsoft.music.viewmodel.RepeatMode
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.sqrt

class MainActivity : ComponentActivity(), SensorEventListener {

    private lateinit var viewModel: MusicPlayerViewModel
    private var carMediaSession: MediaSessionCompat? = null
    private var artworkLoadJob: Job? = null
    private var lastMetadataKey: String? = null
    private var lastPlaybackKey: String? = null
    private var lastReportedPosMs: Long = -1L
    private var lastReportedStateElapsedMs: Long = 0L
    private var lastReportedIsPlaying: Boolean = false
    private var cachedArtworkKey: String? = null
    private var cachedArtworkBitmap: Bitmap? = null
    private var sensorManager: SensorManager? = null
    private var accelerometer: Sensor? = null
    private var accelerometerRegistered: Boolean = false
    private var lastShakeTimestamp: Long = 0
    private val gravityFilter = FloatArray(3)
    private var gravityInitialized = false

    private var carVoiceController: CarVoiceController? = null
    private var pendingEnableWakeMode = false

    private val voicePermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        val enableWake = pendingEnableWakeMode
        pendingEnableWakeMode = false
        if (granted) {
            if (enableWake) {
                carVoiceController?.setWakeModeEnabled(true)
            } else {
                carVoiceController?.startListening()
            }
        } else {
            Toast.makeText(
                this,
                getString(R.string.car_voice_permission_denied),
                Toast.LENGTH_LONG
            ).show()
        }
    }

    private fun toggleCarWakeModeWithPermission(enable: Boolean) {
        val controller = carVoiceController ?: return
        if (!enable) {
            controller.setWakeModeEnabled(false)
            return
        }
        val granted = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (granted) {
            controller.setWakeModeEnabled(true)
        } else {
            pendingEnableWakeMode = true
            voicePermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    private fun startCarVoiceWithPermission() {
        val controller = carVoiceController ?: return
        if (controller.state.value.isListening) {
            controller.stopListening()
            return
        }
        val granted = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (granted) {
            controller.startListening()
        } else {
            pendingEnableWakeMode = false
            voicePermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    private fun setRepeatModeTarget(target: RepeatMode) {
        var safety = 0
        while (viewModel.uiState.value.repeatMode != target && safety < 3) {
            viewModel.toggleRepeat()
            safety++
        }
    }

    private fun executeCarVoiceCommand(command: CarVoiceCommand): String {
        val state = viewModel.uiState.value
        return when (command) {
            CarVoiceCommand.Play -> {
                if (!state.isPlaying) viewModel.togglePlayPause()
                "Воспроизведение"
            }
            CarVoiceCommand.Pause -> {
                if (state.isPlaying) viewModel.togglePlayPause()
                "Пауза"
            }
            CarVoiceCommand.Next -> {
                viewModel.nextSong()
                "Следующий трек"
            }
            CarVoiceCommand.Previous -> {
                viewModel.prevSong()
                "Предыдущий трек"
            }
            CarVoiceCommand.VolumeUp -> CarVoiceController.adjustMediaVolume(this, AudioManager.ADJUST_RAISE)
            CarVoiceCommand.VolumeDown -> CarVoiceController.adjustMediaVolume(this, AudioManager.ADJUST_LOWER)
            CarVoiceCommand.Mute -> CarVoiceController.setMediaMuted(this, true)
            CarVoiceCommand.Unmute -> CarVoiceController.setMediaMuted(this, false)
            CarVoiceCommand.ToggleShuffle -> {
                viewModel.toggleShuffle()
                if (!state.isShuffle) "Перемешивание включено" else "Перемешивание выключено"
            }
            CarVoiceCommand.ShuffleOn -> {
                if (!state.isShuffle) viewModel.toggleShuffle()
                "Перемешивание включено"
            }
            CarVoiceCommand.ShuffleOff -> {
                if (state.isShuffle) viewModel.toggleShuffle()
                "По порядку"
            }
            CarVoiceCommand.CycleRepeat -> {
                viewModel.toggleRepeat()
                "Режим повтора изменён"
            }
            CarVoiceCommand.RepeatOne -> {
                setRepeatModeTarget(RepeatMode.ONE)
                "Повтор одного трека"
            }
            CarVoiceCommand.RepeatAll -> {
                setRepeatModeTarget(RepeatMode.ALL)
                "Повтор плейлиста"
            }
            CarVoiceCommand.RepeatOff -> {
                setRepeatModeTarget(RepeatMode.NONE)
                "Повтор выключен"
            }
            is CarVoiceCommand.SeekForward -> {
                val target = (state.currentPositionMs + command.seconds * 1000L)
                    .coerceAtMost(state.durationMs.coerceAtLeast(0L))
                viewModel.seekTo(target)
                "Вперёд на ${command.seconds} сек"
            }
            is CarVoiceCommand.SeekBackward -> {
                val target = (state.currentPositionMs - command.seconds * 1000L).coerceAtLeast(0L)
                viewModel.seekTo(target)
                "Назад на ${command.seconds} сек"
            }
            CarVoiceCommand.OpenEqualizer -> {
                viewModel.openEqualizer()
                "Эквалайзер"
            }
            CarVoiceCommand.BassMore -> {
                val next = (state.bassBoost + 15).coerceAtMost(100)
                viewModel.setBassBoost(next)
                "Бас: $next%"
            }
            CarVoiceCommand.BassLess -> {
                val next = (state.bassBoost - 15).coerceAtLeast(0)
                viewModel.setBassBoost(next)
                "Бас: $next%"
            }
            is CarVoiceCommand.PlayPlaylist -> {
                val q = command.query.lowercase().replace('ё', 'е')
                val ymMatch = state.yandexUserPlaylists.firstOrNull {
                    it.title.lowercase().replace('ё', 'е').contains(q)
                }
                if (ymMatch != null) {
                    viewModel.playYandexPlaylistOnline(ymMatch)
                    "Яндекс: ${ymMatch.title}"
                } else {
                    val localMatch = state.userPlaylists.firstOrNull {
                        it.name.lowercase().replace('ё', 'е').contains(q)
                    }
                    if (localMatch != null) {
                        viewModel.playPlaylist(localMatch.id)
                        "Плейлист: ${localMatch.name}"
                    } else if (q.contains("любим") || q.contains("нравит")) {
                        viewModel.playSmartPlaylist("most_played", "Любимые")
                        "Любимые треки"
                    } else {
                        viewModel.setTab(2)
                        "Плейлист «${command.query}» не найден"
                    }
                }
            }
            is CarVoiceCommand.PlayQuery -> {
                val q = command.query.lowercase().replace('ё', 'е')
                val songMatch = state.songs.firstOrNull { song ->
                    song.title.lowercase().replace('ё', 'е').contains(q) ||
                        song.artist.lowercase().replace('ё', 'е').contains(q)
                }
                if (songMatch != null) {
                    viewModel.playSong(songMatch)
                    viewModel.openFullPlayer()
                    "Играет: ${songMatch.title}"
                } else {
                    viewModel.onSearchQueryChanged(command.query)
                    viewModel.setTab(0)
                    "Поиск: ${command.query}"
                }
            }
            is CarVoiceCommand.Unknown -> "Не распознано"
        }
    }

    private val bluetoothPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        viewModel.refreshAudioOutputState(loadPaired = true)
        if (!granted) {
            Toast.makeText(
                this,
                "Без разрешения Bluetooth список сопряжённых колонок недоступен — откройте системный выбор вывода",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    private fun updateAccelerometerRegistration(enabled: Boolean) {
        if (BuildConfig.IS_CAR_EDITION) return
        val sm = sensorManager ?: return
        val acc = accelerometer ?: return
        if (enabled && !accelerometerRegistered) {
            gravityInitialized = false
            try {
                sm.registerListener(this, acc, SensorManager.SENSOR_DELAY_NORMAL)
                accelerometerRegistered = true
            } catch (_: Exception) {}
        } else if (!enabled && accelerometerRegistered) {
            try {
                sm.unregisterListener(this)
            } catch (_: Exception) {}
            accelerometerRegistered = false
        }
    }

    private val exportBackupLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri != null) {
            viewModel.exportSettingsBackup(uri)
        }
    }

    private val importBackupLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            viewModel.importSettingsBackup(uri)
        }
    }

    private val allFilesPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        if (com.tohsoft.music.data.scanner.StorageScanner.hasManageExternalStorage() ||
            com.tohsoft.music.data.scanner.StorageScanner.hasAudioScanPermission(this)
        ) {
            viewModel.rescanStorage()
        }
    }

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { permissions ->
        val audioGranted = permissions[Manifest.permission.READ_MEDIA_AUDIO] ?: false
        val storageGranted = permissions[Manifest.permission.READ_EXTERNAL_STORAGE] ?: false

        if (audioGranted || storageGranted || com.tohsoft.music.data.scanner.StorageScanner.hasManageExternalStorage()) {
            viewModel.loadSongs()
        } else {
            Toast.makeText(this, "Требуется READ_MEDIA_AUDIO или MANAGE_EXTERNAL_STORAGE для сканирования Music", Toast.LENGTH_LONG).show()
            requestAllFilesAccessIfNeeded()
        }
    }

    private fun requestAllFilesAccessIfNeeded() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            Toast.makeText(this, "На Android ниже 11 достаточно стандартного доступа к памяти", Toast.LENGTH_SHORT).show()
            viewModel.refreshStoragePermissions()
            return
        }
        val intent = com.tohsoft.music.data.scanner.StorageScanner.buildManageAllFilesIntent(this)
        if (intent != null) {
            try {
                allFilesPermissionLauncher.launch(intent)
            } catch (_: Exception) {
                Toast.makeText(this, "Откройте Настройки -> Приложения -> Спец. доступ -> Все файлы", Toast.LENGTH_LONG).show()
            }
        } else {
            Toast.makeText(this, "✓ Доступ ко всем файлам (MANAGE_EXTERNAL_STORAGE) уже разрешен", Toast.LENGTH_SHORT).show()
            viewModel.refreshStoragePermissions()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        WindowCompat.setDecorFitsSystemWindows(window, false)
        if (BuildConfig.IS_CAR_EDITION) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }

        viewModel = ViewModelProvider(this)[MusicPlayerViewModel::class.java]
        if (BuildConfig.IS_CAR_EDITION) {
            carVoiceController = CarVoiceController(
                context = this,
                isMusicPlaying = { viewModel.uiState.value.isPlaying },
                onPauseForListening = {
                    if (viewModel.uiState.value.isPlaying) viewModel.togglePlayPause()
                },
                onResumeAfterCancel = {
                    if (!viewModel.uiState.value.isPlaying) viewModel.togglePlayPause()
                },
                onCommand = { command -> executeCarVoiceCommand(command) }
            )
        }
        setupCarMediaSession()
        handleIncomingIntent(intent)

        if (!BuildConfig.IS_CAR_EDITION) {
            sensorManager = getSystemService(Context.SENSOR_SERVICE) as? SensorManager
            accelerometer = sensorManager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
            checkAndRequestPermissions()
        } else {
            // На автомобильных ГУ откладываем проверку разрешений на следующий кадр после установления MediaSession
            window.decorView.post {
                if (!isFinishing && !isDestroyed) {
                    checkAndRequestPermissions()
                }
            }
        }

        // Прямой слушатель кнопок из Media3 MediaNotificationService и шторки Android 14+
        val sharedCallbacks = object : MediaNotificationService.MediaCallbacks {
            override fun onPlay() {
                runOnUiThread {
                    if (!viewModel.uiState.value.isPlaying) viewModel.togglePlayPause()
                }
            }
            override fun onPause() {
                runOnUiThread {
                    if (viewModel.uiState.value.isPlaying) viewModel.togglePlayPause()
                }
            }
            override fun onTogglePlayPause() {
                runOnUiThread { viewModel.togglePlayPause() }
            }
            override fun onNext() {
                runOnUiThread { viewModel.nextSong() }
            }
            override fun onPrev() {
                runOnUiThread { viewModel.prevSong() }
            }
            override fun onCloseApp() {
                runOnUiThread {
                    finishAffinity()
                }
            }
            override fun onPlaySongFromAuto(songId: Long, contextType: String?, contextId: String?) {
                runOnUiThread {
                    viewModel.playFromAndroidAuto(songId, contextType, contextId)
                }
            }
        }
        MediaNotificationService.mediaCallbacks = sharedCallbacks

        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                val uiState by viewModel.uiState.collectAsState()

                BackHandler(enabled = true) {
                    if (!viewModel.handleBackNavigation()) {
                        navigateToCarHome()
                    }
                }

                LaunchedEffect(uiState.shakeToSkip) {
                    updateAccelerometerRegistration(uiState.shakeToSkip)
                }

                LaunchedEffect(uiState.pendingInstallApkPath) {
                    val apkPath = uiState.pendingInstallApkPath ?: return@LaunchedEffect
                    val file = File(apkPath)
                    if (file.exists()) {
                        val (_, msg) = AppUpdateManager().launchApkInstaller(this@MainActivity, file)
                        Toast.makeText(this@MainActivity, msg, Toast.LENGTH_LONG).show()
                    }
                    viewModel.consumePendingInstallApk()
                }

                Box(modifier = Modifier.fillMaxSize()) {
                MainPlayerScreen(
                    uiState = uiState,
                    onSongClick = { song -> viewModel.playSong(song) },
                    onTogglePlayPause = { viewModel.togglePlayPause() },
                    onNext = { viewModel.nextSong() },
                    onPrev = { viewModel.prevSong() },
                    onSeekTo = { pos -> viewModel.seekTo(pos) },
                    onToggleShuffle = { viewModel.toggleShuffle() },
                    onToggleRepeat = { viewModel.toggleRepeat() },
                    onSearchQueryChanged = { q -> viewModel.onSearchQueryChanged(q) },
                    onTabSelected = { tab -> viewModel.setTab(tab) },
                    onSelectFolder = { folder -> viewModel.selectFolder(folder) },
                    onPlayFolder = { folder -> viewModel.playFolder(folder) },
                    onOpenCreatePlaylist = { viewModel.openCreatePlaylistDialog(true) },
                    onOpenCreatePlaylistWithSong = { song -> viewModel.openCreatePlaylistDialog(true, song) },
                    onCloseCreatePlaylist = { viewModel.openCreatePlaylistDialog(false) },
                    onCreatePlaylist = { name, icon, color -> viewModel.createPlaylist(name, icon, color) },
                    onOpenAddToPlaylist = { song -> viewModel.openAddToPlaylistDialog(song) },
                    onCloseAddToPlaylist = { viewModel.closeAddToPlaylistDialog() },
                    onAddSongToPlaylist = { playlistId, songId -> viewModel.addSongToPlaylist(playlistId, songId) },
                    onRemoveSongFromPlaylist = { playlistId, songId -> viewModel.removeSongFromPlaylist(playlistId, songId) },
                    onDeletePlaylist = { playlistId -> viewModel.deletePlaylist(playlistId) },
                    onSelectPlaylist = { playlistId -> viewModel.selectPlaylist(playlistId) },
                    onPlayPlaylist = { playlistId -> viewModel.playPlaylist(playlistId) },
                    onPlaySmartPlaylist = { smartId, title -> viewModel.playSmartPlaylist(smartId, title) },
                    onOpenFullPlayer = { viewModel.openFullPlayer() },
                    onCloseFullPlayer = { viewModel.closeFullPlayer() },
                    onOpenQueueDrawer = { viewModel.openQueueDrawer() },
                    onCloseQueueDrawer = { viewModel.closeQueueDrawer() },
                    onPlayFromQueue = { index -> viewModel.playFromQueue(index) },
                    onMoveQueueItem = { from, to -> viewModel.moveQueueItem(from, to) },
                    onRemoveQueueItem = { index -> viewModel.removeQueueItem(index) },
                    onRemoveQueueItems = { indices -> viewModel.removeItemsFromPlaybackQueue(indices) },
                    onClearUpcomingQueue = { viewModel.clearUpcomingQueue() },
                    onSaveQueueAsPlaylist = { name, icon, color -> viewModel.saveQueueAsPlaylist(name, icon, color) },
                    onCyclePlaybackSpeed = { viewModel.cyclePlaybackSpeed() },
                    onToggleSkipSilence = { enabled -> viewModel.toggleSkipSilence(enabled) },
                    onSaveBluetoothEqProfile = { viewModel.saveCurrentEqPresetForActiveBluetoothDevice() },
                    onToggleLyricsView = { viewModel.toggleLyricsView() },
                    onRefreshLyricsOnline = { viewModel.refreshLyricsOnline() },
                    onSaveCustomLyrics = { raw -> viewModel.saveCustomLyrics(raw) },
                    onSongMenuClick = { song -> viewModel.openSongMenu(song) },
                    onCloseSongMenu = { viewModel.closeSongMenu() },
                    onSleepTimerClick = { viewModel.openSleepTimerDialog(true) },
                    onCloseSleepTimer = { viewModel.openSleepTimerDialog(false) },
                    onStartSleepTimer = { seconds -> viewModel.startSleepTimer(seconds) },
                    onStartSleepTimerEndOfTrack = { viewModel.startSleepTimerEndOfTrack() },
                    onExtendSleepTimer = { extraMinutes -> viewModel.extendSleepTimerByMinutes(extraMinutes) },
                    onCancelSleepTimer = { viewModel.cancelSleepTimer() },
                    onHideTabsClick = { viewModel.openHideTabsDialog(true) },
                    onCloseHideTabs = { viewModel.openHideTabsDialog(false) },
                    onThemePickerClick = { viewModel.openThemePicker(true) },
                    onCloseThemePicker = { viewModel.openThemePicker(false) },
                    onSelectTheme = { theme -> viewModel.setTheme(theme) },
                    onWallpaperPickerClick = { viewModel.openWallpaperPicker(true) },
                    onCloseWallpaperPicker = { viewModel.openWallpaperPicker(false) },
                    onPropertiesClick = { song -> viewModel.openPropertiesDialog(true, song) },
                    onCloseProperties = { viewModel.openPropertiesDialog(false) },
                    onToggleSetting = { key, value -> viewModel.toggleSetting(key, value) },
                    onOpenEqualizer = { viewModel.openEqualizer() },
                    onCloseEqualizer = { viewModel.closeEqualizer() },
                    onToggleEq = { viewModel.toggleEqEnabled(it) },
                    onSelectEqPreset = { viewModel.applyEqPreset(it) },
                    onEqBandChange = { band, level -> viewModel.setEqBand(band, level) },
                    onEqBandFreqChange = { band, freqHz -> viewModel.setEqBandFreq(band, freqHz) },
                    onEqBandQChange = { band, q -> viewModel.setEqBandQ(band, q) },
                    onBassBoostChange = { viewModel.setBassBoost(it) },
                    onVirtualizerChange = { viewModel.setVirtualizer(it) },
                    onLoudnessChange = { viewModel.setLoudness(it) },
                    onReverbChange = { viewModel.setReverb(it) },
                    onResetEq = { viewModel.resetEq() },
                    onToggleParametricMode = { viewModel.setParametricMode(it) },
                    onPreampChange = { viewModel.setPreamp(it) },
                    onToggleLimiter = { viewModel.toggleLimiter(it) },
                    onTrebleChange = { viewModel.setTreble(it) },
                    onRequestOverlayPermission = {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                            if (!Settings.canDrawOverlays(this@MainActivity)) {
                                val intent = Intent(
                                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                    Uri.parse("package:" + packageName)
                                )
                                startActivity(intent)
                                Toast.makeText(this@MainActivity, "Разрешите показ поверх других приложений для островка", Toast.LENGTH_LONG).show()
                            } else if (DynamicIslandOverlayService.isBackgroundPopupDenied(this@MainActivity)) {
                                Toast.makeText(
                                    this@MainActivity,
                                    "Включите «Всплывающие окна в фоне», чтобы островок открывал плеер",
                                    Toast.LENGTH_LONG
                                ).show()
                                DynamicIslandOverlayService.openBackgroundPopupSettings(this@MainActivity)
                            } else {
                                Toast.makeText(this@MainActivity, "Островок активен! При сворачивании появится у камеры 🐸", Toast.LENGTH_SHORT).show()
                            }
                        }
                    },
                    onSetCoverStyle = { style -> viewModel.setCoverStyle(style) },
                    onCycleCoverStyle = { viewModel.cycleCoverStyle() },
                    onOpenYandexModal = { viewModel.openYandexModal(true) },
                    onCloseYandexModal = { viewModel.openYandexModal(false) },
                    onSyncYandex = { token, downloadOffline -> viewModel.syncYandexMusic(token, downloadOffline = downloadOffline) },
                    onLoadYandexPlaylists = { token -> viewModel.loadYandexUserPlaylists(token) },
                    onPlayYandexPlaylistOnline = { summary, token -> viewModel.playYandexPlaylistOnline(summary, token) },
                    onPlayYandexPlaylistOnlineByUrl = { url, token -> viewModel.playYandexPlaylistOnlineByUrl(url, token) },
                    onDownloadYandexPlaylist = { summary, token -> viewModel.downloadYandexPlaylist(summary, token) },
                    onDownloadYandexPlaylistByUrl = { url, token -> viewModel.downloadYandexPlaylistByUrl(url, token) },
                    onCancelYandexPlaylistDownload = { viewModel.cancelYandexPlaylistDownload() },
                    onSearchCover = { viewModel.searchCoverForCurrentSong() },
                    onSelectGenreFilter = { genre -> viewModel.setGenreFilter(genre) },
                    onSortChange = { mode -> viewModel.setSortMode(mode) },
                    onRescanStorage = { viewModel.rescanStorage() },
                    onOpenStorageScanner = { viewModel.openStorageScanner(true) },
                    onCloseStorageScanner = { viewModel.openStorageScanner(false) },
                    onRequestAudioPermission = { checkAndRequestPermissions() },
                    onRequestAllFilesPermission = { requestAllFilesAccessIfNeeded() },
                    onSaveTrackMetadata = { id, title, artist, album, genre, notes, tags ->
                        viewModel.saveTrackMetadataAndTags(id, title, artist, album, genre, notes, tags)
                    },
                    onSelectTagFilter = { tag -> viewModel.setTagFilter(tag) },
                    onOpenAccountsModal = { viewModel.openAccountsModal(true) },
                    onCloseAccountsModal = { viewModel.openAccountsModal(false) },
                    onConnectAccount = { providerId, credential, customLabel ->
                        viewModel.connectStreamingAccount(providerId, credential, customLabel)
                    },
                    onSelectActiveAccount = { accId -> viewModel.selectActiveAccount(accId) },
                    onRemoveAccount = { accId -> viewModel.removeStreamingAccount(accId) },
                    onOpenBlacklistFolders = { viewModel.openBlacklistFoldersDialog(true) },
                    onCloseBlacklistFolders = { viewModel.openBlacklistFoldersDialog(false) },
                    onToggleBlacklistFolder = { folder -> viewModel.toggleBlacklistFolder(folder) },
                    onOpenLanguage = { viewModel.openLanguageDialog(true) },
                    onCloseLanguage = { viewModel.openLanguageDialog(false) },
                    onSelectLanguage = { lang -> viewModel.setLanguage(lang) },
                    onOpenSmartShare = { viewModel.openSmartShareDialog(true) },
                    onCloseSmartShare = { viewModel.openSmartShareDialog(false) },
                    onToggleVisibleTab = { tab -> viewModel.toggleVisibleTab(tab) },
                    onClearStatusToast = { viewModel.clearStatusToast() },
                    onPromptDeleteSong = { song -> viewModel.promptDeleteSong(song) },
                    onConfirmDeleteSong = { viewModel.confirmDeleteSong() },
                    onDismissDeleteSong = { viewModel.dismissDeleteDialog() },
                    onExportSettingsBackup = {
                        val saveDirectlyToDownload = {
                            try {
                                val fallbackDir = android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS)
                                    .takeIf { it.exists() && it.canWrite() }
                                    ?: getExternalFilesDir(null)
                                    ?: filesDir
                                val outFile = java.io.File(fallbackDir, "mp3player_pro_backup.json")
                                viewModel.exportSettingsBackup(Uri.fromFile(outFile))
                                Toast.makeText(this@MainActivity, "Сохранено в ${outFile.absolutePath}", Toast.LENGTH_LONG).show()
                            } catch (_: Exception) {
                                Toast.makeText(this@MainActivity, "Не удалось сохранить резервную копию", Toast.LENGTH_LONG).show()
                            }
                        }
                        if (BuildConfig.IS_CAR_EDITION) {
                            saveDirectlyToDownload()
                        } else {
                            try {
                                exportBackupLauncher.launch("mp3player_pro_backup.json")
                            } catch (_: Exception) {
                                saveDirectlyToDownload()
                            }
                        }
                    },
                    onImportSettingsBackup = {
                        val loadDirectlyFromDownload = {
                            try {
                                val candidates = listOfNotNull(
                                    java.io.File(android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS), "mp3player_pro_backup.json"),
                                    getExternalFilesDir(null)?.let { java.io.File(it, "mp3player_pro_backup.json") },
                                    java.io.File(filesDir, "mp3player_pro_backup.json")
                                )
                                val existing = candidates.firstOrNull { it.exists() && it.canRead() }
                                if (existing != null) {
                                    viewModel.importSettingsBackup(Uri.fromFile(existing))
                                    Toast.makeText(this@MainActivity, "Загружено из ${existing.absolutePath}", Toast.LENGTH_LONG).show()
                                } else {
                                    Toast.makeText(this@MainActivity, "Положите mp3player_pro_backup.json в папку Download", Toast.LENGTH_LONG).show()
                                }
                            } catch (_: Exception) {
                                Toast.makeText(this@MainActivity, "Не удалось открыть файл настроек", Toast.LENGTH_LONG).show()
                            }
                        }
                        if (BuildConfig.IS_CAR_EDITION) {
                            loadDirectlyFromDownload()
                        } else {
                            try {
                                importBackupLauncher.launch(arrayOf("application/json", "text/plain", "*/*"))
                            } catch (_: Exception) {
                                loadDirectlyFromDownload()
                            }
                        }
                    },
                    onFeedback = {
                        try {
                            val emailIntent = Intent(Intent.ACTION_SENDTO).apply {
                                data = Uri.parse("mailto:support@mp3playerpro.app")
                                putExtra(Intent.EXTRA_SUBJECT, "MP3 Player Pro - Отзыв")
                                val deviceInfo = "Устройство: " + Build.MANUFACTURER + " " + Build.MODEL + " (Android " + Build.VERSION.RELEASE + ")"
                                putExtra(Intent.EXTRA_TEXT, deviceInfo)
                            }
                            startActivity(Intent.createChooser(emailIntent, "Отправить отзыв"))
                        } catch (e: Exception) {
                            Toast.makeText(this@MainActivity, "Почтовый клиент не найден", Toast.LENGTH_SHORT).show()
                        }
                    },
                    onRateApp = {
                        try {
                            val rateIntent = Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$packageName"))
                            startActivity(rateIntent)
                        } catch (e: Exception) {
                            val webIntent = Intent(
                                Intent.ACTION_VIEW,
                                Uri.parse("https://play.google.com/store/apps/details?id=$packageName")
                            )
                            startActivity(webIntent)
                        }
                    },
                    onShareApp = {
                        val shareIntent = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_SUBJECT, "MP3 Player Pro")
                            putExtra(
                                Intent.EXTRA_TEXT,
                                "Рекомендую MP3 Player Pro — мощный плеер с 10-полосным эквалайзером и системным звуковым процессором для Яндекс Музыки и Spotify!"
                            )
                        }
                        startActivity(Intent.createChooser(shareIntent, "Поделиться MP3 Player Pro"))
                    },
                    onSetNavAudioFocusMode = { mode -> viewModel.setNavAudioFocusMode(mode) },
                    onSetStreamCacheLimit = { mb -> viewModel.setStreamCacheLimitMb(mb) },
                    onClearStreamCache = { viewModel.clearStreamCache() },
                    onCheckForUpdate = { viewModel.checkForAppUpdate() },
                    onDownloadAndInstallUpdate = { viewModel.downloadAndInstallUpdate() },
                    onDismissUpdateDialog = { viewModel.dismissUpdateDialog() },
                    onSaveDiagnosticLog = { viewModel.saveDiagnosticLogToDownload() },
                    onDownloadYandexTrack = { song -> viewModel.downloadSingleYandexTrack(song) },
                    onToggleGlobalEqForExternal = { enabled -> viewModel.toggleGlobalEqForExternal(enabled) },
                    onToggleExternalEqSafeMode = { enabled -> viewModel.toggleExternalEqSafeMode(enabled) },
                    onNavigateBack = {
                        if (!viewModel.handleBackNavigation()) {
                            navigateToCarHome()
                        }
                    },
                    onNavigateHome = { navigateToCarHome() },
                    onOpenBluetoothDialog = { viewModel.openBluetoothDialog(true) },
                    onCloseBluetoothDialog = { viewModel.openBluetoothDialog(false) },
                    onRefreshBluetooth = { viewModel.refreshAudioOutputState(loadPaired = true) },
                    onConnectBluetoothDevice = { dev -> viewModel.connectToBluetoothDevice(dev) },
                    onOpenSystemAudioOutput = { viewModel.openSystemAudioOutputSwitcher() },
                    onOpenSystemBluetoothSettings = { viewModel.openSystemBluetoothSettings() },
                    onRequestBluetoothPermission = {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                            bluetoothPermissionLauncher.launch(Manifest.permission.BLUETOOTH_CONNECT)
                        } else {
                            viewModel.refreshAudioOutputState(loadPaired = true)
                        }
                    }
                )
                val voiceController = carVoiceController
                if (BuildConfig.IS_CAR_EDITION && voiceController != null) {
                    val voiceState by voiceController.state.collectAsState()
                    CarVoiceOverlayHost(
                        voiceState = voiceState,
                        onMicClick = { startCarVoiceWithPermission() },
                        onDismiss = { voiceController.dismissOverlay() },
                        onQuickCommand = { phrase -> voiceController.runQuickCommand(phrase) },
                        onToggleWakeMode = { enable -> toggleCarWakeModeWithPermission(enable) }
                    )
                }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        viewModel.refreshStoragePermissions()
        viewModel.refreshAudioOutputState(loadPaired = viewModel.uiState.value.isBluetoothDialogOpen)
        updateAccelerometerRegistration(viewModel.uiState.value.shakeToSkip)
        if (BuildConfig.IS_CAR_EDITION &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        ) {
            carVoiceController?.onHostResume()
        }
    }

    override fun onPause() {
        super.onPause()
        carVoiceController?.onHostPause()
        updateAccelerometerRegistration(false)
        viewModel.persistPlaybackSnapshotNow()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN) {
            when (event.keyCode) {
                KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> {
                    viewModel.togglePlayPause()
                    return true
                }
                KeyEvent.KEYCODE_MEDIA_PLAY -> {
                    if (!viewModel.uiState.value.isPlaying) viewModel.togglePlayPause()
                    return true
                }
                KeyEvent.KEYCODE_MEDIA_PAUSE -> {
                    if (viewModel.uiState.value.isPlaying) viewModel.togglePlayPause()
                    return true
                }
                KeyEvent.KEYCODE_MEDIA_NEXT -> {
                    viewModel.nextSong()
                    return true
                }
                KeyEvent.KEYCODE_MEDIA_PREVIOUS -> {
                    viewModel.prevSong()
                    return true
                }
            }
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onSensorChanged(event: SensorEvent) {
        if (BuildConfig.IS_CAR_EDITION) return
        if (event.sensor.type == Sensor.TYPE_ACCELEROMETER) {
            if (!viewModel.uiState.value.shakeToSkip) return
            val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager
            if (pm != null && !pm.isInteractive) return

            // Low-pass фильтр гравитации (alpha = 0.8f) для исключения ложных срабатываний
            val alpha = 0.8f
            if (!gravityInitialized) {
                gravityFilter[0] = event.values[0]
                gravityFilter[1] = event.values[1]
                gravityFilter[2] = event.values[2]
                gravityInitialized = true
                return
            }
            gravityFilter[0] = alpha * gravityFilter[0] + (1f - alpha) * event.values[0]
            gravityFilter[1] = alpha * gravityFilter[1] + (1f - alpha) * event.values[1]
            gravityFilter[2] = alpha * gravityFilter[2] + (1f - alpha) * event.values[2]

            val linX = event.values[0] - gravityFilter[0]
            val linY = event.values[1] - gravityFilter[1]
            val linZ = event.values[2] - gravityFilter[2]
            val linearG = sqrt((linX * linX + linY * linY + linZ * linZ).toDouble()).toFloat() / SensorManager.GRAVITY_EARTH
            if (linearG > 1.85f) {
                val now = System.currentTimeMillis()
                if (now - lastShakeTimestamp > 1400L) {
                    lastShakeTimestamp = now
                    viewModel.nextSong()
                    Toast.makeText(this, "🔀 Встряхивание: следующий трек", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    private fun checkAndRequestPermissions() {
        val permissionsToRequest = mutableListOf<String>()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_MEDIA_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                permissionsToRequest.add(Manifest.permission.READ_MEDIA_AUDIO)
            }
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                permissionsToRequest.add(Manifest.permission.POST_NOTIFICATIONS)
            }
        } else {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
                permissionsToRequest.add(Manifest.permission.READ_EXTERNAL_STORAGE)
            }
        }

        if (permissionsToRequest.isNotEmpty()) {
            permissionLauncher.launch(permissionsToRequest.toTypedArray())
        }
    }

    override fun onStop() {
        super.onStop()
        isActivityVisible = false
        viewModel.setAppForeground(false)
        val state = viewModel.uiState.value
        if (state.currentSong != null && state.isPlaying) {
            // Запускаем/поддерживаем Media3 MediaNotificationService в фоне на Android 14+
            val notifIntent = Intent(this, MediaNotificationService::class.java).apply {
                action = MediaNotificationService.ACTION_START_FOREGROUND
            }
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    startForegroundService(notifIntent)
                } else {
                    startService(notifIntent)
                }
            } catch (ignored: Exception) {}

            // Показываем плавающий Dynamic Island у фронтальной камеры (только в обычной версии)
            if (!BuildConfig.IS_CAR_EDITION && state.isPlaying && (Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(this))) {
                val intent = Intent(this, DynamicIslandOverlayService::class.java).apply {
                    action = DynamicIslandOverlayService.ACTION_SHOW
                    putExtra(DynamicIslandOverlayService.EXTRA_TITLE, state.currentSong.title)
                    putExtra(DynamicIslandOverlayService.EXTRA_ARTIST, state.currentSong.artist)
                    putExtra(DynamicIslandOverlayService.EXTRA_IS_PLAYING, true)
                }
                try {
                    startService(intent)
                } catch (ignored: Exception) {}
            }
        }
    }

    override fun onStart() {
        super.onStart()
        isActivityVisible = true
        DynamicIslandOverlayService.notifyAppOpened()
        viewModel.setAppForeground(true)
        val intent = Intent(this, DynamicIslandOverlayService::class.java).apply {
            action = DynamicIslandOverlayService.ACTION_HIDE
        }
        try {
            startService(intent)
        } catch (ignored: Exception) {}
    }

    private fun setupCarMediaSession() {
        // На смартфонах (Standard Edition) медиа-кнопками, шторкой и Bluetooth AVRCP полностью управляет
        // Media3 MediaLibrarySession в MediaNotificationService — вторая MediaSessionCompat не нужна и мешает.
        if (!BuildConfig.IS_CAR_EDITION) {
            com.tohsoft.music.util.CarStartupCoordinator.markActivityMediaSessionReady()
            return
        }
        val pendingFlags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        } else {
            PendingIntent.FLAG_UPDATE_CURRENT
        }
        val sessionActivityIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            pendingFlags
        )

        val session = MediaSessionCompat(this, "MP3PlayerProCarSession").apply {
            setSessionActivity(sessionActivityIntent)
            setCallback(object : MediaSessionCompat.Callback() {
                override fun onPlay() {
                    runOnUiThread {
                        if (!viewModel.uiState.value.isPlaying) viewModel.togglePlayPause()
                    }
                }

                override fun onPause() {
                    runOnUiThread {
                        if (viewModel.uiState.value.isPlaying) viewModel.togglePlayPause()
                    }
                }

                override fun onSkipToNext() {
                    runOnUiThread { viewModel.nextSong() }
                }

                override fun onSkipToPrevious() {
                    runOnUiThread { viewModel.prevSong() }
                }

                override fun onSeekTo(pos: Long) {
                    runOnUiThread { viewModel.seekTo(pos) }
                }

                override fun onStop() {
                    runOnUiThread {
                        if (viewModel.uiState.value.isPlaying) viewModel.togglePlayPause()
                    }
                }
            })
            isActive = true
        }
        carMediaSession = session
        // Сигнализируем координатору запуска ГУ, что MediaSession полностью создана и активна —
        // теперь можно безопасно запускать отложенную тяжёлую инициализацию (БД, кэш, сканирование, KeyStore)
        com.tohsoft.music.util.CarStartupCoordinator.markActivityMediaSessionReady()

        lifecycleScope.launch {
            viewModel.uiState.collect { state ->
                val song = state.currentSong
                val playbackStateCode = when {
                    song == null -> PlaybackStateCompat.STATE_STOPPED
                    state.isPlaying -> PlaybackStateCompat.STATE_PLAYING
                    else -> PlaybackStateCompat.STATE_PAUSED
                }
                val playbackKey = "${song?.id}:$playbackStateCode"
                val nowElapsed = android.os.SystemClock.elapsedRealtime()
                val extrapolatedPos = if (lastReportedPosMs >= 0L && lastReportedIsPlaying) {
                    lastReportedPosMs + (nowElapsed - lastReportedStateElapsedMs).coerceAtLeast(0L)
                } else {
                    lastReportedPosMs
                }
                val seekJumped = lastReportedPosMs >= 0L &&
                    kotlin.math.abs(state.currentPositionMs - extrapolatedPos) > 2500L
                if (playbackKey != lastPlaybackKey || seekJumped) {
                    lastPlaybackKey = playbackKey
                    lastReportedPosMs = state.currentPositionMs
                    lastReportedStateElapsedMs = nowElapsed
                    lastReportedIsPlaying = state.isPlaying
                    val actions = PlaybackStateCompat.ACTION_PLAY or
                        PlaybackStateCompat.ACTION_PAUSE or
                        PlaybackStateCompat.ACTION_PLAY_PAUSE or
                        PlaybackStateCompat.ACTION_SKIP_TO_NEXT or
                        PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS or
                        PlaybackStateCompat.ACTION_SEEK_TO or
                        PlaybackStateCompat.ACTION_STOP
                    val speed = if (state.isPlaying) 1.0f else 0.0f
                    val playbackState = PlaybackStateCompat.Builder()
                        .setActions(actions)
                        .setState(playbackStateCode, state.currentPositionMs, speed)
                        .build()
                    carMediaSession?.setPlaybackState(playbackState)
                }

                if (song != null) {
                    val effectiveDuration = if (state.durationMs > 0L) state.durationMs else song.durationMs
                    val metaKey = "${song.id}|${song.title}|${song.artist}|${song.album}|$effectiveDuration|${song.coverUrl}|${song.albumArtUri}"
                    if (metaKey != lastMetadataKey) {
                        lastMetadataKey = metaKey
                        val artKey = "${song.coverUrl}|${song.albumArtUri}"
                        val existingArt = if (artKey == cachedArtworkKey) cachedArtworkBitmap else null
                        publishCarMetadata(song, effectiveDuration, existingArt)

                        if (existingArt == null) {
                            artworkLoadJob?.cancel()
                            artworkLoadJob = lifecycleScope.launch {
                                val loadedBitmap = loadArtworkBitmapForCar(song)
                                if (loadedBitmap != null) {
                                    cachedArtworkKey = artKey
                                    cachedArtworkBitmap = loadedBitmap
                                    if (lastMetadataKey == metaKey) {
                                        publishCarMetadata(song, effectiveDuration, loadedBitmap)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    private fun publishCarMetadata(song: Song, durationMs: Long, artwork: Bitmap?) {
        val artUriStr = song.coverUrl?.takeIf { it.isNotBlank() } ?: song.albumArtUri?.toString()
        val builder = MediaMetadataCompat.Builder()
            .putString(MediaMetadataCompat.METADATA_KEY_MEDIA_ID, song.id.toString())
            .putString(MediaMetadataCompat.METADATA_KEY_TITLE, song.title)
            .putString(MediaMetadataCompat.METADATA_KEY_DISPLAY_TITLE, song.title)
            .putString(MediaMetadataCompat.METADATA_KEY_ARTIST, song.artist)
            .putString(MediaMetadataCompat.METADATA_KEY_ALBUM_ARTIST, song.artist)
            .putString(MediaMetadataCompat.METADATA_KEY_DISPLAY_SUBTITLE, song.artist)
            .putString(MediaMetadataCompat.METADATA_KEY_ALBUM, song.album)
            .putString(MediaMetadataCompat.METADATA_KEY_DISPLAY_DESCRIPTION, song.album)
            .putLong(MediaMetadataCompat.METADATA_KEY_DURATION, durationMs)

        if (!artUriStr.isNullOrBlank()) {
            builder.putString(MediaMetadataCompat.METADATA_KEY_ALBUM_ART_URI, artUriStr)
            builder.putString(MediaMetadataCompat.METADATA_KEY_ART_URI, artUriStr)
            builder.putString(MediaMetadataCompat.METADATA_KEY_DISPLAY_ICON_URI, artUriStr)
        }
        if (artwork != null && !artwork.isRecycled) {
            builder.putBitmap(MediaMetadataCompat.METADATA_KEY_ALBUM_ART, artwork)
            if (!BuildConfig.IS_CAR_EDITION) {
                builder.putBitmap(MediaMetadataCompat.METADATA_KEY_ART, artwork)
                builder.putBitmap(MediaMetadataCompat.METADATA_KEY_DISPLAY_ICON, artwork)
            }
        }
        try {
            carMediaSession?.setMetadata(builder.build())
        } catch (_: Throwable) {
            // Защита от TransactionTooLargeException на Android 9 ГУ при большой обложке
            try {
                carMediaSession?.setMetadata(
                    MediaMetadataCompat.Builder()
                        .putString(MediaMetadataCompat.METADATA_KEY_MEDIA_ID, song.id.toString())
                        .putString(MediaMetadataCompat.METADATA_KEY_TITLE, song.title)
                        .putString(MediaMetadataCompat.METADATA_KEY_ARTIST, song.artist)
                        .putString(MediaMetadataCompat.METADATA_KEY_ALBUM, song.album)
                        .putLong(MediaMetadataCompat.METADATA_KEY_DURATION, durationMs)
                        .build()
                )
            } catch (_: Throwable) {}
        }
    }

    private suspend fun loadArtworkBitmapForCar(song: Song): Bitmap? = withContext(Dispatchers.IO) {
        val rawBitmap: Bitmap? = try {
            val cover = song.coverUrl?.trim().orEmpty()
            val decodeOpts = BitmapFactory.Options().apply {
                if (BuildConfig.IS_CAR_EDITION) {
                    inPreferredConfig = Bitmap.Config.RGB_565
                }
            }
            when {
                cover.startsWith("http://") || cover.startsWith("https://") -> {
                    val conn = (URL(cover).openConnection() as HttpURLConnection).apply {
                        connectTimeout = 5000
                        readTimeout = 5000
                        doInput = true
                        setRequestProperty("User-Agent", "MP3PlayerPro-Android/1.0")
                    }
                    try {
                        if (conn.responseCode in 200..299) {
                            conn.inputStream.use { BitmapFactory.decodeStream(it, null, decodeOpts) }
                        } else null
                    } finally {
                        conn.disconnect()
                    }
                }
                cover.startsWith("content://") -> {
                    contentResolver.openInputStream(Uri.parse(cover))?.use { BitmapFactory.decodeStream(it, null, decodeOpts) }
                }
                cover.startsWith("file://") -> {
                    BitmapFactory.decodeFile(Uri.parse(cover).path, decodeOpts)
                }
                cover.startsWith("/") -> {
                    BitmapFactory.decodeFile(cover, decodeOpts)
                }
                else -> null
            } ?: song.albumArtUri?.let { uri ->
                contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, decodeOpts) }
            }
        } catch (_: Throwable) {
            null
        }

        if (rawBitmap == null) return@withContext null
        // Ограничиваем размер обложки для безопасной передачи по Binder / AVRCP на экран ГУ (256px на Car Edition)
        val maxSide = if (BuildConfig.IS_CAR_EDITION) 256 else 512
        val w = rawBitmap.width
        val h = rawBitmap.height
        if (w <= maxSide && h <= maxSide) {
            rawBitmap
        } else {
            try {
                val scale = maxSide.toFloat() / maxOf(w, h).toFloat()
                val scaledW = (w * scale).toInt().coerceAtLeast(1)
                val scaledH = (h * scale).toInt().coerceAtLeast(1)
                Bitmap.createScaledBitmap(rawBitmap, scaledW, scaledH, true).also {
                    if (it != rawBitmap) rawBitmap.recycle()
                }
            } catch (_: Throwable) {
                rawBitmap.recycle()
                null
            }
        }
    }

    override fun onDestroy() {
        updateAccelerometerRegistration(false)
        artworkLoadJob?.cancel()
        cachedArtworkBitmap = null
        cachedArtworkKey = null
        carMediaSession?.isActive = false
        carMediaSession?.release()
        carMediaSession = null
        carVoiceController?.release()
        carVoiceController = null
        MediaNotificationService.mediaCallbacks = null
        super.onDestroy()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent == null) return
        val widgetCommand = intent.getStringExtra(com.tohsoft.music.widget.PlayerWidgetProvider.EXTRA_WIDGET_COMMAND)
        if (!widgetCommand.isNullOrBlank()) {
            intent.removeExtra(com.tohsoft.music.widget.PlayerWidgetProvider.EXTRA_WIDGET_COMMAND)
            when (widgetCommand) {
                com.tohsoft.music.widget.PlayerWidgetProvider.ACTION_WIDGET_PLAY_PAUSE -> viewModel.togglePlayPause()
                com.tohsoft.music.widget.PlayerWidgetProvider.ACTION_WIDGET_NEXT -> viewModel.nextSong()
                com.tohsoft.music.widget.PlayerWidgetProvider.ACTION_WIDGET_PREV -> viewModel.prevSong()
            }
        }
        if (intent.action == AudioEffect.ACTION_DISPLAY_AUDIO_EFFECT_CONTROL_PANEL ||
            intent.action == "android.media.action.DISPLAY_AUDIO_EFFECT_CONTROL_PANEL"
        ) {
            val sessionId = intent.getIntExtra(AudioEffect.EXTRA_AUDIO_SESSION, 0)
            val callerPackage = intent.getStringExtra(AudioEffect.EXTRA_PACKAGE_NAME)
                ?: callingPackage
            viewModel.openEqualizerForExternalSession(sessionId, callerPackage)
            setResult(RESULT_OK)
        }
    }

    private fun navigateToCarHome() {
        try {
            val homeIntent = Intent(Intent.ACTION_MAIN).apply {
                addCategory(Intent.CATEGORY_HOME)
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
            }
            startActivity(homeIntent)
        } catch (_: Exception) {
            moveTaskToBack(true)
        }
    }

    companion object {
        @Volatile
        var isActivityVisible: Boolean = false
            private set
    }
}
