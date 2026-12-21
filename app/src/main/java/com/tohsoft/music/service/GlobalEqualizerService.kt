package com.tohsoft.music.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.media.audiofx.AudioEffect
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.tohsoft.music.BuildConfig
import com.tohsoft.music.MainActivity
import com.tohsoft.music.audio.EqualizerManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class GlobalEqStatus(
    val isServiceRunning: Boolean = false,
    val isGlobalMixActive: Boolean = false,
    val attachedPackage: String = "Глобальный микс (Я.Навигатор / Я.Музыка)",
    val attachedSessionId: Int = 0
)

/**
 * Фоновая служба глобального системного эквалайзера для сторонних приложений.
 * Специально оптимизирована для ГУ на Android 9 (Changan UNI-S) и Яндекс Навигатора + Яндекс Музыки:
 * 1) Держит активный аппаратный EQ/BassBoost/Loudness на глобальном миксе (Session 0), который
 *    обрабатывает звук Яндекс Навигатора даже если он не шлёт OPEN_AUDIO_EFFECT_CONTROL_SESSION.
 * 2) Динамически слушает broadcast OPEN/CLOSE_AUDIO_EFFECT_CONTROL_SESSION (обходит ограничения
 *    манифестных ресиверов на Android 8/9+) и дополнительно подключается к сессиям сторонних плееров.
 * 3) Автоматически уступает (bypass Session 0), когда играет сам MP3 Player Pro, чтобы не было
 *    двойной эквализации, и мгновенно включается снова при паузе/переключении на Я.Навигатор.
 */
class GlobalEqualizerService : Service() {

    companion object {
        const val CHANNEL_ID = "global_equalizer_channel"
        const val NOTIFICATION_ID = 2002

        const val PREFS_NAME = "mp3_player_pro_prefs"
        const val KEY_GLOBAL_EQ_FOR_EXTERNAL = "globalEqForExternalApps"
        const val DEFAULT_BASS_BOOST_PERCENT = 15
        const val KEY_EQ_ENABLED = "eq_enabled"
        const val KEY_EQ_PRESET = "eq_preset"
        const val KEY_EQ_BANDS = "eq_bands_csv"
        const val KEY_EQ_BASS = "eq_bass_boost"
        const val KEY_EQ_TREBLE = "eq_treble_level"
        const val KEY_EQ_VIRTUALIZER = "eq_virtualizer"
        const val KEY_EQ_LOUDNESS = "eq_loudness_mb"
        const val KEY_EQ_REVERB = "eq_reverb_preset"
        const val KEY_EQ_PREAMP = "eq_preamp_db"
        const val KEY_AUTO_EQ_ENABLED = "eq_auto_enabled"
        const val KEY_USER_CUSTOMIZED_BASS = "eq_user_customized_bass"

        const val ACTION_START_GLOBAL = "com.tohsoft.music.ACTION_START_GLOBAL_EQ"
        const val ACTION_STOP_GLOBAL = "com.tohsoft.music.ACTION_STOP_GLOBAL_EQ"
        const val ACTION_ATTACH_SESSION = "com.tohsoft.music.ACTION_ATTACH_SESSION"
        const val ACTION_DETACH_SESSION = "com.tohsoft.music.ACTION_DETACH_SESSION"
        const val ACTION_SYNC_SETTINGS = "com.tohsoft.music.ACTION_SYNC_GLOBAL_EQ_SETTINGS"
        const val ACTION_SET_INTERNAL_PLAYBACK = "com.tohsoft.music.ACTION_SET_INTERNAL_PLAYBACK"

        const val EXTRA_AUDIO_SESSION_ID = "extra_audio_session_id"
        const val EXTRA_PACKAGE_NAME = "extra_package_name"
        const val EXTRA_INTERNAL_PLAYING = "extra_internal_playing"

        @Volatile
        var isServiceRunning = false
            private set
        @Volatile
        var currentAttachedPackage: String = "Глобальный микс (Session 0)"
            private set
        @Volatile
        var currentSessionId: Int = 0
            private set

        private val _statusFlow = MutableStateFlow(GlobalEqStatus())
        val statusFlow: StateFlow<GlobalEqStatus> = _statusFlow.asStateFlow()

        const val KEY_EXTERNAL_EQ_SAFE_MODE = "external_eq_safe_mode"
        const val KEY_EXTERNAL_EQ_SAFE_MODE_USER_SET = "external_eq_safe_mode_user_set"

        fun isExternalEqSafeModePrefEnabled(context: Context): Boolean {
            return com.tohsoft.music.audio.GlobalAudioSessionInterceptor.isBypassSwitchPrefEnabled(context)
        }

        fun setExternalEqSafeModePrefEnabled(context: Context, enabled: Boolean) {
            com.tohsoft.music.audio.GlobalAudioSessionInterceptor.setBypassEnabled(context, enabled)
        }

        /**
         * Безопасный режим обхода конфликта эквалайзеров (делегирует в GlobalAudioSessionInterceptor).
         */
        fun isExternalEqSafeModeActive(context: Context): Boolean {
            return com.tohsoft.music.audio.GlobalAudioSessionInterceptor.isBypassActive(context)
        }

        fun isGlobalEqEnabledInPrefs(context: Context): Boolean {
            if (isExternalEqSafeModeActive(context)) return false
            val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            return prefs.getBoolean(KEY_GLOBAL_EQ_FOR_EXTERNAL, false)
        }

        fun setGlobalEqEnabledInPrefs(context: Context, enabled: Boolean) {
            context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_GLOBAL_EQ_FOR_EXTERNAL, enabled)
                .apply()
        }

