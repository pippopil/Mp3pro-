package com.tohsoft.music.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.sin

class AudioWaveformAnalyzerTest {

    @Test
    fun extractBarsFromPcm16_producesZeroForSilenceAndActiveAmplitudesForSineWave() {
        val frames = 960
        val channels = 2
        val silenceBuf = ByteBuffer.allocate(frames * channels * 2).order(ByteOrder.LITTLE_ENDIAN)
        val bars = FloatArray(AudioWaveformAnalyzer.BAR_COUNT)

        val silenceEnergy = AudioWaveformAnalyzer.extractBarsFromPcm16(
            buffer = silenceBuf,
            startPos = 0,
            byteLength = silenceBuf.capacity(),
            channels = channels,
            outBars = bars
        )
        assertEquals(0f, silenceEnergy, 0.0001f)
        assertTrue(bars.all { it == 0f })

        // Fill with a loud 440Hz stereo sine wave
        val toneBuf = ByteBuffer.allocate(frames * channels * 2).order(ByteOrder.LITTLE_ENDIAN)
        for (f in 0 until frames) {
            val s = (sin(2.0 * PI * 440.0 * f / 44100.0) * 24000.0).toInt().toShort()
            toneBuf.putShort(s)
            toneBuf.putShort(s)
        }
        toneBuf.flip()
        val posBefore = toneBuf.position()
        val limitBefore = toneBuf.limit()

        val toneEnergy = AudioWaveformAnalyzer.extractBarsFromPcm16(
            buffer = toneBuf,
            startPos = posBefore,
            byteLength = toneBuf.remaining(),
            channels = channels,
            outBars = bars
        )

        // Must not mutate ByteBuffer cursors
        assertEquals(posBefore, toneBuf.position())
        assertEquals(limitBefore, toneBuf.limit())
        assertTrue("Expected audible tone energy > 0.3, got $toneEnergy", toneEnergy > 0.3f)
        assertTrue("All bars should be normalized in 0..1", bars.all { it in 0f..1f })
        assertTrue("Majority of bars should show active waveform signal", bars.count { it > 0.2f } > bars.size / 2)
    }

    @Test
    fun extractBarsFromPcmFloat_handlesFloatSamplesAndNonFiniteValuesSafely() {
        val frames = 480
        val channels = 2
        val buf = ByteBuffer.allocate(frames * channels * 4).order(ByteOrder.LITTLE_ENDIAN)
        for (f in 0 until frames) {
            val v = if (f == 0) Float.NaN else (sin(2.0 * PI * 220.0 * f / 44100.0) * 0.7).toFloat()
            buf.putFloat(v)
            buf.putFloat(v)
        }
        buf.flip()
        val bars = FloatArray(AudioWaveformAnalyzer.BAR_COUNT)

        val energy = AudioWaveformAnalyzer.extractBarsFromPcmFloat(
            buffer = buf,
            startPos = 0,
            byteLength = buf.remaining(),
            channels = channels,
            outBars = bars
        )

        assertTrue(energy in 0.2f..1f)
        assertTrue(bars.all { it.isFinite() && it in 0f..1f })
    }

    @Test
    fun smoothBars_andUpdatePeakCaps_followAttackDecayAndGravity() {
        val prev = floatArrayOf(0.0f, 1.0f)
        val target = floatArrayOf(1.0f, 0.0f)
        val out = FloatArray(2)

        AudioWaveformAnalyzer.smoothBars(prev, target, out, attack = 0.5f, decay = 0.2f)
        assertEquals(0.5f, out[0], 0.0001f)
        assertEquals(0.8f, out[1], 0.0001f)

        val peaks = floatArrayOf(0.2f, 0.9f)
        AudioWaveformAnalyzer.updatePeakCaps(bars = out, peaks = peaks, gravityStep = 0.05f)
        assertEquals(0.5f, peaks[0], 0.0001f)
        assertEquals(0.85f, peaks[1], 0.0001f)
    }
}
