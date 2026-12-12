package com.tohsoft.music.audio

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh

/**
 * Профессиональная DSP-цепочка для Jetpack Media3 (ExoPlayer).
 * Строгий порядок обработки PCM (16-bit или 32-bit Float):
 *   1. Плавный Preamp (-15..+15 dB) со сглаживанием коэффициента усиления (без щелчков)
 *   2. 10-полосный графический / параметрический Biquad EQ (частота, добротность Q, Low/High-Shelf в PRO-режиме;
 *      независимая история z1/z2 для каждого канала)
 *   3. Bass Shelf (110 Hz) + Treble Shelf (7.5 kHz)
 *   4. Опциональный Crossfeed (BS2B, ~0.3 мс задержка между L/R каналами)
 *   5. Soft Limiter (tanh) — СТРОГО последним для полного исключения жёсткого клиппинга.
 */
class AudiophileDSPProcessor : BaseAudioProcessor() {

    companion object {
        val CENTER_FREQUENCIES_HZ = doubleArrayOf(
            31.0, 63.0, 125.0, 250.0, 500.0, 1000.0, 2000.0, 4000.0, 8000.0, 16000.0
        )

        val DEFAULT_Q_FACTORS = doubleArrayOf(
            0.70, 1.41, 1.41, 1.41, 1.41, 1.41, 1.41, 1.41, 1.41, 0.70
        )

        data class BiquadCoeffs(
            val b0: Double,
            val b1: Double,
            val b2: Double,
            val a1: Double,
            val a2: Double
        )

        private data class DspSnapshot(
            val version: Long,
            val gainsDb: DoubleArray,
            val freqsHz: DoubleArray,
            val qFactors: DoubleArray,
            val parametricMode: Boolean,
            val bassShelfGainDb: Double,
            val trebleShelfGainDb: Double
        )

        /**
         * Расчёт коэффициентов Audio EQ Cookbook (Robert Bristow-Johnson) для peaking-фильтра.
         * При gainDb == 0 возвращает единичный pass-through фильтр.
         */
        fun computePeakingBiquad(
            sampleRate: Double,
            centerFreqHz: Double,
            gainDb: Double,
            qFactor: Double = 1.41
        ): BiquadCoeffs {
            if (abs(gainDb) < 0.01 || sampleRate <= 0.0 || centerFreqHz <= 0.0 || centerFreqHz >= sampleRate * 0.45) {
                return BiquadCoeffs(1.0, 0.0, 0.0, 0.0, 0.0)
            }
            val a = 10.0.pow(gainDb / 40.0)
            val omega = 2.0 * PI * centerFreqHz / sampleRate
            val sn = sin(omega)
            val cs = cos(omega)
            val alpha = sn / (2.0 * qFactor.coerceIn(0.3, 10.0))

            val b0 = 1.0 + alpha * a
            val b1 = -2.0 * cs
            val b2 = 1.0 - alpha * a
            val a0 = 1.0 + alpha / a
            val a1 = -2.0 * cs
            val a2 = 1.0 - alpha / a

            return BiquadCoeffs(b0 / a0, b1 / a0, b2 / a0, a1 / a0, a2 / a0)
        }

        /**
         * Расчёт коэффициентов Low-Shelf (полка для BassBoost или нижней полосы параметрического EQ).
         */
        fun computeLowShelfBiquad(
            sampleRate: Double,
            cutoffHz: Double,
            gainDb: Double,
            slope: Double = 0.8
        ): BiquadCoeffs {
            if (abs(gainDb) < 0.01 || sampleRate <= 0.0 || cutoffHz <= 0.0 || cutoffHz >= sampleRate * 0.45) {
                return BiquadCoeffs(1.0, 0.0, 0.0, 0.0, 0.0)
            }
            val a = 10.0.pow(gainDb / 40.0)
            val omega = 2.0 * PI * cutoffHz / sampleRate
            val sn = sin(omega)
            val cs = cos(omega)
            val safeSlope = slope.coerceIn(0.35, 1.0)
            val radicand = ((a + 1.0 / a) * (1.0 / safeSlope - 1.0) + 2.0).coerceAtLeast(0.0)
            val alpha = (sn / 2.0) * sqrt(radicand)
            val twoSqrtAAlpha = 2.0 * sqrt(a) * alpha

            val b0 = a * ((a + 1.0) - (a - 1.0) * cs + twoSqrtAAlpha)
            val b1 = 2.0 * a * ((a - 1.0) - (a + 1.0) * cs)
            val b2 = a * ((a + 1.0) - (a - 1.0) * cs - twoSqrtAAlpha)
            val a0 = (a + 1.0) + (a - 1.0) * cs + twoSqrtAAlpha
            val a1 = -2.0 * ((a - 1.0) + (a + 1.0) * cs)
            val a2 = (a + 1.0) + (a - 1.0) * cs - twoSqrtAAlpha

            return BiquadCoeffs(b0 / a0, b1 / a0, b2 / a0, a1 / a0, a2 / a0)
        }

        /**
         * Расчёт коэффициентов High-Shelf (полка 7.5 кГц или верхней полосы параметрического EQ).
         */
        fun computeHighShelfBiquad(
            sampleRate: Double,
            cutoffHz: Double,
            gainDb: Double,
            slope: Double = 0.8
        ): BiquadCoeffs {
            if (abs(gainDb) < 0.01 || sampleRate <= 0.0 || cutoffHz <= 0.0 || cutoffHz >= sampleRate * 0.45) {
                return BiquadCoeffs(1.0, 0.0, 0.0, 0.0, 0.0)
            }
            val a = 10.0.pow(gainDb / 40.0)
            val omega = 2.0 * PI * cutoffHz / sampleRate
            val sn = sin(omega)
            val cs = cos(omega)
            val safeSlope = slope.coerceIn(0.35, 1.0)
            val radicand = ((a + 1.0 / a) * (1.0 / safeSlope - 1.0) + 2.0).coerceAtLeast(0.0)
            val alpha = (sn / 2.0) * sqrt(radicand)
            val twoSqrtAAlpha = 2.0 * sqrt(a) * alpha

            val b0 = a * ((a + 1.0) + (a - 1.0) * cs + twoSqrtAAlpha)
            val b1 = -2.0 * a * ((a - 1.0) + (a + 1.0) * cs)
            val b2 = a * ((a + 1.0) + (a - 1.0) * cs - twoSqrtAAlpha)
            val a0 = (a + 1.0) - (a - 1.0) * cs + twoSqrtAAlpha
            val a1 = 2.0 * ((a - 1.0) - (a + 1.0) * cs)
            val a2 = (a + 1.0) - (a - 1.0) * cs - twoSqrtAAlpha

            return BiquadCoeffs(b0 / a0, b1 / a0, b2 / a0, a1 / a0, a2 / a0)
        }

        /**
         * Мягкий лимитер: линейный до 0.95, плавное насыщение tanh выше 0.95 без hard clipping.
         */
        fun softLimit(sample: Float): Float {
            val threshold = 0.95f
            val absVal = abs(sample)
            if (absVal <= threshold) return sample
            val excess = (absVal - threshold) / (1.0f - threshold)
            val limited = threshold + (1.0f - threshold) * tanh(excess.toDouble()).toFloat()
            return if (sample >= 0f) limited else -limited
        }
    }

