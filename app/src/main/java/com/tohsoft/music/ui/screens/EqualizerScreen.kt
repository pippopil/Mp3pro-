package com.tohsoft.music.ui.screens

import androidx.compose.animation.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tohsoft.music.audio.EqualizerManager
import com.tohsoft.music.audio.EqPreset
import kotlin.math.*

private val ColorPowerampBg = Color(0xFF090D14)
private val ColorPowerampCard = Color(0xFF131824)
private val ColorTurquoise = Color(0xFF00C996)
private val ColorNeonGreen = Color(0xFF10B981)
private val ColorNeonLime = Color(0xFF84CC16)
private val ColorNeonCyan = Color(0xFF06B6D4)
private val ColorNeonAmber = Color(0xFFF59E0B)
private val ColorTextMuted = Color(0xFF8E9EB5)

private val BAND_COLORS = listOf(
    Color(0xFF8A1818), // 31 Hz - Crimson
    Color(0xFF282C37), // 62 Hz - Slate
    Color(0xFF6B1D82), // 125 Hz - Purple
    Color(0xFF155E38), // 250 Hz - Emerald
    Color(0xFF6B5812), // 500 Hz - Gold Olive
    Color(0xFF0F5A6B), // 1 kHz - Dark Teal
    Color(0xFF1E3A75), // 2 kHz - Cobalt
    Color(0xFF751A4D), // 4 kHz - Magenta
    Color(0xFF6E3912), // 8 kHz - Amber
    Color(0xFF222B38)  // 16 kHz - Charcoal
)

private val BAND_FREQS = listOf(31, 62, 125, 250, 500, 1000, 2000, 4000, 8000, 16000)
private val BAND_FREQS_LABEL = listOf("31", "62", "125", "250", "500", "1K", "2K", "4K", "8K", "16K")

@Composable
fun VerticalFader(
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    activeColor: Color = ColorTurquoise,
    enabled: Boolean = true,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val h = size.height.toFloat()
                    val thumbH = 16.dp.toPx()
                    val usableH = (h - thumbH).coerceAtLeast(1f)

                    fun updateFromY(y: Float) {
                        val clampedY = (y - thumbH / 2f).coerceIn(0f, usableH)
                        val frac = 1f - (clampedY / usableH)
                        val newVal = range.start + frac * (range.endInclusive - range.start)
                        onValueChange(newVal)
                    }

                    updateFromY(down.position.y)
                    down.consume()

                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull() ?: break
                        if (!change.pressed) break
                        change.consume()
                        updateFromY(change.position.y)
                    }
                }
            },
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize().padding(horizontal = 2.dp)) {
            val w = size.width
            val h = size.height
            val centerX = w / 2f
            val thumbWidth = 24.dp.toPx()
            val thumbHeight = 14.dp.toPx()
            val usableH = (h - thumbHeight).coerceAtLeast(1f)

            val frac = ((value - range.start) / (range.endInclusive - range.start)).coerceIn(0f, 1f)
            val thumbY = (1f - frac) * usableH + (thumbHeight / 2f)
            val midY = h / 2f

            // 1. Background vertical slot/track
            val trackWidth = 3.dp.toPx()
            drawLine(
                color = Color(0x33FFFFFF),
                start = Offset(centerX, thumbHeight / 2f),
                end = Offset(centerX, h - thumbHeight / 2f),
                strokeWidth = trackWidth,
                cap = StrokeCap.Round
            )

            // 2. Active colored track from center (0 dB / mid) to thumb
            if (enabled) {
                drawLine(
                    color = activeColor,
                    start = Offset(centerX, midY),
                    end = Offset(centerX, thumbY),
                    strokeWidth = trackWidth + 1.dp.toPx(),
                    cap = StrokeCap.Round
                )
            }

            // 3. Center 0dB horizontal tick notch
            drawLine(
                color = Color(0x66FFFFFF),
                start = Offset(centerX - 6.dp.toPx(), midY),
                end = Offset(centerX + 6.dp.toPx(), midY),
                strokeWidth = 1.5.dp.toPx()
            )

            // 4. Fader Thumb Handle
            val thumbLeft = centerX - (thumbWidth / 2f)
            val thumbTop = thumbY - (thumbHeight / 2f)

            // Thumb body
            drawRoundRect(
                color = if (enabled) Color(0xFF1E2433) else Color(0xFF121620),
                topLeft = Offset(thumbLeft, thumbTop),
                size = androidx.compose.ui.geometry.Size(thumbWidth, thumbHeight),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(4.dp.toPx())
            )
            // Thumb border
            drawRoundRect(
                color = if (enabled) activeColor.copy(alpha = 0.9f) else Color(0x44FFFFFF),
                topLeft = Offset(thumbLeft, thumbTop),
                size = androidx.compose.ui.geometry.Size(thumbWidth, thumbHeight),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(4.dp.toPx()),
                style = Stroke(width = 1.5.dp.toPx())
            )
            // Center horizontal ridge on thumb
            drawLine(
                color = if (enabled) activeColor else Color.White,
                start = Offset(thumbLeft + 4.dp.toPx(), thumbY),
                end = Offset(thumbLeft + thumbWidth - 4.dp.toPx(), thumbY),
                strokeWidth = 2.dp.toPx(),
                cap = StrokeCap.Round
            )
        }
    }
}

