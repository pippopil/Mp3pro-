package com.tohsoft.music.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.tohsoft.music.audio.AudioWaveformAnalyzer
import com.tohsoft.music.audio.AudioWaveformBus
import kotlin.math.PI
import kotlin.math.sin

enum class WaveformVisualizerMode(val label: String, val icon: String) {
    MIRRORED_WAVE("Волна", "🌊"),
    OSCILLOSCOPE("Осциллограф", "〰️"),
    SPECTRUM_BARS("Спектр", "📊");

    fun next(): WaveformVisualizerMode {
        val all = values()
        return all[(ordinal + 1) % all.size]
    }
}

/**
 * Real-time PCM audio waveform visualizer rendered inside the main playback screen.
 * Driven directly by [AudioWaveformBus] from [com.tohsoft.music.audio.AudiophileDSPProcessor]
 * at display VSync while active, with automatic battery-saving pause when screen stops or playback pauses.
 */
@Composable
fun AudioWaveformVisualizer(
    isPlaying: Boolean,
    progressFraction: Float = 0f,
    height: Dp = 50.dp,
    modifier: Modifier = Modifier
) {
    val lifecycleOwner = LocalLifecycleOwner.current
    var isScreenResumed by remember { mutableStateOf(true) }
    var mode by remember { mutableStateOf(WaveformVisualizerMode.MIRRORED_WAVE) }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> isScreenResumed = true
                Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP -> isScreenResumed = false
                else -> {}
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            AudioWaveformBus.isVisualizationObserved = false
        }
    }

    LaunchedEffect(isPlaying, isScreenResumed) {
        AudioWaveformBus.isVisualizationObserved = isPlaying && isScreenResumed
    }

    val rawBars = remember { FloatArray(AudioWaveformAnalyzer.BAR_COUNT) }
    val displayBars = remember { FloatArray(AudioWaveformAnalyzer.BAR_COUNT) }
    val peakCaps = remember { FloatArray(AudioWaveformAnalyzer.BAR_COUNT) }
    var frameTick by remember { mutableLongStateOf(0L) }
    var phaseRadians by remember { mutableFloatStateOf(0f) }

    // VSync animation loop: runs at 60 FPS while playing, smoothly decays to rest when paused
    LaunchedEffect(isPlaying, isScreenResumed) {
        if (!isScreenResumed) return@LaunchedEffect
        var lastFrameNanos = 0L
        while (true) {
            withFrameNanos { frameNanos ->
                val dtSec = if (lastFrameNanos == 0L) {
                    0.016f
                } else {
                    ((frameNanos - lastFrameNanos) / 1_000_000_000f).coerceIn(0.004f, 0.05f)
                }
                lastFrameNanos = frameNanos

                if (isPlaying) {
                    val energy = AudioWaveformBus.readSnapshot(rawBars)
                    phaseRadians = (phaseRadians + dtSec * (3.2f + energy * 4.5f)) % (2f * PI.toFloat())
                    AudioWaveformAnalyzer.smoothBars(
                        previous = displayBars,
                        target = rawBars,
                        out = displayBars,
                        attack = 0.52f,
                        decay = 0.16f
                    )
                    AudioWaveformAnalyzer.updatePeakCaps(
                        bars = displayBars,
                        peaks = peakCaps,
                        gravityStep = dtSec * 0.85f
                    )
                } else {
                    rawBars.fill(0f)
                    AudioWaveformAnalyzer.smoothBars(
                        previous = displayBars,
                        target = rawBars,
                        out = displayBars,
                        attack = 0.25f,
                        decay = 0.14f
                    )
                    AudioWaveformAnalyzer.updatePeakCaps(
                        bars = displayBars,
                        peaks = peakCaps,
                        gravityStep = dtSec * 1.1f
                    )
                }
                frameTick = frameNanos
            }

            if (!isPlaying) {
                var maxResidual = 0f
                for (i in displayBars.indices) {
                    if (displayBars[i] > maxResidual) maxResidual = displayBars[i]
                    if (peakCaps[i] > maxResidual) maxResidual = peakCaps[i]
                }
                if (maxResidual < 0.008f) {
                    displayBars.fill(0f)
                    peakCaps.fill(0f)
                    frameTick++
                    break
                }
            }
        }
    }

    val playedBrush = remember {
        Brush.horizontalGradient(
            listOf(Color(0xFF00C996), Color(0xFF22D3EE), Color(0xFF38BDF8))
        )
    }
    val unplayedBrush = remember {
        Brush.horizontalGradient(
            listOf(Color(0x6600C996), Color(0x6638BDF8))
        )
    }
    val glowBrush = remember {
        Brush.horizontalGradient(
            listOf(Color(0x3300C996), Color(0x3338BDF8), Color(0x33A855F7))
        )
    }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = Color(0x440B1226),
        border = BorderStroke(0.75.dp, Color(0x3338BDF8)),
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .clip(RoundedCornerShape(14.dp))
            .clickable { mode = mode.next() }
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            Canvas(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 10.dp, vertical = 6.dp)
            ) {
                // Read state tick to trigger Canvas redraw in draw phase only (zero recomposition overhead)
                val _tick = frameTick
                val w = size.width
                val h = size.height
                if (w <= 0f || h <= 0f) return@Canvas

                val count = displayBars.size
                val clampedProgress = progressFraction.coerceIn(0f, 1f)
                val playedX = w * clampedProgress
                val centerY = h * 0.5f

                when (mode) {
                    WaveformVisualizerMode.MIRRORED_WAVE -> {
                        // Subtle horizon baseline
                        drawLine(
                            color = Color(0x2838BDF8),
                            start = Offset(0f, centerY),
                            end = Offset(w, centerY),
                            strokeWidth = 1.dp.toPx()
                        )

                        val slotW = w / count
                        val barW = (slotW * 0.58f).coerceAtLeast(2.dp.toPx())
                        val maxHalfH = (h * 0.48f).coerceAtLeast(2f)
                        val minHalfH = 1.5.dp.toPx()

                        for (i in 0 until count) {
                            val amp = displayBars[i]
                            val xCenter = (i + 0.5f) * slotW
                            val halfH = (minHalfH + amp * (maxHalfH - minHalfH)).coerceAtMost(maxHalfH)
                            val isPlayed = xCenter <= playedX || clampedProgress <= 0f

                            // Soft glow halo on loud peaks
                            if (amp > 0.35f) {
                                drawRoundRect(
                                    brush = glowBrush,
                                    topLeft = Offset(xCenter - barW * 0.85f, centerY - halfH * 1.08f),
                                    size = Size(barW * 1.7f, halfH * 2.16f),
                                    cornerRadius = CornerRadius(barW, barW)
                                )
                            }

                            drawRoundRect(
                                brush = if (isPlayed) playedBrush else unplayedBrush,
                                topLeft = Offset(xCenter - barW / 2f, centerY - halfH),
                                size = Size(barW, halfH * 2f),
                                cornerRadius = CornerRadius(barW / 2f, barW / 2f)
                            )
                        }
                    }

                    WaveformVisualizerMode.OSCILLOSCOPE -> {
                        drawLine(
                            color = Color(0x22FFFFFF),
                            start = Offset(0f, centerY),
                            end = Offset(w, centerY),
                            strokeWidth = 0.8.dp.toPx()
                        )

                        val stepX = w / (count - 1).coerceAtLeast(1)
                        val maxAmpY = h * 0.46f
                        val upperPath = Path()
                        val fillPath = Path()

                        for (i in 0 until count) {
                            val x = i * stepX
                            val env = displayBars[i]
                            val sign = sin(phaseRadians + i * 0.65f)
                            val y = centerY - (env * sign * maxAmpY)
                            if (i == 0) {
                                upperPath.moveTo(x, y)
                                fillPath.moveTo(x, centerY)
                                fillPath.lineTo(x, y)
                            } else {
                                val prevX = (i - 1) * stepX
                                val prevEnv = displayBars[i - 1]
                                val prevSign = sin(phaseRadians + (i - 1) * 0.65f)
                                val prevY = centerY - (prevEnv * prevSign * maxAmpY)
                                val ctrlX = (prevX + x) * 0.5f
                                upperPath.cubicTo(ctrlX, prevY, ctrlX, y, x, y)
                                fillPath.cubicTo(ctrlX, prevY, ctrlX, y, x, y)
                            }
                        }
                        fillPath.lineTo(w, centerY)
                        fillPath.close()

                        drawPath(
                            path = fillPath,
                            brush = Brush.verticalGradient(
                                listOf(Color(0x4400C996), Color(0x1138BDF8), Color(0x44A855F7))
                            )
                        )
                        drawPath(
                            path = upperPath,
                            brush = playedBrush,
                            style = Stroke(
                                width = 2.2.dp.toPx(),
                                cap = StrokeCap.Round,
                                join = StrokeJoin.Round
                            )
                        )
                    }

                    WaveformVisualizerMode.SPECTRUM_BARS -> {
                        val slotW = w / count
                        val barW = (slotW * 0.62f).coerceAtLeast(2.dp.toPx())
                        val maxBarH = (h - 4.dp.toPx()).coerceAtLeast(4f)
                        val minBarH = 2.dp.toPx()
                        val capH = 2.dp.toPx()

                        for (i in 0 until count) {
                            val amp = displayBars[i]
                            val peak = peakCaps[i]
                            val xLeft = i * slotW + (slotW - barW) * 0.5f
                            val barH = (minBarH + amp * (maxBarH - minBarH)).coerceAtMost(maxBarH)
                            val isPlayed = (xLeft + barW * 0.5f) <= playedX || clampedProgress <= 0f

                            drawRoundRect(
                                brush = if (isPlayed) playedBrush else unplayedBrush,
                                topLeft = Offset(xLeft, h - barH),
                                size = Size(barW, barH),
                                cornerRadius = CornerRadius(barW / 2f, barW / 2f)
                            )

                            if (peak > 0.04f) {
                                val peakY = (h - (minBarH + peak * (maxBarH - minBarH)) - capH - 1.dp.toPx())
                                    .coerceAtLeast(0f)
                                drawRoundRect(
                                    color = Color(0xFFE0F2FE),
                                    topLeft = Offset(xLeft, peakY),
                                    size = Size(barW, capH),
                                    cornerRadius = CornerRadius(capH / 2f, capH / 2f)
                                )
                            }
                        }
                    }
                }
            }

            // Tiny non-intrusive mode pill in top-right corner (tap visualizer to cycle style)
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 3.dp, end = 6.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(Color(0x66040711))
                    .padding(horizontal = 5.dp, vertical = 1.dp)
            ) {
                Text(
                    text = "${mode.icon} ${mode.label}",
                    color = Color(0xAA94A3B8),
                    fontSize = 8.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
}
