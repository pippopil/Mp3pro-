package com.tohsoft.music.audio

import android.content.Context
import android.content.Intent
import android.media.audiofx.AudioEffect
import android.media.audiofx.BassBoost
import android.media.audiofx.Equalizer
import android.media.audiofx.LoudnessEnhancer
import android.media.audiofx.PresetReverb
import android.media.audiofx.Virtualizer
import android.os.Build

data class EqParametricBand(
    val id: Int,
    val freqHz: Int,
    val gainDb: Float,
    val qFactor: Float,
    val hexColor: String
)

data class EqPreset(
    val name: String,
    val category: String,
    val bands: List<Int>, // 10 bands in dB: [-15..15]
    val bassBoost: Int = 20, // 0..100%
    val virtualizer: Int = 15, // 0..100%
    val reverb: Short = PresetReverb.PRESET_NONE,
    val treble: Int = 30,
    val preampDb: Float = 0.0f,
    val parametricBands: List<EqParametricBand> = emptyList()
)

class EqualizerManager(
    private var audioSessionId: Int,
    private val manageGlobalSessionZero: Boolean = false
) {

    private var equalizer: Equalizer? = null
    private var bassBoost: BassBoost? = null
    private var virtualizer: Virtualizer? = null
    private var presetReverb: PresetReverb? = null
    private var loudnessEnhancer: LoudnessEnhancer? = null

    // Optional System-wide Android AudioEffect instances applied to Global Audio Session 0
    private var systemEqualizer: Equalizer? = null
    private var systemBassBoost: BassBoost? = null
    private var systemVirtualizer: Virtualizer? = null
    var isSystemWideAudioEffectEnabled: Boolean = manageGlobalSessionZero
    private var registeredContext: Context? = null

    var isEnabled: Boolean = true
        private set

    var preampDb: Float = 0.0f
        private set

    var isLimiterEnabled: Boolean = true
        private set

    var currentTreblePercent: Int = 30
        private set

    private var currentBassBoostPercent: Int = 0
    private var currentVirtualizerPercent: Int = 0
    private var currentLoudnessMb: Int = 0
    private var currentReverbPreset: Short = PresetReverb.PRESET_NONE

    // 10 Center Frequencies in Hz for wide-band EQ
    val centerFrequencies = listOf(31, 63, 125, 250, 500, 1000, 2000, 4000, 8000, 16000)

    // Current 10-band levels in dB [-15..15]
    val currentBands = IntArray(10) { 0 }

    companion object {
        // Повышенный приоритет, чтобы наш EQ побеждал штатный системный эффект с приоритетом 0 на ГУ Android 9
        private const val EFFECT_PRIORITY = 10

        val PRESETS = listOf(
            // Студия и Аудиофилы (профили Poweramp)
            EqPreset(
                "1MORE Quad Driver", "Студия",
                listOf(5, 6, 3, -1, 1, 3, 2, 4, 6, 5),
                40, 25, PresetReverb.PRESET_PLATE, 40, 0.0f,
                listOf(
                    EqParametricBand(1, 105, 9.8f, 0.70f, "#EF4444"),
                    EqParametricBand(2, 275, 2.5f, 1.38f, "#DC2626"),
                    EqParametricBand(3, 807, 1.8f, 0.87f, "#84CC16"),
                    EqParametricBand(4, 4460, -5.3f, 2.21f, "#06B6D4"),
                    EqParametricBand(5, 10200, 2.5f, 0.75f, "#A855F7")
                )
            ),
            EqPreset(
                "Harman Target 2024", "Студия",
                listOf(6, 5, 3, 0, 0, 1, 2, 4, 3, 2),
                45, 20, PresetReverb.PRESET_SMALLROOM, 35, -0.5f,
                listOf(
                    EqParametricBand(1, 80, 5.5f, 0.85f, "#EF4444"),
                    EqParametricBand(2, 300, -1.0f, 1.20f, "#EAB308"),
                    EqParametricBand(3, 1500, 1.5f, 1.10f, "#10B981"),
                    EqParametricBand(4, 3200, 3.5f, 1.60f, "#6366F1"),
                    EqParametricBand(5, 8500, 2.0f, 0.90f, "#A855F7")
                )
            ),
            EqPreset("Studio Reference (Студийный плоский)", "Студия", listOf(0, 0, 0, 0, 0, 0, 0, 0, 0, 0), 0, 0, PresetReverb.PRESET_NONE, 30, 0.0f),
            EqPreset("Open-Back Audiophile (Sennheiser HD)", "Студия", listOf(5, 4, 2, 0, 0, 0, 1, 2, 3, 2), 30, 30, PresetReverb.PRESET_MEDIUMROOM, 35, 0.0f),
            EqPreset("Warm Vinyl LP (Виниловая теплота)", "Студия", listOf(6, 5, 3, 2, 1, 0, -1, -2, -3, -4), 45, 15, PresetReverb.PRESET_SMALLROOM, 15, 0.5f),
            EqPreset("Clear Vocal / De-Esser", "Студия", listOf(-2, -1, 0, 2, 4, 5, 4, -2, -1, 1), 15, 15, PresetReverb.PRESET_SMALLROOM, 25, 0.0f),

            // Жанры
            EqPreset("Normal (Плоский)", "Музыка", listOf(0, 0, 0, 0, 0, 0, 0, 0, 0, 0), 0, 0, PresetReverb.PRESET_NONE, 30, 0.0f),
            EqPreset("Rock (Рок)", "Жанры", listOf(6, 5, 3, -1, -2, 1, 3, 5, 6, 6), 45, 20, PresetReverb.PRESET_PLATE, 45, -0.5f),
            EqPreset("Pop (Поп)", "Жанры", listOf(2, 4, 4, 4, 3, 2, 0, 2, 4, 3), 35, 15, PresetReverb.PRESET_SMALLROOM, 35, 0.0f),
            EqPreset("Jazz (Джаз)", "Жанры", listOf(5, 4, 2, 2, -1, -1, 0, 2, 4, 4), 30, 30, PresetReverb.PRESET_MEDIUMROOM, 35, 0.0f),
            EqPreset("Classical (Классика)", "Жанры", listOf(5, 4, 3, 2, -1, -1, 0, 2, 4, 5), 20, 40, PresetReverb.PRESET_LARGEHALL, 35, 0.0f),
            EqPreset("Hip-Hop (Хип-хоп / Рэп)", "Жанры", listOf(9, 8, 5, 1, -1, -1, 2, 2, 4, 4), 70, 25, PresetReverb.PRESET_SMALLROOM, 35, -1.0f),
            EqPreset("Electronic / EDM (Клубная)", "Жанры", listOf(8, 7, 4, 1, 0, 2, 3, 5, 6, 6), 60, 35, PresetReverb.PRESET_PLATE, 50, -0.8f),
            EqPreset("Heavy Metal (Тяжёлый метал)", "Жанры", listOf(7, 6, 2, -2, -3, 2, 5, 7, 8, 8), 50, 25, PresetReverb.PRESET_PLATE, 60, -1.0f),
            EqPreset("Acoustic (Акустика)", "Жанры", listOf(4, 3, 2, 1, 2, 3, 3, 4, 4, 3), 25, 20, PresetReverb.PRESET_MEDIUMROOM, 35, 0.0f),
            EqPreset("R&B / Soul (Ритм-н-блюз)", "Жанры", listOf(7, 6, 4, 1, -1, 1, 3, 4, 5, 5), 55, 25, PresetReverb.PRESET_SMALLROOM, 35, -0.5f),
            EqPreset("Blues (Блюз)", "Жанры", listOf(4, 4, 2, 0, -1, 1, 2, 3, 4, 4), 30, 20, PresetReverb.PRESET_PLATE, 30, 0.0f),
            EqPreset("Reggae (Регги)", "Жанры", listOf(8, 7, 4, 0, -2, 1, 3, 4, 4, 3), 65, 15, PresetReverb.PRESET_PLATE, 25, -0.5f),
            EqPreset("Latin (Латино)", "Жанры", listOf(5, 4, 2, 0, -1, 0, 2, 4, 5, 5), 40, 20, PresetReverb.PRESET_SMALLROOM, 40, 0.0f),
            EqPreset("Country (Кантри)", "Жанры", listOf(4, 3, 1, 0, 2, 2, 1, 3, 3, 2), 25, 15, PresetReverb.PRESET_SMALLROOM, 30, 0.0f),
            EqPreset("Dance / House (Танцевальный)", "Жанры", listOf(7, 7, 4, 1, 0, 2, 4, 5, 6, 5), 60, 30, PresetReverb.PRESET_PLATE, 45, -0.5f),
            EqPreset("Techno / Trance (Транс)", "Жанры", listOf(8, 7, 3, 0, -1, 2, 4, 6, 7, 8), 65, 40, PresetReverb.PRESET_PLATE, 55, -0.8f),
            EqPreset("Drum & Bass (DnB 174 BPM)", "Жанры", listOf(11, 9, 4, 3, 1, 2, 4, 5, 7, 6), 80, 30, PresetReverb.PRESET_PLATE, 50, -1.0f),
            EqPreset("Peak-Time Techno (Берлинский рейв)", "Жанры", listOf(10, 8, 3, -1, 0, 3, 5, 6, 8, 7), 70, 45, PresetReverb.PRESET_LARGEHALL, 60, -1.0f),
            EqPreset("Phonk & 808 Drift (Фонк 808)", "Жанры", listOf(12, 10, 5, 0, -2, 1, 4, 6, 7, 8), 85, 35, PresetReverb.PRESET_PLATE, 55, -1.0f),

            // Бас и драйв
            EqPreset("Bass Boost Ultra (Ультра Бас)", "Бас и драйв", listOf(13, 11, 8, 4, 1, 0, 0, 1, 1, 0), 90, 10, PresetReverb.PRESET_NONE, 30, -1.0f),
            EqPreset("Deep Sub-Bass (Глубокий саб)", "Бас и драйв", listOf(15, 12, 8, 2, 0, -1, -1, 0, 1, 0), 100, 15, PresetReverb.PRESET_NONE, 25, -1.2f),
            EqPreset("Punchy Kick (Панч бочки)", "Бас и драйв", listOf(8, 10, 8, 3, 0, 1, 2, 3, 2, 1), 75, 15, PresetReverb.PRESET_NONE, 30, -0.5f),
            EqPreset("Car Audio Punch (Для авто)", "Бас и драйв", listOf(10, 9, 6, 2, -1, 1, 3, 5, 6, 7), 85, 30, PresetReverb.PRESET_PLATE, 45, -0.5f),

            // Акустика и атмосфера
            EqPreset("Treble Boost (Кристальный верх)", "Акустика", listOf(1, 1, 0, 0, 1, 2, 4, 7, 9, 12), 15, 20, PresetReverb.PRESET_SMALLROOM, 90, -0.5f),
            EqPreset("Vocal Booster (Чистый вокал)", "Акустика", listOf(-2, -1, 0, 3, 6, 6, 5, 2, 0, -1), 15, 20, PresetReverb.PRESET_SMALLROOM, 35, 0.0f),
            EqPreset("Podcast / Speech (Речь и подкаст)", "Акустика", listOf(-5, -4, -1, 4, 7, 7, 5, 2, 0, -2), 0, 0, PresetReverb.PRESET_NONE, 20, 1.0f),
            EqPreset("Live Concert (Концертная арена)", "Акустика", listOf(5, 4, 2, 0, 2, 3, 4, 5, 5, 6), 40, 60, PresetReverb.PRESET_LARGEHALL, 45, -0.5f),
            EqPreset("Cathedral / Space (Собор и космос)", "Акустика", listOf(4, 3, 1, 0, 1, 2, 3, 4, 6, 7), 25, 75, PresetReverb.PRESET_LARGEROOM, 50, -0.5f),
            EqPreset("Warm Analog (Тёплый ламповый звук)", "Акустика", listOf(6, 5, 4, 3, 2, 1, 0, -1, -2, -3), 45, 15, PresetReverb.PRESET_MEDIUMROOM, 20, 0.5f),
            EqPreset("Lounge & Chillout (Лаунж отдых)", "Акустика", listOf(5, 4, 2, 2, 1, 1, 2, 3, 4, 4), 35, 35, PresetReverb.PRESET_MEDIUMROOM, 35, 0.0f),
            EqPreset("Movie / Cinematic (Кино и фильмы)", "Акустика", listOf(9, 7, 4, 1, 0, 2, 4, 6, 7, 8), 70, 50, PresetReverb.PRESET_LARGEHALL, 50, -0.8f),
            EqPreset("Gaming Dynamic (Игры и экшн)", "Акустика", listOf(9, 7, 3, -1, -2, 2, 5, 7, 8, 9), 75, 55, PresetReverb.PRESET_LARGEHALL, 65, -0.8f),

            // Устройства
            EqPreset(
                "Changan CS55Plus 2024", "Устройства",
                listOf(5, 7, 5, -1, 0, 1, 2, 3, 4, 4),
                60, 0, PresetReverb.PRESET_NONE, 45, -0.5f,
                listOf(
                    EqParametricBand(1, 65, 6.5f, 0.95f, "#EF4444"),
                    EqParametricBand(2, 130, 4.0f, 1.15f, "#EAB308"),
                    EqParametricBand(3, 250, -1.5f, 1.45f, "#10B981"),
                    EqParametricBand(4, 4200, 3.0f, 1.20f, "#06B6D4"),
                    EqParametricBand(5, 8500, 3.8f, 0.95f, "#A855F7")
                )
            ),
            EqPreset("In-Ear Earphones (Вакуумные затычки)", "Устройства", listOf(4, 3, 0, -1, 1, 2, 4, 5, 5, 6), 35, 35, PresetReverb.PRESET_SMALLROOM, 40, 0.0f),
            EqPreset("Over-Ear Studio (Полноразмерные)", "Устройства", listOf(3, 3, 1, 0, 0, 1, 2, 3, 3, 4), 30, 25, PresetReverb.PRESET_SMALLROOM, 30, 0.0f),
            EqPreset("Small Bluetooth Speaker (Портативная колонка)", "Устройства", listOf(7, 6, 4, 1, 2, 3, 4, 5, 4, 3), 50, 20, PresetReverb.PRESET_NONE, 35, 1.0f),
            EqPreset("TWS Wireless Pods (TWS наушники)", "Устройства", listOf(5, 4, 1, 0, 2, 3, 4, 5, 5, 4), 40, 30, PresetReverb.PRESET_SMALLROOM, 40, 0.0f)
        )
    }

    init {
        initEffects()
    }

    fun attachAudioSession(newSessionId: Int) {
        if (newSessionId >= 0 && (newSessionId != audioSessionId || equalizer == null)) {
            audioSessionId = newSessionId
            release()
            initEffects()
        }
    }

    fun registerAudioSessionId(newSessionId: Int, context: Context? = null): Boolean {
        if (context != null) {
            registeredContext = context.applicationContext
        }

        if (audioSessionId > 0 && audioSessionId != newSessionId && registeredContext != null) {
            try {
                val closeIntent = Intent(AudioEffect.ACTION_CLOSE_AUDIO_EFFECT_CONTROL_SESSION).apply {
                    putExtra(AudioEffect.EXTRA_AUDIO_SESSION, audioSessionId)
                    putExtra(AudioEffect.EXTRA_PACKAGE_NAME, registeredContext!!.packageName)
                }
                registeredContext!!.sendBroadcast(closeIntent)
            } catch (ignored: Exception) {}
        }

        audioSessionId = newSessionId
        attachAudioSession(newSessionId)

        if (registeredContext != null && newSessionId > 0) {
            try {
                val openIntent = Intent(AudioEffect.ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION).apply {
                    putExtra(AudioEffect.EXTRA_AUDIO_SESSION, newSessionId)
                    putExtra(AudioEffect.EXTRA_PACKAGE_NAME, registeredContext!!.packageName)
                    putExtra(AudioEffect.EXTRA_CONTENT_TYPE, AudioEffect.CONTENT_TYPE_MUSIC)
                }
                registeredContext!!.sendBroadcast(openIntent)
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }

        if (manageGlobalSessionZero && audioSessionId != 0) {
            initSystemWideEffects()
        }
        return true
    }

    fun registerAudioSessionId(context: Context, newSessionId: Int): Boolean {
        return registerAudioSessionId(newSessionId, context)
    }

    fun unregisterAudioSessionId(context: Context? = null) {
        val ctx = context?.applicationContext ?: registeredContext
        if (ctx != null && audioSessionId > 0) {
            try {
                val closeIntent = Intent(AudioEffect.ACTION_CLOSE_AUDIO_EFFECT_CONTROL_SESSION).apply {
                    putExtra(AudioEffect.EXTRA_AUDIO_SESSION, audioSessionId)
                    putExtra(AudioEffect.EXTRA_PACKAGE_NAME, ctx.packageName)
                }
                ctx.sendBroadcast(closeIntent)
            } catch (ignored: Exception) {}
        }
    }

    private fun isHardwareEffectSupported(effectType: java.util.UUID): Boolean {
        return try {
            val descriptors = AudioEffect.queryEffects() ?: return true
            descriptors.any { it.type == effectType }
        } catch (_: Exception) {
            true
        }
    }

    val isBassBoostSupportedByDevice: Boolean
        get() = isHardwareEffectSupported(AudioEffect.EFFECT_TYPE_BASS_BOOST)

    val isVirtualizerSupportedByDevice: Boolean
        get() = isHardwareEffectSupported(AudioEffect.EFFECT_TYPE_VIRTUALIZER)

    val isLoudnessSupportedByDevice: Boolean
        get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.KITKAT &&
            isHardwareEffectSupported(AudioEffect.EFFECT_TYPE_LOUDNESS_ENHANCER)

    val hasActiveHardwareEqualizer: Boolean
        get() = equalizer != null || systemEqualizer != null

    private fun initSystemWideEffects() {
        if (!isSystemWideAudioEffectEnabled) return
        try {
            if (systemEqualizer == null && isHardwareEffectSupported(AudioEffect.EFFECT_TYPE_EQUALIZER)) {
                systemEqualizer = Equalizer(EFFECT_PRIORITY, 0).apply {
                    enabled = false
                }
            }
            if (systemBassBoost == null && isBassBoostSupportedByDevice) {
                systemBassBoost = BassBoost(EFFECT_PRIORITY, 0).apply {
                    enabled = false
                }
            }
            if (systemVirtualizer == null && isVirtualizerSupportedByDevice) {
                systemVirtualizer = Virtualizer(EFFECT_PRIORITY, 0).apply {
                    enabled = false
                }
            }
            applyBandsToHardware()
            systemEqualizer?.enabled = isEnabled
            applySystemBassBoost()
            applySystemVirtualizer()
        } catch (_: Exception) {
            // Handled safely if session 0 restricted on certain OEM ROMs
        }
    }

    private fun applySystemBassBoost() {
        if (!isSystemWideAudioEffectEnabled) return
        val strength = (currentBassBoostPercent * 10).coerceIn(0, 1000).toShort()
        try {
            if (systemBassBoost?.strengthSupported == true) {
                systemBassBoost?.setStrength(strength)
            }
            systemBassBoost?.enabled = isEnabled && currentBassBoostPercent > 0
        } catch (_: Exception) {}
    }

    private fun applySystemVirtualizer() {
        if (!isSystemWideAudioEffectEnabled) return
        val strength = (currentVirtualizerPercent * 7).coerceIn(0, 700).toShort()
        try {
            if (systemVirtualizer?.strengthSupported == true) {
                systemVirtualizer?.setStrength(strength)
            }
            systemVirtualizer?.enabled = isEnabled && currentVirtualizerPercent > 0
        } catch (_: Exception) {}
    }

    private fun initEffects() {
        try {
            if (audioSessionId >= 0) {
                if (isHardwareEffectSupported(AudioEffect.EFFECT_TYPE_EQUALIZER)) {
                    try {
                        equalizer = Equalizer(EFFECT_PRIORITY, audioSessionId).apply {
                            enabled = false
                        }
                    } catch (_: Exception) {
                        // Fallback с приоритетом 0, если OEM-прошивка отклоняет повышенный приоритет
                        try {
                            equalizer = Equalizer(0, audioSessionId).apply { enabled = false }
                        } catch (_: Exception) {}
                    }
                }
                if (isBassBoostSupportedByDevice) {
                    try {
                        bassBoost = BassBoost(EFFECT_PRIORITY, audioSessionId).apply {
                            enabled = false
                            if (strengthSupported) {
                                setStrength((currentBassBoostPercent * 10).coerceIn(0, 1000).toShort())
                            }
                            enabled = isEnabled && currentBassBoostPercent > 0
                        }
                    } catch (_: Exception) {
                        try {
                            bassBoost = BassBoost(0, audioSessionId).apply {
                                enabled = false
                                if (strengthSupported) {
                                    setStrength((currentBassBoostPercent * 10).coerceIn(0, 1000).toShort())
                                }
                                enabled = isEnabled && currentBassBoostPercent > 0
                            }
                        } catch (_: Exception) {}
                    }
                }
                if (isVirtualizerSupportedByDevice) {
                    try {
                        virtualizer = Virtualizer(EFFECT_PRIORITY, audioSessionId).apply {
                            enabled = false
                            if (strengthSupported) {
                                setStrength((currentVirtualizerPercent * 7).coerceIn(0, 700).toShort())
                            }
                            enabled = isEnabled && currentVirtualizerPercent > 0
                        }
                    } catch (_: Exception) {}
                }
                // PresetReverb — вспомогательный (AUXILIARY) эффект: НЕ создаём его на Session 0 (глушит/ломает звук на ГУ Android 9)
                // и инициализируем только когда пользователь реально выбрал ненулевой пресет реверберации
                if (audioSessionId > 0 && currentReverbPreset != PresetReverb.PRESET_NONE && isHardwareEffectSupported(AudioEffect.EFFECT_TYPE_PRESET_REVERB)) {
                    try {
                        presetReverb = PresetReverb(EFFECT_PRIORITY, audioSessionId).apply {
                            enabled = false
                            preset = currentReverbPreset
                            enabled = isEnabled
                        }
                    } catch (_: Exception) {}
                }
                if (isLoudnessSupportedByDevice && Build.VERSION.SDK_INT >= Build.VERSION_CODES.KITKAT) {
                    try {
                        loudnessEnhancer = LoudnessEnhancer(audioSessionId).apply {
                            enabled = false
                        }
                    } catch (_: Exception) {}
                }
                applyBandsToHardware()
                applyLoudnessToHardware()
                try {
                    equalizer?.enabled = isEnabled
                } catch (_: Exception) {}
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    fun setEnabled(enabled: Boolean) {
        isEnabled = enabled
        try {
            equalizer?.enabled = enabled
            bassBoost?.enabled = enabled && currentBassBoostPercent > 0
            virtualizer?.enabled = enabled && currentVirtualizerPercent > 0
            presetReverb?.enabled = enabled && currentReverbPreset != PresetReverb.PRESET_NONE
            loudnessEnhancer?.enabled = enabled && computeEffectiveLoudnessMb() != 0
            systemEqualizer?.enabled = enabled
            systemBassBoost?.enabled = enabled && currentBassBoostPercent > 0
            systemVirtualizer?.enabled = enabled && currentVirtualizerPercent > 0
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    fun setBandLevel(bandIndex: Int, levelDb: Int) {
        if (bandIndex in 0..9) {
            currentBands[bandIndex] = levelDb.coerceIn(-15, 15)
            applyBandsToHardware()
        }
    }

    fun getAllBandLevels(): List<Int> = currentBands.toList()

    fun setReverbPreset(preset: Short) {
        setReverb(preset)
    }

    fun applyPreset(presetName: String): EqPreset? {
        val preset = PRESETS.firstOrNull { it.name == presetName } ?: return null
        preset.bands.forEachIndexed { index, level ->
            if (index in 0..9) {
                currentBands[index] = level
            }
        }
        currentBassBoostPercent = preset.bassBoost.coerceIn(0, 100)
        currentTreblePercent = preset.treble.coerceIn(0, 100)
        currentVirtualizerPercent = preset.virtualizer.coerceIn(0, 100)
        preampDb = preset.preampDb.coerceIn(-12f, 12f)
        currentReverbPreset = preset.reverb
        setBassBoostStrength(currentBassBoostPercent)
        setVirtualizerStrength(currentVirtualizerPercent)
        setReverb(currentReverbPreset)
        applyBandsToHardware()
        applyLoudnessToHardware()
        return preset
    }

    /**
     * Синхронно применяет полное состояние эквалайзера (используется и во ViewModel, и в GlobalEqualizerService).
     */
    fun applyFullState(
        enabled: Boolean,
        bands: List<Int>,
        bassBoostPercent: Int,
        treblePercent: Int,
        virtualizerPercent: Int,
        loudnessMb: Int,
        reverbPreset: Short,
        preamp: Float
    ) {
        isEnabled = enabled
        for (i in 0 until minOf(10, bands.size)) {
            currentBands[i] = bands[i].coerceIn(-15, 15)
        }
        currentBassBoostPercent = bassBoostPercent.coerceIn(0, 100)
        currentTreblePercent = treblePercent.coerceIn(0, 100)
        currentVirtualizerPercent = virtualizerPercent.coerceIn(0, 100)
        currentLoudnessMb = loudnessMb.coerceIn(-1500, 1500)
        currentReverbPreset = reverbPreset
        preampDb = preamp.coerceIn(-12f, 12f)

        applyBandsToHardware()
        setBassBoostStrength(currentBassBoostPercent)
        setVirtualizerStrength(currentVirtualizerPercent)
        setReverb(currentReverbPreset)
        applyLoudnessToHardware()
        setEnabled(enabled)
    }

    fun setBassBoostStrength(percent: Int) {
        currentBassBoostPercent = percent.coerceIn(0, 100)
        val strength = (currentBassBoostPercent * 10).coerceIn(0, 1000).toShort()
        try {
            if (bassBoost?.strengthSupported == true) {
                bassBoost?.setStrength(strength)
            }
            // КРИТИЧЕСКИЙ ФИКС: ранее enabled оставался false после старта с 0% или reset()!
            bassBoost?.enabled = isEnabled && currentBassBoostPercent > 0
        } catch (e: Exception) {
            e.printStackTrace()
        }
        applySystemBassBoost()
        applyBandsToHardware()
    }

    fun setTrebleStrength(percent: Int) {
        currentTreblePercent = percent.coerceIn(0, 100)
        applyBandsToHardware()
    }

    fun setPreampDb(db: Float) {
        preampDb = db.coerceIn(-12f, 12f)
        applyLoudnessToHardware()
    }

    fun setVirtualizerStrength(percent: Int) {
        currentVirtualizerPercent = percent.coerceIn(0, 100)
        val strength = (currentVirtualizerPercent * 7).coerceIn(0, 700).toShort()
        try {
            if (virtualizer?.strengthSupported == true) {
                virtualizer?.setStrength(strength)
            }
            virtualizer?.enabled = isEnabled && currentVirtualizerPercent > 0
        } catch (e: Exception) {
            e.printStackTrace()
        }
        applySystemVirtualizer()
    }

    fun setLoudnessGain(gainMbOrDb: Int) {
        // UI слайдер передаёт mB (0..1000), но поддерживаем и dB (-15..15) для совместимости
        currentLoudnessMb = if (gainMbOrDb in -15..15 && gainMbOrDb != 0) {
            gainMbOrDb * 100
        } else {
            gainMbOrDb.coerceIn(-1500, 1500)
        }
        applyLoudnessToHardware()
    }

    private fun computeEffectiveLoudnessMb(): Int {
        // Учитываем ручной слайдер Loudness + положительный Preamp (полезно для Session 0 / внешних приложений)
        val preampBonusMb = if (preampDb > 0f) (preampDb * 80f).toInt() else 0
        return (currentLoudnessMb + preampBonusMb).coerceIn(-1500, 1500)
    }

    private fun applyLoudnessToHardware() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.KITKAT) {
            try {
                val targetMb = computeEffectiveLoudnessMb()
                loudnessEnhancer?.setTargetGain(targetMb)
                loudnessEnhancer?.enabled = isEnabled && targetMb != 0
            } catch (_: Exception) {}
        }
    }

    fun setReverb(preset: Short) {
        currentReverbPreset = preset
        try {
            if (preset == PresetReverb.PRESET_NONE) {
                presetReverb?.enabled = false
                return
            }
            if (audioSessionId > 0 && presetReverb == null && isHardwareEffectSupported(AudioEffect.EFFECT_TYPE_PRESET_REVERB)) {
                presetReverb = PresetReverb(EFFECT_PRIORITY, audioSessionId)
            }
            presetReverb?.preset = preset
            presetReverb?.enabled = isEnabled
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    private fun applyBandsToHardware() {
        applyBandsToSingleEqualizer(equalizer)
        if (isSystemWideAudioEffectEnabled) {
            applyBandsToSingleEqualizer(systemEqualizer)
        }
    }

    private fun applyBandsToSingleEqualizer(eq: Equalizer?) {
        if (eq == null) return
        try {
            val hwBands = eq.numberOfBands.toInt()
            val bandRange = eq.bandLevelRange ?: return
            if (bandRange.size < 2) return
            val minLevel = bandRange[0]
            val maxLevel = bandRange[1]

            // Щадящая защита от клиппинга: НЕ «съедаем» бас агрессивным pre-cut (ранее резало до -6 dB!)
            val maxBandGain = currentBands.maxOrNull() ?: 0
            val headroomOffsetDb = if (maxBandGain > 11) -((maxBandGain - 11) * 0.35f) else 0f

            // Дополнительное НЧ-усиление через аппаратный EQ (до +4.5 dB на полосах <= 160 Гц),
            // чтобы бас был глубоким и мощным даже на ГУ Android 9 со слабым/отсутствующим BassBoost
            val hardwareBassExtraDb = (currentBassBoostPercent / 100f) * 4.5f
            val hardwareTrebleDeltaDb = if (currentTreblePercent >= 30) {
                ((currentTreblePercent - 30) / 70f) * 3.5f
            } else {
                ((currentTreblePercent - 30) / 30f) * 2.5f
            }

            for (i in 0 until hwBands) {
                val centerFreqHz = (eq.getCenterFreq(i.toShort()) / 1000).coerceAtLeast(20)

                // Logarithmic octave-weighted band interpolation across 10 virtual frequencies
                var totalWeight = 0f
                var weightedGainSum = 0f
                for (vIdx in centerFrequencies.indices) {
                    val vFreq = centerFrequencies[vIdx]
                    val octDistance = kotlin.math.abs(kotlin.math.ln(vFreq.toDouble() / centerFreqHz.toDouble()) / kotlin.math.ln(2.0))
                    if (octDistance < 1.35) {
                        val weight = (1.35 - octDistance).toFloat()
                        weightedGainSum += currentBands[vIdx] * weight
                        totalWeight += weight
                    }
                }

                var interpolatedGain = if (totalWeight > 0f) weightedGainSum / totalWeight else 0f
                if (centerFreqHz <= 160) {
                    // Полный НЧ-вес на самых нижних полосах (31–160 Гц)
                    val bassWeight = if (centerFreqHz <= 80) 1.0f else 0.65f
                    interpolatedGain += hardwareBassExtraDb * bassWeight
                } else if (centerFreqHz >= 6000) {
                    interpolatedGain += hardwareTrebleDeltaDb
                }

                val finalLevelDb = (interpolatedGain + headroomOffsetDb).coerceIn(-15f, 15f)
                val hwLevel = ((finalLevelDb / 15f) * maxLevel).toInt().coerceIn(minLevel.toInt(), maxLevel.toInt())

                try {
                    eq.setBandLevel(i.toShort(), hwLevel.toShort())
                } catch (_: Exception) {}
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    fun reset() {
        for (i in currentBands.indices) {
            currentBands[i] = 0
        }
        preampDb = 0.0f
        currentTreblePercent = 30
        setBassBoostStrength(0)
        setVirtualizerStrength(0)
        setLoudnessGain(0)
        setReverb(PresetReverb.PRESET_NONE)
        applyBandsToHardware()
    }

    fun release() {
        try {
            equalizer?.run { try { enabled = false } catch (_: Exception) {}; release() }
            bassBoost?.run { try { enabled = false } catch (_: Exception) {}; release() }
            virtualizer?.run { try { enabled = false } catch (_: Exception) {}; release() }
            presetReverb?.run { try { enabled = false } catch (_: Exception) {}; release() }
            try {
                systemEqualizer?.run { try { enabled = false } catch (_: Exception) {}; release() }
                systemBassBoost?.run { try { enabled = false } catch (_: Exception) {}; release() }
                systemVirtualizer?.run { try { enabled = false } catch (_: Exception) {}; release() }
            } catch (_: Exception) {}
            systemEqualizer = null
            systemBassBoost = null
            systemVirtualizer = null
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.KITKAT) {
                loudnessEnhancer?.run { try { enabled = false } catch (_: Exception) {}; release() }
            }
        } catch (e: Exception) {
            e.printStackTrace()
        } finally {
            equalizer = null
            bassBoost = null
            virtualizer = null
            presetReverb = null
            loudnessEnhancer = null
        }
    }
}
