package com.tohsoft.music.audio

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.media.audiofx.AudioEffect

data class DetectedExternalEq(
    val packageName: String,
    val displayName: String
)

/**
 * Определяет установленные и активные сторонние системные эквалайзеры (Poweramp Equalizer,
 * Poweramp, Wavelet, JamesDSP, ViPER4Android, моды и штатные DSP ГУ), которые перехватывают
 * AudioFlinger Session 0 / OPEN_AUDIO_EFFECT_CONTROL_SESSION и на Android 9 ГУ способны
 * вызывать тишину или вылет при запуске трека.
 */
object ExternalEqualizerDetector {

    private val KNOWN_EXTERNAL_EQUALIZERS = listOf(
        "com.maxmpz.equalizer" to "Poweramp Equalizer",
        "com.maxmpz.audioplayer" to "Poweramp",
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
        val appCtx = context.applicationContext
        val pm = appCtx.packageManager ?: return null
        val selfPkg = appCtx.packageName

        // 1. Быстрая проверка по известным пакетам
        for ((pkg, label) in KNOWN_EXTERNAL_EQUALIZERS) {
            if (pkg == selfPkg) continue
            try {
                val info = pm.getApplicationInfo(pkg, 0)
                if (info.enabled) {
                    return DetectedExternalEq(packageName = pkg, displayName = label)
                }
            } catch (_: PackageManager.NameNotFoundException) {
            } catch (_: Throwable) {
            }
        }

        // 2. Динамический поиск сторонних эквалайзеров (включая моды/клоны Poweramp и DSP ГУ),
        //    подписанных на ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION или ACTION_DISPLAY_AUDIO_EFFECT_CONTROL_PANEL
        try {
            val sessionIntent = Intent(AudioEffect.ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION)
            @Suppress("DEPRECATION")
            val receivers = pm.queryBroadcastReceivers(sessionIntent, 0)
            for (ri in receivers) {
                val pkg = ri.activityInfo?.packageName ?: continue
                if (pkg == selfPkg) continue
                val appInfo = ri.activityInfo?.applicationInfo ?: continue
                if (!appInfo.enabled) continue
                val isThirdParty = (appInfo.flags and ApplicationInfo.FLAG_SYSTEM) == 0
                val looksLikePowerampOrDsp = pkg.contains("maxmpz", ignoreCase = true) ||
                    pkg.contains("poweramp", ignoreCase = true) ||
                    pkg.contains("equalizer", ignoreCase = true) ||
                    pkg.contains("viper", ignoreCase = true) ||
                    pkg.contains("dsp", ignoreCase = true)
                if (isThirdParty || looksLikePowerampOrDsp) {
                    val label = try {
                        pm.getApplicationLabel(appInfo)?.toString()?.takeIf { it.isNotBlank() } ?: pkg
                    } catch (_: Throwable) {
                        pkg
                    }
                    return DetectedExternalEq(packageName = pkg, displayName = label)
                }
            }
        } catch (_: Throwable) {
        }

        try {
            val panelIntent = Intent(AudioEffect.ACTION_DISPLAY_AUDIO_EFFECT_CONTROL_PANEL)
            @Suppress("DEPRECATION")
            val activities = pm.queryIntentActivities(panelIntent, 0)
            for (ri in activities) {
                val pkg = ri.activityInfo?.packageName ?: continue
                if (pkg == selfPkg) continue
                val appInfo = ri.activityInfo?.applicationInfo ?: continue
                if (!appInfo.enabled) continue
                val isThirdParty = (appInfo.flags and ApplicationInfo.FLAG_SYSTEM) == 0
                val looksLikePoweramp = pkg.contains("maxmpz", ignoreCase = true) ||
                    pkg.contains("poweramp", ignoreCase = true)
                if (isThirdParty || looksLikePoweramp) {
                    val label = try {
                        pm.getApplicationLabel(appInfo)?.toString()?.takeIf { it.isNotBlank() } ?: pkg
                    } catch (_: Throwable) {
                        pkg
                    }
                    return DetectedExternalEq(packageName = pkg, displayName = label)
                }
            }
        } catch (_: Throwable) {
        }

        return null
    }
}
