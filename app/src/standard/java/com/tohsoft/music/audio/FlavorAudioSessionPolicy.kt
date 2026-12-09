package com.tohsoft.music.audio

import android.os.Build

/**
 * Standard-flavor audio session policy for modern phones & tablets (targetSdk 34).
 * Compiled exclusively into the `standard` flavor source set.
 */
object FlavorAudioSessionPolicy {

    const val IS_CAR_INTERCEPTOR_ENABLED: Boolean = false
    const val DEFAULT_BYPASS_ENABLED: Boolean = false

    fun isLegacyHeadUnitApi(sdkInt: Int = Build.VERSION.SDK_INT): Boolean = false

    fun shouldSuppressManifestReceiverWhenBypassed(sdkInt: Int = Build.VERSION.SDK_INT): Boolean = false

    /**
     * On Standard phones/tablets, bypass activates only when explicitly toggled by the user
     * or when a known conflicting external equalizer is detected and safe mode preference is enabled.
     */
    fun resolveEffectiveBypass(
        userBypassPref: Boolean,
        userExplicitlySet: Boolean,
        detectedExternalEq: Boolean,
        sdkInt: Int = Build.VERSION.SDK_INT
    ): Boolean {
        if (!userBypassPref) return false
        return userExplicitlySet || detectedExternalEq
    }
}