    @Volatile private var dspEnabled: Boolean = true
    @Volatile private var limiterEnabled: Boolean = true
    @Volatile private var crossfeedEnabled: Boolean = false
    @Volatile private var targetPreampLinear: Float = 1.0f

    // Синхронизированное состояние для записи с UI/Main потока и lock-free чтения аудио-потоком
    private val paramLock = Any()
    private var snapshotVersion: Long = 1L
    private val stagedGainsDb = DoubleArray(10) { 0.0 }
    private val stagedFreqsHz = CENTER_FREQUENCIES_HZ.copyOf()
    private val stagedQFactors = DEFAULT_Q_FACTORS.copyOf()
    private var stagedParametricMode: Boolean = false
    private var stagedBassShelfGainDb: Double = 0.0
    private var stagedTrebleShelfGainDb: Double = 0.0

    @Volatile
    private var publishedSnapshot: DspSnapshot = DspSnapshot(
        version = 1L,
        gainsDb = stagedGainsDb.copyOf(),
        freqsHz = stagedFreqsHz.copyOf(),
        qFactors = stagedQFactors.copyOf(),
        parametricMode = false,
        bassShelfGainDb = 0.0,
        trebleShelfGainDb = 0.0
    )

    // Поля аудио-потока
    private var appliedSnapshotVersion: Long = -1L
    private var appliedSampleRateHz: Double = -1.0
    private var smoothedPreampLinear: Float = 1.0f
    @Volatile private var sampleRateHz: Double = 44100.0
    @Volatile private var channels: Int = 2

