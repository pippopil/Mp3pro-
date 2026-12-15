package com.tohsoft.music.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.media.audiofx.AudioEffect
import android.os.Build
import com.tohsoft.music.service.GlobalEqualizerService
import com.tohsoft.music.util.CrashLogger

/**
 * Чистый валидатор входящих Broadcast-событий AudioEffect (защита экспортированного receiver от поддельных данных).
 */
object AudioSessionBroadcastValidator {
    private val VALID_PACKAGE_REGEX = Regex("^[a-zA-Z][a-zA-Z0-9_]*(\\.[a-zA-Z0-9_]+)+$")

    fun isAllowedAction(action: String?): Boolean {
        return action == AudioEffect.ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION ||
            action == AudioEffect.ACTION_CLOSE_AUDIO_EFFECT_CONTROL_SESSION
    }

    fun isValidSessionId(audioSessionId: Int): Boolean {
        return audioSessionId >= 0
    }

    fun sanitizeCallerPackage(rawPackage: String?): String? {
        val trimmed = rawPackage?.trim() ?: return null
        if (trimmed.length !in 3..128) return null
        return if (VALID_PACKAGE_REGEX.matches(trimmed)) trimmed else null
    }
}

/**
 * Приёмник широковещательных намерений AudioEffect.
 * Автоматически срабатывает, когда запускается сторонний плеер:
 * Яндекс Музыка, Яндекс Навигатор, Spotify, VK Музыка, YouTube Music, Deezer и т.д.
 */
class AudioSessionReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (!AudioSessionBroadcastValidator.isAllowedAction(action)) return

        val audioSessionId = intent.getIntExtra(AudioEffect.EXTRA_AUDIO_SESSION, -1)
        if (!AudioSessionBroadcastValidator.isValidSessionId(audioSessionId)) return

        val rawPkg = intent.getStringExtra(AudioEffect.EXTRA_PACKAGE_NAME)
        val packageName = AudioSessionBroadcastValidator.sanitizeCallerPackage(rawPkg) ?: return

        // Игнорируем собственные широковещательные события
        if (packageName == context.packageName) return

        // Глобальный перехватчик Car-версии (Android 5.1–9.0): при активном обходе перехватываем
        // и блокируем входящие сессии сторонних эквалайзеров/плееров до запуска GlobalEqualizerService
        if (com.tohsoft.music.audio.GlobalAudioSessionInterceptor.shouldBlockIncomingBroadcast(
                context = context,
                action = action,
                audioSessionId = audioSessionId,
                callerPackage = packageName
            )
        ) {
            return
        }

        // Если глобальный EQ отключён пользователем — не поднимаем службу
        if (!GlobalEqualizerService.isGlobalEqEnabledInPrefs(context)) return

        // Не запускаем службу с нуля ради события закрытия сессии (избегаем FGS-исключений на Android 8+)
        if (action == AudioEffect.ACTION_CLOSE_AUDIO_EFFECT_CONTROL_SESSION && !GlobalEqualizerService.isServiceRunning) {
            return
        }

        val serviceIntent = Intent(context, GlobalEqualizerService::class.java).apply {
            putExtra(GlobalEqualizerService.EXTRA_PACKAGE_NAME, packageName)
            putExtra(GlobalEqualizerService.EXTRA_AUDIO_SESSION_ID, audioSessionId)
            when (action) {
                AudioEffect.ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION -> {
                    this.action = GlobalEqualizerService.ACTION_ATTACH_SESSION
                }
                AudioEffect.ACTION_CLOSE_AUDIO_EFFECT_CONTROL_SESSION -> {
                    this.action = GlobalEqualizerService.ACTION_DETACH_SESSION
                }
                else -> return
            }
        }

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(serviceIntent)
            } else {
                context.startService(serviceIntent)
            }
        } catch (e: Exception) {
            CrashLogger.logNonFatal("AudioSessionReceiver", "Не удалось запустить GlobalEqualizerService для $packageName", e)
        }
    }
}
