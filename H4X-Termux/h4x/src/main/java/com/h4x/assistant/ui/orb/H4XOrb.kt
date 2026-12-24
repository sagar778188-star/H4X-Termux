package com.h4x.assistant.ui.orb

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.h4x.assistant.ui.theme.LocalH4XPalette
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Cyberpunk / Jarvis Neon Arc-Reactor + Glowing 3D Fibonacci Particle Orb.
 * Morphs glow colors, orbital HUD rings, and energy pulse dynamically per OrbState.
 */
@Composable
fun H4XOrb(
    state: OrbState,
    audioLevel: Float,
    pulseEnabled: Boolean = true,
    size: Dp = 260.dp,
    onClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val palette = LocalH4XPalette.current
    val sphere = remember { FibonacciSphere() }

    val currentState by rememberUpdatedState(state)
    val currentAudio by rememberUpdatedState(audioLevel.coerceIn(0f, 1f))
    val currentPulse by rememberUpdatedState(pulseEnabled)

    var angleY by remember { mutableFloatStateOf(0f) }
    var angleX by remember { mutableFloatStateOf(0.22f) }
    var ringAngleA by remember { mutableFloatStateOf(0f) }
    var ringAngleB by remember { mutableFloatStateOf(0f) }
    var smoothedAudio by remember { mutableFloatStateOf(0f) }
    var radiusScale by remember { mutableFloatStateOf(1f) }
    var dotScale by remember { mutableFloatStateOf(1f) }
    var orbAlpha by remember { mutableFloatStateOf(0.75f) }
    var elapsedTime by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(Unit) {
        var lastNanos = 0L
        while (true) {
            withFrameNanos { frameNanos ->
                if (lastNanos == 0L) {
                    lastNanos = frameNanos
                    return@withFrameNanos
                }
                val dt = ((frameNanos - lastNanos) / 1_000_000_000f).coerceIn(0f, 0.05f)
                lastNanos = frameNanos
                elapsedTime += dt

                val audioDamp = 1f - kotlin.math.exp(-15f * dt)
                smoothedAudio += (currentAudio - smoothedAudio) * audioDamp

                val activePulse = if (currentPulse) 1f else 0f
                val targetSpeedY: Float
                val targetRingSpeed: Float
                val targetRadiusScale: Float
                val targetDotScale: Float
                val targetAlpha: Float

                when (currentState) {
                    OrbState.STANDBY -> {
                        val breath = sin(elapsedTime * 1.6f) * 0.025f * activePulse
                        targetSpeedY = 0.28f
                        targetRingSpeed = 12f
                        targetRadiusScale = 1f + breath
                        targetDotScale = 1f
                        targetAlpha = 0.72f
                    }
                    OrbState.CONNECTING -> {
                        val pulse = sin(elapsedTime * 3.6f) * 0.04f * activePulse
                        targetSpeedY = 1.05f
                        targetRingSpeed = 48f
                        targetRadiusScale = 0.97f + pulse
                        targetDotScale = 0.92f
                        targetAlpha = 0.88f
                    }
                    OrbState.LISTENING -> {
                        val spread = smoothedAudio * 0.16f * activePulse
                        targetSpeedY = 0.62f + smoothedAudio * 0.4f
                        targetRingSpeed = 28f + smoothedAudio * 40f
                        targetRadiusScale = 1.02f + spread
                        targetDotScale = 1.0f + smoothedAudio * 0.22f * activePulse
                        targetAlpha = 0.96f
                    }
                    OrbState.THINKING -> {
                        val subtle = sin(elapsedTime * 5.0f) * 0.035f * activePulse
                        targetSpeedY = 1.75f
                        targetRingSpeed = 88f
                        targetRadiusScale = 0.95f + subtle
                        targetDotScale = 0.82f
                        targetAlpha = 0.94f
                    }
                    OrbState.SPEAKING -> {
                        val pulse = smoothedAudio * 0.22f * activePulse
                        targetSpeedY = 0.88f + smoothedAudio * 0.55f
                        targetRingSpeed = 42f + smoothedAudio * 60f
                        targetRadiusScale = 1.04f + pulse
                        targetDotScale = 1.05f + smoothedAudio * 0.45f * activePulse
                        targetAlpha = 1.0f
                    }
                }

                val paramDamp = 1f - kotlin.math.exp(-9f * dt)
                radiusScale += (targetRadiusScale - radiusScale) * paramDamp
                dotScale += (targetDotScale - dotScale) * paramDamp
                orbAlpha += (targetAlpha - orbAlpha) * paramDamp

                angleY = (angleY + targetSpeedY * dt) % (2f * PI.toFloat())
                angleX = 0.22f + sin(elapsedTime * 0.45f) * 0.10f
                ringAngleA = (ringAngleA + targetRingSpeed * dt) % 360f
                ringAngleB = (ringAngleB - targetRingSpeed * 0.68f * dt) % 360f
            }
        }
    }

    val coreColor: Color
    val secondaryGlow: Color
    when (state) {
        OrbState.STANDBY -> {
            coreColor = palette.accentCyan
            secondaryGlow = palette.accentViolet
        }
        OrbState.CONNECTING -> {
            coreColor = palette.warning
            secondaryGlow = palette.accentCyan
        }
        OrbState.LISTENING -> {
            coreColor = palette.accentCyan
            secondaryGlow = palette.success
        }
        OrbState.THINKING -> {
            coreColor = palette.accentViolet
            secondaryGlow = palette.accentMagenta
        }
        OrbState.SPEAKING -> {
            coreColor = palette.accentCyan
            secondaryGlow = palette.accentMagenta
        }
    }

    val tapModifier = if (onClick != null) {
        Modifier.pointerInput(onClick) {
            detectTapGestures(onTap = { onClick() })
        }
    } else {
        Modifier
    }

    Canvas(
        modifier = modifier
            .size(size)
            .then(tapModifier)
    ) {
        val cx = this.size.width / 2f
        val cy = this.size.height / 2f
        val minDim = this.size.minDimension
        val isCompact = minDim < 180f
        val center = Offset(cx, cy)

        // 1. Deep outer dual-tone ambient aura
        val auraRadius = minDim * (0.49f + smoothedAudio * 0.04f)
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(
                    coreColor.copy(alpha = if (palette.isDark) 0.26f * orbAlpha else 0.16f * orbAlpha),
                    secondaryGlow.copy(alpha = if (palette.isDark) 0.12f * orbAlpha else 0.07f * orbAlpha),
                    Color.Transparent
                ),
                center = center,
                radius = auraRadius
            ),
            radius = auraRadius,
            center = center
        )

        // 2. Reactive shockwave ring when listening / speaking
        if ((state == OrbState.LISTENING || state == OrbState.SPEAKING) && pulseEnabled && !isCompact) {
            val wavePhase = (elapsedTime * (if (state == OrbState.SPEAKING) 1.3f else 0.9f)) % 1f
            val waveRadius = minDim * (0.31f + wavePhase * 0.19f)
            val waveAlpha = (1f - wavePhase) * (0.28f + smoothedAudio * 0.35f)
            drawCircle(
                color = coreColor.copy(alpha = waveAlpha.coerceIn(0f, 0.6f)),
                radius = waveRadius,
                center = center,
                style = Stroke(width = minDim * 0.0045f)
            )
        }

        // 3. Jarvis HUD Outer Segmented Ring + Tick Marks
        val outerRingR = minDim * 0.44f
        val ringStroke = (minDim * 0.0065f).coerceAtLeast(1.4f)
        drawCircle(
            color = coreColor.copy(alpha = 0.16f * orbAlpha),
            radius = outerRingR,
            center = center,
            style = Stroke(width = ringStroke * 0.55f)
        )

        val outerRectTopLeft = Offset(cx - outerRingR, cy - outerRingR)
        val outerRectSize = Size(outerRingR * 2f, outerRingR * 2f)
        for (i in 0 until 3) {
            val start = ringAngleA + i * 120f
            drawArc(
                color = coreColor.copy(alpha = 0.72f * orbAlpha),
                startAngle = start,
                sweepAngle = 54f,
                useCenter = false,
                topLeft = outerRectTopLeft,
                size = outerRectSize,
                style = Stroke(width = ringStroke * 1.15f, cap = StrokeCap.Round)
            )
        }

        if (!isCompact) {
            val tickCount = 36
            val tickInner = outerRingR - minDim * 0.015f
            val tickOuter = outerRingR + minDim * 0.008f
            for (i in 0 until tickCount) {
                val rad = (ringAngleA * 0.35 + i * (360.0 / tickCount)) * PI / 180.0
                val major = i % 3 == 0
                val rIn = if (major) tickInner - minDim * 0.010f else tickInner
                val startPt = Offset(cx + (cos(rad) * rIn).toFloat(), cy + (sin(rad) * rIn).toFloat())
                val endPt = Offset(cx + (cos(rad) * tickOuter).toFloat(), cy + (sin(rad) * tickOuter).toFloat())
                drawLine(
                    color = (if (major) coreColor else secondaryGlow).copy(alpha = (if (major) 0.45f else 0.18f) * orbAlpha),
                    start = startPt,
                    end = endPt,
                    strokeWidth = if (major) ringStroke * 0.7f else ringStroke * 0.4f,
                    cap = StrokeCap.Round
                )
            }
        }

        // 4. Inner Counter-Rotating Violet/Magenta Arcs
        val innerRingR = minDim * 0.385f
        val innerTopLeft = Offset(cx - innerRingR, cy - innerRingR)
        val innerSize = Size(innerRingR * 2f, innerRingR * 2f)
        for (i in 0 until 2) {
            drawArc(
                color = secondaryGlow.copy(alpha = 0.62f * orbAlpha),
                startAngle = ringAngleB + i * 180f,
                sweepAngle = 78f,
                useCenter = false,
                topLeft = innerTopLeft,
                size = innerSize,
                style = Stroke(width = ringStroke * 0.9f, cap = StrokeCap.Round)
            )
        }

        // 5. Inner Core Plasma Glow
        val coreGlowR = minDim * 0.25f * radiusScale
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(
                    coreColor.copy(alpha = 0.28f * orbAlpha),
                    secondaryGlow.copy(alpha = 0.10f * orbAlpha),
                    Color.Transparent
                ),
                center = center,
                radius = coreGlowR
            ),
            radius = coreGlowR,
            center = center
        )

        // 6. Glowing 3D Fibonacci Particle Sphere
        val baseRadius = (minDim * 0.295f) * radiusScale
        val baseDotPx = (minDim * 0.0068f * dotScale).coerceAtLeast(1.1f)
        val hotCoreColor = if (palette.isDark) Color(0xFFF2FBFF) else coreColor

        val projected = ArrayList<FibonacciSphere.ProjectedPoint>(sphere.points.size)
        for (p in sphere.points) {
            projected.add(sphere.project(p, angleY, angleX, baseRadius, cx, cy))
        }
        projected.sortBy { it.depth }

        for (pt in projected) {
            val depthNorm = ((pt.depth + 1f) * 0.5f).coerceIn(0f, 1f)
            val radius = baseDotPx * (0.48f + 0.85f * depthNorm) * pt.perspective
            val alpha = ((0.18f + 0.82f * depthNorm) * orbAlpha).coerceIn(0.06f, 1f)
            val dotColor = when {
                depthNorm < 0.48f -> lerp(secondaryGlow, coreColor, depthNorm / 0.48f)
                else -> lerp(coreColor, hotCoreColor, ((depthNorm - 0.48f) / 0.52f) * 0.72f)
            }
            if (!isCompact && depthNorm > 0.84f && orbAlpha > 0.6f) {
                drawCircle(
                    color = coreColor.copy(alpha = alpha * 0.24f),
                    radius = radius * 2.1f,
                    center = Offset(pt.screenX, pt.screenY)
                )
            }
            drawCircle(
                color = dotColor.copy(alpha = alpha),
                radius = radius,
                center = Offset(pt.screenX, pt.screenY)
            )
        }
    }
}
