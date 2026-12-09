package com.tohsoft.music.audio

import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.media.audiofx.AudioEffect
import android.os.Build
import com.tohsoft.music.BuildConfig
import com.tohsoft.music.receiver.AudioSessionReceiver
import com.tohsoft.music.service.GlobalEqualizerService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.concurrent.atomic.AtomicInteger

data class AudioSessionInterceptorState(
    val isCarFlavor: Boolean = BuildConfig.ENABLE_CAR_AUDIO_INTERCEPTOR,
    val isLegacyHeadUnitApi: Boolean = FlavorAudioSessionPolicy.isLegacyHeadUnitApi(),
    val isBypassSwitchEnabled: Boolean = FlavorAudioSessionPolicy.DEFAULT_BYPASS_ENABLED,
    val isBypassActive: Boolean = FlavorAudioSessionPolicy.DEFAULT_BYPASS_ENABLED,
    val isDynamicInterceptorRegistered: Boolean = false,
    val isManifestReceiverSuppressed: Boolean = false,
    val interceptedEventCount: Int = 0,
    val lastInterceptedPackage: String? = null,
    val lastInterceptedSessionId: Int = 0,
    val detectedExternalEqName: String? = null
)

/**
 * Pure decision result for unit testing flavor & Android API bypass routing.
 */
data class AudioSessionBypassDecision(
    val bypassActive: Boolean,
    val allowHardwareAudioEffect: Boolean,
    val allowOutboundSessionBroadcast: Boolean,
    val blockIncomingExternalSessionBroadcast: Boolean,
    val suppressManifestReceiver: Boolean
)

/**
 * Global Audio Session Interceptor & Car-Flavor Bypass Controller.
 *
 * Specifically hardened for the `car` flavor on older Head Units running Android 5.1–9.0 (API 22–28):
 * 1. Suppresses outbound `ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION` broadcasts so auto-starting
 *    third-party equalizers (Poweramp Equalizer, ViPER4Android, JamesDSP, OEM Car DSP) are not
 *    triggered against our ExoPlayer audio session.
 * 2. Blocks hardware `android.media.audiofx.*` creation (both per-session and Session 0) while
 *    routing all EQ/Bass/Treble/Preamp/Limiter processing through our conflict-free software DSP.
 * 3. Intercepts incoming third-party audio session broadcasts and suppresses the manifest
 *    `AudioSessionReceiver` on Android 5.1–9.0 when bypass is enabled so external EQ/player
 *    broadcasts cannot cold-wake `GlobalEqualizerService` or contend for AudioFlinger.
 * 4. Exposes a live runtime Car Bypass Switch (`setBypassEnabled`) synchronized with Settings &
 *    Equalizer UI and cleanly closes any dangling session broadcast on state transition.
 */
object GlobalAudioSessionInterceptor {

    private const val PREFS_NAME = GlobalEqualizerService.PREFS_NAME
    private const val KEY_BYPASS_ENABLED = GlobalEqualizerService.KEY_EXTERNAL_EQ_SAFE_MODE
    private const val KEY_BYPASS_USER_SET = GlobalEqualizerService.KEY_EXTERNAL_EQ_SAFE_MODE_USER_SET

    private val _state = MutableStateFlow(AudioSessionInterceptorState())
    val state: StateFlow<AudioSessionInterceptorState> = _state.asStateFlow()

    @Volatile
    private var initialized: Boolean = false
    @Volatile
    private var dynamicReceiverRegistered: Boolean = false
    @Volatile
    private var lastBroadcastedInternalSessionId: Int = 0
    @Volatile
    private var cachedDetectedExternalEq: DetectedExternalEq? = null

    private val interceptedCounter = AtomicInteger(0)

    private var appContextRef: Context? = null

    private val dynamicInterceptorReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val ctx = context ?: appContextRef ?: return
            val act = intent?.action ?: return
            if (act != AudioEffect.ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION &&
                act != AudioEffect.ACTION_CLOSE_AUDIO_EFFECT_CONTROL_SESSION
            ) {
                return
            }
            val callerPkg = intent.getStringExtra(AudioEffect.EXTRA_PACKAGE_NAME)
            val sessionId = intent.getIntExtra(AudioEffect.EXTRA_AUDIO_SESSION, 0)
            if (callerPkg == ctx.packageName) return