        fun saveEqSettingsToPrefs(
            context: Context,
            enabled: Boolean,
            preset: String,
            bands: List<Int>,
            bassBoost: Int,
            treble: Int,
            virtualizer: Int,
            loudnessMb: Int,
            reverb: Short,
            preampDb: Float
        ) {
            context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_EQ_ENABLED, enabled)
                .putString(KEY_EQ_PRESET, preset)
                .putString(KEY_EQ_BANDS, bands.joinToString(","))
                .putInt(KEY_EQ_BASS, bassBoost.coerceIn(0, 100))
                .putInt(KEY_EQ_TREBLE, treble.coerceIn(0, 100))
                .putInt(KEY_EQ_VIRTUALIZER, virtualizer.coerceIn(0, 100))
                .putInt(KEY_EQ_LOUDNESS, loudnessMb.coerceIn(-1500, 1500))
                .putInt(KEY_EQ_REVERB, reverb.toInt())
                .putFloat(KEY_EQ_PREAMP, preampDb.coerceIn(-12f, 12f))
                .apply()
        }

        fun startOrSync(context: Context, externalSessionId: Int = 0, packageName: String? = null) {
            val appCtx = context.applicationContext
            if (isExternalEqSafeModeActive(appCtx)) {
                stop(appCtx)
                return
            }
            val intent = Intent(appCtx, GlobalEqualizerService::class.java).apply {
                action = if (externalSessionId > 0) ACTION_ATTACH_SESSION else ACTION_START_GLOBAL
                if (externalSessionId > 0) {
                    putExtra(EXTRA_AUDIO_SESSION_ID, externalSessionId)
                }
                if (!packageName.isNullOrBlank()) {
                    putExtra(EXTRA_PACKAGE_NAME, packageName)
                }
            }
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !BuildConfig.IS_CAR_EDITION) {
                    appCtx.startForegroundService(intent)
                } else {
                    try {
                        appCtx.startService(intent)
                    } catch (_: Exception) {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                            appCtx.startForegroundService(intent)
                        }
                    }
                }
            } catch (_: Exception) {}
        }

        fun syncIfRunning(context: Context) {
            if (!isServiceRunning) return
            val appCtx = context.applicationContext
            val intent = Intent(appCtx, GlobalEqualizerService::class.java).apply {
                action = ACTION_SYNC_SETTINGS
            }
            try {
                appCtx.startService(intent)
            } catch (_: Exception) {}
        }

        fun notifyInternalPlaybackState(context: Context, isPlayingInternal: Boolean) {
            if (!isServiceRunning) return
            val appCtx = context.applicationContext
            val intent = Intent(appCtx, GlobalEqualizerService::class.java).apply {
                action = ACTION_SET_INTERNAL_PLAYBACK
                putExtra(EXTRA_INTERNAL_PLAYING, isPlayingInternal)
            }
            try {
                appCtx.startService(intent)
            } catch (_: Exception) {}
        }

        fun stop(context: Context) {
            val appCtx = context.applicationContext
            if (!isServiceRunning) return
            val intent = Intent(appCtx, GlobalEqualizerService::class.java).apply {
                action = ACTION_STOP_GLOBAL
            }
            try {
                appCtx.startService(intent)
            } catch (_: Exception) {}
        }
    }

    private var globalMixManager: EqualizerManager? = null
    private var externalSessionManager: EqualizerManager? = null
    private var attachedExternalSessionId: Int = 0
    private var isInternalPlayerPlaying: Boolean = false
    private var isDynamicReceiverRegistered: Boolean = false

    // Динамический ресивер обходит ограничения Android 8/9+ на неявные широковещательные события
    private val dynamicSessionReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val act = intent?.action ?: return
            val pkg = intent.getStringExtra(AudioEffect.EXTRA_PACKAGE_NAME) ?: return
            if (pkg == packageName) return
            val sid = intent.getIntExtra(AudioEffect.EXTRA_AUDIO_SESSION, 0)
            if (com.tohsoft.music.audio.GlobalAudioSessionInterceptor.shouldBlockIncomingBroadcast(
                    context = context ?: this@GlobalEqualizerService,
                    action = act,
                    audioSessionId = sid,
                    callerPackage = pkg
                )
            ) {
                return
            }
            when (act) {
                AudioEffect.ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION -> {
                    if (sid > 0) {
                        attachExternalSession(sid, pkg)
                    }
                }
                AudioEffect.ACTION_CLOSE_AUDIO_EFFECT_CONTROL_SESSION -> {
                    if (sid > 0 && sid == attachedExternalSessionId) {
                        detachExternalSession()
                    }
                }
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        registerDynamicAudioSessionReceiver()
    }

    private fun registerDynamicAudioSessionReceiver() {
        if (isDynamicReceiverRegistered) return
        try {
            val filter = IntentFilter().apply {
                addAction(AudioEffect.ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION)
                addAction(AudioEffect.ACTION_CLOSE_AUDIO_EFFECT_CONTROL_SESSION)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                registerReceiver(dynamicSessionReceiver, filter, Context.RECEIVER_EXPORTED)
            } else {
                registerReceiver(dynamicSessionReceiver, filter)
            }
            isDynamicReceiverRegistered = true
        } catch (_: Exception) {}
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Всегда синхронно переводим в foreground до любых ветвлений (требование Android 8–15)
        promoteForeground()

        val action = intent?.action ?: ACTION_START_GLOBAL
        val sessionId = intent?.getIntExtra(EXTRA_AUDIO_SESSION_ID, 0) ?: 0
        val pkg = intent?.getStringExtra(EXTRA_PACKAGE_NAME)

        // Если активен Car Audio Session Interceptor / режим обхода, немедленно освобождаем ресурсы и выходим
        if (action != ACTION_STOP_GLOBAL && com.tohsoft.music.audio.GlobalAudioSessionInterceptor.isBypassActive(this)) {
            releaseAllManagers()
            isServiceRunning = false
            publishStatus()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                stopForeground(STOP_FOREGROUND_REMOVE)
            } else {
                @Suppress("DEPRECATION")
                stopForeground(true)
            }
            stopSelf()
            return START_NOT_STICKY
        }

        when (action) {
            ACTION_STOP_GLOBAL -> {
                releaseAllManagers()
                isServiceRunning = false
                publishStatus()
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                    stopForeground(STOP_FOREGROUND_REMOVE)
                } else {
                    @Suppress("DEPRECATION")
                    stopForeground(true)
                }
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_ATTACH_SESSION -> {
                if (sessionId > 0) {
                    attachExternalSession(sessionId, pkg ?: "Сторонний плеер")
                } else {
                    currentAttachedPackage = formatPackageName(pkg ?: "Глобальный микс (Я.Навигатор / Я.Музыка)")
                    currentSessionId = 0
                    applyPersistedSettingsToManagers()
                }
            }
            ACTION_DETACH_SESSION -> {
                // Освобождаем только конкретную внешнюю сессию, НЕ убивая Session 0, если глобальный EQ включён!
                if (sessionId > 0 && sessionId == attachedExternalSessionId) {
                    detachExternalSession()
                }
                if (!isGlobalEqEnabledInPrefs(this) && attachedExternalSessionId == 0) {
                    releaseAllManagers()
                    isServiceRunning = false
                    publishStatus()
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                        stopForeground(STOP_FOREGROUND_REMOVE)
                    } else {
                        @Suppress("DEPRECATION")
                        stopForeground(true)
                    }
                    stopSelf()
                    return START_NOT_STICKY
                }
            }
            ACTION_SET_INTERNAL_PLAYBACK -> {
                isInternalPlayerPlaying = intent?.getBooleanExtra(EXTRA_INTERNAL_PLAYING, false) ?: false
                applyPersistedSettingsToManagers()
            }
            ACTION_SYNC_SETTINGS -> {
                applyPersistedSettingsToManagers()
            }
            else -> {
                if (globalMixManager == null) {
                    globalMixManager = EqualizerManager(audioSessionId = 0, manageGlobalSessionZero = false)
                }
                if (sessionId > 0) {
                    attachExternalSession(sessionId, pkg ?: "Сторонний плеер")
                } else {
                    currentAttachedPackage = formatPackageName(pkg ?: "Глобальный микс (Я.Навигатор / Я.Музыка)")
                    currentSessionId = 0
                    applyPersistedSettingsToManagers()
                }
            }
        }

        isServiceRunning = true
        publishStatus()
        updateNotification()
        return START_NOT_STICKY
    }

    private fun attachExternalSession(sessionId: Int, pkg: String) {
        if (sessionId <= 0) return
        if (attachedExternalSessionId != sessionId || externalSessionManager == null) {
            externalSessionManager?.release()
            externalSessionManager = EqualizerManager(audioSessionId = sessionId, manageGlobalSessionZero = false)
            attachedExternalSessionId = sessionId
        }
        currentAttachedPackage = formatPackageName(pkg)
        currentSessionId = sessionId
        applyPersistedSettingsToManagers()
        publishStatus()
        updateNotification()
    }

    private fun detachExternalSession() {
        externalSessionManager?.release()
        externalSessionManager = null
        attachedExternalSessionId = 0
        currentAttachedPackage = "Глобальный микс (Я.Навигатор / Я.Музыка)"
        currentSessionId = 0
        applyPersistedSettingsToManagers()
        publishStatus()
        updateNotification()
    }

    private fun applyPersistedSettingsToManagers() {
        val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val eqEnabled = prefs.getBoolean(KEY_EQ_ENABLED, true)
        val globalAllowed = prefs.getBoolean(KEY_GLOBAL_EQ_FOR_EXTERNAL, BuildConfig.IS_CAR_EDITION)
        val bandsCsv = prefs.getString(KEY_EQ_BANDS, null)
        val bands = bandsCsv
            ?.split(",")
            ?.mapNotNull { it.trim().toIntOrNull() }
            ?.takeIf { it.size == 10 }
            ?: listOf(0, 0, 0, 0, 0, 0, 0, 0, 0, 0)
        val bass = prefs.getInt(KEY_EQ_BASS, DEFAULT_BASS_BOOST_PERCENT)
        val treble = prefs.getInt(KEY_EQ_TREBLE, 35)
        val virt = prefs.getInt(KEY_EQ_VIRTUALIZER, 15)
        val loudness = prefs.getInt(KEY_EQ_LOUDNESS, 0)
        val reverb = prefs.getInt(KEY_EQ_REVERB, 0).toShort()
        val preamp = prefs.getFloat(KEY_EQ_PREAMP, 0.0f)

        // Session 0 активен когда: EQ включён, системный режим включён и наш собственный ExoPlayer НЕ играет.
        // Когда играет наш встроенный плеер — ПОЛНОСТЬЮ освобождаем Session 0 эффекты, чтобы на ГУ Android 9
        // они не конфликтовали с AudioTrack нашего ExoPlayer и не глушили звук!
        val shouldActivateGlobalMix = eqEnabled && globalAllowed && !isInternalPlayerPlaying
        if (!shouldActivateGlobalMix) {
            globalMixManager?.release()
            globalMixManager = null
        } else {
            if (globalMixManager == null) {
                globalMixManager = EqualizerManager(audioSessionId = 0, manageGlobalSessionZero = false)
            }
            globalMixManager?.applyFullState(
                enabled = true,
                bands = bands,
                bassBoostPercent = bass,
                treblePercent = treble,
                virtualizerPercent = virt,
                loudnessMb = loudness,
                reverbPreset = reverb,
                preamp = preamp
            )
        }

        // Внешняя сессия (если сторонний плеер явно сообщил sessionId)
        val shouldActivateExternal = eqEnabled && attachedExternalSessionId > 0
        externalSessionManager?.applyFullState(
            enabled = shouldActivateExternal,
            bands = bands,
            bassBoostPercent = bass,
            treblePercent = treble,
            virtualizerPercent = virt,
            loudnessMb = loudness,
            reverbPreset = reverb,
            preamp = preamp
        )
    }

    private fun publishStatus() {
        val globalActive = isServiceRunning && !isInternalPlayerPlaying &&
            (globalMixManager?.hasActiveHardwareEqualizer == true || externalSessionManager?.hasActiveHardwareEqualizer == true)
        _statusFlow.value = GlobalEqStatus(
            isServiceRunning = isServiceRunning,
            isGlobalMixActive = globalActive,
            attachedPackage = currentAttachedPackage,
            attachedSessionId = currentSessionId
        )
    }

    private fun promoteForeground() {
        val fgsType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
        } else 0
        try {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, buildNotification(), fgsType)
        } catch (_: Exception) {}
    }

    private fun updateNotification() {
        try {
            val nm = getSystemService(NotificationManager::class.java)
            nm?.notify(NOTIFICATION_ID, buildNotification())
        } catch (_: Exception) {}
    }

    private fun formatPackageName(pkg: String): String {
        return when {
            pkg.contains("yandexnavi", ignoreCase = true) || pkg.contains("yandexmaps", ignoreCase = true) ->
                "Яндекс Навигатор (Я.Музыка)"
            pkg.contains("yandex.music", ignoreCase = true) -> "Яндекс Музыка"
            pkg.contains("spotify", ignoreCase = true) -> "Spotify"
            pkg.contains("vkontakte", ignoreCase = true) || pkg.contains("vk.music", ignoreCase = true) -> "VK Музыка"
            pkg.contains("youtube", ignoreCase = true) -> "YouTube Music"
            pkg.contains("sound", ignoreCase = true) -> "Звук (Сбер)"
            pkg.contains("deezer", ignoreCase = true) -> "Deezer"
            else -> pkg
        }
    }

    private fun buildNotification(): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            action = AudioEffect.ACTION_DISPLAY_AUDIO_EFFECT_CONTROL_PANEL
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val pendingOpen = PendingIntent.getActivity(
            this, 0, openIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val stopIntent = Intent(this, GlobalEqualizerService::class.java).apply {
            action = ACTION_STOP_GLOBAL
        }
        val pendingStop = PendingIntent.getService(
            this, 1, stopIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val statusLine = if (isInternalPlayerPlaying) {
            "Режим ожидания (активен встроенный DSP плеера)"
        } else {
            "Обработка: $currentAttachedPackage (Сессия #$currentSessionId)"
        }

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle("🎛️ MP3 Pro Системный Эквалайзер")
            .setContentText(statusLine)
            .setContentIntent(pendingOpen)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Выключить", pendingStop)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Глобальный эквалайзер для сторонних плееров",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Обработка звука Яндекс Навигатора, Яндекс Музыки, Spotify и системного аудиомикса"
                setShowBadge(false)
            }
            val nm = getSystemService(NotificationManager::class.java)
            nm?.createNotificationChannel(channel)
        }
    }

    private fun releaseAllManagers() {
        globalMixManager?.release()
        globalMixManager = null
        externalSessionManager?.release()
        externalSessionManager = null
        attachedExternalSessionId = 0
    }

    override fun onDestroy() {
        if (isDynamicReceiverRegistered) {
            try {
                unregisterReceiver(dynamicSessionReceiver)
            } catch (_: Exception) {}
            isDynamicReceiverRegistered = false
        }
        releaseAllManagers()
        isServiceRunning = false
        publishStatus()
        super.onDestroy()
    }
}