@Composable
fun PowerampRotaryDial(
    value: Float,
    label: String,
    displayValue: String,
    activeColor: Color = ColorNeonLime,
    sizeDp: Int = 54,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier
) {
    val latestValue by rememberUpdatedState(value)
    val latestOnValueChange by rememberUpdatedState(onValueChange)

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = modifier
    ) {
        Text(
            text = label,
            color = Color.White,
            fontWeight = FontWeight.Bold,
            fontSize = 11.sp
        )
        Spacer(Modifier.height(2.dp))
        Box(
            modifier = Modifier
                .size(sizeDp.dp)
                .pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        var dragDistance = 0f
                        var lastPos = down.position
                        var workingValue = latestValue

                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull() ?: break
                            if (!change.pressed) {
                                // Tap detection: if barely moved, cycle +20%
                                if (dragDistance < 10f) {
                                    val next = if (latestValue >= 0.95f) 0f else (latestValue + 0.20f).coerceIn(0f, 1f)
                                    latestOnValueChange(next)
                                }
                                break
                            }
                            val currentPos = change.position
                            val deltaY = -(currentPos.y - lastPos.y) / 70f
                            val deltaX = (currentPos.x - lastPos.x) / 70f
                            val delta = if (abs(deltaY) > abs(deltaX)) deltaY else deltaX
                            dragDistance += abs(currentPos.y - lastPos.y) + abs(currentPos.x - lastPos.x)
                            if (dragDistance > 6f) {
                                change.consume()
                                workingValue = (workingValue + delta).coerceIn(0f, 1f)
                                latestOnValueChange(workingValue)
                            }
                            lastPos = currentPos
                        }
                    }
                },
            contentAlignment = Alignment.Center
        ) {
            Canvas(modifier = Modifier.fillMaxSize().padding(4.dp)) {
                val strokeWidth = 5.dp.toPx()
                val radius = (size.minDimension - strokeWidth) / 2
                val center = Offset(size.width / 2, size.height / 2)

                drawArc(
                    color = Color(0x33FFFFFF),
                    startAngle = 135f,
                    sweepAngle = 270f,
                    useCenter = false,
                    style = Stroke(width = strokeWidth, cap = StrokeCap.Round)
                )

                val sweep = 270f * value.coerceIn(0f, 1f)
                drawArc(
                    color = activeColor,
                    startAngle = 135f,
                    sweepAngle = sweep,
                    useCenter = false,
                    style = Stroke(width = strokeWidth, cap = StrokeCap.Round)
                )

                drawCircle(
                    color = Color(0xFF161B26),
                    radius = radius * 0.76f,
                    center = center
                )
                drawCircle(
                    color = Color(0x33FFFFFF),
                    radius = radius * 0.76f,
                    center = center,
                    style = Stroke(width = 1.dp.toPx())
                )

                val angleRad = Math.toRadians((135f + sweep).toDouble())
                val dotRadius = radius * 0.52f
                val dotX = center.x + (dotRadius * cos(angleRad)).toFloat()
                val dotY = center.y + (dotRadius * sin(angleRad)).toFloat()
                drawCircle(
                    color = Color.White,
                    radius = 3.5.dp.toPx(),
                    center = Offset(dotX, dotY)
                )
            }
        }
        Spacer(Modifier.height(2.dp))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            Text(
                text = "−",
                color = ColorTextMuted,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier
                    .clickable { onValueChange((value - 0.1f).coerceIn(0f, 1f)) }
                    .padding(horizontal = 4.dp)
            )
            Text(
                text = displayValue,
                color = activeColor,
                fontWeight = FontWeight.Bold,
                fontSize = 10.sp
            )
            Text(
                text = "+",
                color = ColorTextMuted,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier
                    .clickable { onValueChange((value + 0.1f).coerceIn(0f, 1f)) }
                    .padding(horizontal = 4.dp)
            )
        }
    }
}

@Composable
fun FrequencyResponseSpline(
    bands: List<Int>,
    preampDb: Float,
    activeColor: Color = ColorNeonGreen,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(90.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(Color(0xFF0B0F19))
            .border(1.dp, Color(0x22FFFFFF), RoundedCornerShape(12.dp))
    ) {
        Canvas(modifier = Modifier.fillMaxSize().padding(horizontal = 8.dp, vertical = 6.dp)) {
            val w = size.width
            val h = size.height
            val midY = h / 2f
            val dbScale = (h / 32f)

            drawLine(
                color = Color(0x22FFFFFF),
                start = Offset(0f, midY),
                end = Offset(w, midY),
                strokeWidth = 1.dp.toPx()
            )

            val bandCount = 10
            for (i in 0 until bandCount) {
                val gain = bands.getOrElse(i) { 0 }
                if (gain != 0) {
                    val centerX = (i + 0.5f) / bandCount.toFloat() * w
                    val peakY = midY - ((gain + preampDb) * dbScale)
                    val hillPath = Path().apply {
                        moveTo(centerX - (w / 7f), midY)
                        cubicTo(
                            centerX - (w / 14f), peakY,
                            centerX + (w / 14f), peakY,
                            centerX + (w / 7f), midY
                        )
                        close()
                    }
                    val hillColor = BAND_COLORS.getOrElse(i) { ColorNeonGreen }.copy(alpha = 0.35f)
                    drawPath(hillPath, color = hillColor)
                }
            }

            val points = mutableListOf<Offset>()
            val steps = 60
            for (s in 0..steps) {
                val frac = s / steps.toFloat()
                val x = frac * w
                var totalGain = preampDb
                for (i in 0 until bandCount) {
                    val gain = bands.getOrElse(i) { 0 }
                    val bandCenterFrac = (i + 0.5f) / bandCount.toFloat()
                    val dist = (frac - bandCenterFrac) / 0.14f
                    val weight = exp(-(dist * dist) / 2f)
                    totalGain += gain * weight
                }
                val y = (midY - totalGain * dbScale).coerceIn(4f, h - 4f)
                points.add(Offset(x, y))
            }

            val splinePath = Path()
            if (points.isNotEmpty()) {
                splinePath.moveTo(points[0].x, points[0].y)
                for (p in 1 until points.size) {
                    splinePath.lineTo(points[p].x, points[p].y)
                }
            }

            drawPath(
                path = splinePath,
                color = activeColor,
                style = Stroke(width = 2.5.dp.toPx(), cap = StrokeCap.Round)
            )
        }
    }
}

