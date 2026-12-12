package com.tohsoft.music.audio

import androidx.media3.common.C
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Pure PCM-to-waveform amplitude extraction and smoothing utilities.
 * Keeps all signal math free of Android runtime state for JVM unit testing.
 */
object AudioWaveformAnalyzer {
    const val BAR_COUNT = 48

    /**
     * Extracts [outBars].size normalized amplitude bars (0f..1f) from little-endian 16-bit PCM.
     * Does not mutate [buffer]'s position or limit. Returns overall RMS energy (0f..1f).
     */
    fun extractBarsFromPcm16(
        buffer: ByteBuffer,
        startPos: Int,
        byteLength: Int,
        channels: Int,
        outBars: FloatArray
    ): Float {
        if (outBars.isEmpty()) return 0f
        val safeChannels = channels.coerceAtLeast(1)
        val frameBytes = safeChannels * 2
        val totalFrames = byteLength / frameBytes
        if (totalFrames <= 0) {
            outBars.fill(0f)
            return 0f
        }

        val barCount = outBars.size
        var globalSqSum = 0.0
        var globalCount = 0

        for (b in 0 until barCount) {
            val frameStart = (b * totalFrames) / barCount
            val frameEnd = (((b + 1) * totalFrames) / barCount).coerceAtLeast(frameStart + 1).coerceAtMost(totalFrames)
            val span = (frameEnd - frameStart).coerceAtLeast(1)
            val stride = (span / 16).coerceAtLeast(1)

            var bucketSqSum = 0.0
            var bucketPeak = 0f
            var samplesRead = 0

            var f = frameStart
            while (f < frameEnd) {
                val offset = startPos + f * frameBytes
                if (offset + 1 < startPos + byteLength) {
                    val sampleL = readLittleEndianShort(buffer, offset) / 32768f
                    val mono = if (safeChannels >= 2 && offset + 3 < startPos + byteLength) {
                        val sampleR = readLittleEndianShort(buffer, offset + 2) / 32768f
                        (sampleL + sampleR) * 0.5f
                    } else {
                        sampleL
                    }
                    val absVal = abs(mono)
                    if (absVal > bucketPeak) bucketPeak = absVal
                    bucketSqSum += (mono * mono).toDouble()
                    globalSqSum += (mono * mono).toDouble()
                    samplesRead++
                    globalCount++
                }
                f += stride
            }

            if (samplesRead > 0) {
                val rms = sqrt(bucketSqSum / samplesRead).toFloat()
                val blended = rms * 0.65f + bucketPeak * 0.35f
                outBars[b] = perceptualScale(blended)
            } else {
                outBars[b] = 0f
            }
        }

        val globalRms = if (globalCount > 0) sqrt(globalSqSum / globalCount).toFloat() else 0f
        return perceptualScale(globalRms)
    }

    /**
     * Extracts [outBars].size normalized amplitude bars (0f..1f) from little-endian 32-bit float PCM.
     * Does not mutate [buffer]'s position or limit. Returns overall RMS energy (0f..1f).
     */
    fun extractBarsFromPcmFloat(
        buffer: ByteBuffer,
        startPos: Int,
        byteLength: Int,
        channels: Int,
        outBars: FloatArray
    ): Float {
        if (outBars.isEmpty()) return 0f
        val safeChannels = channels.coerceAtLeast(1)
        val frameBytes = safeChannels * 4
        val totalFrames = byteLength / frameBytes
        if (totalFrames <= 0) {
            outBars.fill(0f)
            return 0f
        }

        val barCount = outBars.size
        var globalSqSum = 0.0
        var globalCount = 0
        val dup = buffer.duplicate().order(ByteOrder.LITTLE_ENDIAN)

        for (b in 0 until barCount) {
            val frameStart = (b * totalFrames) / barCount
            val frameEnd = (((b + 1) * totalFrames) / barCount).coerceAtLeast(frameStart + 1).coerceAtMost(totalFrames)
            val span = (frameEnd - frameStart).coerceAtLeast(1)
            val stride = (span / 16).coerceAtLeast(1)

            var bucketSqSum = 0.0
            var bucketPeak = 0f
            var samplesRead = 0

            var f = frameStart
            while (f < frameEnd) {
                val offset = startPos + f * frameBytes
                if (offset + 3 < startPos + byteLength) {
                    val sampleL = dup.getFloat(offset).takeIf { it.isFinite() }?.coerceIn(-1f, 1f) ?: 0f
                    val mono = if (safeChannels >= 2 && offset + 7 < startPos + byteLength) {
                        val sampleR = dup.getFloat(offset + 4).takeIf { it.isFinite() }?.coerceIn(-1f, 1f) ?: 0f
                        (sampleL + sampleR) * 0.5f
                    } else {
                        sampleL
                    }
                    val absVal = abs(mono)
                    if (absVal > bucketPeak) bucketPeak = absVal
                    bucketSqSum += (mono * mono).toDouble()
                    globalSqSum += (mono * mono).toDouble()
                    samplesRead++
                    globalCount++
                }
                f += stride
            }

            if (samplesRead > 0) {
                val rms = sqrt(bucketSqSum / samplesRead).toFloat()
                val blended = rms * 0.65f + bucketPeak * 0.35f
                outBars[b] = perceptualScale(blended)
            } else {
                outBars[b] = 0f
            }
        }

        val globalRms = if (globalCount > 0) sqrt(globalSqSum / globalCount).toFloat() else 0f
        return perceptualScale(globalRms)
    }