    // Коэффициенты 10 полос + 1 bass shelf + 1 treble shelf
    private val eqCoeffs = Array(10) { BiquadCoeffs(1.0, 0.0, 0.0, 0.0, 0.0) }
    private var bassCoeffs = BiquadCoeffs(1.0, 0.0, 0.0, 0.0, 0.0)
    private var trebleCoeffs = BiquadCoeffs(1.0, 0.0, 0.0, 0.0, 0.0)

    // Компактные примитивные массивы только для АКТИВНЫХ (не плоских) фильтров — в 3–5 раз меньше нагрузки на CPU
    private var activeFilterCount: Int = 0
    private val activeSlotMap = IntArray(12)
    private val activeB0 = DoubleArray(12)
    private val activeB1 = DoubleArray(12)
    private val activeB2 = DoubleArray(12)
    private val activeA1 = DoubleArray(12)
    private val activeA2 = DoubleArray(12)

    // Независимое состояние фильтров Direct Form II Transposed для каждого канала (до 8 каналов)
    private val z1 = Array(12) { DoubleArray(8) }
    private val z2 = Array(12) { DoubleArray(8) }

    // Кольцевой буфер задержки ~0.3 мс для BS2B Crossfeed
    private var crossfeedDelaySamples = 14
    private var delayBufL = FloatArray(64)
    private var delayBufR = FloatArray(64)
    private var delayPos = 0

    private fun publishSnapshotLocked() {
        snapshotVersion++
        publishedSnapshot = DspSnapshot(
            version = snapshotVersion,
            gainsDb = stagedGainsDb.copyOf(),
            freqsHz = stagedFreqsHz.copyOf(),
            qFactors = stagedQFactors.copyOf(),
            parametricMode = stagedParametricMode,
            bassShelfGainDb = stagedBassShelfGainDb,
            trebleShelfGainDb = stagedTrebleShelfGainDb
        )
    }

    fun setEnabled(enabled: Boolean) {
        dspEnabled = enabled
    }

    fun setLimiterEnabled(enabled: Boolean) {
        limiterEnabled = enabled
    }

    fun setCrossfeedEnabled(enabled: Boolean) {
        crossfeedEnabled = enabled
    }

    fun setParametricMode(enabled: Boolean) {
        synchronized(paramLock) {
            if (stagedParametricMode != enabled) {
                stagedParametricMode = enabled
                publishSnapshotLocked()
            }
        }
    }

    fun setPreampDb(db: Float) {
        val clamped = db.coerceIn(-15f, 15f)
        targetPreampLinear = 10.0.pow(clamped / 20.0).toFloat()
    }

    fun setBandGainDb(bandIndex: Int, gainDb: Float) {
        if (bandIndex !in 0..9) return
        synchronized(paramLock) {
            stagedGainsDb[bandIndex] = gainDb.coerceIn(-15f, 15f).toDouble()
            publishSnapshotLocked()
        }
    }

    fun setAllBandsDb(levels: List<Int>) {
        synchronized(paramLock) {
            for (i in 0 until minOf(10, levels.size)) {
                stagedGainsDb[i] = levels[i].coerceIn(-15, 15).toDouble()
            }
            publishSnapshotLocked()
        }
    }