            if (isBypassActive(ctx)) {
                recordInterceptedBroadcast(callerPkg, sessionId)
                // Ensure GlobalEqualizerService stays stopped and never contends for AudioFlinger Session 0
                if (GlobalEqualizerService.isServiceRunning) {
                    GlobalEqualizerService.stop(ctx)
                }
            }
        }
    }

    /**
     * Pure, deterministic decision engine (unit-testable across flavors and API levels 21–34).
     */
    fun evaluateDecision(
        isCarFlavor: Boolean,
        sdkInt: Int,
        userBypassPref: Boolean,
        userExplicitlySet: Boolean,
        detectedExternalEq: Boolean
    ): AudioSessionBypassDecision {
        val bypassActive = if (isCarFlavor) {
            userBypassPref
        } else {
            userBypassPref && (userExplicitlySet || detectedExternalEq)
        }
        val suppressManifest = isCarFlavor && bypassActive && sdkInt <= Build.VERSION_CODES.P
        return AudioSessionBypassDecision(
            bypassActive = bypassActive,
            allowHardwareAudioEffect = !bypassActive,
            allowOutboundSessionBroadcast = !bypassActive,
            blockIncomingExternalSessionBroadcast = bypassActive,
            suppressManifestReceiver = suppressManifest
        )
    }

    @Synchronized
    fun initialize(context: Context) {
        val appCtx = context.applicationContext
        appContextRef = appCtx
        initialized = true
        refreshState(appCtx, detectedEq = cachedDetectedExternalEq, applySideEffects = true)
    }

    fun updateDetectedExternalEq(context: Context, detected: DetectedExternalEq?) {
        cachedDetectedExternalEq = detected
        refreshState(context.applicationContext, detectedEq = detected, applySideEffects = true)
    }

    fun isBypassSwitchPrefEnabled(context: Context): Boolean {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val defaultVal = if (FlavorAudioSessionPolicy.IS_CAR_INTERCEPTOR_ENABLED) {
            FlavorAudioSessionPolicy.DEFAULT_BYPASS_ENABLED
        } else {
            true
        }
        return prefs.getBoolean(KEY_BYPASS_ENABLED, defaultVal)
    }

    fun isBypassActive(context: Context): Boolean {
        val appCtx = context.applicationContext
        val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val defaultVal = if (FlavorAudioSessionPolicy.IS_CAR_INTERCEPTOR_ENABLED) {
            FlavorAudioSessionPolicy.DEFAULT_BYPASS_ENABLED
        } else {
            true
        }
        val prefEnabled = prefs.getBoolean(KEY_BYPASS_ENABLED, defaultVal)
        val userSet = prefs.getBoolean(KEY_BYPASS_USER_SET, false)
        val detected = cachedDetectedExternalEq != null
        return FlavorAudioSessionPolicy.resolveEffectiveBypass(
            userBypassPref = prefEnabled,
            userExplicitlySet = userSet,
            detectedExternalEq = detected
        )
    }

    fun setBypassEnabled(context: Context, enabled: Boolean) {
        val appCtx = context.applicationContext
        appContextRef = appCtx
        appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_BYPASS_ENABLED, enabled)
            .putBoolean(KEY_BYPASS_USER_SET, true)
            .apply()

        if (enabled) {
            closeDanglingInternalSessionIfNeeded(appCtx)
            GlobalEqualizerService.stop(appCtx)
        }
        refreshState(appCtx, detectedEq = cachedDetectedExternalEq, applySideEffects = true)
    }

    fun shouldAllowHardwareAudioEffect(context: Context): Boolean {
        return !isBypassActive(context)
    }

    fun shouldBroadcastInternalSession(context: Context): Boolean {
        return !isBypassActive(context)
    }

    fun recordInternalSessionBroadcasted(sessionId: Int) {
        if (sessionId > 0) {
            lastBroadcastedInternalSessionId = sessionId
        }
    }

    fun clearTrackedInternalSession() {
        lastBroadcastedInternalSessionId = 0
    }

    /**
     * If our player previously sent ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION before the bypass
     * switch was turned ON, broadcast a single clean CLOSE so third-party equalizers detach cleanly.
     */
    fun closeDanglingInternalSessionIfNeeded(context: Context) {
        val sessionId = lastBroadcastedInternalSessionId
        if (sessionId <= 0) return
        lastBroadcastedInternalSessionId = 0
        try {
            val closeIntent = Intent(AudioEffect.ACTION_CLOSE_AUDIO_EFFECT_CONTROL_SESSION).apply {
                putExtra(AudioEffect.EXTRA_AUDIO_SESSION, sessionId)
                putExtra(AudioEffect.EXTRA_PACKAGE_NAME, context.applicationContext.packageName)
            }
            context.applicationContext.sendBroadcast(closeIntent)
        } catch (_: Throwable) {
        }
    }

    /**
     * Gate called by `AudioSessionReceiver` and `GlobalEqualizerService` before processing any
     * external player/equalizer session intent. Returns `true` when intercepted & blocked.
     */
    fun shouldBlockIncomingBroadcast(
        context: Context,
        action: String?,
        audioSessionId: Int,
        callerPackage: String?
    ): Boolean {
        val appCtx = context.applicationContext
        if (callerPackage == appCtx.packageName) return true
        if (!isBypassActive(appCtx)) return false
        recordInterceptedBroadcast(callerPackage, audioSessionId)
        if (GlobalEqualizerService.isServiceRunning) {
            GlobalEqualizerService.stop(appCtx)
        }
        return true
    }

    private fun recordInterceptedBroadcast(callerPackage: String?, sessionId: Int) {
        val count = interceptedCounter.incrementAndGet()
        _state.update { st ->
            st.copy(
                interceptedEventCount = count,
                lastInterceptedPackage = callerPackage?.takeIf { it.isNotBlank() } ?: st.lastInterceptedPackage,
                lastInterceptedSessionId = if (sessionId > 0) sessionId else st.lastInterceptedSessionId
            )
        }
    }

    private fun refreshState(
        appCtx: Context,
        detectedEq: DetectedExternalEq?,
        applySideEffects: Boolean
    ) {
        val prefEnabled = isBypassSwitchPrefEnabled(appCtx)
        val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val userSet = prefs.getBoolean(KEY_BYPASS_USER_SET, false)
        val active = FlavorAudioSessionPolicy.resolveEffectiveBypass(
            userBypassPref = prefEnabled,
            userExplicitlySet = userSet,
            detectedExternalEq = detectedEq != null
        )
        val shouldSuppressManifest = active && FlavorAudioSessionPolicy.shouldSuppressManifestReceiverWhenBypassed()

        if (applySideEffects) {
            if (FlavorAudioSessionPolicy.IS_CAR_INTERCEPTOR_ENABLED) {
                syncManifestReceiverState(appCtx, suppress = shouldSuppressManifest)
                if (active) {
                    registerDynamicInterceptor(appCtx)
                    if (GlobalEqualizerService.isServiceRunning) {
                        GlobalEqualizerService.stop(appCtx)
                    }
                } else {
                    unregisterDynamicInterceptor(appCtx)
                }
            }
        }

        _state.update { st ->
            st.copy(
                isCarFlavor = FlavorAudioSessionPolicy.IS_CAR_INTERCEPTOR_ENABLED,
                isLegacyHeadUnitApi = FlavorAudioSessionPolicy.isLegacyHeadUnitApi(),
                isBypassSwitchEnabled = prefEnabled,
                isBypassActive = active,
                isDynamicInterceptorRegistered = dynamicReceiverRegistered,
                isManifestReceiverSuppressed = shouldSuppressManifest,
                detectedExternalEqName = detectedEq?.displayName ?: st.detectedExternalEqName
            )
        }
    }

    private fun syncManifestReceiverState(appCtx: Context, suppress: Boolean) {
        try {
            val pm = appCtx.packageManager ?: return
            val component = ComponentName(appCtx, AudioSessionReceiver::class.java)
            val desiredState = if (suppress) {
                PackageManager.COMPONENT_ENABLED_STATE_DISABLED
            } else {
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED
            }
            val currentState = pm.getComponentEnabledSetting(component)
            if (currentState != desiredState) {
                pm.setComponentEnabledSetting(
                    component,
                    desiredState,
                    PackageManager.DONT_KILL_APP
                )
            }
        } catch (_: Throwable) {
        }
    }

    @Synchronized
    private fun registerDynamicInterceptor(appCtx: Context) {
        if (dynamicReceiverRegistered) return
        try {
            val filter = IntentFilter().apply {
                addAction(AudioEffect.ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION)
                addAction(AudioEffect.ACTION_CLOSE_AUDIO_EFFECT_CONTROL_SESSION)
                priority = IntentFilter.SYSTEM_HIGH_PRIORITY - 1
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                appCtx.registerReceiver(dynamicInterceptorReceiver, filter, Context.RECEIVER_EXPORTED)
            } else {
                @Suppress("UnspecifiedRegisterReceiverFlag")
                appCtx.registerReceiver(dynamicInterceptorReceiver, filter)
            }
            dynamicReceiverRegistered = true
        } catch (_: Throwable) {
            dynamicReceiverRegistered = false
        }
    }

    @Synchronized
    private fun unregisterDynamicInterceptor(appCtx: Context) {
        if (!dynamicReceiverRegistered) return
        try {
            appCtx.unregisterReceiver(dynamicInterceptorReceiver)
        } catch (_: Throwable) {
        } finally {
            dynamicReceiverRegistered = false
        }
    }
}
