package com.tohsoft.music.audio

import android.content.Context
import android.content.pm.PackageManager

data class DetectedExternalEq(
    val packageName: String,
    val displayName: String
)

/**
 * Определяет установленные и активные сторонние системные эквалайзеры (Poweramp Equalizer, Wavelet и др.),
 * которые захватывают AudioFlinger Session 0 / OPEN_AUDIO_EFFECT_CONTROL_SESSION и на Android 9 ГУ
 * способны полностью заглушить звук при одновременной работе с аппаратным AudioEffect.
 */
object ExternalEqualizerDetector {

    private val KNOWN_EXTERNAL_EQUALIZERS = listOf(
        "com.maxmpz.equalizer" to "Poweramp Equalizer",
        "com.pittvandewitt.wavelet" to "Wavelet",
        "me.timschneeberger.rootlessjamesdsp" to "JamesDSP",
        "james.dsp" to "JamesDSP",
        "com.pittvandewitt.viperfx" to "ViPER4Android",
        "com.audlabs.viperfx" to "ViPER4Android",
        "com.jazibkhan.equalizer" to "Flat Equalizer",
        "com.devdnua.equalizer" to "Equalizer FX Pro",
        "com.devdnua.equalizer.free" to "Equalizer FX"
    )

    fun detect(context: Context): DetectedExternalEq? {
        val pm = context.applicationContext.packageManager ?: return null
        for ((pkg, label) in KNOWN_EXTERNAL_EQUALIZERS) {
            try {
                val info = pm.getApplicationInfo(pkg, 0)
                if (info.enabled) {
                    return DetectedExternalEq(packageName = pkg, displayName = label)
                }
            } catch (_: PackageManager.NameNotFoundException) {
                // Не установлен
            } catch (_: Throwable) {
                // Игнорируем ограничения видимости пакетов
            }
        }
        return null
    }
}