    fun setAllBandsParametric(freqsHz: List<Int>, qFactors: List<Float>) {
        synchronized(paramLock) {
            for (i in 0 until minOf(10, freqsHz.size)) {
                stagedFreqsHz[i] = freqsHz[i].coerceIn(20, 20000).toDouble()
            }
            for (i in 0 until minOf(10, qFactors.size)) {
                stagedQFactors[i] = qFactors[i].coerceIn(0.3f, 10.0f).toDouble()
            }
            publishSnapshotLocked()
        }
    }

    fun setBandFrequencyHz(bandIndex: Int, freqHz: Int) {
        if (bandIndex !in 0..9) return
        synchronized(paramLock) {
            stagedFreqsHz[bandIndex] = freqHz.coerceIn(20, 20000).toDouble()
            publishSnapshotLocked()
        }
    }

    fun setBandQFactor(bandIndex: Int, qFactor: Float) {
        if (bandIndex !in 0..9) return
        synchronized(paramLock) {
            stagedQFactors[bandIndex] = qFactor.coerceIn(0.3f, 10.0f).toDouble()
            publishSnapshotLocked()
        }
    }

    fun setBassShelfFromPercent(percent: Int) {
        val clamped = percent.coerceIn(0, 100)
        synchronized(paramLock) {
            // Насыщенная басовая полка до +10.5 dB на 110 Гц для ощутимого глубокого НЧ-панча
            stagedBassShelfGainDb = (clamped / 100.0) * 10.5
            publishSnapshotLocked()
        }
    }

    fun setTrebleShelfFromPercent(percent: Int) {
        val clamped = percent.coerceIn(0, 100)
        synchronized(paramLock) {
            // 30% = 0 dB (нейтрально), 0% = -3.6 dB, 100% = +7.0 dB на 7.5 кГц
            stagedTrebleShelfGainDb = if (clamped >= 30) {
                ((clamped - 30) / 70.0) * 7.0
            } else {
                ((clamped - 30) / 30.0) * 3.6
            }
            publishSnapshotLocked()
        }
    }

    private fun isIdentityCoeffs(c: BiquadCoeffs): Boolean {
        return c.b0 == 1.0 && c.b1 == 0.0 && c.b2 == 0.0 && c.a1 == 0.0 && c.a2 == 0.0
    }

    private fun updateFilterCoefficientsIfNeeded() {
        val snap = publishedSnapshot
        val sr = sampleRateHz
        if (snap.version == appliedSnapshotVersion && sr == appliedSampleRateHz) return

        var count = 0
        for (i in 0..9) {
            val freq = if (snap.parametricMode) snap.freqsHz[i] else CENTER_FREQUENCIES_HZ[i]
            val q = if (snap.parametricMode) snap.qFactors[i] else 1.41
            val gain = snap.gainsDb[i]
            val c = when {
                snap.parametricMode && i == 0 -> computeLowShelfBiquad(sr, freq, gain, (q / 1.41).coerceIn(0.4, 1.0))
                snap.parametricMode && i == 9 -> computeHighShelfBiquad(sr, freq, gain, (q / 1.41).coerceIn(0.4, 1.0))
                else -> computePeakingBiquad(sr, freq, gain, q)
            }
            eqCoeffs[i] = c
            if (!isIdentityCoeffs(c)) {
                activeSlotMap[count] = i
                activeB0[count] = c.b0
                activeB1[count] = c.b1
                activeB2[count] = c.b2
                activeA1[count] = c.a1
                activeA2[count] = c.a2
                count++
            }
        }
        val bc = computeLowShelfBiquad(sr, 110.0, snap.bassShelfGainDb, 0.78)
        bassCoeffs = bc
        if (!isIdentityCoeffs(bc)) {
            activeSlotMap[count] = 10
            activeB0[count] = bc.b0
            activeB1[count] = bc.b1
            activeB2[count] = bc.b2
            activeA1[count] = bc.a1
            activeA2[count] = bc.a2
            count++
        }
        val tc = computeHighShelfBiquad(sr, 7500.0, snap.trebleShelfGainDb, 0.80)
        trebleCoeffs = tc
        if (!isIdentityCoeffs(tc)) {
            activeSlotMap[count] = 11
            activeB0[count] = tc.b0
            activeB1[count] = tc.b1
            activeB2[count] = tc.b2
            activeA1[count] = tc.a1
            activeA2[count] = tc.a2
            count++
        }
        activeFilterCount = count
        appliedSnapshotVersion = snap.version
        appliedSampleRateHz = sr
    }