    /**
     * Applies fast attack / smooth decay envelope smoothing between frames.
     */
    fun smoothBars(
        previous: FloatArray,
        target: FloatArray,
        out: FloatArray,
        attack: Float = 0.55f,
        decay: Float = 0.18f
    ) {
        val len = minOf(previous.size, target.size, out.size)
        for (i in 0 until len) {
            val prev = previous[i].coerceIn(0f, 1f)
            val tgt = target[i].coerceIn(0f, 1f)
            val alpha = if (tgt >= prev) attack else decay
            out[i] = (prev + (tgt - prev) * alpha).coerceIn(0f, 1f)
        }
    }

    /**
     * Updates falling peak-hold caps for spectrum bar visualization.
     */
    fun updatePeakCaps(bars: FloatArray, peaks: FloatArray, gravityStep: Float = 0.025f) {
        val len = minOf(bars.size, peaks.size)
        for (i in 0 until len) {
            val current = bars[i].coerceIn(0f, 1f)
            val decayed = (peaks[i] - gravityStep).coerceAtLeast(0f)
            peaks[i] = if (current > decayed) current else decayed
        }
    }

    private fun perceptualScale(linearAmp: Float): Float {
        val clamped = linearAmp.coerceIn(0f, 1f)
        if (clamped < 0.004f) return 0f
        return (sqrt(clamped) * 1.28f).coerceIn(0f, 1f)
    }

    private fun readLittleEndianShort(buffer: ByteBuffer, offset: Int): Short {
        val lo = buffer.get(offset).toInt() and 0xFF
        val hi = buffer.get(offset + 1).toInt()
        return ((hi shl 8) or lo).toShort()
    }
}

/**
 * Lock-free real-time audio waveform bus fed directly by [AudiophileDSPProcessor].
 * Requires zero RECORD_AUDIO permissions and zero system AudioSession Visualizer bindings,
 * making it 100% conflict-free on Android 5.1–9.0 Car Head Units and modern phones alike.
 */
object AudioWaveformBus {
    @Volatile
    var isVisualizationObserved: Boolean = false

    private val scratchAudioBars = FloatArray(AudioWaveformAnalyzer.BAR_COUNT)
    private val publishedBars = FloatArray(AudioWaveformAnalyzer.BAR_COUNT)

    @Volatile
    private var publishedEnergy: Float = 0f

    @Volatile
    private var lastPublishTimeMs: Long = 0L

    fun publishFromOutputBuffer(outputBuffer: ByteBuffer, encoding: Int, channels: Int) {
        if (!isVisualizationObserved) return
        val startPos = outputBuffer.position()
        val byteLen = outputBuffer.remaining()
        if (byteLen <= 0) return

        val energy = when (encoding) {
            C.ENCODING_PCM_FLOAT -> AudioWaveformAnalyzer.extractBarsFromPcmFloat(
                buffer = outputBuffer,
                startPos = startPos,
                byteLength = byteLen,
                channels = channels,
                outBars = scratchAudioBars
            )
            C.ENCODING_PCM_16BIT -> AudioWaveformAnalyzer.extractBarsFromPcm16(
                buffer = outputBuffer,
                startPos = startPos,
                byteLength = byteLen,
                channels = channels,
                outBars = scratchAudioBars
            )
            else -> return
        }

        // Copy into shared buffer (primitive writes are tear-safe for visualization)
        System.arraycopy(scratchAudioBars, 0, publishedBars, 0, publishedBars.size)
        publishedEnergy = energy
        lastPublishTimeMs = System.currentTimeMillis()
    }

    /**
     * Copies the latest captured waveform bars into [dst] and returns overall energy (0f..1f).
     * Automatically fades to zero if audio packets stopped arriving (> 300 ms stale).
     */
    fun readSnapshot(dst: FloatArray): Float {
        val ageMs = System.currentTimeMillis() - lastPublishTimeMs
        if (ageMs > 300L) {
            dst.fill(0f)
            return 0f
        }
        val count = minOf(dst.size, publishedBars.size)
        System.arraycopy(publishedBars, 0, dst, 0, count)
        return publishedEnergy
    }

    fun clear() {
        publishedBars.fill(0f)
        publishedEnergy = 0f
        lastPublishTimeMs = 0L
    }
}
