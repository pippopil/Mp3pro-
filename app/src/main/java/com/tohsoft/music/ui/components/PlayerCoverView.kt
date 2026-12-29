package com.tohsoft.music.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.*
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import coil.compose.AsyncImage

enum class CoverStyle(val title: String, val icon: String) {
    VINYL_RECORD("Винил", "💿"),
    GLASS_3D("3D Стекло", "🪞"),
    NEON_AURA("Неон", "✨"),
    POSTER("Постер", "🖼️")
}

/**
 * Интерактивный компонент отображения обложки в плеере.
 * Поддерживает 4 визуальных стиля, Coil загрузку онлайн/локальных обложек
 * и энергоэффективное draw-phase вращение виниловой пластинки только при активном воспроизведении на экране.
 */
@Composable
fun PlayerCoverView(
    coverModel: Any?,
    isPlaying: Boolean,
    style: CoverStyle = CoverStyle.VINYL_RECORD,
    bassBoostGain: Int = 15,
    audioSessionId: Int = 0,
    onBassBoostChange: ((Int) -> Unit)? = null,
    coverSize: Dp = 190.dp,
    showBassControl: Boolean = true,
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
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val shouldSpinVinyl = isPlaying && isScreenResumed && style == CoverStyle.VINYL_RECORD
    // Не анимируем scale поверх .blur(24.dp) в NEON_AURA, чтобы GPU не перерендеривал Gaussian blur каждый кадр
    val shouldPulseBass = isPlaying && isScreenResumed && bassBoostGain > 0 && style != CoverStyle.NEON_AURA

    val angleState: State<Float> = if (shouldSpinVinyl) {
        val spinTransition = rememberInfiniteTransition(label = "VinylSpin")
        spinTransition.animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 3600, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "SpinAngle"
        )
    } else {
        remember { mutableFloatStateOf(0f) }
    }

    val bassMultiplier = (bassBoostGain.coerceIn(0, 100) / 100f)
    val bassScaleState: State<Float> = if (shouldPulseBass) {
        val pulseTransition = rememberInfiniteTransition(label = "BassPulse")
        pulseTransition.animateFloat(
            initialValue = 1.0f,
            targetValue = 1.0f + (bassMultiplier * 0.04f),
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 560, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "BassPulseScale"
        )
    } else {
        remember { mutableFloatStateOf(1.0f) }
    }

    val tonearmAngle by animateFloatAsState(
        targetValue = if (isPlaying) 26f else 10f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessLow
        ),
        label = "TonearmAngle"
    )

    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier
                .size(coverSize)
                .graphicsLayer {
                    val s = bassScaleState.value
                    scaleX = s
                    scaleY = s
                },
            contentAlignment = Alignment.Center
        ) {
            AnimatedContent(
                targetState = style,
                transitionSpec = {
                    (fadeIn(tween(260, easing = FastOutSlowInEasing)) +
                        scaleIn(initialScale = 0.92f, animationSpec = tween(260, easing = FastOutSlowInEasing)))
                        .togetherWith(
                            fadeOut(tween(180, easing = FastOutSlowInEasing)) +
                                scaleOut(targetScale = 0.94f, animationSpec = tween(180, easing = FastOutSlowInEasing))
                        )
                },
                label = "CoverStyleTransition"
            ) { activeStyle ->
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    when (activeStyle) {
                CoverStyle.VINYL_RECORD -> {
                    // Виниловая пластинка с аналоговыми канавками, радиальными бликами света и вращением в draw-фазе
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                rotationZ = angleState.value
                            }
                            .clip(CircleShape)
                            .background(
                                Brush.sweepGradient(
                                    listOf(
                                        Color(0xFF0A0F1D),
                                        Color(0xFF1E293B),
                                        Color(0xFF38BDF8).copy(alpha = 0.28f),
                                        Color(0xFF0A0F1D),
                                        Color(0xFF1E293B),
                                        Color(0xFF38BDF8).copy(alpha = 0.28f),
                                        Color(0xFF0A0F1D)
                                    )
                                )
                            )
                            .border(
                                width = if (bassBoostGain > 40) 4.dp else 3.dp,
                                color = if (bassBoostGain > 40) Color(0xFF06B6D4) else Color(0xFF334155),
                                shape = CircleShape
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        // Концентрические канавки винила (пропорционально coverSize)
                        Box(modifier = Modifier.size(coverSize * 0.89f).border(1.dp, Color(0x3364748B), CircleShape))
                        Box(modifier = Modifier.size(coverSize * 0.78f).border(1.dp, Color(0x2264748B), CircleShape))
                        Box(modifier = Modifier.size(coverSize * 0.68f).border(1.dp, Color(0x3364748B), CircleShape))
                        Box(modifier = Modifier.size(coverSize * 0.57f).border(1.dp, Color(0x2264748B), CircleShape))

                        // Центральный вращающийся лейбл с обложкой
                        Box(
                            modifier = Modifier
                                .size(coverSize * 0.48f)
                                .clip(CircleShape)
                                .background(
                                    Brush.linearGradient(
                                        listOf(Color(0xFF06B6D4), Color(0xFF4F46E5))
                                    )
                                )
                                .border(1.5.dp, Color.White.copy(alpha = 0.4f), CircleShape),
                            contentAlignment = Alignment.Center
                        ) {
                            if (coverModel != null && coverModel.toString().isNotBlank()) {
                                AsyncImage(
                                    model = coverModel,
                                    contentDescription = "Cover Art",
                                    modifier = Modifier.fillMaxSize(),
                                    contentScale = ContentScale.Crop
                                )
                            } else {
                                Text(
                                    text = "♫",
                                    color = Color.White,
                                    fontSize = (coverSize.value * 0.17f).sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }

                        // Центральное отверстие шпинделя
                        Box(
                            modifier = Modifier
                                .size(coverSize * 0.075f)
                                .clip(CircleShape)
                                .background(Color(0xFF020617))
                                .border(1.5.dp, Color(0xFFE2E8F0), CircleShape)
                        )
                    }

                    // Тонарм проигрывателя (стилус/игла) с плавным ходом
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .offset(x = (-coverSize * 0.02f), y = coverSize * 0.03f)
                            .size(width = (coverSize * 0.032f).coerceAtLeast(5.dp), height = coverSize * 0.22f)
                            .rotate(tonearmAngle)
                            .clip(RoundedCornerShape(4.dp))
                            .background(
                                Brush.verticalGradient(
                                    listOf(Color(0xFFE2E8F0), Color(0xFF64748B))
                                )
                            )
                            .border(1.dp, Color.White.copy(alpha = 0.5f), RoundedCornerShape(4.dp))
                    )
                }

                CoverStyle.GLASS_3D -> {
                    val cardSize = coverSize * 0.94f
                    // 3D Карточка со стеклянной фаской и тенями
                    Card(
                        modifier = Modifier
                            .size(cardSize)
                            .shadow(20.dp, RoundedCornerShape(24.dp), spotColor = Color(0xFF06B6D4)),
                        shape = RoundedCornerShape(24.dp),
                        colors = CardDefaults.cardColors(containerColor = Color(0xFF0F172A))
                    ) {
                        Box(
                            modifier = Modifier.fillMaxSize().background(
                                Brush.linearGradient(listOf(Color(0xFF0F172A), Color(0xFF1E1B4B)))
                            ),
                            contentAlignment = Alignment.Center
                        ) {
                            if (coverModel != null && coverModel.toString().isNotBlank()) {
                                AsyncImage(
                                    model = coverModel,
                                    contentDescription = "Cover Art",
                                    modifier = Modifier.fillMaxSize(),
                                    contentScale = ContentScale.Crop
                                )
                            } else {
                                Text("♫", color = Color(0xFF06B6D4), fontSize = (coverSize.value * 0.25f).sp)
                            }

                            // Стеклянный блик
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(
                                        Brush.linearGradient(
                                            colors = listOf(
                                                Color.White.copy(alpha = 0.18f),
                                                Color.Transparent
                                            )
                                        )
                                    )
                                    .border(1.5.dp, Color.White.copy(alpha = 0.25f), RoundedCornerShape(24.dp))
                            )
                        }
                    }
                }

                CoverStyle.NEON_AURA -> {
                    // Неоновое фоновое свечение (Аура)
                    if (coverModel != null && coverModel.toString().isNotBlank()) {
                        AsyncImage(
                            model = coverModel,
                            contentDescription = null,
                            modifier = Modifier
                                .size(coverSize)
                                .blur(26.dp)
                                .clip(CircleShape),
                            contentScale = ContentScale.Crop
                        )
                    } else {
                        Box(
                            modifier = Modifier
                                .size(coverSize * 0.94f)
                                .blur(24.dp)
                                .clip(CircleShape)
                                .background(Color(0xFF06B6D4).copy(alpha = 0.45f))
                        )
                    }

                    Box(
                        modifier = Modifier
                            .size(coverSize * 0.90f)
                            .clip(RoundedCornerShape(22.dp))
                            .background(Color(0xFF0C142B))
                            .border(2.dp, Color(0xFF22D3EE), RoundedCornerShape(22.dp)),
                        contentAlignment = Alignment.Center
                    ) {
                        if (coverModel != null && coverModel.toString().isNotBlank()) {
                            AsyncImage(
                                model = coverModel,
                                contentDescription = "Cover Art",
                                modifier = Modifier.fillMaxSize(),
                                contentScale = ContentScale.Crop
                            )
                        } else {
                            Text("♫", color = Color(0xFF22D3EE), fontSize = (coverSize.value * 0.25f).sp)
                        }
                    }
                }

                CoverStyle.POSTER -> {
                    // Полноэкранный стиль
                    Box(
                        modifier = Modifier
                            .size(coverSize * 0.96f)
                            .clip(RoundedCornerShape(24.dp))
                            .background(
                                Brush.linearGradient(listOf(Color(0xFF1E293B), Color(0xFF0F172A)))
                            )
                            .shadow(16.dp, RoundedCornerShape(24.dp)),
                        contentAlignment = Alignment.Center
                    ) {
                        if (coverModel != null && coverModel.toString().isNotBlank()) {
                            AsyncImage(
                                model = coverModel,
                                contentDescription = "Cover Art",
                                modifier = Modifier.fillMaxSize(),
                                contentScale = ContentScale.Crop
                            )
                        } else {
                            Text("♫", color = Color.White, fontSize = (coverSize.value * 0.28f).sp)
                        }
                    }
                }
                    }
                }
            }
        }

        // Интерактивный регулятор Bass Boost прямо под обложкой (скрыт в компактном FullPlayerScreen)
        if (showBassControl && onBassBoostChange != null) {
            Spacer(Modifier.height(4.dp))
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color(0x2206B6D4))
                    .border(1.dp, Color(0x4406B6D4), RoundedCornerShape(10.dp))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {} // Consume touches so they NEVER fall through to the cover beneath
                    )
                    .padding(horizontal = 10.dp, vertical = 3.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = "🔊 БАС: $bassBoostGain%",
                    color = Color(0xFF22D3EE),
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold
                )

                if (audioSessionId > 0) {
                    Text(
                        text = "• #$audioSessionId",
                        color = Color(0xFF8EA0BE),
                        fontSize = 9.sp
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Box(
                        modifier = Modifier
                            .size(24.dp)
                            .clip(CircleShape)
                            .background(Color(0x33FFFFFF))
                            .clickable {
                                val nextGain = (bassBoostGain - 10).coerceAtLeast(0)
                                onBassBoostChange(nextGain)
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Text("-", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    }

                    Box(
                        modifier = Modifier
                            .size(24.dp)
                            .clip(CircleShape)
                            .background(Color(0xFF00C996))
                            .clickable {
                                val nextGain = (bassBoostGain + 10).coerceAtMost(100)
                                onBassBoostChange(nextGain)
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Text("+", color = Color(0xFF090D1E), fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}