    private fun resetFilterStates() {
        for (b in z1.indices) {
            z1[b].fill(0.0)
            z2[b].fill(0.0)
        }
        delayBufL.fill(0f)
        delayBufR.fill(0f)
        delayPos = 0
        smoothedPreampLinear = targetPreampLinear
    }

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        val enc = inputAudioFormat.encoding
        if (enc != C.ENCODING_PCM_16BIT && enc != C.ENCODING_PCM_FLOAT) {
            throw AudioProcessor.UnhandledAudioFormatException(inputAudioFormat)
        }
        sampleRateHz = inputAudioFormat.sampleRate.toDouble().coerceAtLeast(8000.0)
        channels = inputAudioFormat.channelCount.coerceIn(1, 8)
        crossfeedDelaySamples = ((sampleRateHz * 0.0003).toInt()).coerceIn(4, 48)
        if (delayBufL.size <= crossfeedDelaySamples) {
            delayBufL = FloatArray(crossfeedDelaySamples + 16)
            delayBufR = FloatArray(crossfeedDelaySamples + 16)
        }
        appliedSampleRateHz = -1.0
        resetFilterStates()
        return inputAudioFormat
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val remaining = inputBuffer.remaining()
        if (remaining == 0) return

        val outputBuffer = replaceOutputBuffer(remaining)
        outputBuffer.order(ByteOrder.LITTLE_ENDIAN)

        if (!dspEnabled) {
            outputBuffer.put(inputBuffer)
            outputBuffer.flip()
            AudioWaveformBus.publishFromOutputBuffer(outputBuffer, inputAudioFormat.encoding, channels)
            return
        }

        updateFilterCoefficientsIfNeeded()

        val chCount = channels
        val enc = inputAudioFormat.encoding
        val targetGain = targetPreampLinear
        val doLimiter = limiterEnabled
        val doCrossfeed = crossfeedEnabled && chCount == 2

        // Быстрый pass-through без математики: экономит CPU и снижает нагрев при ровном эквалайзере
        if (activeFilterCount == 0 && abs(targetGain - 1.0f) < 1e-4f && abs(smoothedPreampLinear - 1.0f) < 1e-4f && !doCrossfeed) {
            smoothedPreampLinear = 1.0f
            outputBuffer.put(inputBuffer)
            outputBuffer.flip()
            AudioWaveformBus.publishFromOutputBuffer(outputBuffer, enc, chCount)
            return
        }

        // Плавное сглаживание преампа (~5 мс) исключает щелчки при быстром вращении ручки
        val gainAlpha = (1.0f / (sampleRateHz.toFloat() * 0.005f).coerceAtLeast(16f)).coerceIn(0.001f, 0.25f)

