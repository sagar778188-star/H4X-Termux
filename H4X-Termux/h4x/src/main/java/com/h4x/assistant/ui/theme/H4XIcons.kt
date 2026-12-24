package com.h4x.assistant.ui.theme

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
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Lightweight native Canvas icon library for the H4X Cyberpunk / Jarvis UI.
 * Avoids adding heavy material-icons-extended dependencies to the APK.
 */
object H4XIcons {

    @Composable
    fun Mic(color: Color, size: Dp = 18.dp, modifier: Modifier = Modifier) {
        Canvas(modifier = modifier.size(size)) {
            val s = this.size.minDimension
            val sw = s * 0.09f
            val stroke = Stroke(width = sw, cap = StrokeCap.Round, join = StrokeJoin.Round)
            drawRoundRect(
                color = color,
                topLeft = Offset(s * 0.34f, s * 0.10f),
                size = Size(s * 0.32f, s * 0.48f),
                cornerRadius = CornerRadius(s * 0.16f, s * 0.16f),
                style = stroke
            )
            drawArc(
                color = color,
                startAngle = 0f,
                sweepAngle = 180f,
                useCenter = false,
                topLeft = Offset(s * 0.19f, s * 0.24f),
                size = Size(s * 0.62f, s * 0.48f),
                style = stroke
            )
            drawLine(color, Offset(s * 0.50f, s * 0.72f), Offset(s * 0.50f, s * 0.89f), sw, StrokeCap.Round)
            drawLine(color, Offset(s * 0.33f, s * 0.89f), Offset(s * 0.67f, s * 0.89f), sw, StrokeCap.Round)
        }
    }

    @Composable
    fun MicOff(color: Color, size: Dp = 18.dp, modifier: Modifier = Modifier) {
        Canvas(modifier = modifier.size(size)) {
            val s = this.size.minDimension
            val sw = s * 0.09f
            val stroke = Stroke(width = sw, cap = StrokeCap.Round, join = StrokeJoin.Round)
            drawRoundRect(
                color = color,
                topLeft = Offset(s * 0.34f, s * 0.10f),
                size = Size(s * 0.32f, s * 0.46f),
                cornerRadius = CornerRadius(s * 0.16f, s * 0.16f),
                style = stroke
            )
            drawArc(
                color = color,
                startAngle = 15f,
                sweepAngle = 150f,
                useCenter = false,
                topLeft = Offset(s * 0.19f, s * 0.24f),
                size = Size(s * 0.62f, s * 0.48f),
                style = stroke
            )
            drawLine(color, Offset(s * 0.50f, s * 0.72f), Offset(s * 0.50f, s * 0.89f), sw, StrokeCap.Round)
            drawLine(color, Offset(s * 0.33f, s * 0.89f), Offset(s * 0.67f, s * 0.89f), sw, StrokeCap.Round)
            drawLine(color, Offset(s * 0.16f, s * 0.16f), Offset(s * 0.84f, s * 0.84f), sw * 1.05f, StrokeCap.Round)
        }
    }

    @Composable
    fun Settings(color: Color, size: Dp = 18.dp, modifier: Modifier = Modifier) {
        Canvas(modifier = modifier.size(size)) {
            val s = this.size.minDimension
            val c = Offset(s / 2f, s / 2f)
            val sw = s * 0.09f
            drawCircle(color = color, radius = s * 0.17f, center = c, style = Stroke(sw))
            drawCircle(color = color, radius = s * 0.31f, center = c, style = Stroke(sw * 0.9f))
            for (i in 0 until 6) {
                val a = (i * 60.0) * PI / 180.0
                val x1 = c.x + (cos(a) * s * 0.31f).toFloat()
                val y1 = c.y + (sin(a) * s * 0.31f).toFloat()
                val x2 = c.x + (cos(a) * s * 0.44f).toFloat()
                val y2 = c.y + (sin(a) * s * 0.44f).toFloat()
                drawLine(color, Offset(x1, y1), Offset(x2, y2), sw * 1.25f, StrokeCap.Round)
            }
        }
    }

    @Composable
    fun Terminal(color: Color, size: Dp = 18.dp, modifier: Modifier = Modifier) {
        Canvas(modifier = modifier.size(size)) {
            val s = this.size.minDimension
            val sw = s * 0.095f
            val path = Path().apply {
                moveTo(s * 0.20f, s * 0.28f)
                lineTo(s * 0.46f, s * 0.50f)
                lineTo(s * 0.20f, s * 0.72f)
            }
            drawPath(path, color, style = Stroke(sw, cap = StrokeCap.Round, join = StrokeJoin.Round))
            drawLine(color, Offset(s * 0.52f, s * 0.72f), Offset(s * 0.82f, s * 0.72f), sw, StrokeCap.Round)
        }
    }

