package com.tohsoft.music.audio

import android.os.Build

/**
 * Car-flavor audio session policy tailored for automotive Head Units running Android 5.1–9.0 (API 22–28).
 * Compiled exclusively into the `car` flavor source set.
 */
object FlavorAudioSessionPolicy {

    const val IS_CAR_INTERCEPTOR_ENABLED: Boolean = true
    const val DEFAULT_BYPASS_ENABLED: Boolean = true

    /**
     * Returns true for legacy Android 5.1–9.0 Head Units (API 21–28) where AudioFlinger
     * Session 0 / OPEN_AUDIO_EFFECT_CONTROL_SESSION conflicts with Poweramp Equalizer,
     * ViPER4Android, JamesDSP, and OEM Car DSP services frequently cause silence or crashes.
     */
    fun isLegacyHeadUnitApi(sdkInt: Int = Build.VERSION.SDK_INT): Boolean {
        return sdkInt in Build.VERSION_CODES.LOLLIPOP..Build.VERSION_CODES.P
    }

    /**
     * Suppresses manifest-declared AudioSessionReceiver on legacy Head Units (Android 5.1–9.0)
     * whenever the Car bypass switch is ON, preventing OS cold-wake broadcast storms.
     */
    fun shouldSuppressManifestReceiverWhenBypassed(sdkInt: Int = Build.VERSION.SDK_INT): Boolean {
        return sdkInt <= Build.VERSION_CODES.P
    }

    /**
     * On the Car flavor, bypass is active whenever the user's bypass toggle is ON (default: ON),
     * regardless of whether a third-party equalizer package name was matched by PackageManager.
     */
    fun resolveEffectiveBypass(
        userBypassPref: Boolean,
        userExplicitlySet: Boolean,
        detectedExternalEq: Boolean,
        sdkInt: Int = Build.VERSION.SDK_INT
    ): Boolean {
        return userBypassPref
    }
}