        if (enc == C.ENCODING_PCM_FLOAT) {
            val frameBytes = chCount * 4
            val frames = remaining / frameBytes
            for (f in 0 until frames) {
                smoothedPreampLinear += (targetGain - smoothedPreampLinear) * gainAlpha
                val gain = smoothedPreampLinear
                if (doCrossfeed) {
                    val lIn = processSingleSample(inputBuffer.float * gain, 0)
                    val rIn = processSingleSample(inputBuffer.float * gain, 1)
                    val readIdx = (delayPos - crossfeedDelaySamples + delayBufL.size) % delayBufL.size
                    val delayedR = delayBufR[readIdx]
                    val delayedL = delayBufL[readIdx]
                    delayBufL[delayPos] = lIn
                    delayBufR[delayPos] = rIn
                    delayPos = (delayPos + 1) % delayBufL.size
                    val lOut = lIn * 0.85f + delayedR * 0.15f
                    val rOut = rIn * 0.85f + delayedL * 0.15f
                    outputBuffer.putFloat(if (doLimiter) softLimit(lOut) else lOut.coerceIn(-1f, 1f))
                    outputBuffer.putFloat(if (doLimiter) softLimit(rOut) else rOut.coerceIn(-1f, 1f))
                } else {
                    for (ch in 0 until chCount) {
                        val processed = processSingleSample(inputBuffer.float * gain, ch)
                        val out = if (doLimiter) softLimit(processed) else processed.coerceIn(-1f, 1f)
                        outputBuffer.putFloat(out)
                    }
                }
            }
        } else {
            val frameBytes = chCount * 2
            val frames = remaining / frameBytes
            for (f in 0 until frames) {
                smoothedPreampLinear += (targetGain - smoothedPreampLinear) * gainAlpha
                val gain = smoothedPreampLinear
                if (doCrossfeed) {
                    val lIn = processSingleSample((inputBuffer.short / 32768.0f) * gain, 0)
                    val rIn = processSingleSample((inputBuffer.short / 32768.0f) * gain, 1)
                    val readIdx = (delayPos - crossfeedDelaySamples + delayBufL.size) % delayBufL.size
                    val delayedR = delayBufR[readIdx]
                    val delayedL = delayBufL[readIdx]
                    delayBufL[delayPos] = lIn
                    delayBufR[delayPos] = rIn
                    delayPos = (delayPos + 1) % delayBufL.size
                    val lOut = lIn * 0.85f + delayedR * 0.15f
                    val rOut = rIn * 0.85f + delayedL * 0.15f
                    val lFinal = if (doLimiter) softLimit(lOut) else lOut.coerceIn(-1f, 1f)
                    val rFinal = if (doLimiter) softLimit(rOut) else rOut.coerceIn(-1f, 1f)
                    outputBuffer.putShort((lFinal * 32767.0f).toInt().coerceIn(-32768, 32767).toShort())
                    outputBuffer.putShort((rFinal * 32767.0f).toInt().coerceIn(-32768, 32767).toShort())
                } else {
                    for (ch in 0 until chCount) {
                        val sampleF = (inputBuffer.short / 32768.0f) * gain
                        val processed = processSingleSample(sampleF, ch)
                        val outF = if (doLimiter) softLimit(processed) else processed.coerceIn(-1f, 1f)
                        outputBuffer.putShort((outF * 32767.0f).toInt().coerceIn(-32768, 32767).toShort())
                    }
                }
            }
        }

        // Дописываем остаточные байты (если есть) и фиксируем буфер
        while (inputBuffer.hasRemaining()) {
            outputBuffer.put(inputBuffer.get())
        }
        outputBuffer.flip()
        AudioWaveformBus.publishFromOutputBuffer(outputBuffer, enc, chCount)
    }

    private fun processSingleSample(input: Float, ch: Int): Float {
        val count = activeFilterCount
        if (count == 0) return input
        var x = input.toDouble()
        if (!x.isFinite()) return 0f
        for (k in 0 until count) {
            val slot = activeSlotMap[k]
            val z1Arr = z1[slot]
            val z2Arr = z2[slot]
            val y = activeB0[k] * x + z1Arr[ch]
            if (!y.isFinite()) {
                z1Arr[ch] = 0.0
                z2Arr[ch] = 0.0
                return input
            }
            z1Arr[ch] = activeB1[k] * x - activeA1[k] * y + z2Arr[ch]
            z2Arr[ch] = activeB2[k] * x - activeA2[k] * y
            x = y
        }
        return x.toFloat()
    }

    override fun onFlush() {
        resetFilterStates()
        AudioWaveformBus.clear()
    }

    override fun onReset() {
        resetFilterStates()
        AudioWaveformBus.clear()
    }
}
