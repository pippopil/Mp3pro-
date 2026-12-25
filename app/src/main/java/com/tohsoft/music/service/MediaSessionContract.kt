package com.tohsoft.music.service

import android.os.Bundle

/**
 * Pure, JVM-testable DSP configuration snapshot transmitted from UI clients (MediaController)
 * to the playback engine owned by [MediaNotificationService] via Media3 [androidx.media3.session.SessionCommand].
 */
data class DspSessionConfig(
    val isEqEnabled: Boolean = true,
    val isLimiterEnabled: Boolean = true,
    val isParametricMode: Boolean = false,
    val preampDb: Float = 0.0f,
    val bandsDb: List<Int> = DEFAULT_BANDS_DB,
    val bandFreqsHz: List<Int> = DEFAULT_BAND_FREQS_HZ,
    val bandQFactors: List<Float> = DEFAULT_BAND_Q_FACTORS,
    val bassBoostPercent: Int = 0,
    val treblePercent: Int = 30,
    val crossfeedEnabled: Boolean = false
) {
    fun sanitized(): DspSessionConfig {
        val safeBands = List(BAND_COUNT) { idx ->
            (bandsDb.getOrNull(idx) ?: 0).coerceIn(MIN_BAND_DB, MAX_BAND_DB)
        }
        val safeFreqs = List(BAND_COUNT) { idx ->
            (bandFreqsHz.getOrNull(idx) ?: DEFAULT_BAND_FREQS_HZ[idx]).coerceIn(MIN_FREQ_HZ, MAX_FREQ_HZ)
        }
        val safeQs = List(BAND_COUNT) { idx ->
            val raw = bandQFactors.getOrNull(idx) ?: DEFAULT_BAND_Q_FACTORS[idx]
            (if (raw.isFinite()) raw else 1.4f).coerceIn(MIN_Q_FACTOR, MAX_Q_FACTOR)
        }
        val safePreamp = (if (preampDb.isFinite()) preampDb else 0.0f).coerceIn(MIN_PREAMP_DB, MAX_PREAMP_DB)
        return copy(
            preampDb = safePreamp,
            bandsDb = safeBands,
            bandFreqsHz = safeFreqs,
            bandQFactors = safeQs,
            bassBoostPercent = bassBoostPercent.coerceIn(0, 100),
            treblePercent = treblePercent.coerceIn(0, 100)
        )
    }

    fun toBundle(): Bundle {
        val s = sanitized()
        return Bundle().apply {
            putBoolean(MediaSessionContract.EXTRA_DSP_ENABLED, s.isEqEnabled)
            putBoolean(MediaSessionContract.EXTRA_DSP_LIMITER, s.isLimiterEnabled)
            putBoolean(MediaSessionContract.EXTRA_DSP_PARAMETRIC, s.isParametricMode)
            putFloat(MediaSessionContract.EXTRA_DSP_PREAMP_DB, s.preampDb)
            putIntArray(MediaSessionContract.EXTRA_DSP_BANDS, s.bandsDb.toIntArray())
            putIntArray(MediaSessionContract.EXTRA_DSP_FREQS, s.bandFreqsHz.toIntArray())
            putFloatArray(MediaSessionContract.EXTRA_DSP_Q_FACTORS, s.bandQFactors.toFloatArray())
            putInt(MediaSessionContract.EXTRA_DSP_BASS_PERCENT, s.bassBoostPercent)
            putInt(MediaSessionContract.EXTRA_DSP_TREBLE_PERCENT, s.treblePercent)
            putBoolean(MediaSessionContract.EXTRA_DSP_CROSSFEED, s.crossfeedEnabled)
        }
    }

    companion object {
        const val BAND_COUNT = 10
        const val MIN_BAND_DB = -12
        const val MAX_BAND_DB = 12
        const val MIN_PREAMP_DB = -12.0f
        const val MAX_PREAMP_DB = 12.0f
        const val MIN_FREQ_HZ = 20
        const val MAX_FREQ_HZ = 20_000
        const val MIN_Q_FACTOR = 0.3f
        const val MAX_Q_FACTOR = 10.0f

        val DEFAULT_BANDS_DB: List<Int> = List(BAND_COUNT) { 0 }
        val DEFAULT_BAND_FREQS_HZ: List<Int> = listOf(31, 62, 125, 250, 500, 1000, 2000, 4000, 8000, 16000)
        val DEFAULT_BAND_Q_FACTORS: List<Float> = List(BAND_COUNT) { 1.4f }

        fun fromBundle(bundle: Bundle?): DspSessionConfig {
            if (bundle == null) return DspSessionConfig()
            val bands = bundle.getIntArray(MediaSessionContract.EXTRA_DSP_BANDS)?.toList() ?: DEFAULT_BANDS_DB
            val freqs = bundle.getIntArray(MediaSessionContract.EXTRA_DSP_FREQS)?.toList() ?: DEFAULT_BAND_FREQS_HZ
            val qs = bundle.getFloatArray(MediaSessionContract.EXTRA_DSP_Q_FACTORS)?.toList() ?: DEFAULT_BAND_Q_FACTORS
            return DspSessionConfig(
                isEqEnabled = bundle.getBoolean(MediaSessionContract.EXTRA_DSP_ENABLED, true),
                isLimiterEnabled = bundle.getBoolean(MediaSessionContract.EXTRA_DSP_LIMITER, true),
                isParametricMode = bundle.getBoolean(MediaSessionContract.EXTRA_DSP_PARAMETRIC, false),
                preampDb = bundle.getFloat(MediaSessionContract.EXTRA_DSP_PREAMP_DB, 0.0f),
                bandsDb = bands,
                bandFreqsHz = freqs,
                bandQFactors = qs,
                bassBoostPercent = bundle.getInt(MediaSessionContract.EXTRA_DSP_BASS_PERCENT, 0),
                treblePercent = bundle.getInt(MediaSessionContract.EXTRA_DSP_TREBLE_PERCENT, 30),
                crossfeedEnabled = bundle.getBoolean(MediaSessionContract.EXTRA_DSP_CROSSFEED, false)
            ).sanitized()
        }
    }
}