    @Composable
    fun Chat(color: Color, size: Dp = 18.dp, modifier: Modifier = Modifier) {
        Canvas(modifier = modifier.size(size)) {
            val s = this.size.minDimension
            val sw = s * 0.088f
            val path = Path().apply {
                moveTo(s * 0.20f, s * 0.18f)
                lineTo(s * 0.80f, s * 0.18f)
                quadraticTo(s * 0.88f, s * 0.18f, s * 0.88f, s * 0.28f)
                lineTo(s * 0.88f, s * 0.62f)
                quadraticTo(s * 0.88f, s * 0.72f, s * 0.80f, s * 0.72f)
                lineTo(s * 0.40f, s * 0.72f)
                lineTo(s * 0.20f, s * 0.86f)
                lineTo(s * 0.20f, s * 0.72f)
                quadraticTo(s * 0.12f, s * 0.72f, s * 0.12f, s * 0.62f)
                lineTo(s * 0.12f, s * 0.28f)
                quadraticTo(s * 0.12f, s * 0.18f, s * 0.20f, s * 0.18f)
                close()
            }
            drawPath(path, color, style = Stroke(sw, cap = StrokeCap.Round, join = StrokeJoin.Round))
            drawLine(color, Offset(s * 0.30f, s * 0.40f), Offset(s * 0.70f, s * 0.40f), sw * 0.8f, StrokeCap.Round)
            drawLine(color, Offset(s * 0.30f, s * 0.54f), Offset(s * 0.56f, s * 0.54f), sw * 0.8f, StrokeCap.Round)
        }
    }

    @Composable
    fun Eye(color: Color, size: Dp = 18.dp, modifier: Modifier = Modifier) {
        Canvas(modifier = modifier.size(size)) {
            val s = this.size.minDimension
            val sw = s * 0.088f
            val path = Path().apply {
                moveTo(s * 0.10f, s * 0.50f)
                quadraticTo(s * 0.50f, s * 0.14f, s * 0.90f, s * 0.50f)
                quadraticTo(s * 0.50f, s * 0.86f, s * 0.10f, s * 0.50f)
                close()
            }
            drawPath(path, color, style = Stroke(sw, cap = StrokeCap.Round, join = StrokeJoin.Round))
            drawCircle(color, radius = s * 0.14f, center = Offset(s * 0.50f, s * 0.50f), style = Stroke(sw))
            drawCircle(color, radius = s * 0.05f, center = Offset(s * 0.50f, s * 0.50f))
        }
    }

