package com.tohsoft.music.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.tohsoft.music.audio.AudioWaveformAnalyzer
import com.tohsoft.music.audio.AudioWaveformBus
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

enum class CarVisualizerMode(val label: String) {
    MIX("Микс"),
    SPECTRUM("Спектр"),
    WAVES("Волны"),
    PULSE("Пульс");

    fun next(): CarVisualizerMode {
        val all = values()
        return all[(ordinal + 1) % all.size]
    }
}

private data class VisualizerParticle(
    val baseX: Float,
    val phase: Float,
    val speed: Float,
    val radiusDp: Float,
    val colorIndex: Int
)

/**
 * Full-stage multi-effect real-time PCM visualizer used in both Standard and Car Head Unit editions.
 * Replaces the cover art section with layered glowing effects:
 * - ambient pulsing aura
 * - concentric bass shockwave rings
 * - 360-degree radial spectrum burst
 * - multi-ribbon harmonic wave curves
 * - mirrored full-width equalizer bars with gravity peak caps
 * - energy-reactive drifting luminous particles
 */
@Composable
fun CarAudioVisualizerStage(
    isPlaying: Boolean,
    progressFraction: Float,
    mode: CarVisualizerMode,
    onModeChange: (CarVisualizerMode) -> Unit,
    modifier: Modifier = Modifier
) {
    val lifecycleOwner = LocalLifecycleOwner.current
    var isScreenResumed by remember { mutableStateOf(true) }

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
    var slowDrift by remember { mutableFloatStateOf(0f) }
    var smoothedEnergy by remember { mutableFloatStateOf(0f) }
    var smoothedBass by remember { mutableFloatStateOf(0f) }

    val particles = remember {
        List(24) { idx ->
            val seed = (idx * 37 + 13) % 100
            VisualizerParticle(
                baseX = (seed / 100f).coerceIn(0.05f, 0.95f),
                phase = (idx * 0.43f) % 1f,
                speed = 0.08f + ((idx * 19) % 10) * 0.015f,
                radiusDp = 1.6f + (idx % 4) * 0.9f,
                colorIndex = idx % 3
            )
        }
    }

    // 60 FPS VSync animation loop with subtle idle breathing while paused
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
                    var bassSum = 0f
                    val bassBins = 8.coerceAtMost(rawBars.size)
                    for (i in 0 until bassBins) bassSum += rawBars[i]
                    val bassTarget = if (bassBins > 0) bassSum / bassBins else 0f

                    // Gentle synthetic pulse floor when audio bus is silent (e.g. cold stream buffer)
                    val pulseFloor = if (energy < 0.01f) {
                        for (i in rawBars.indices) {
                            val norm = i.toFloat() / rawBars.size.coerceAtLeast(1)
                            val wave = 0.5f + 0.5f * sin(phaseRadians * 1.4f + i * 0.38f)
                            val envelope = 0.35f + 0.65f * sin(norm * PI.toFloat())
                            rawBars[i] = (wave * envelope * 0.34f).coerceIn(0.04f, 0.45f)
                        }
                        0.28f
                    } else {
                        energy
                    }

                    smoothedEnergy += (pulseFloor - smoothedEnergy) * 0.22f
                    smoothedBass += (bassTarget.coerceAtLeast(pulseFloor * 0.6f) - smoothedBass) * 0.28f
                    phaseRadians = (phaseRadians + dtSec * (2.6f + smoothedEnergy * 5.2f)) % (20f * PI.toFloat())
                    slowDrift = (slowDrift + dtSec * (0.65f + smoothedEnergy * 1.4f)) % 1000f

                    AudioWaveformAnalyzer.smoothBars(
                        previous = displayBars,
                        target = rawBars,
                        out = displayBars,
                        attack = 0.56f,
                        decay = 0.16f
                    )
                    AudioWaveformAnalyzer.updatePeakCaps(
                        bars = displayBars,
                        peaks = peakCaps,
                        gravityStep = dtSec * 0.72f
                    )
                } else {
                    rawBars.fill(0f)
                    smoothedEnergy += (0f - smoothedEnergy) * 0.08f
                    smoothedBass += (0f - smoothedBass) * 0.08f
                    phaseRadians = (phaseRadians + dtSec * 0.8f) % (20f * PI.toFloat())
                    slowDrift = (slowDrift + dtSec * 0.18f) % 1000f
                    AudioWaveformAnalyzer.smoothBars(
                        previous = displayBars,
                        target = rawBars,
                        out = displayBars,
                        attack = 0.22f,
                        decay = 0.12f
                    )
                    AudioWaveformAnalyzer.updatePeakCaps(
                        bars = displayBars,
                        peaks = peakCaps,
                        gravityStep = dtSec * 0.9f
                    )
                }
                frameTick = frameNanos
            }
        }
    }

    val barGradient = remember {
        Brush.horizontalGradient(
            listOf(Color(0xFF00D4A0), Color(0xFF22D3EE), Color(0xFF38BDF8), Color(0xFFA855F7))
        )
    }
    val waveGradientPrimary = remember {
        Brush.horizontalGradient(
            listOf(Color(0xFF00E5B0), Color(0xFF22D3EE), Color(0xFF60A5FA), Color(0xFFC084FC))
        )
    }
    val waveGradientSecondary = remember {
        Brush.horizontalGradient(
            listOf(Color(0xAA38BDF8), Color(0xAAA855F7), Color(0xAA00D4A0))
        )
    }
    val particleColors = remember {
        listOf(Color(0xFF00E5B0), Color(0xFF38BDF8), Color(0xFFC084FC))
    }

    Surface(
        shape = RoundedCornerShape(24.dp),
        color = Color(0x8A081022),
        border = BorderStroke(1.dp, Color(0x3838BDF8)),
        modifier = modifier
            .fillMaxSize()
            .clip(RoundedCornerShape(24.dp))
            .clickable { onModeChange(mode.next()) }
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            Canvas(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 10.dp, vertical = 10.dp)
            ) {
                val _tick = frameTick
                val w = size.width
                val h = size.height
                if (w <= 0f || h <= 0f) return@Canvas

                val centerX = w * 0.5f
                val centerY = h * 0.48f
                val minSide = min(w, h)
                val count = displayBars.size
                val energy = smoothedEnergy.coerceIn(0f, 1f)
                val bass = smoothedBass.coerceIn(0f, 1f)

                val drawAuraAndParticles = mode == CarVisualizerMode.MIX || mode == CarVisualizerMode.WAVES || mode == CarVisualizerMode.PULSE
                val drawRadialBurst = mode == CarVisualizerMode.MIX || mode == CarVisualizerMode.PULSE
                val drawWaveRibbons = mode == CarVisualizerMode.MIX || mode == CarVisualizerMode.WAVES
                val drawMirroredBars = mode == CarVisualizerMode.MIX || mode == CarVisualizerMode.SPECTRUM

                // 1. Ambient pulsing radial aura behind all effects
                if (drawAuraAndParticles) {
                    val auraRadius = minSide * (0.44f + bass * 0.24f)
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                Color(0xFF00D4A0).copy(alpha = 0.22f + bass * 0.22f),
                                Color(0xFF38BDF8).copy(alpha = 0.14f + energy * 0.16f),
                                Color(0xFFA855F7).copy(alpha = 0.08f + bass * 0.10f),
                                Color.Transparent
                            ),
                            center = Offset(centerX, centerY),
                            radius = auraRadius
                        ),
                        radius = auraRadius,
                        center = Offset(centerX, centerY)
                    )
                }

                // 2. Floating energy-reactive particles
                if (drawAuraAndParticles) {
                    for (p in particles) {
                        val life = (p.phase + slowDrift * p.speed) % 1f
                        val py = h * (1.02f - life * 1.06f)
                        val px = w * p.baseX + sin(phaseRadians * 0.7f + p.phase * 12f) * 14.dp.toPx()
                        val alpha = (sin(life * PI.toFloat()).coerceAtLeast(0f)) * (0.28f + energy * 0.55f)
                        val r = p.radiusDp.dp.toPx() * (0.8f + bass * 0.7f)
                        drawCircle(
                            color = particleColors[p.colorIndex].copy(alpha = alpha),
                            radius = r,
                            center = Offset(px, py)
                        )
                    }
                }

                // 3. Concentric shockwave rings + 360-degree radial spectrum burst
                if (drawRadialBurst) {
                    val baseRingR = minSide * (if (mode == CarVisualizerMode.PULSE) 0.23f else 0.19f)
                    for (ringIdx in 0..2) {
                        val wavePhase = (slowDrift * 0.55f + ringIdx * 0.33f) % 1f
                        val ringR = baseRingR + wavePhase * minSide * (0.22f + bass * 0.18f)
                        val ringAlpha = (1f - wavePhase) * (0.14f + bass * 0.36f)
                        drawCircle(
                            color = if (ringIdx % 2 == 0) {
                                Color(0xFF00E5B0).copy(alpha = ringAlpha)
                            } else {
                                Color(0xFF38BDF8).copy(alpha = ringAlpha)
                            },
                            radius = ringR,
                            center = Offset(centerX, centerY),
                            style = Stroke(width = (1.6f + bass * 1.4f).dp.toPx())
                        )
                    }

                    // Core glowing ring
                    val coreR = baseRingR * (0.94f + bass * 0.18f)
                    drawCircle(
                        brush = Brush.sweepGradient(
                            colors = listOf(
                                Color(0xFF00E5B0),
                                Color(0xFF22D3EE),
                                Color(0xFF38BDF8),
                                Color(0xFFA855F7),
                                Color(0xFF00E5B0)
                            ),
                            center = Offset(centerX, centerY)
                        ),
                        radius = coreR,
                        center = Offset(centerX, centerY),
                        style = Stroke(width = (2.6f + bass * 2.2f).dp.toPx())
                    )

                    // Radial bars emanating from core ring
                    val radialBars = if (mode == CarVisualizerMode.PULSE) count else 36
                    val maxRayLen = minSide * (if (mode == CarVisualizerMode.PULSE) 0.22f else 0.15f)
                    val rayStroke = (if (mode == CarVisualizerMode.PULSE) 3.6f else 2.8f).dp.toPx()
                    for (i in 0 until radialBars) {
                        val barIdx = (i * count / radialBars).coerceIn(0, count - 1)
                        val amp = displayBars[barIdx].coerceIn(0f, 1f)
                        val angle = (2.0 * PI * i / radialBars) + phaseRadians * 0.08
                        val rayLen = 4.dp.toPx() + amp * maxRayLen
                        val cosA = cos(angle).toFloat()
                        val sinA = sin(angle).toFloat()
                        val startOffset = Offset(centerX + cosA * (coreR + 5.dp.toPx()), centerY + sinA * (coreR + 5.dp.toPx()))
                        val endOffset = Offset(
                            centerX + cosA * (coreR + 5.dp.toPx() + rayLen),
                            centerY + sinA * (coreR + 5.dp.toPx() + rayLen)
                        )
                        drawLine(
                            color = when {
                                i % 3 == 0 -> Color(0xFF00E5B0).copy(alpha = (0.55f + amp * 0.45f).coerceIn(0f, 1f))
                                i % 3 == 1 -> Color(0xFF38BDF8).copy(alpha = (0.55f + amp * 0.45f).coerceIn(0f, 1f))
                                else -> Color(0xFFC084FC).copy(alpha = (0.50f + amp * 0.45f).coerceIn(0f, 1f))
                            },
                            start = startOffset,
                            end = endOffset,
                            strokeWidth = rayStroke,
                            cap = StrokeCap.Round
                        )
                    }
                }

                // 4. Multi-layer harmonic wave ribbons
                if (drawWaveRibbons) {
                    val waveCenterY = if (mode == CarVisualizerMode.WAVES) centerY else h * 0.52f
                    val stepX = w / (count - 1).coerceAtLeast(1)
                    val maxWaveAmp = h * (if (mode == CarVisualizerMode.WAVES) 0.34f else 0.22f)

                    for (layer in 0..2) {
                        val path = Path()
                        val fillPath = Path()
                        val freq = 0.24f + layer * 0.14f
                        val layerPhase = phaseRadians * (1f + layer * 0.32f) + layer * 1.4f
                        val ampScale = 1f - layer * 0.22f

                        for (i in 0 until count) {
                            val x = i * stepX
                            val norm = i.toFloat() / (count - 1).coerceAtLeast(1)
                            val edgeTaper = sin(norm * PI.toFloat()).coerceAtLeast(0.08f)
                            val env = (displayBars[i] + if (isPlaying) 0.08f else 0.03f) * edgeTaper
                            val y = waveCenterY - sin(layerPhase + i * freq) * env * maxWaveAmp * ampScale
                            if (i == 0) {
                                path.moveTo(x, y)
                                fillPath.moveTo(x, waveCenterY)
                                fillPath.lineTo(x, y)
                            } else {
                                val prevX = (i - 1) * stepX
                                val prevNorm = (i - 1).toFloat() / (count - 1).coerceAtLeast(1)
                                val prevTaper = sin(prevNorm * PI.toFloat()).coerceAtLeast(0.08f)
                                val prevEnv = (displayBars[i - 1] + if (isPlaying) 0.08f else 0.03f) * prevTaper
                                val prevY = waveCenterY - sin(layerPhase + (i - 1) * freq) * prevEnv * maxWaveAmp * ampScale
                                val ctrlX = (prevX + x) * 0.5f
                                path.cubicTo(ctrlX, prevY, ctrlX, y, x, y)
                                fillPath.cubicTo(ctrlX, prevY, ctrlX, y, x, y)
                            }
                        }
                        fillPath.lineTo(w, waveCenterY)
                        fillPath.close()

                        if (layer == 0) {
                            drawPath(
                                path = fillPath,
                                brush = Brush.verticalGradient(
                                    listOf(
                                        Color(0x3800E5B0),
                                        Color(0x1438BDF8),
                                        Color(0x2EA855F7)
                                    )
                                )
                            )
                        }
                        drawPath(
                            path = path,
                            brush = if (layer == 0) waveGradientPrimary else waveGradientSecondary,
                            style = Stroke(
                                width = (if (layer == 0) 3.0f else 1.8f).dp.toPx(),
                                cap = StrokeCap.Round,
                                join = StrokeJoin.Round
                            )
                        )
                    }
                }

                // 5. Mirrored full-width equalizer spectrum bars with peak caps (extended from original slim visualizer)
                if (drawMirroredBars) {
                    val slotW = w / count
                    val barW = (slotW * 0.56f).coerceAtLeast(2.5.dp.toPx())
                    val isFullSpectrum = mode == CarVisualizerMode.SPECTRUM
                    val baselineY = if (isFullSpectrum) h * 0.54f else h - 18.dp.toPx()
                    val maxBarH = if (isFullSpectrum) h * 0.40f else h * 0.25f
                    val minBarH = 3.dp.toPx()
                    val capH = 2.6.dp.toPx()

                    drawLine(
                        color = Color(0x3038BDF8),
                        start = Offset(0f, baselineY),
                        end = Offset(w, baselineY),
                        strokeWidth = 1.dp.toPx()
                    )

                    val playedX = w * progressFraction.coerceIn(0f, 1f)
                    for (i in 0 until count) {
                        val amp = displayBars[i]
                        val peak = peakCaps[i]
                        val xLeft = i * slotW + (slotW - barW) * 0.5f
                        val xCenter = xLeft + barW * 0.5f
                        val barH = (minBarH + amp * (maxBarH - minBarH)).coerceAtMost(maxBarH)
                        val isPlayed = xCenter <= playedX || progressFraction <= 0f
                        val alphaMul = if (isPlayed) 1f else 0.52f

                        if (isFullSpectrum) {
                            // Symmetric mirrored bars around center horizon + glow halo
                            if (amp > 0.28f) {
                                drawRoundRect(
                                    color = Color(0x2838BDF8),
                                    topLeft = Offset(xLeft - barW * 0.3f, baselineY - barH * 1.08f),
                                    size = Size(barW * 1.6f, barH * 2.16f),
                                    cornerRadius = CornerRadius(barW, barW)
                                )
                            }
                            drawRoundRect(
                                brush = barGradient,
                                topLeft = Offset(xLeft, baselineY - barH),
                                size = Size(barW, barH * 2f),
                                cornerRadius = CornerRadius(barW / 2f, barW / 2f),
                                alpha = alphaMul
                            )
                        } else {
                            // Bottom anchored bars complementing the radial burst and wave ribbons
                            drawRoundRect(
                                brush = barGradient,
                                topLeft = Offset(xLeft, baselineY - barH),
                                size = Size(barW, barH),
                                cornerRadius = CornerRadius(barW / 2f, barW / 2f),
                                alpha = alphaMul * 0.92f
                            )
                        }

                        if (peak > 0.04f) {
                            val peakY = (baselineY - (minBarH + peak * (maxBarH - minBarH)) - capH - 2.dp.toPx())
                                .coerceAtLeast(2.dp.toPx())
                            drawRoundRect(
                                color = Color(0xFFE0F2FE).copy(alpha = alphaMul),
                                topLeft = Offset(xLeft, peakY),
                                size = Size(barW, capH),
                                cornerRadius = CornerRadius(capH / 2f, capH / 2f)
                            )
                        }
                    }
                }
            }

            // Large glove-friendly mode selector row in top-center so driver can switch visual effects easily
            Row(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 10.dp, start = 12.dp, end = 12.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color(0x99050B18))
                    .padding(3.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                CarVisualizerMode.values().forEach { item ->
                    val active = item == mode
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(11.dp))
                            .background(if (active) Color(0x3800E5B0) else Color.Transparent)
                            .clickable { onModeChange(item) }
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = item.label,
                            color = if (active) Color(0xFF00E5B0) else Color(0xFF94A3B8),
                            fontSize = 12.sp,
                            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                            maxLines = 1
                        )
                    }
                }
            }
        }
    }
}
