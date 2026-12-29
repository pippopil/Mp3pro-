package com.tohsoft.music.audio.voice

import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import com.tohsoft.music.domain.voice.CarVoiceCommand
import com.tohsoft.music.domain.voice.CarVoiceCommandParser
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.Locale

data class CarVoiceUiState(
    val isListening: Boolean = false,
    val isOverlayVisible: Boolean = false,
    val partialText: String = "",
    val feedbackText: String = "",
    val isError: Boolean = false,
    val isRecognizerAvailable: Boolean = true,
    val isWakeModeEnabled: Boolean = false,
    val isWakeArmed: Boolean = false
)

/**
 * Lightweight native Android SpeechRecognizer controller tailored for car head units.
 * Supports both tap-to-talk and hands-free wake-phrase activation ("Эй плеер" / "Hey player")
 * while the player is active in the foreground, preferring offline recognition when available.
 */
class CarVoiceController(
    private val context: Context,
    private val isMusicPlaying: () -> Boolean,
    private val onPauseForListening: () -> Unit,
    private val onResumeAfterCancel: () -> Unit,
    private val onCommand: (CarVoiceCommand) -> String
) {
    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val mainHandler = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    private var pausedMusicForVoice = false
    private var dismissRunnable: Runnable? = null
    private var wakeRestartRunnable: Runnable? = null
    private var hostInForeground = false
    private var mode: ListenMode = ListenMode.IDLE
    private var lastWakeTriggerTs = 0L

    private enum class ListenMode {
        IDLE,
        WAKE_PASSIVE,
        COMMAND_ACTIVE
    }

    private val _state = MutableStateFlow(
        CarVoiceUiState(
            isRecognizerAvailable = isSpeechRecognitionAvailable(),
            isWakeModeEnabled = prefs.getBoolean(KEY_WAKE_ENABLED, false)
        )
    )
    val state: StateFlow<CarVoiceUiState> = _state.asStateFlow()

    fun isSpeechRecognitionAvailable(): Boolean {
        return try {
            SpeechRecognizer.isRecognitionAvailable(appContext)
        } catch (_: Throwable) {
            false
        }
    }

    fun onHostResume() {
        mainHandler.post {
            hostInForeground = true
            if (_state.value.isWakeModeEnabled && mode == ListenMode.IDLE && isSpeechRecognitionAvailable()) {
                scheduleWakeRestart(400L)
            }
        }
    }

    fun onHostPause() {
        mainHandler.post {
            hostInForeground = false
            cancelWakeRestart()
            if (mode == ListenMode.WAKE_PASSIVE) {
                stopRecognizerSilently()
                mode = ListenMode.IDLE
                _state.update { it.copy(isWakeArmed = false) }
            }
        }
    }

    fun setWakeModeEnabled(enabled: Boolean) {
        mainHandler.post {
            prefs.edit().putBoolean(KEY_WAKE_ENABLED, enabled).apply()
            if (!enabled) {
                cancelWakeRestart()
                if (mode == ListenMode.WAKE_PASSIVE) {
                    stopRecognizerSilently()
                    mode = ListenMode.IDLE
                }
                _state.update {
                    it.copy(
                        isWakeModeEnabled = false,
                        isWakeArmed = false,
                        isOverlayVisible = true,
                        isError = false,
                        partialText = "",
                        feedbackText = "Активация «Эй плеер» выключена"
                    )
                }
                scheduleDismiss(1800L)
                return@post
            }

            if (!isSpeechRecognitionAvailable()) {
                prefs.edit().putBoolean(KEY_WAKE_ENABLED, false).apply()
                _state.update {
                    it.copy(
                        isWakeModeEnabled = false,
                        isWakeArmed = false,
                        isOverlayVisible = true,
                        isError = true,
                        isRecognizerAvailable = false,
                        feedbackText = "На ГУ нет сервиса распознавания речи"
                    )
                }
                scheduleDismiss(3200L)
                return@post
            }

            _state.update {
                it.copy(
                    isWakeModeEnabled = true,
                    isOverlayVisible = true,
                    isError = false,
                    partialText = "Скажите «Эй плеер» или «Эй плеер, дальше»",
                    feedbackText = "Активация «Эй плеер» включена"
                )
            }
            scheduleDismiss(2600L)
            if (hostInForeground && mode == ListenMode.IDLE) {
                scheduleWakeRestart(500L)
            }
        }
    }

    fun startListening() {
        mainHandler.post {
            cancelScheduledDismiss()
            cancelWakeRestart()
            if (!isSpeechRecognitionAvailable()) {
                _state.update {
                    it.copy(
                        isListening = false,
                        isOverlayVisible = true,
                        isError = true,
                        isRecognizerAvailable = false,
                        partialText = "",
                        feedbackText = "На ГУ нет сервиса распознавания речи"
                    )
                }
                scheduleDismiss(3200L)
                return@post
            }

            if (mode == ListenMode.COMMAND_ACTIVE && _state.value.isListening) {
                stopListening()
                return@post
            }

            if (mode == ListenMode.WAKE_PASSIVE) {
                stopRecognizerSilently()
            }

            beginCommandListening(showPrompt = true)
        }
    }

    fun stopListening() {
        mainHandler.post {
            try {
                recognizer?.stopListening()
            } catch (_: Throwable) {
            }
            _state.update { it.copy(isListening = false) }
        }
    }

    fun dismissOverlay() {
        mainHandler.post {
            cancelScheduledDismiss()
            if (mode == ListenMode.COMMAND_ACTIVE) {
                stopRecognizerSilently()
                mode = ListenMode.IDLE
                maybeResumeMusic()
            }
            _state.update {
                it.copy(
                    isListening = false,
                    isOverlayVisible = false,
                    partialText = "",
                    feedbackText = "",
                    isError = false
                )
            }
            if (hostInForeground && _state.value.isWakeModeEnabled && mode == ListenMode.IDLE) {
                scheduleWakeRestart(700L)
            }
        }
    }

    fun runQuickCommand(rawPhrase: String) {
        mainHandler.post {
            cancelScheduledDismiss()
            cancelWakeRestart()
            if (mode == ListenMode.COMMAND_ACTIVE || mode == ListenMode.WAKE_PASSIVE) {
                stopRecognizerSilently()
                mode = ListenMode.IDLE
            }
            pausedMusicForVoice = false
            handleRecognizedPhrase(rawPhrase)
        }
    }

    fun release() {
        mainHandler.post {
            hostInForeground = false
            cancelScheduledDismiss()
            cancelWakeRestart()
            mode = ListenMode.IDLE
            try {
                recognizer?.cancel()
                recognizer?.destroy()
            } catch (_: Throwable) {
            }
            recognizer = null
        }
    }

    private fun beginCommandListening(showPrompt: Boolean) {
        pausedMusicForVoice = isMusicPlaying()
        if (pausedMusicForVoice) {
            onPauseForListening()
        }

        ensureRecognizer()
        mode = ListenMode.COMMAND_ACTIVE
        _state.update {
            it.copy(
                isListening = true,
                isWakeArmed = false,
                isOverlayVisible = true,
                partialText = "",
                feedbackText = if (showPrompt) "Слушаю команду…" else it.feedbackText,
                isError = false,
                isRecognizerAvailable = true
            )
        }
        startRecognizerIntent(preferOffline = true)
    }

    private fun beginWakeListening() {
        if (!hostInForeground || !_state.value.isWakeModeEnabled || mode == ListenMode.COMMAND_ACTIVE) {
            return
        }
        if (!isSpeechRecognitionAvailable()) {
            prefs.edit().putBoolean(KEY_WAKE_ENABLED, false).apply()
            _state.update { it.copy(isWakeModeEnabled = false, isWakeArmed = false, isRecognizerAvailable = false) }
            return
        }
        ensureRecognizer()
        mode = ListenMode.WAKE_PASSIVE
        _state.update { it.copy(isWakeArmed = true, isListening = false) }
        startRecognizerIntent(preferOffline = true)
    }

    private fun startRecognizerIntent(preferOffline: Boolean) {
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale("ru", "RU").toLanguageTag())
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "ru-RU")
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, appContext.packageName)
            if (preferOffline && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            }
        }
        try {
            recognizer?.startListening(intent)
        } catch (_: Throwable) {
            if (mode == ListenMode.WAKE_PASSIVE) {
                mode = ListenMode.IDLE
                _state.update { it.copy(isWakeArmed = false) }
                scheduleWakeRestart(1800L)
            } else {
                showError("Не удалось запустить микрофон")
                maybeResumeMusic()
            }
        }
    }

    private fun stopRecognizerSilently() {
        try {
            recognizer?.cancel()
        } catch (_: Throwable) {
        }
    }

    private fun ensureRecognizer() {
        if (recognizer != null) return
        recognizer = SpeechRecognizer.createSpeechRecognizer(appContext).apply {
            setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) = Unit
                override fun onBeginningOfSpeech() = Unit
                override fun onRmsChanged(rmsdB: Float) = Unit
                override fun onBufferReceived(buffer: ByteArray?) = Unit
                override fun onEndOfSpeech() {
                    if (mode == ListenMode.COMMAND_ACTIVE) {
                        _state.update { it.copy(isListening = false) }
                    }
                }

                override fun onError(error: Int) {
                    if (mode == ListenMode.WAKE_PASSIVE) {
                        mode = ListenMode.IDLE
                        if (error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) {
                            prefs.edit().putBoolean(KEY_WAKE_ENABLED, false).apply()
                            _state.update {
                                it.copy(
                                    isWakeModeEnabled = false,
                                    isWakeArmed = false,
                                    isOverlayVisible = true,
                                    isError = true,
                                    feedbackText = "Нет разрешения на микрофон"
                                )
                            }
                            scheduleDismiss(2600L)
                            return
                        }
                        val backoff = when (error) {
                            SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> 1600L
                            SpeechRecognizer.ERROR_AUDIO -> 1800L
                            else -> 650L
                        }
                        _state.update { it.copy(isWakeArmed = false) }
                        scheduleWakeRestart(backoff)
                        return
                    }

                    mode = ListenMode.IDLE
                    val msg = when (error) {
                        SpeechRecognizer.ERROR_AUDIO -> "Ошибка микрофона"
                        SpeechRecognizer.ERROR_NO_MATCH -> "Команда не распознана"
                        SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "Речь не обнаружена"
                        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Нет разрешения на микрофон"
                        SpeechRecognizer.ERROR_NETWORK,
                        SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Нет сети для распознавания"
                        else -> "Голосовой ввод прерван"
                    }
                    showError(msg)
                    maybeResumeMusic()
                    scheduleWakeRestartIfArmed(1200L)
                }

                override fun onResults(results: Bundle?) {
                    val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty()
                    val best = matches.firstOrNull { it.isNotBlank() }.orEmpty()

                    if (mode == ListenMode.WAKE_PASSIVE) {
                        mode = ListenMode.IDLE
                        val matched = matches.asSequence()
                            .map { CarVoiceCommandParser.matchWakePhrase(it) }
                            .firstOrNull { it.triggered }
                        if (matched != null) {
                            triggerFromWakeMatch(matched.wakePhraseMatched, matched.trailingCommand)
                        } else {
                            scheduleWakeRestart(550L)
                        }
                        return
                    }

                    mode = ListenMode.IDLE
                    if (best.isBlank()) {
                        showError("Команда не распознана")
                        maybeResumeMusic()
                        scheduleWakeRestartIfArmed(1100L)
                        return
                    }
                    handleRecognizedPhrase(best)
                }

                override fun onPartialResults(partialResults: Bundle?) {
                    val matches = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty()
                    val text = matches.firstOrNull().orEmpty()
                    if (text.isBlank()) return

                    if (mode == ListenMode.WAKE_PASSIVE) {
                        val wake = CarVoiceCommandParser.matchWakePhrase(text)
                        if (wake.triggered) {
                            val now = System.currentTimeMillis()
                            if (now - lastWakeTriggerTs < 1500L) return
                            lastWakeTriggerTs = now
                            stopRecognizerSilently()
                            mode = ListenMode.IDLE
                            triggerFromWakeMatch(wake.wakePhraseMatched, wake.trailingCommand)
                        }
                        return
                    }

                    _state.update { it.copy(partialText = text) }
                }

                override fun onEvent(eventType: Int, params: Bundle?) = Unit
            })
        }
    }

    private fun triggerFromWakeMatch(wakePhrase: String, trailingCommand: CarVoiceCommand?) {
        lastWakeTriggerTs = System.currentTimeMillis()
        cancelWakeRestart()
        if (trailingCommand != null) {
            val feedback = onCommand(trailingCommand)
            _state.update {
                it.copy(
                    isListening = false,
                    isWakeArmed = false,
                    isOverlayVisible = true,
                    partialText = wakePhrase,
                    feedbackText = feedback,
                    isError = false
                )
            }
            scheduleDismiss(2200L)
            scheduleWakeRestartIfArmed(1500L)
        } else {
            // Standalone wake phrase ("Эй плеер") → pause music & listen for the command
            beginCommandListening(showPrompt = true)
        }
    }

    private fun handleRecognizedPhrase(phrase: String) {
        val wakeCheck = CarVoiceCommandParser.matchWakePhrase(phrase)
        val command = if (wakeCheck.triggered && wakeCheck.trailingCommand != null) {
            wakeCheck.trailingCommand
        } else {
            CarVoiceCommandParser.parse(phrase)
        }
        val feedback = onCommand(command)
        val keepPaused = command is CarVoiceCommand.Pause
        val resumeDueToUnknown = command is CarVoiceCommand.Unknown
        if (resumeDueToUnknown) {
            maybeResumeMusic()
        } else if (pausedMusicForVoice && !keepPaused &&
            command !is CarVoiceCommand.Play &&
            command !is CarVoiceCommand.PlayQuery &&
            command !is CarVoiceCommand.PlayPlaylist
        ) {
            maybeResumeMusic()
        } else {
            pausedMusicForVoice = false
        }

        _state.update {
            it.copy(
                isListening = false,
                isOverlayVisible = true,
                partialText = phrase,
                feedbackText = feedback,
                isError = command is CarVoiceCommand.Unknown
            )
        }
        scheduleDismiss(2400L)
        scheduleWakeRestartIfArmed(1500L)
    }

    private fun maybeResumeMusic() {
        if (pausedMusicForVoice) {
            pausedMusicForVoice = false
            onResumeAfterCancel()
        }
    }

    private fun showError(message: String) {
        _state.update {
            it.copy(
                isListening = false,
                isOverlayVisible = true,
                feedbackText = message,
                isError = true
            )
        }
        scheduleDismiss(2400L)
    }

    private fun scheduleDismiss(delayMs: Long) {
        cancelScheduledDismiss()
        val runnable = Runnable { dismissOverlay() }
        dismissRunnable = runnable
        mainHandler.postDelayed(runnable, delayMs)
    }

    private fun cancelScheduledDismiss() {
        dismissRunnable?.let { mainHandler.removeCallbacks(it) }
        dismissRunnable = null
    }

    private fun scheduleWakeRestartIfArmed(delayMs: Long) {
        if (hostInForeground && _state.value.isWakeModeEnabled && mode == ListenMode.IDLE) {
            scheduleWakeRestart(delayMs)
        }
    }

    private fun scheduleWakeRestart(delayMs: Long) {
        cancelWakeRestart()
        val runnable = Runnable { beginWakeListening() }
        wakeRestartRunnable = runnable
        mainHandler.postDelayed(runnable, delayMs)
    }

    private fun cancelWakeRestart() {
        wakeRestartRunnable?.let { mainHandler.removeCallbacks(it) }
        wakeRestartRunnable = null
    }

    companion object {
        private const val PREFS_NAME = "mp3pro_car_voice"
        private const val KEY_WAKE_ENABLED = "wake_word_enabled"

        fun adjustMediaVolume(context: Context, direction: Int): String {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return "Громкость недоступна"
            return try {
                am.adjustStreamVolume(AudioManager.STREAM_MUSIC, direction, AudioManager.FLAG_SHOW_UI)
                val current = am.getStreamVolume(AudioManager.STREAM_MUSIC)
                val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
                val pct = (current * 100) / max
                "Громкость: $pct%"
            } catch (_: Throwable) {
                "Не удалось изменить громкость"
            }
        }

        fun setMediaMuted(context: Context, mute: Boolean): String {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return "Звук недоступен"
            return try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    val dir = if (mute) AudioManager.ADJUST_MUTE else AudioManager.ADJUST_UNMUTE
                    am.adjustStreamVolume(AudioManager.STREAM_MUSIC, dir, AudioManager.FLAG_SHOW_UI)
                } else {
                    @Suppress("DEPRECATION")
                    am.setStreamMute(AudioManager.STREAM_MUSIC, mute)
                }
                if (mute) "Звук выключен" else "Звук включён"
            } catch (_: Throwable) {
                "Не удалось переключить звук"
            }
        }
    }
}
