package com.tohsoft.music.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Лёгкие векторные иконки на Compose Canvas без подключения extended-icons,
 * чтобы не раздувать APK и сохранять единый современный стиль верхней панели плеера.
 */
@Composable
fun HeaderBackIcon(color: Color, size: Dp = 18.dp) {
    Canvas(modifier = Modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val stroke = Stroke(width = w * 0.11f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        val path = Path().apply {
            moveTo(w * 0.62f, h * 0.22f)
            lineTo(w * 0.32f, h * 0.50f)
            lineTo(w * 0.62f, h * 0.78f)
        }
        drawPath(path, color = color, style = stroke)
    }
}

@Composable
fun HeaderHomeIcon(color: Color, size: Dp = 18.dp) {
    Canvas(modifier = Modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val stroke = Stroke(width = w * 0.10f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        val path = Path().apply {
            moveTo(w * 0.16f, h * 0.48f)
            lineTo(w * 0.50f, h * 0.18f)
            lineTo(w * 0.84f, h * 0.48f)
            moveTo(w * 0.26f, h * 0.44f)
            lineTo(w * 0.26f, h * 0.82f)
            lineTo(w * 0.74f, h * 0.82f)
            lineTo(w * 0.74f, h * 0.44f)
        }
        drawPath(path, color = color, style = stroke)
    }
}

@Composable
fun HeaderBrandMarkIcon(primary: Color, secondary: Color, size: Dp = 18.dp) {
    Canvas(modifier = Modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val barW = w * 0.18f
        val r = CornerRadius(barW / 2f, barW / 2f)
        drawRoundRect(
            color = secondary,
            topLeft = Offset(w * 0.12f, h * 0.36f),
            size = Size(barW, h * 0.44f),
            cornerRadius = r
        )
        drawRoundRect(
            color = primary,
            topLeft = Offset(w * 0.41f, h * 0.16f),
            size = Size(barW, h * 0.68f),
            cornerRadius = r
        )
        drawRoundRect(
            color = primary.copy(alpha = 0.82f),
            topLeft = Offset(w * 0.70f, h * 0.28f),
            size = Size(barW, h * 0.52f),
            cornerRadius = r
        )
    }
}

@Composable
fun HeaderAudioOutputIcon(color: Color, size: Dp = 18.dp) {
    Canvas(modifier = Modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val stroke = Stroke(width = w * 0.095f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        val speaker = Path().apply {
            moveTo(w * 0.16f, h * 0.39f)
            lineTo(w * 0.32f, h * 0.39f)
            lineTo(w * 0.50f, h * 0.22f)
            lineTo(w * 0.50f, h * 0.78f)
            lineTo(w * 0.32f, h * 0.61f)
            lineTo(w * 0.16f, h * 0.61f)
            close()
        }
        drawPath(speaker, color = color, style = stroke)
        drawArc(
            color = color,
            startAngle = -48f,
            sweepAngle = 96f,
            useCenter = false,
            topLeft = Offset(w * 0.46f, h * 0.34f),
            size = Size(w * 0.24f, h * 0.32f),
            style = stroke
        )
        drawArc(
            color = color.copy(alpha = 0.72f),
            startAngle = -52f,
            sweepAngle = 104f,
            useCenter = false,
            topLeft = Offset(w * 0.52f, h * 0.22f),
            size = Size(w * 0.34f, h * 0.56f),
            style = stroke
        )
    }
}

@Composable
fun HeaderEqualizerIcon(color: Color, size: Dp = 18.dp) {
    Canvas(modifier = Modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val sw = w * 0.095f
        val xs = listOf(w * 0.22f, w * 0.50f, w * 0.78f)
        val knobYs = listOf(h * 0.36f, h * 0.66f, h * 0.42f)
        xs.forEachIndexed { i, x ->
            drawLine(
                color = color.copy(alpha = 0.55f),
                start = Offset(x, h * 0.18f),
                end = Offset(x, h * 0.82f),
                strokeWidth = sw,
                cap = StrokeCap.Round
            )
            drawCircle(
                color = color,
                radius = w * 0.11f,
                center = Offset(x, knobYs[i])
            )
        }
    }
}

@Composable
fun HeaderAccountIcon(color: Color, size: Dp = 18.dp) {
    Canvas(modifier = Modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val stroke = Stroke(width = w * 0.095f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        drawCircle(
            color = color,
            radius = w * 0.17f,
            center = Offset(w * 0.50f, h * 0.34f),
            style = stroke
        )
        drawArc(
            color = color,
            startAngle = 200f,
            sweepAngle = 140f,
            useCenter = false,
            topLeft = Offset(w * 0.16f, h * 0.54f),
            size = Size(w * 0.68f, h * 0.56f),
            style = stroke
        )
    }
}

@Composable
fun HeaderSearchIcon(color: Color, size: Dp = 17.dp) {
    Canvas(modifier = Modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val sw = w * 0.105f
        drawCircle(
            color = color,
            radius = w * 0.28f,
            center = Offset(w * 0.44f, h * 0.44f),
            style = Stroke(width = sw)
        )
        drawLine(
            color = color,
            start = Offset(w * 0.65f, h * 0.65f),
            end = Offset(w * 0.85f, h * 0.85f),
            strokeWidth = sw,
            cap = StrokeCap.Round
        )
    }
}

@Composable
fun HeaderFilterIcon(color: Color, size: Dp = 18.dp) {
    Canvas(modifier = Modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val sw = w * 0.095f
        // Top slider bar
        drawLine(
            color = color.copy(alpha = 0.7f),
            start = Offset(w * 0.16f, h * 0.32f),
            end = Offset(w * 0.84f, h * 0.32f),
            strokeWidth = sw,
            cap = StrokeCap.Round
        )
        drawCircle(
            color = color,
            radius = w * 0.11f,
            center = Offset(w * 0.34f, h * 0.32f)
        )
        // Bottom slider bar
        drawLine(
            color = color.copy(alpha = 0.7f),
            start = Offset(w * 0.16f, h * 0.68f),
            end = Offset(w * 0.84f, h * 0.68f),
            strokeWidth = sw,
            cap = StrokeCap.Round
        )
        drawCircle(
            color = color,
            radius = w * 0.11f,
            center = Offset(w * 0.66f, h * 0.68f)
        )
    }
}

@Composable
fun HeaderShuffleIcon(color: Color, size: Dp = 18.dp) {
    Canvas(modifier = Modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val stroke = Stroke(width = w * 0.105f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        val p1 = Path().apply {
            moveTo(w * 0.14f, h * 0.30f)
            lineTo(w * 0.34f, h * 0.30f)
            lineTo(w * 0.64f, h * 0.70f)
            lineTo(w * 0.86f, h * 0.70f)
        }
        val p2 = Path().apply {
            moveTo(w * 0.14f, h * 0.70f)
            lineTo(w * 0.34f, h * 0.70f)
            lineTo(w * 0.46f, h * 0.54f)
            moveTo(w * 0.54f, h * 0.44f)
            lineTo(w * 0.64f, h * 0.30f)
            lineTo(w * 0.86f, h * 0.30f)
        }
        val arrows = Path().apply {
            moveTo(w * 0.75f, h * 0.19f)
            lineTo(w * 0.87f, h * 0.30f)
            lineTo(w * 0.75f, h * 0.41f)
            moveTo(w * 0.75f, h * 0.59f)
            lineTo(w * 0.87f, h * 0.70f)
            lineTo(w * 0.75f, h * 0.81f)
        }
        drawPath(p1, color = color, style = stroke)
        drawPath(p2, color = color, style = stroke)
        drawPath(arrows, color = color, style = stroke)
    }
}

@Composable
fun HeaderCloseIcon(color: Color, size: Dp = 14.dp) {
    Canvas(modifier = Modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val sw = w * 0.12f
        drawLine(color, Offset(w * 0.22f, h * 0.22f), Offset(w * 0.78f, h * 0.78f), sw, StrokeCap.Round)
        drawLine(color, Offset(w * 0.78f, h * 0.22f), Offset(w * 0.22f, h * 0.78f), sw, StrokeCap.Round)
    }
}

@Composable
fun PlayerChevronDownIcon(color: Color, size: Dp = 20.dp) {
    Canvas(modifier = Modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val stroke = Stroke(width = w * 0.105f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        val path = Path().apply {
            moveTo(w * 0.22f, h * 0.36f)
            lineTo(w * 0.50f, h * 0.66f)
            lineTo(w * 0.78f, h * 0.36f)
        }
        drawPath(path, color = color, style = stroke)
    }
}

@Composable
fun PlayerPlayIcon(color: Color, size: Dp = 28.dp) {
    Canvas(modifier = Modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        // Optical shift slightly right so triangle appears centered in circle
        val path = Path().apply {
            moveTo(w * 0.30f, h * 0.18f)
            lineTo(w * 0.80f, h * 0.50f)
            lineTo(w * 0.30f, h * 0.82f)
            close()
        }
        drawPath(path, color = color)
    }
}

@Composable
fun PlayerPauseIcon(color: Color, size: Dp = 26.dp) {
    Canvas(modifier = Modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val barW = w * 0.21f
        val barH = h * 0.62f
        val top = h * 0.19f
        val r = CornerRadius(barW * 0.38f, barW * 0.38f)
        drawRoundRect(color = color, topLeft = Offset(w * 0.22f, top), size = Size(barW, barH), cornerRadius = r)
        drawRoundRect(color = color, topLeft = Offset(w * 0.57f, top), size = Size(barW, barH), cornerRadius = r)
    }
}

@Composable
fun PlayerPrevIcon(color: Color, size: Dp = 24.dp) {
    Canvas(modifier = Modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val barW = w * 0.12f
        drawRoundRect(
            color = color,
            topLeft = Offset(w * 0.19f, h * 0.22f),
            size = Size(barW, h * 0.56f),
            cornerRadius = CornerRadius(barW / 2f, barW / 2f)
        )
        val tri = Path().apply {
            moveTo(w * 0.79f, h * 0.21f)
            lineTo(w * 0.35f, h * 0.50f)
            lineTo(w * 0.79f, h * 0.79f)
            close()
        }
        drawPath(tri, color = color)
    }
}

@Composable
fun PlayerNextIcon(color: Color, size: Dp = 24.dp) {
    Canvas(modifier = Modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val barW = w * 0.12f
        val tri = Path().apply {
            moveTo(w * 0.21f, h * 0.21f)
            lineTo(w * 0.65f, h * 0.50f)
            lineTo(w * 0.21f, h * 0.79f)
            close()
        }
        drawPath(tri, color = color)
        drawRoundRect(
            color = color,
            topLeft = Offset(w * 0.69f, h * 0.22f),
            size = Size(barW, h * 0.56f),
            cornerRadius = CornerRadius(barW / 2f, barW / 2f)
        )
    }
}

@Composable
fun PlayerRepeatIcon(color: Color, showOne: Boolean = false, size: Dp = 20.dp) {
    Canvas(modifier = Modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val stroke = Stroke(width = w * 0.095f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        val topLoop = Path().apply {
            moveTo(w * 0.18f, h * 0.46f)
            lineTo(w * 0.18f, h * 0.36f)
            lineTo(w * 0.28f, h * 0.28f)
            lineTo(w * 0.79f, h * 0.28f)
            moveTo(w * 0.68f, h * 0.17f)
            lineTo(w * 0.80f, h * 0.28f)
            lineTo(w * 0.68f, h * 0.39f)
        }
        val bottomLoop = Path().apply {
            moveTo(w * 0.82f, h * 0.54f)
            lineTo(w * 0.82f, h * 0.64f)
            lineTo(w * 0.72f, h * 0.72f)
            lineTo(w * 0.21f, h * 0.72f)
            moveTo(w * 0.32f, h * 0.61f)
            lineTo(w * 0.20f, h * 0.72f)
            lineTo(w * 0.32f, h * 0.83f)
        }
        drawPath(topLoop, color = color, style = stroke)
        drawPath(bottomLoop, color = color, style = stroke)
        if (showOne) {
            drawLine(
                color = color,
                start = Offset(w * 0.50f, h * 0.41f),
                end = Offset(w * 0.50f, h * 0.60f),
                strokeWidth = w * 0.10f,
                cap = StrokeCap.Round
            )
            drawLine(
                color = color,
                start = Offset(w * 0.45f, h * 0.45f),
                end = Offset(w * 0.50f, h * 0.41f),
                strokeWidth = w * 0.085f,
                cap = StrokeCap.Round
            )
        }
    }
}

@Composable
fun PlayerClockIcon(color: Color, size: Dp = 18.dp) {
    Canvas(modifier = Modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val sw = w * 0.095f
        drawCircle(
            color = color,
            radius = w * 0.36f,
            center = Offset(w * 0.50f, h * 0.50f),
            style = Stroke(width = sw)
        )
        drawLine(color, Offset(w * 0.50f, h * 0.30f), Offset(w * 0.50f, h * 0.51f), sw, StrokeCap.Round)
        drawLine(color, Offset(w * 0.50f, h * 0.51f), Offset(w * 0.64f, h * 0.58f), sw, StrokeCap.Round)
    }
}

@Composable
fun PlayerQueueIcon(color: Color, size: Dp = 18.dp) {
    Canvas(modifier = Modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val sw = w * 0.10f
        drawLine(color, Offset(w * 0.16f, h * 0.28f), Offset(w * 0.84f, h * 0.28f), sw, StrokeCap.Round)
        drawLine(color, Offset(w * 0.16f, h * 0.50f), Offset(w * 0.84f, h * 0.50f), sw, StrokeCap.Round)
        drawLine(color, Offset(w * 0.16f, h * 0.72f), Offset(w * 0.60f, h * 0.72f), sw, StrokeCap.Round)
    }
}

@Composable
fun PlayerMoreDotsIcon(color: Color, vertical: Boolean = false, size: Dp = 18.dp) {
    Canvas(modifier = Modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val r = w * 0.085f
        if (vertical) {
            drawCircle(color, radius = r, center = Offset(w * 0.50f, h * 0.24f))
            drawCircle(color, radius = r, center = Offset(w * 0.50f, h * 0.50f))
            drawCircle(color, radius = r, center = Offset(w * 0.50f, h * 0.76f))
        } else {
            drawCircle(color, radius = r, center = Offset(w * 0.22f, h * 0.50f))
            drawCircle(color, radius = r, center = Offset(w * 0.50f, h * 0.50f))
            drawCircle(color, radius = r, center = Offset(w * 0.78f, h * 0.50f))
        }
    }
}

@Composable
fun PlayerLyricsIcon(color: Color, size: Dp = 16.dp) {
    Canvas(modifier = Modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val sw = w * 0.105f
        drawLine(color, Offset(w * 0.18f, h * 0.28f), Offset(w * 0.82f, h * 0.28f), sw, StrokeCap.Round)
        drawLine(color, Offset(w * 0.18f, h * 0.50f), Offset(w * 0.68f, h * 0.50f), sw, StrokeCap.Round)
        drawLine(color, Offset(w * 0.18f, h * 0.72f), Offset(w * 0.52f, h * 0.72f), sw, StrokeCap.Round)
    }
}

@Composable
fun PlayerCoverIcon(color: Color, size: Dp = 16.dp) {
    Canvas(modifier = Modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val sw = w * 0.095f
        drawRoundRect(
            color = color,
            topLeft = Offset(w * 0.14f, h * 0.14f),
            size = Size(w * 0.72f, h * 0.72f),
            cornerRadius = CornerRadius(w * 0.16f, w * 0.16f),
            style = Stroke(width = sw)
        )
        drawCircle(
            color = color,
            radius = w * 0.12f,
            center = Offset(w * 0.50f, h * 0.50f),
            style = Stroke(width = sw)
        )
    }
}

@Composable
fun PlayerTrashIcon(color: Color, size: Dp = 18.dp) {
    Canvas(modifier = Modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val stroke = Stroke(width = w * 0.095f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        drawLine(color, Offset(w * 0.18f, h * 0.28f), Offset(w * 0.82f, h * 0.28f), stroke.width, StrokeCap.Round)
        val lid = Path().apply {
            moveTo(w * 0.36f, h * 0.28f)
            lineTo(w * 0.40f, h * 0.16f)
            lineTo(w * 0.60f, h * 0.16f)
            lineTo(w * 0.64f, h * 0.28f)
        }
        drawPath(lid, color = color, style = stroke)
        val body = Path().apply {
            moveTo(w * 0.26f, h * 0.28f)
            lineTo(w * 0.30f, h * 0.82f)
            lineTo(w * 0.70f, h * 0.82f)
            lineTo(w * 0.74f, h * 0.28f)
        }
        drawPath(body, color = color, style = stroke)
        drawLine(color, Offset(w * 0.43f, h * 0.42f), Offset(w * 0.43f, h * 0.68f), w * 0.08f, StrokeCap.Round)
        drawLine(color, Offset(w * 0.57f, h * 0.42f), Offset(w * 0.57f, h * 0.68f), w * 0.08f, StrokeCap.Round)
    }
}

@Composable
fun PlayerIslandIcon(color: Color, size: Dp = 18.dp) {
    Canvas(modifier = Modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        drawRoundRect(
            color = color,
            topLeft = Offset(w * 0.10f, h * 0.30f),
            size = Size(w * 0.80f, h * 0.40f),
            cornerRadius = CornerRadius(h * 0.20f, h * 0.20f),
            style = Stroke(width = w * 0.095f)
        )
        drawCircle(
            color = color,
            radius = w * 0.09f,
            center = Offset(w * 0.34f, h * 0.50f)
        )
        drawLine(
            color = color,
            start = Offset(w * 0.54f, h * 0.50f),
            end = Offset(w * 0.74f, h * 0.50f),
            strokeWidth = w * 0.095f,
            cap = StrokeCap.Round
        )
    }
}

@Composable
fun PlayerSpeedIcon(color: Color, size: Dp = 18.dp) {
    Canvas(modifier = Modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val stroke = Stroke(width = w * 0.095f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        drawArc(
            color = color,
            startAngle = 150f,
            sweepAngle = 240f,
            useCenter = false,
            topLeft = Offset(w * 0.14f, h * 0.18f),
            size = Size(w * 0.72f, h * 0.72f),
            style = stroke
        )
        drawLine(
            color = color,
            start = Offset(w * 0.50f, h * 0.56f),
            end = Offset(w * 0.70f, h * 0.34f),
            strokeWidth = w * 0.095f,
            cap = StrokeCap.Round
        )
        drawCircle(
            color = color,
            radius = w * 0.08f,
            center = Offset(w * 0.50f, h * 0.56f)
        )
    }
}