@Composable
fun EqualizerScreen(
    isEqEnabled: Boolean,
    activePreset: String,
    bands: List<Int>,
    bandFreqsHz: List<Int> = BAND_FREQS,
    bandQFactors: List<Float> = listOf(0.70f, 1.41f, 1.41f, 1.41f, 1.41f, 1.41f, 1.41f, 1.41f, 1.41f, 0.70f),
    bassBoost: Int,
    virtualizer: Int,
    loudness: Int,
    reverbPreset: Short,
    isParametricMode: Boolean = false,
    isAutoEqEnabled: Boolean = false,
    preampDb: Float = 0.0f,
    isLimiterEnabled: Boolean = true,
    trebleLevel: Int = 30,
    currentSongTitle: String = "MP3 Player Pro",
    currentSongGenre: String = "Все",
    isGlobalEqForExternalEnabled: Boolean = false,
    globalEqStatusText: String = "",
    detectedExternalEqName: String? = null,
    isExternalEqSafeModeEnabled: Boolean = true,
    isExternalEqSafeModeActive: Boolean = false,
    isCarAudioInterceptorSupported: Boolean = false,
    isManifestAudioReceiverSuppressed: Boolean = false,
    onClose: () -> Unit,
    onGoHome: () -> Unit = {},
    onToggleEnabled: (Boolean) -> Unit,
    onToggleGlobalEqForExternal: (Boolean) -> Unit = {},
    onToggleExternalEqSafeMode: (Boolean) -> Unit = {},
    onSelectPreset: (String) -> Unit,
    onBandChange: (Int, Int) -> Unit,
    onBandFreqChange: (Int, Int) -> Unit = { _, _ -> },
    onBandQChange: (Int, Float) -> Unit = { _, _ -> },
    onBassBoostChange: (Int) -> Unit,
    onVirtualizerChange: (Int) -> Unit,
    onLoudnessChange: (Int) -> Unit,
    onReverbChange: (Short) -> Unit,
    onResetEq: () -> Unit,
    onToggleParametricMode: (Boolean) -> Unit = {},
    onToggleAutoEq: (Boolean) -> Unit = {},
    onPreampChange: (Float) -> Unit = {},
    onToggleLimiter: (Boolean) -> Unit = {},
    onTrebleChange: (Int) -> Unit = {}
) {
    var selectedTab by remember { mutableStateOf(if (isParametricMode) 1 else 0) }
    var isPresetModalOpen by remember { mutableStateOf(false) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(ColorPowerampBg)
            .statusBarsPadding()
            .navigationBarsPadding()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = {} // Intentionally absorb all taps so they NEVER fall through to the player underneath
            )
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 14.dp, vertical = 8.dp)
        ) {
            // TOP BAR: Back, Mode Title, Auto-EQ Chip, Switch
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = Color(0x22FFFFFF),
                        border = BorderStroke(1.dp, Color(0x33FFFFFF)),
                        modifier = Modifier.clickable { onClose() }
                    ) {
                        Text(
                            text = "←",
                            color = Color.White,
                            fontSize = 20.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                        )
                    }
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = Color(0x2200C996),
                        border = BorderStroke(1.dp, Color(0x5500C996)),
                        modifier = Modifier.clickable { onGoHome() }
                    ) {
                        Text(
                            text = "⌂",
                            color = ColorTurquoise,
                            fontSize = 19.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                        )
                    }
                }

                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = when (selectedTab) {
                            1 -> "ПАРАМЕТРИЧЕСКИЙ EQ"
                            2 -> "СИСТЕМНЫЙ DSP"
                            else -> "10-ПОЛОСНЫЙ EQ"
                        },
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp
                    )
                    Text(
                        text = "32-Bit Floating Point DSP",
                        color = ColorTurquoise,
                        fontSize = 10.sp
                    )
                }

                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = if (isAutoEqEnabled) Color(0x3310B981) else Color(0x22FFFFFF),
                    border = BorderStroke(1.dp, if (isAutoEqEnabled) ColorNeonGreen else Color(0x44FFFFFF)),
                    modifier = Modifier.clickable { onToggleAutoEq(!isAutoEqEnabled) }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("⚡", fontSize = 12.sp)
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = if (isAutoEqEnabled) "АВТО-EQ" else "РУЧНОЙ",
                            color = if (isAutoEqEnabled) ColorNeonGreen else ColorTextMuted,
                            fontWeight = FontWeight.Bold,
                            fontSize = 11.sp
                        )
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = if (isEqEnabled) "ВКЛ" else "ВЫКЛ",
                        color = if (isEqEnabled) ColorNeonGreen else ColorTextMuted,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(Modifier.width(4.dp))
                    Switch(
                        checked = isEqEnabled,
                        onCheckedChange = onToggleEnabled,
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = Color.White,
                            checkedTrackColor = ColorNeonGreen,
                            uncheckedTrackColor = Color(0x33FFFFFF)
                        )
                    )
                }
            }

            Spacer(Modifier.height(4.dp))

            // TOP MODE SELECTOR TABS: [ 📊 10-Band ] [ 🎛️ Параметрический ] [ 🎚️ Системный DSP ]
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = ColorPowerampCard,
                border = BorderStroke(1.dp, Color(0x22FFFFFF)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(3.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    val tabs = listOf(
                        Triple(0, "📊", "10-Band"),
                        Triple(1, "🎛️", "Параметрический"),
                        Triple(2, "🎚️", "Системный DSP")
                    )
                    tabs.forEach { (tabIdx, icon, label) ->
                        val isTabSelected = selectedTab == tabIdx
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = if (isTabSelected) ColorTurquoise else Color.Transparent,
                            modifier = Modifier
                                .weight(1f)
                                .clickable {
                                    selectedTab = tabIdx
                                    onToggleParametricMode(tabIdx == 1)
                                }
                        ) {
                            Row(
                                modifier = Modifier.padding(vertical = 6.dp, horizontal = 2.dp),
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(icon, fontSize = 11.sp)
                                Spacer(Modifier.width(3.dp))
                                Text(
                                    text = label,
                                    color = if (isTabSelected) Color(0xFF040711) else ColorTextMuted,
                                    fontWeight = if (isTabSelected) FontWeight.Bold else FontWeight.Medium,
                                    fontSize = 10.sp,
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(6.dp))

            Surface(
                shape = RoundedCornerShape(10.dp),
                color = if (isExternalEqSafeModeActive) Color(0x2210B981) else Color(0x24F59E0B),
                border = BorderStroke(
                    1.dp,
                    if (isExternalEqSafeModeActive) Color(0x8810B981) else Color(0x88F59E0B)
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onToggleExternalEqSafeMode(!isExternalEqSafeModeActive) }
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    val eqLabel = detectedExternalEqName ?: if (isCarAudioInterceptorSupported) {
                        "Android 5.1–9.0 ГУ"
                    } else {
                        "сторонних эквалайзеров / DSP"
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (isExternalEqSafeModeActive) {
                                if (isCarAudioInterceptorSupported) {
                                    "🛡️ Car Audio Bypass ($eqLabel): ВКЛ"
                                } else {
                                    "🛡️ Обход конфликта ($eqLabel): ВКЛ"
                                }
                            } else {
                                if (isCarAudioInterceptorSupported) {
                                    "⚠️ Car Audio Bypass ($eqLabel): ВЫКЛ"
                                } else {
                                    "⚠️ Обход конфликта ($eqLabel): ВЫКЛ"
                                }
                            },
                            color = if (isExternalEqSafeModeActive) Color(0xFF34D399) else Color(0xFFFBBF24),
                            fontWeight = FontWeight.Bold,
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = if (isExternalEqSafeModeActive) {
                                if (isCarAudioInterceptorSupported && isManifestAudioReceiverSuppressed) {
                                    "Перехват аудиосессий активен: AudioEffect, Session 0 и приёмник изолированы (чистый DSP)"
                                } else {
                                    "Работает наш программный DSP; системный AudioEffect и Session 0 отключены"
                                }
                            } else {
                                "Включите, чтобы изолировать сторонний эквалайзер (Poweramp / DSP ГУ) при старте трека"
                            },
                            color = ColorTextMuted,
                            fontSize = 10.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = if (isExternalEqSafeModeActive) "ОТКЛ" else "ВКЛЮЧИТЬ",
                        color = if (isExternalEqSafeModeActive) Color(0xFFFCA5A5) else ColorNeonGreen,
                        fontWeight = FontWeight.Bold,
                        fontSize = 10.sp
                    )
                }
            }
            Spacer(Modifier.height(6.dp))

            // Быстрый переключатель системного EQ для Я.Навигатора / Я.Музыки на ГУ
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = if (isGlobalEqForExternalEnabled) Color(0x2200C996) else Color(0x18FFFFFF),
                border = BorderStroke(
                    1.dp,
                    if (isGlobalEqForExternalEnabled) ColorTurquoise.copy(alpha = 0.65f) else Color(0x28FFFFFF)
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onToggleGlobalEqForExternal(!isGlobalEqForExternalEnabled) }
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (isGlobalEqForExternalEnabled) {
                                "🟢 Системный EQ для Я.Навигатора / Я.Музыки: ВКЛ"
                            } else {
                                "⚪ Системный EQ для сторонних приложений: ВЫКЛ"
                            },
                            color = if (isGlobalEqForExternalEnabled) ColorTurquoise else Color.White,
                            fontWeight = FontWeight.Bold,
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (globalEqStatusText.isNotBlank()) {
                            Text(
                                text = globalEqStatusText,
                                color = ColorTextMuted,
                                fontSize = 10.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = if (isGlobalEqForExternalEnabled) "ОТКЛ" else "ВКЛЮЧИТЬ",
                        color = if (isGlobalEqForExternalEnabled) Color(0xFFFCA5A5) else ColorNeonGreen,
                        fontWeight = FontWeight.Bold,
                        fontSize = 10.sp
                    )
                }
            }

            Spacer(Modifier.height(6.dp))

            // Quick-access Sound Profile Preset Strip (1-tap switching + full preset library button)
            val quickPresets = remember {
                listOf(
                    "Normal (Плоский)" to "Flat",
                    "Bass Boost Ultra (Ультра Бас)" to "Bass Boost",
                    "Deep Sub-Bass (Глубокий саб)" to "Sub-Bass",
                    "Rock (Рок)" to "Rock",
                    "Pop (Поп)" to "Pop",
                    "Electronic / EDM (Клубная)" to "EDM",
                    "Hip-Hop (Хип-хоп / Рэп)" to "Hip-Hop",
                    "Jazz (Джаз)" to "Jazz",
                    "Classical (Классика)" to "Classical",
                    "Clear Vocal / De-Esser" to "Vocal",
                    "Car Audio Punch (Для авто)" to "Car"
                )
            }
            LazyRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                itemsIndexed(quickPresets) { _, (presetFullName, shortLabel) ->
                    val isSelected = activePreset.equals(presetFullName, ignoreCase = true)
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = if (isSelected) ColorTurquoise else Color(0x18FFFFFF),
                        border = BorderStroke(
                            1.dp,
                            if (isSelected) ColorTurquoise else Color(0x2AFFFFFF)
                        ),
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .clickable(enabled = isEqEnabled) { onSelectPreset(presetFullName) }
                    ) {
                        Text(
                            text = shortLabel,
                            color = if (isSelected) Color(0xFF041418) else Color.White,
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                            fontSize = 11.sp,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                        )
                    }
                }
                item {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = Color(0x2238BDF8),
                        border = BorderStroke(1.dp, Color(0x6638BDF8)),
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { isPresetModalOpen = true }
                    ) {
                        Text(
                            text = "Все (${EqualizerManager.PRESETS.size}) ▾",
                            color = Color(0xFFBAE6FD),
                            fontWeight = FontWeight.Bold,
                            fontSize = 11.sp,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                        )
                    }
                }
            }

            Spacer(Modifier.height(6.dp))

            // MAIN EQUALIZER INTERFACE: PREAMP + SLIDERS / PARAMETRIC CARDS / DSP
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
                when (selectedTab) {
                    0 -> {
                        // TAB 0: 10-BAND GRAPHIC EQ
                        Row(
                            modifier = Modifier.fillMaxSize(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            // Left: Preamp Card
                            Card(
                                modifier = Modifier
                                    .width(52.dp)
                                    .fillMaxHeight(),
                                colors = CardDefaults.cardColors(containerColor = ColorPowerampCard),
                                shape = RoundedCornerShape(16.dp),
                                border = BorderStroke(1.dp, Color(0x22FFFFFF))
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .padding(vertical = 8.dp, horizontal = 2.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                        Text("ПРЕАМП", color = ColorTextMuted, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                                        Text(
                                            text = (if (preampDb > 0) "+" else "") + String.format("%.1f", preampDb),
                                            color = ColorNeonAmber,
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }

                                    VerticalFader(
                                        value = preampDb,
                                        range = -12f..12f,
                                        activeColor = ColorNeonAmber,
                                        enabled = isEqEnabled,
                                        onValueChange = { onPreampChange(it) },
                                        modifier = Modifier
                                            .weight(1f)
                                            .fillMaxWidth()
                                    )

                                    Text("0.0 dB", color = ColorTextMuted, fontSize = 8.sp)
                                }
                            }

                            // Center/Right: 10-Band Graphic Faders
                            Card(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight(),
                                colors = CardDefaults.cardColors(containerColor = ColorPowerampCard),
                                shape = RoundedCornerShape(16.dp),
                                border = BorderStroke(1.dp, Color(0x22FFFFFF))
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .padding(horizontal = 6.dp, vertical = 8.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    BAND_FREQS_LABEL.forEachIndexed { index, freqLabel ->
                                        val bandVal = bands.getOrElse(index) { 0 }
                                        Column(
                                            modifier = Modifier
                                                .weight(1f)
                                                .fillMaxHeight(),
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                            verticalArrangement = Arrangement.SpaceBetween
                                        ) {
                                            Text(
                                                text = (if (bandVal > 0) "+" else "") + "$bandVal",
                                                color = if (bandVal != 0 && isEqEnabled) ColorTurquoise else ColorTextMuted,
                                                fontSize = 9.sp,
                                                fontWeight = FontWeight.Bold
                                            )

                                            VerticalFader(
                                                value = bandVal.toFloat(),
                                                range = -15f..15f,
                                                activeColor = ColorTurquoise,
                                                enabled = isEqEnabled,
                                                onValueChange = { onBandChange(index, it.roundToInt()) },
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .fillMaxWidth()
                                            )

                                            Text(
                                                text = freqLabel,
                                                color = Color.White,
                                                fontSize = 9.sp,
                                                fontWeight = FontWeight.Bold
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                    1 -> {
                        // TAB 1: PARAMETRIC STUDIO CARDS
                        Row(
                            modifier = Modifier.fillMaxSize(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            // Left: Preamp Card
                            Card(
                                modifier = Modifier
                                    .width(52.dp)
                                    .fillMaxHeight(),
                                colors = CardDefaults.cardColors(containerColor = ColorPowerampCard),
                                shape = RoundedCornerShape(16.dp),
                                border = BorderStroke(1.dp, Color(0x22FFFFFF))
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .padding(vertical = 8.dp, horizontal = 2.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                        Text("ПРЕАМП", color = ColorTextMuted, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                                        Text(
                                            text = (if (preampDb > 0) "+" else "") + String.format("%.1f", preampDb),
                                            color = ColorNeonAmber,
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }

                                    VerticalFader(
                                        value = preampDb,
                                        range = -12f..12f,
                                        activeColor = ColorNeonAmber,
                                        enabled = isEqEnabled,
                                        onValueChange = { onPreampChange(it) },
                                        modifier = Modifier
                                            .weight(1f)
                                            .fillMaxWidth()
                                    )

                                    Text("0.0 dB", color = ColorTextMuted, fontSize = 8.sp)
                                }
                            }

                            // Center/Right: Parametric Cards Carousel
                            LazyRow(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                itemsIndexed(BAND_FREQS) { index, defaultFreqHz ->
                                    val gain = bands.getOrElse(index) { 0 }
                                    val currentFreqHz = bandFreqsHz.getOrElse(index) { defaultFreqHz }.coerceIn(20, 20000)
                                    val qVal = bandQFactors.getOrElse(index) { 1.41f }.coerceIn(0.3f, 5.0f)
                                    val cardBg = BAND_COLORS.getOrElse(index) { ColorPowerampCard }
                                    val freqLabel = if (currentFreqHz >= 1000) {
                                        val khz = currentFreqHz / 1000f
                                        if (currentFreqHz % 1000 == 0) "${currentFreqHz / 1000}K" else String.format("%.1fK", khz)
                                    } else {
                                        currentFreqHz.toString()
                                    }
                                    // Логарифмическая шкала частоты 20 Гц..20 кГц
                                    val logMin = ln(20.0)
                                    val logMax = ln(20000.0)
                                    val freqFraction = ((ln(currentFreqHz.toDouble()) - logMin) / (logMax - logMin)).toFloat().coerceIn(0f, 1f)

                                    Card(
                                        modifier = Modifier
                                            .width(155.dp)
                                            .fillMaxHeight(),
                                        colors = CardDefaults.cardColors(containerColor = cardBg),
                                        shape = RoundedCornerShape(16.dp),
                                        border = BorderStroke(1.dp, Color(0x33FFFFFF))
                                    ) {
                                        Column(
                                            modifier = Modifier
                                                .fillMaxSize()
                                                .padding(8.dp),
                                            verticalArrangement = Arrangement.SpaceBetween
                                        ) {
                                            // Header
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Surface(
                                                    shape = RoundedCornerShape(6.dp),
                                                    color = Color(0x44000000)
                                                ) {
                                                    Text(
                                                        text = "L+R",
                                                        color = Color.White,
                                                        fontSize = 9.sp,
                                                        fontWeight = FontWeight.Bold,
                                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                                    )
                                                }
                                                val filterName = when (index) {
                                                    0 -> "Low-Shelf"
                                                    9 -> "High-Shelf"
                                                    else -> "Peaking"
                                                }
                                                Text(filterName, color = Color.White.copy(alpha = 0.7f), fontSize = 9.sp, fontWeight = FontWeight.Bold)
                                            }

                                            // Body: Slider on left + Rotary Knobs on right
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .weight(1f),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.SpaceBetween
                                            ) {
                                                VerticalFader(
                                                    value = gain.toFloat(),
                                                    range = -15f..15f,
                                                    activeColor = ColorNeonGreen,
                                                    enabled = isEqEnabled,
                                                    onValueChange = { onBandChange(index, it.roundToInt()) },
                                                    modifier = Modifier
                                                        .width(36.dp)
                                                        .fillMaxHeight()
                                                )

                                                Column(
                                                    horizontalAlignment = Alignment.CenterHorizontally,
                                                    verticalArrangement = Arrangement.SpaceEvenly,
                                                    modifier = Modifier
                                                        .weight(1f)
                                                        .fillMaxHeight()
                                                ) {
                                                    PowerampRotaryDial(
                                                        value = ((qVal - 0.3f) / 4.7f).coerceIn(0f, 1f),
                                                        label = "Q",
                                                        displayValue = String.format("%.2f", qVal),
                                                        activeColor = ColorNeonCyan,
                                                        sizeDp = 44,
                                                        onValueChange = { frac ->
                                                            val nextQ = (0.3f + frac * 4.7f).coerceIn(0.3f, 5.0f)
                                                            onBandQChange(index, nextQ)
                                                        }
                                                    )

                                                    PowerampRotaryDial(
                                                        value = freqFraction,
                                                        label = "Част.",
                                                        displayValue = freqLabel,
                                                        activeColor = ColorNeonLime,
                                                        sizeDp = 44,
                                                        onValueChange = { frac ->
                                                            val nextHz = exp(logMin + frac.coerceIn(0f, 1f) * (logMax - logMin))
                                                                .roundToInt()
                                                                .coerceIn(20, 20000)
                                                            onBandFreqChange(index, nextHz)
                                                        }
                                                    )
                                                }
                                            }

                                            // Footer Readout
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.SpaceBetween
                                            ) {
                                                Text(
                                                    text = "Усил. " + (if (gain > 0) "+$gain" else "$gain") + " dB",
                                                    color = Color.White,
                                                    fontSize = 10.sp,
                                                    fontWeight = FontWeight.Bold
                                                )
                                                Text(
                                                    text = "$freqLabel Hz",
                                                    color = ColorTurquoise,
                                                    fontSize = 10.sp,
                                                    fontWeight = FontWeight.Bold
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                    2 -> {
                        // TAB 2: SOUND EFFECTS & EXTERNAL DSP
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalScroll(rememberScrollState())
                        ) {
                            Card(
                                colors = CardDefaults.cardColors(containerColor = Color(0xFF14203D)),
                                shape = RoundedCornerShape(16.dp),
                                border = BorderStroke(1.dp, ColorTurquoise.copy(alpha = 0.5f)),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(bottom = 12.dp)
                            ) {
                                Column(modifier = Modifier.padding(14.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                                            Text("🎚", fontSize = 18.sp)
                                            Spacer(Modifier.width(8.dp))
                                            Text(
                                                "Системный DSP (Я.Навигатор / Я.Музыка)",
                                                color = Color.White,
                                                fontWeight = FontWeight.Bold,
                                                fontSize = 13.sp
                                            )
                                        }
                                        Switch(
                                            checked = isGlobalEqForExternalEnabled,
                                            onCheckedChange = onToggleGlobalEqForExternal,
                                            colors = SwitchDefaults.colors(
                                                checkedThumbColor = Color.White,
                                                checkedTrackColor = ColorNeonGreen,
                                                uncheckedTrackColor = Color(0x33FFFFFF)
                                            )
                                        )
                                    }
                                    Spacer(Modifier.height(6.dp))
                                    Text(
                                        text = "Обрабатывает общий аудиопоток ГУ (Session 0) и перехватывает сессии Яндекс Навигатора, Яндекс Музыки, Spotify и VK. При воспроизведении внутри MP3 Player Pro глобальный микс автоматически уступает, чтобы не было двойной обработки.",
                                        color = ColorTextMuted,
                                        fontSize = 12.sp
                                    )
                                    Spacer(Modifier.height(8.dp))
                                    Surface(
                                        shape = RoundedCornerShape(8.dp),
                                        color = if (isGlobalEqForExternalEnabled) Color(0x3300C996) else Color(0x22FFFFFF)
                                    ) {
                                        Text(
                                            text = if (isGlobalEqForExternalEnabled) {
                                                "🟢 ${globalEqStatusText.ifBlank { "Активен: глобальный микс (Session 0)" }}"
                                            } else {
                                                "⚪ Отключён: включите тумблер выше, чтобы звук работал в Я.Навигаторе и Я.Музыке"
                                            },
                                            color = if (isGlobalEqForExternalEnabled) ColorTurquoise else ColorTextMuted,
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 11.sp,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp)
                                        )
                                    }
                                }
                            }

                            Text("3D Звук (Virtualizer): $virtualizer%", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                            Slider(
                                value = virtualizer.toFloat(),
                                onValueChange = { onVirtualizerChange(it.toInt()) },
                                valueRange = 0f..100f,
                                enabled = isEqEnabled,
                                colors = SliderDefaults.colors(thumbColor = Color.White, activeTrackColor = ColorNeonCyan)
                            )

                            Spacer(Modifier.height(8.dp))

                            Text("Реверберация (Акустическое пространство)", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                            val reverbNames = listOf("Откл.", "Малая комната", "Средняя комната", "Большая комната", "Большой зал", "Пластина (Plate)")
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                reverbNames.forEachIndexed { revIdx, name ->
                                    val isRevActive = reverbPreset.toInt() == revIdx
                                    Surface(
                                        shape = RoundedCornerShape(10.dp),
                                        color = if (isRevActive) ColorTurquoise else Color(0xFF1E283E),
                                        modifier = Modifier.clickable(enabled = isEqEnabled) { onReverbChange(revIdx.toShort()) }
                                    ) {
                                        Text(
                                            text = name,
                                            color = if (isRevActive) Color(0xFF090D14) else Color.White,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold,
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                        )
                                    }
                                }
                            }

                            Spacer(Modifier.height(12.dp))

                            Text("Усиление громкости (Loudness Enhancer): $loudness mB", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                            Slider(
                                value = loudness.toFloat(),
                                onValueChange = { onLoudnessChange(it.toInt()) },
                                valueRange = 0f..1000f,
                                enabled = isEqEnabled,
                                colors = SliderDefaults.colors(thumbColor = Color.White, activeTrackColor = ColorNeonLime)
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(6.dp))

            // MIDDLE SECTION: LIVE SPLINE FREQUENCY RESPONSE (АЧХ)
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = ColorPowerampCard),
                border = BorderStroke(1.dp, Color(0x22FFFFFF))
            ) {
                Column(modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "∿ АЧХ Реакции (Frequency Response Spline)",
                            color = ColorTurquoise,
                            fontWeight = FontWeight.Bold,
                            fontSize = 10.sp
                        )
                        Text(
                            text = if (selectedTab == 1) "DVC EQ-PARAM LMT • 32-BIT DSP" else "DVC EQ-10 LMT • 32-BIT DSP",
                            color = ColorTextMuted,
                            fontSize = 9.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                    FrequencyResponseSpline(
                        bands = bands,
                        preampDb = preampDb,
                        activeColor = ColorNeonGreen,
                        modifier = Modifier.height(68.dp)
                    )
                }
            }

            Spacer(Modifier.height(6.dp))

            // UNIFIED AUDIOPHILE BOTTOM ROW: [Экв.] [Лимит], [Пресет ▾], [Низк.] [Выс.], [↺]
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                // Left Column: [Экв.] and [Лимит] buttons
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = if (isEqEnabled) Color(0x3300C996) else Color(0x22FFFFFF),
                        border = BorderStroke(1.dp, if (isEqEnabled) ColorTurquoise else Color(0x33FFFFFF)),
                        modifier = Modifier.clickable { onToggleEnabled(!isEqEnabled) }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(6.dp)
                                    .clip(CircleShape)
                                    .background(if (isEqEnabled) ColorTurquoise else ColorTextMuted)
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(
                                text = "Экв.",
                                color = if (isEqEnabled) ColorTurquoise else ColorTextMuted,
                                fontWeight = FontWeight.Bold,
                                fontSize = 11.sp
                            )
                        }
                    }

                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = if (isLimiterEnabled) Color(0x3310B981) else Color(0x22FFFFFF),
                        border = BorderStroke(1.dp, if (isLimiterEnabled) ColorNeonGreen else Color(0x33FFFFFF)),
                        modifier = Modifier.clickable { onToggleLimiter(!isLimiterEnabled) }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(6.dp)
                                    .clip(CircleShape)
                                    .background(if (isLimiterEnabled) ColorNeonGreen else ColorTextMuted)
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(
                                text = "Лимит",
                                color = if (isLimiterEnabled) ColorNeonGreen else ColorTextMuted,
                                fontWeight = FontWeight.Bold,
                                fontSize = 11.sp
                            )
                        }
                    }
                }

                // Center Column: Preset Dropdown Capsule & Reset with Continuous Marquee
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 4.dp)
                ) {
                    Text(
                        text = "ПРЕСЕТ",
                        color = ColorTextMuted,
                        fontSize = 8.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(Modifier.height(2.dp))
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = ColorPowerampCard,
                        border = BorderStroke(1.dp, Color(0x44FFFFFF)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .clickable { isPresetModalOpen = true }
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center
                        ) {
                            Box(
                                modifier = Modifier
                                    .weight(1f, fill = false)
                                    .clipToBounds()
                            ) {
                                Text(
                                    text = activePreset,
                                    color = Color.White,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 11.sp,
                                    maxLines = 1,
                                    softWrap = false,
                                    modifier = Modifier.basicMarquee(
                                        iterations = Int.MAX_VALUE
                                    )
                                )
                            }
                            Spacer(Modifier.width(4.dp))
                            Text("▾", color = ColorTurquoise, fontSize = 11.sp)
                        }
                    }
                    Spacer(Modifier.height(2.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        Text(
                            text = currentSongGenre,
                            color = ColorTurquoise,
                            fontSize = 9.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = "↺",
                            color = ColorTextMuted,
                            fontSize = 12.sp,
                            modifier = Modifier.clickable { onResetEq() }
                        )
                    }
                }

                // Right: Two Compact Rotary Knobs side-by-side (Guaranteed visible and never pushed off-screen)
                Row(
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    PowerampRotaryDial(
                        value = (bassBoost / 100f).coerceIn(0f, 1f),
                        label = "Низк.",
                        displayValue = "$bassBoost%",
                        activeColor = ColorNeonGreen,
                        sizeDp = 42,
                        onValueChange = { frac ->
                            onBassBoostChange((frac * 100).toInt())
                        }
                    )

                    PowerampRotaryDial(
                        value = (trebleLevel / 100f).coerceIn(0f, 1f),
                        label = "Выс.",
                        displayValue = "$trebleLevel%",
                        activeColor = ColorNeonCyan,
                        sizeDp = 42,
                        onValueChange = { frac ->
                            onTrebleChange((frac * 100).toInt())
                        }
                    )
                }
            }
        }

        // PRESET MODAL BOTTOM SHEET
        if (isPresetModalOpen) {
            AlertDialog(
                onDismissRequest = { isPresetModalOpen = false },
                containerColor = Color(0xFF101626),
                title = {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Библиотека пресетов (${EqualizerManager.PRESETS.size})", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                        TextButton(onClick = { isPresetModalOpen = false }) {
                            Text("Закрыть", color = ColorTurquoise)
                        }
                    }
                },
                text = {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 420.dp)
                            .verticalScroll(rememberScrollState())
                    ) {
                        val categories = listOf("Студия", "Жанры", "Бас и драйв", "Акустика", "Устройства")
                        categories.forEach { cat ->
                            Text(
                                text = cat.uppercase(),
                                color = ColorTurquoise,
                                fontWeight = FontWeight.Bold,
                                fontSize = 11.sp,
                                modifier = Modifier.padding(top = 10.dp, bottom = 4.dp)
                            )
                            EqualizerManager.PRESETS.filter { it.category == cat }.forEach { preset ->
                                val isSelected = activePreset == preset.name
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = if (isSelected) Color(0x3300C996) else Color(0x11FFFFFF),
                                    border = BorderStroke(1.dp, if (isSelected) ColorTurquoise else Color(0x22FFFFFF)),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 3.dp)
                                        .clickable {
                                            onSelectPreset(preset.name)
                                            isPresetModalOpen = false
                                        }
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Text(
                                            text = preset.name,
                                            color = if (isSelected) ColorTurquoise else Color.White,
                                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                                            fontSize = 13.sp
                                        )
                                        if (isSelected) {
                                            Text("✓", color = ColorTurquoise, fontWeight = FontWeight.Bold)
                                        }
                                    }
                                }
                            }
                        }
                    }
                },
                confirmButton = {}
            )
        }
    }
}