    @Composable
    fun Shield(color: Color, size: Dp = 18.dp, modifier: Modifier = Modifier) {
        Canvas(modifier = modifier.size(size)) {
            val s = this.size.minDimension
            val sw = s * 0.09f
            val path = Path().apply {
                moveTo(s * 0.50f, s * 0.10f)
                lineTo(s * 0.84f, s * 0.24f)
                lineTo(s * 0.84f, s * 0.52f)
                quadraticTo(s * 0.84f, s * 0.78f, s * 0.50f, s * 0.90f)
                quadraticTo(s * 0.16f, s * 0.78f, s * 0.16f, s * 0.52f)
                lineTo(s * 0.16f, s * 0.24f)
                close()
            }
            drawPath(path, color, style = Stroke(sw, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }

    @Composable
    fun PhoneEnd(color: Color, size: Dp = 18.dp, modifier: Modifier = Modifier) {
        Canvas(modifier = modifier.size(size)) {
            val s = this.size.minDimension
            val sw = s * 0.11f
            val path = Path().apply {
                moveTo(s * 0.14f, s * 0.56f)
                quadraticTo(s * 0.50f, s * 0.24f, s * 0.86f, s * 0.56f)
            }
            drawPath(path, color, style = Stroke(sw, cap = StrokeCap.Round))
            drawLine(color, Offset(s * 0.14f, s * 0.56f), Offset(s * 0.24f, s * 0.68f), sw, StrokeCap.Round)
            drawLine(color, Offset(s * 0.86f, s * 0.56f), Offset(s * 0.76f, s * 0.68f), sw, StrokeCap.Round)
        }
    }

    @Composable
    fun PhoneAnswer(color: Color, size: Dp = 18.dp, modifier: Modifier = Modifier) {
        Canvas(modifier = modifier.size(size)) {
            val s = this.size.minDimension
            val sw = s * 0.11f
            val path = Path().apply {
                moveTo(s * 0.24f, s * 0.22f)
                lineTo(s * 0.34f, s * 0.34f)
                quadraticTo(s * 0.36f, s * 0.60f, s * 0.64f, s * 0.66f)
                lineTo(s * 0.78f, s * 0.76f)
            }
            drawPath(path, color, style = Stroke(sw, cap = StrokeCap.Round, join = StrokeJoin.Round))
            drawLine(color, Offset(s * 0.24f, s * 0.22f), Offset(s * 0.18f, s * 0.34f), sw, StrokeCap.Round)
            drawLine(color, Offset(s * 0.78f, s * 0.76f), Offset(s * 0.66f, s * 0.82f), sw, StrokeCap.Round)
        }
    }

    @Composable
    fun Send(color: Color, size: Dp = 18.dp, modifier: Modifier = Modifier) {
        Canvas(modifier = modifier.size(size)) {
            val s = this.size.minDimension
            val sw = s * 0.095f
            val path = Path().apply {
                moveTo(s * 0.16f, s * 0.18f)
                lineTo(s * 0.88f, s * 0.50f)
                lineTo(s * 0.16f, s * 0.82f)
                lineTo(s * 0.30f, s * 0.50f)
                close()
            }
            drawPath(path, color, style = Stroke(sw, cap = StrokeCap.Round, join = StrokeJoin.Round))
            drawLine(color, Offset(s * 0.30f, s * 0.50f), Offset(s * 0.62f, s * 0.50f), sw * 0.9f, StrokeCap.Round)
        }
    }

    @Composable
    fun Back(color: Color, size: Dp = 18.dp, modifier: Modifier = Modifier) {
        Canvas(modifier = modifier.size(size)) {
            val s = this.size.minDimension
            val sw = s * 0.10f
            val path = Path().apply {
                moveTo(s * 0.62f, s * 0.20f)
                lineTo(s * 0.28f, s * 0.50f)
                lineTo(s * 0.62f, s * 0.80f)
            }
            drawPath(path, color, style = Stroke(sw, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }

    @Composable
    fun ChevronRight(color: Color, size: Dp = 14.dp, modifier: Modifier = Modifier) {
        Canvas(modifier = modifier.size(size)) {
            val s = this.size.minDimension
            val sw = s * 0.11f
            val path = Path().apply {
                moveTo(s * 0.36f, s * 0.22f)
                lineTo(s * 0.68f, s * 0.50f)
                lineTo(s * 0.36f, s * 0.78f)
            }
            drawPath(path, color, style = Stroke(sw, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }

    @Composable
    fun ChevronUp(color: Color, size: Dp = 14.dp, modifier: Modifier = Modifier) {
        Canvas(modifier = modifier.size(size)) {
            val s = this.size.minDimension
            val sw = s * 0.11f
            val path = Path().apply {
                moveTo(s * 0.22f, s * 0.62f)
                lineTo(s * 0.50f, s * 0.32f)
                lineTo(s * 0.78f, s * 0.62f)
            }
            drawPath(path, color, style = Stroke(sw, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }

    @Composable
    fun Trash(color: Color, size: Dp = 16.dp, modifier: Modifier = Modifier) {
        Canvas(modifier = modifier.size(size)) {
            val s = this.size.minDimension
            val sw = s * 0.09f
            drawLine(color, Offset(s * 0.18f, s * 0.26f), Offset(s * 0.82f, s * 0.26f), sw, StrokeCap.Round)
            drawLine(color, Offset(s * 0.38f, s * 0.14f), Offset(s * 0.62f, s * 0.14f), sw, StrokeCap.Round)
            val path = Path().apply {
                moveTo(s * 0.26f, s * 0.26f)
                lineTo(s * 0.30f, s * 0.86f)
                lineTo(s * 0.70f, s * 0.86f)
                lineTo(s * 0.74f, s * 0.26f)
            }
            drawPath(path, color, style = Stroke(sw, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }

    @Composable
    fun Key(color: Color, size: Dp = 16.dp, modifier: Modifier = Modifier) {
        Canvas(modifier = modifier.size(size)) {
            val s = this.size.minDimension
            val sw = s * 0.095f
            drawCircle(color, radius = s * 0.19f, center = Offset(s * 0.31f, s * 0.50f), style = Stroke(sw))
            drawLine(color, Offset(s * 0.50f, s * 0.50f), Offset(s * 0.88f, s * 0.50f), sw, StrokeCap.Round)
            drawLine(color, Offset(s * 0.74f, s * 0.50f), Offset(s * 0.74f, s * 0.68f), sw, StrokeCap.Round)
            drawLine(color, Offset(s * 0.86f, s * 0.50f), Offset(s * 0.86f, s * 0.63f), sw, StrokeCap.Round)
        }
    }

    @Composable
    fun User(color: Color, size: Dp = 16.dp, modifier: Modifier = Modifier) {
        Canvas(modifier = modifier.size(size)) {
            val s = this.size.minDimension
            val sw = s * 0.095f
            drawCircle(color, radius = s * 0.17f, center = Offset(s * 0.50f, s * 0.30f), style = Stroke(sw))
            drawArc(
                color = color,
                startAngle = 190f,
                sweepAngle = 160f,
                useCenter = false,
                topLeft = Offset(s * 0.16f, s * 0.54f),
                size = Size(s * 0.68f, s * 0.54f),
                style = Stroke(sw, cap = StrokeCap.Round)
            )
        }
    }

    @Composable
    fun Cpu(color: Color, size: Dp = 16.dp, modifier: Modifier = Modifier) {
        Canvas(modifier = modifier.size(size)) {
            val s = this.size.minDimension
            val sw = s * 0.088f
            drawRoundRect(
                color, Offset(s * 0.24f, s * 0.24f), Size(s * 0.52f, s * 0.52f),
                CornerRadius(s * 0.08f, s * 0.08f), Stroke(sw)
            )
            drawRect(color, Offset(s * 0.40f, s * 0.40f), Size(s * 0.20f, s * 0.20f), style = Stroke(sw * 0.85f))
            listOf(0.38f, 0.62f).forEach { f ->
                drawLine(color, Offset(s * f, s * 0.10f), Offset(s * f, s * 0.24f), sw, StrokeCap.Round)
                drawLine(color, Offset(s * f, s * 0.76f), Offset(s * f, s * 0.90f), sw, StrokeCap.Round)
                drawLine(color, Offset(s * 0.10f, s * f), Offset(s * 0.24f, s * f), sw, StrokeCap.Round)
                drawLine(color, Offset(s * 0.76f, s * f), Offset(s * 0.90f, s * f), sw, StrokeCap.Round)
            }
        }
    }

    @Composable
    fun Spark(color: Color, size: Dp = 16.dp, modifier: Modifier = Modifier) {
        Canvas(modifier = modifier.size(size)) {
            val s = this.size.minDimension
            val c = s / 2f
            val path = Path().apply {
                moveTo(c, s * 0.08f)
                quadraticTo(c, c, s * 0.92f, c)
                quadraticTo(c, c, c, s * 0.92f)
                quadraticTo(c, c, s * 0.08f, c)
                quadraticTo(c, c, c, s * 0.08f)
                close()
            }
            drawPath(path, color)
        }
    }

    @Composable
    fun Note(color: Color, size: Dp = 16.dp, modifier: Modifier = Modifier) {
        Canvas(modifier = modifier.size(size)) {
            val s = this.size.minDimension
            val sw = s * 0.088f
            drawRoundRect(
                color, Offset(s * 0.20f, s * 0.12f), Size(s * 0.60f, s * 0.76f),
                CornerRadius(s * 0.09f, s * 0.09f), Stroke(sw)
            )
            drawLine(color, Offset(s * 0.34f, s * 0.36f), Offset(s * 0.66f, s * 0.36f), sw * 0.8f, StrokeCap.Round)
            drawLine(color, Offset(s * 0.34f, s * 0.52f), Offset(s * 0.66f, s * 0.52f), sw * 0.8f, StrokeCap.Round)
            drawLine(color, Offset(s * 0.34f, s * 0.68f), Offset(s * 0.54f, s * 0.68f), sw * 0.8f, StrokeCap.Round)
        }
    }

    @Composable
    fun Palette(color: Color, size: Dp = 16.dp, modifier: Modifier = Modifier) {
        Canvas(modifier = modifier.size(size)) {
            val s = this.size.minDimension
            val sw = s * 0.09f
            drawCircle(color, radius = s * 0.36f, center = Offset(s / 2f, s / 2f), style = Stroke(sw))
            drawCircle(color, radius = s * 0.07f, center = Offset(s * 0.37f, s * 0.40f))
            drawCircle(color, radius = s * 0.07f, center = Offset(s * 0.56f, s * 0.33f))
            drawCircle(color, radius = s * 0.07f, center = Offset(s * 0.65f, s * 0.52f))
        }
    }
}
