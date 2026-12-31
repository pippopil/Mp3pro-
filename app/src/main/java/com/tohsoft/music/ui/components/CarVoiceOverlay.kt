package com.tohsoft.music.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tohsoft.music.R
import com.tohsoft.music.audio.voice.CarVoiceUiState

/**
 * Large, glove-friendly floating voice trigger and animated listening overlay
 * designed specifically for the Car Head Unit edition (BuildConfig.IS_CAR_EDITION).
 */
@Composable
fun CarVoiceOverlayHost(
    voiceState: CarVoiceUiState,
    onMicClick: () -> Unit,
    onDismiss: () -> Unit,
    onQuickCommand: (String) -> Unit,
    onToggleWakeMode: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    val micDescription = stringResource(
        if (voiceState.isListening) R.string.car_voice_stop else R.string.car_voice_start
    )
    val pulseTransition = rememberInfiniteTransition(label = "CarVoicePulse")
    val pulseScale by pulseTransition.animateFloat(
        initialValue = 1f,
        targetValue = 1.24f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 720, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "CarVoicePulseScale"
    )

    Box(modifier = modifier.fillMaxSize()) {
        // Animated listening / feedback panel anchored near top-center so driver eyes stay close to the road
        AnimatedVisibility(
            visible = voiceState.isOverlayVisible,
            enter = slideInVertically { -it / 2 } + fadeIn(animationSpec = tween(180)) + scaleIn(animationSpec = tween(200), initialScale = 0.94f),
            exit = slideOutVertically { -it / 2 } + fadeOut(animationSpec = tween(160)) + scaleOut(animationSpec = tween(160), targetScale = 0.95f),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 54.dp, start = 16.dp, end = 16.dp)
        ) {
            val accent = if (voiceState.isError) Color(0xFFFF6B6B) else Color(0xFF00D4A0)
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = Color(0xEB091224),
                border = BorderStroke(1.2.dp, accent.copy(alpha = 0.55f)),
                shadowElevation = 14.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onDismiss() }
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(42.dp)
                                .graphicsLayer {
                                    val s = if (voiceState.isListening) pulseScale * 0.92f else 1f
                                    scaleX = s
                                    scaleY = s
                                }
                                .clip(CircleShape)
                                .background(accent.copy(alpha = 0.18f))
                        ) {
                            CarMicVectorIcon(color = accent, modifier = Modifier.size(22.dp))
                        }

                        Column(modifier = Modifier.weight(1f)) {
                            val listeningFallback = stringResource(R.string.car_voice_listening)
                            Text(
                                text = voiceState.feedbackText.ifBlank { listeningFallback },
                                color = if (voiceState.isError) Color(0xFFFFB3B3) else Color.White,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (voiceState.partialText.isNotBlank()) {
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(
                                    text = "«${voiceState.partialText}»",
                                    color = accent,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }

                    // Hands-free wake-phrase toggle ("Эй плеер")
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = stringResource(R.string.car_voice_wake_label),
                            color = Color(0xFFCBD5E1),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = if (voiceState.isWakeModeEnabled) Color(0x2E00D4A0) else Color(0xFF14223B),
                            border = BorderStroke(
                                1.dp,
                                if (voiceState.isWakeModeEnabled) Color(0xFF00D4A0) else Color(0x28FFFFFF)
                            ),
                            modifier = Modifier.clickable { onToggleWakeMode(!voiceState.isWakeModeEnabled) }
                        ) {
                            Text(
                                text = stringResource(
                                    if (voiceState.isWakeModeEnabled) R.string.car_voice_wake_on else R.string.car_voice_wake_off
                                ),
                                color = if (voiceState.isWakeModeEnabled) Color(0xFF00D4A0) else Color(0xFF94A3B8),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                            )
                        }
                    }

                    // Quick car command chips when listening or when HU has no built-in speech engine
                    if (voiceState.isListening || !voiceState.isRecognizerAvailable) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            listOf("Дальше", "Пауза", "Громче", "Больше баса", "Плейлист дня").forEach { sample ->
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = Color(0xFF14223B),
                                    border = BorderStroke(1.dp, Color(0x28FFFFFF)),
                                    modifier = Modifier.clickable { onQuickCommand(sample) }
                                ) {
                                    Text(
                                        text = sample,
                                        color = Color(0xFFE2E8F0),
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // Large glove-friendly mic FAB positioned in open space above the transport console (never covering Repeat/dock)
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 14.dp, bottom = 330.dp)
                .size(68.dp)
        ) {
            if (voiceState.isListening) {
                Box(
                    modifier = Modifier
                        .size(68.dp)
                        .graphicsLayer {
                            scaleX = pulseScale
                            scaleY = pulseScale
                            alpha = (1.35f - pulseScale).coerceIn(0.15f, 0.7f)
                        }
                        .clip(CircleShape)
                        .background(Color(0xFF00D4A0))
                )
            }

            Surface(
                shape = CircleShape,
                shadowElevation = 10.dp,
                border = BorderStroke(
                    width = if (voiceState.isListening) 2.dp else 1.2.dp,
                    color = if (voiceState.isListening) Color.White else Color(0x8000D4A0)
                ),
                color = Color.Transparent,
                modifier = Modifier
                    .size(60.dp)
                    .clip(CircleShape)
                    .background(
                        Brush.linearGradient(
                            if (voiceState.isListening) {
                                listOf(Color(0xFF00E5B0), Color(0xFF06B6D4))
                            } else {
                                listOf(Color(0xE00C1A33), Color(0xE00A1426))
                            }
                        )
                    )
                    .semantics { contentDescription = micDescription }
                    .clickable { onMicClick() }
            ) {
                Box(contentAlignment = Alignment.Center) {
                    CarMicVectorIcon(
                        color = if (voiceState.isListening) Color(0xFF041219) else Color(0xFF00D4A0),
                        modifier = Modifier.size(27.dp)
                    )
                }
            }

            // Small glowing armed indicator when hands-free "Эй плеер" wake mode is enabled
            if (voiceState.isWakeModeEnabled && !voiceState.isListening) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(top = 4.dp, end = 4.dp)
                        .size(12.dp)
                        .clip(CircleShape)
                        .background(Color(0xFF00E5B0))
                )
            }
        }
    }
}

@Composable
fun CarMicVectorIcon(
    color: Color,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val strokeWidth = w * 0.1f

        // Capsule
        drawRoundRect(
            color = color,
            topLeft = Offset(w * 0.32f, h * 0.1f),
            size = Size(w * 0.36f, h * 0.5f),
            cornerRadius = CornerRadius(w * 0.18f, w * 0.18f)
        )
        // Cradle arc
        drawArc(
            color = color,
            startAngle = 0f,
            sweepAngle = 180f,
            useCenter = false,
            topLeft = Offset(w * 0.18f, h * 0.3f),
            size = Size(w * 0.64f, h * 0.44f),
            style = Stroke(width = strokeWidth, cap = StrokeCap.Round)
        )
        // Stem
        drawLine(
            color = color,
            start = Offset(w * 0.5f, h * 0.74f),
            end = Offset(w * 0.5f, h * 0.9f),
            strokeWidth = strokeWidth,
            cap = StrokeCap.Round
        )
        // Base
        drawLine(
            color = color,
            start = Offset(w * 0.32f, h * 0.9f),
            end = Offset(w * 0.68f, h * 0.9f),
            strokeWidth = strokeWidth,
            cap = StrokeCap.Round
        )
    }
}