/**
 * Shared Media3 SessionCommand / ConnectionHints / Service action contract between
 * [MediaNotificationService] (MediaLibraryService) and all MediaController clients.
 */
object MediaSessionContract {
    // Custom Media3 SessionCommands
    const val COMMAND_CLOSE_PLAYER = "com.tohsoft.music.COMMAND_CLOSE_PLAYER"
    const val COMMAND_APPLY_DSP_CONFIG = "com.tohsoft.music.COMMAND_APPLY_DSP_CONFIG"
    const val COMMAND_SET_SKIP_SILENCE = "com.tohsoft.music.COMMAND_SET_SKIP_SILENCE"
    const val COMMAND_GET_AUDIO_SESSION_ID = "com.tohsoft.music.COMMAND_GET_AUDIO_SESSION_ID"

    // Connection hints & session extras
    const val EXTRA_IS_INTERNAL_UI_CONTROLLER = "mp3pro_internal_ui_controller"
    const val EXTRA_AUDIO_SESSION_ID = "mp3pro_audio_session_id"
    const val EXTRA_SKIP_SILENCE_ENABLED = "mp3pro_skip_silence_enabled"
    const val EXTRA_CUSTOM_CACHE_KEY = "mp3pro_custom_cache_key"

    // DSP Bundle extras
    const val EXTRA_DSP_ENABLED = "mp3pro_dsp_enabled"
    const val EXTRA_DSP_LIMITER = "mp3pro_dsp_limiter"
    const val EXTRA_DSP_PARAMETRIC = "mp3pro_dsp_parametric"
    const val EXTRA_DSP_PREAMP_DB = "mp3pro_dsp_preamp_db"
    const val EXTRA_DSP_BANDS = "mp3pro_dsp_bands"
    const val EXTRA_DSP_FREQS = "mp3pro_dsp_freqs"
    const val EXTRA_DSP_Q_FACTORS = "mp3pro_dsp_q_factors"
    const val EXTRA_DSP_BASS_PERCENT = "mp3pro_dsp_bass_percent"
    const val EXTRA_DSP_TREBLE_PERCENT = "mp3pro_dsp_treble_percent"
    const val EXTRA_DSP_CROSSFEED = "mp3pro_dsp_crossfeed"

    // Explicit service actions for widget / background triggers
    const val ACTION_START_FOREGROUND = "com.tohsoft.music.ACTION_START_MEDIA_SESSION"
    const val ACTION_SERVICE_WIDGET_PLAY_PAUSE = "com.tohsoft.music.ACTION_SERVICE_WIDGET_PLAY_PAUSE"
    const val ACTION_SERVICE_WIDGET_NEXT = "com.tohsoft.music.ACTION_SERVICE_WIDGET_NEXT"
    const val ACTION_SERVICE_WIDGET_PREV = "com.tohsoft.music.ACTION_SERVICE_WIDGET_PREV"

    val ALL_CUSTOM_COMMAND_ACTIONS: Set<String> = setOf(
        COMMAND_CLOSE_PLAYER,
        COMMAND_APPLY_DSP_CONFIG,
        COMMAND_SET_SKIP_SILENCE,
        COMMAND_GET_AUDIO_SESSION_ID
    )

    /**
     * Determines whether a ForwardingPlayer invocation should be delegated to UI [MediaCallbacks]
     * (e.g. Android Auto / Bluetooth AVRCP / notification buttons) or executed directly on the
     * underlying ExoPlayer (when invoked by the internal UI MediaController or when UI is absent).
     */
    fun shouldDelegateToExternalCallbacks(
        isInternalUiController: Boolean,
        hasActiveCallbacks: Boolean
    ): Boolean {
        return !isInternalUiController && hasActiveCallbacks
    }

    /**
     * Validates GitHub Release tag names (strictly `vX.Y.Z` with optional pre-release suffix,
     * excluding companion `-car` tags) and extracts the clean semantic version name.
     */
    private val RELEASE_TAG_REGEX = Regex("^v(\\d+\\.\\d+\\.\\d+(?:[-.][0-9A-Za-z.]+)?)$")

    /**
     * Returns true when a MediaItem carries an already-resolved playable URI (HTTP/HTTPS stream,
     * `https://cache.local/...`, local `content://`/`file://`) that [MediaNotificationService.MediaLibraryCallback.onAddMediaItems]
     * must preserve instead of replacing with a catalog entry's virtual scheme (`yandex://`, `vk://`, etc.).
     */
    private val PLAYABLE_MEDIA_SCHEMES: Set<String> = setOf(
        "http", "https", "content", "file", "asset", "android.resource"
    )

    fun shouldPreserveResolvedUri(requestUri: String?): Boolean {
        if (requestUri.isNullOrBlank()) return false
        val colonIdx = requestUri.indexOf(':')
        if (colonIdx <= 0) return false
        val scheme = requestUri.substring(0, colonIdx).lowercase()
        return scheme in PLAYABLE_MEDIA_SCHEMES
    }

    fun parseReleaseTagVersion(refOrTag: String): String? {
        val tag = refOrTag.trim().removePrefix("refs/tags/")
        if (tag.endsWith("-car", ignoreCase = true)) return null
        val match = RELEASE_TAG_REGEX.matchEntire(tag) ?: return null
        return match.groupValues[1]
    }
}
