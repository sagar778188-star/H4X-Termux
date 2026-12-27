package com.h4x.assistant.ui.home

import android.content.Intent
import android.graphics.BitmapFactory
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.h4x.assistant.agent.NotesStore
import com.h4x.assistant.data.PluginManager
import com.h4x.assistant.service.H4XController
import com.h4x.assistant.tools.ImageGenerator
import com.h4x.assistant.ui.orb.OrbState
import com.h4x.assistant.ui.theme.H4XIcons
import com.h4x.assistant.ui.theme.H4XTypography
import com.h4x.assistant.ui.theme.LocalH4XPalette
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class SaraView {
    HOME,
    LIBRARY,
    IMAGES,
    VIDEOS,
    SCHEDULED,
    PLUGINS
}

// Translucent borderless liquid-glass fills (zero hard borders so live wallpaper shines right through)
val GlassPillFill = Color(0x52161822)
val GlassCardFill = Color(0x3D12141E)
val GlassCardFillStrong = Color(0x66161924)
val GlassSheetFill = Color(0xC911131B)
val GlassDrawerFill = Color(0xBA090B12)
val LiveBlueButton = Color(0xD91C2F72)

val AvatarRingBrush = Brush.sweepGradient(
    listOf(Color(0xFF4285F4), Color(0xFF7B61FF), Color(0xFFC58AF9), Color(0xFF00E5FF), Color(0xFF4285F4))
)

// ==================== ICONS & SPARKLE ====================

@Composable
fun GeminiSparkle(size: Dp = 40.dp, modifier: Modifier = Modifier, monochrome: Color? = null) {
    Canvas(modifier = modifier.size(size)) {
        val s = this.size.minDimension
        val c = s / 2f
        val path = Path().apply {
            moveTo(c, s * 0.04f)
            cubicTo(c, s * 0.30f, s * 0.70f, c, s * 0.96f, c)
            cubicTo(s * 0.70f, c, c, s * 0.70f, c, s * 0.96f)
            cubicTo(c, s * 0.70f, s * 0.30f, c, s * 0.04f, c)
            cubicTo(s * 0.30f, c, c, s * 0.30f, c, s * 0.04f)
            close()
        }
        if (monochrome != null) {
            drawPath(path, monochrome)
        } else {
            drawPath(
                path,
                Brush.linearGradient(
                    colors = listOf(
                        Color(0xFFEA4335),
                        Color(0xFFFBBC05),
                        Color(0xFF34A853),
                        Color(0xFF4285F4)
                    ),
                    start = Offset(0f, 0f),
                    end = Offset(s, s)
                )
            )
        }
    }
}

@Composable
fun GeminiHamburgerIcon(color: Color = Color(0xFFE3E3E3), size: Dp = 20.dp) {
    Canvas(modifier = Modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val sw = 2.dp.toPx()
        drawLine(color, Offset(w * 0.08f, h * 0.34f), Offset(w * 0.92f, h * 0.34f), sw, StrokeCap.Round)
        drawLine(color, Offset(w * 0.08f, h * 0.66f), Offset(w * 0.92f, h * 0.66f), sw, StrokeCap.Round)
    }
}

@Composable
fun GeminiWaveformIcon(color: Color = Color(0xFFE3E3E3), size: Dp = 20.dp) {
    Canvas(modifier = Modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val sw = 2.1.dp.toPx()
        drawLine(color, Offset(w * 0.20f, h * 0.40f), Offset(w * 0.20f, h * 0.60f), sw, StrokeCap.Round)
        drawLine(color, Offset(w * 0.40f, h * 0.24f), Offset(w * 0.40f, h * 0.76f), sw, StrokeCap.Round)
        drawLine(color, Offset(w * 0.60f, h * 0.32f), Offset(w * 0.60f, h * 0.68f), sw, StrokeCap.Round)
        drawLine(color, Offset(w * 0.80f, h * 0.44f), Offset(w * 0.80f, h * 0.56f), sw, StrokeCap.Round)
    }
}

@Composable
fun GeminiTempChatIcon(color: Color = Color(0xFFE3E3E3), size: Dp = 21.dp) {
    Canvas(modifier = Modifier.size(size)) {
        val s = this.size.minDimension
        val sw = 1.6.dp.toPx()
        drawCircle(
            color = color.copy(alpha = 0.85f),
            radius = s * 0.40f,
            style = Stroke(width = sw)
        )
        val p = Path().apply {
            moveTo(s * 0.62f, s * 0.32f)
            lineTo(s * 0.70f, s * 0.40f)
            lineTo(s * 0.46f, s * 0.64f)
            lineTo(s * 0.36f, s * 0.64f)
            lineTo(s * 0.36f, s * 0.54f)
            close()
        }
        drawPath(p, color, style = Stroke(sw, join = StrokeJoin.Round))
    }
}

@Composable
fun GeminiPlusIcon(color: Color = Color(0xFFE3E3E3), size: Dp = 20.dp) {
    Canvas(modifier = Modifier.size(size)) {
        val s = this.size.minDimension
        val sw = 2.dp.toPx()
        drawLine(color, Offset(s * 0.5f, s * 0.18f), Offset(s * 0.5f, s * 0.82f), sw, StrokeCap.Round)
        drawLine(color, Offset(s * 0.18f, s * 0.5f), Offset(s * 0.82f, s * 0.5f), sw, StrokeCap.Round)
    }
}

@Composable
fun GeminiArrowUpIcon(color: Color = Color.White, size: Dp = 18.dp) {
    Canvas(modifier = Modifier.size(size)) {
        val s = this.size.minDimension
        val sw = 2.2.dp.toPx()
        drawLine(color, Offset(s * 0.5f, s * 0.82f), Offset(s * 0.5f, s * 0.20f), sw, StrokeCap.Round)
        val path = Path().apply {
            moveTo(s * 0.24f, s * 0.44f)
            lineTo(s * 0.5f, s * 0.18f)
            lineTo(s * 0.76f, s * 0.44f)
        }
        drawPath(path, color, style = Stroke(sw, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

@Composable
fun GeminiCloseIcon(color: Color = Color(0xFFE3E3E3), size: Dp = 20.dp) {
    Canvas(modifier = Modifier.size(size)) {
        val s = this.size.minDimension
        val sw = 2.dp.toPx()
        drawLine(color, Offset(s * 0.22f, s * 0.22f), Offset(s * 0.78f, s * 0.78f), sw, StrokeCap.Round)
        drawLine(color, Offset(s * 0.78f, s * 0.22f), Offset(s * 0.22f, s * 0.78f), sw, StrokeCap.Round)
    }
}

@Composable
fun GeminiSearchIcon(color: Color = Color(0xFFE3E3E3), size: Dp = 19.dp) {
    Canvas(modifier = Modifier.size(size)) {
        val s = this.size.minDimension
        val sw = 1.9.dp.toPx()
        drawCircle(color, radius = s * 0.28f, center = Offset(s * 0.44f, s * 0.44f), style = Stroke(sw))
        drawLine(color, Offset(s * 0.64f, s * 0.64f), Offset(s * 0.86f, s * 0.86f), sw, StrokeCap.Round)
    }
}

@Composable
fun GeminiCaretDownIcon(color: Color = Color(0xFF9AA0A6), size: Dp = 12.dp) {
    Canvas(modifier = Modifier.size(size)) {
        val s = this.size.minDimension
        val sw = 1.8.dp.toPx()
        val p = Path().apply {
            moveTo(s * 0.18f, s * 0.34f)
            lineTo(s * 0.50f, s * 0.68f)
            lineTo(s * 0.82f, s * 0.34f)
        }
        drawPath(p, color, style = Stroke(sw, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

/** Subtle bottom ambient blue glow from the HTML clone (translucent so wallpaper stays crisp). */
@Composable
fun GeminiAmbientGlow(modifier: Modifier = Modifier) {
    Canvas(modifier = modifier.fillMaxSize()) {
        drawRect(
            brush = Brush.verticalGradient(
                colorStops = arrayOf(
                    0.0f to Color.Transparent,
                    0.58f to Color.Transparent,
                    0.86f to Color(0x28101E58),
                    1.0f to Color(0x521C3EAA)
                )
            )
        )
    }
}

// ==================== ROTATING LIVE DIAMOND ORB ====================

/**
 * Exact compact rotating 4-sided morphing diamond orb from `Google Gemini Mobile App Clone.html`.
 */
@Composable
fun LiveDiamondOrb(
    orbState: OrbState,
    audioLevel: Float,
    muted: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val transition = rememberInfiniteTransition(label = "live_diamond")
    val spin by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(
                durationMillis = if (orbState == OrbState.SPEAKING) 2400 else 5600,
                easing = LinearEasing
            )
        ),
        label = "diamond_spin"
    )
    val pulse by transition.animateFloat(
        initialValue = 0.94f,
        targetValue = 1.09f,
        animationSpec = infiniteRepeatable(
            animation = tween(
                durationMillis = if (orbState == OrbState.SPEAKING) 420 else 1500
            ),
            repeatMode = RepeatMode.Reverse
        ),
        label = "diamond_pulse"
    )

    val audioBoost = if (muted) 0f else (audioLevel.coerceIn(0f, 1f) * 0.16f)
    val finalScale = if (muted) 0.92f else (pulse + audioBoost)
    val rotation = if (muted) 45f else spin

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(64.dp)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick
            )
    ) {
        // Outer glow halo
        Box(
            modifier = Modifier
                .size(54.dp)
                .scale(finalScale * 1.08f)
                .rotate(rotation)
                .clip(RoundedCornerShape(16.dp))
                .alpha(if (muted) 0.15f else if (orbState == OrbState.SPEAKING) 0.90f else 0.65f)
                .background(
                    Brush.sweepGradient(
                        if (muted) listOf(Color(0xFF5A5D66), Color(0xFF3E4047))
                        else listOf(Color(0xFF4285F4), Color(0xFF7B61FF), Color(0xFF00E5FF), Color(0xFFC58AF9), Color(0xFF4285F4))
                    )
                )
        )
        // Main 4-sided diamond
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(44.dp)
                .scale(finalScale)
                .rotate(rotation)
                .clip(RoundedCornerShape(13.dp))
                .background(
                    if (muted) {
                        Brush.linearGradient(listOf(Color(0xFF4B4E56), Color(0xFF2B2D33)))
                    } else {
                        Brush.linearGradient(
                            listOf(
                                Color(0xFFA8C7FA),
                                Color(0xFF4285F4),
                                Color(0xFF7B61FF),
                                Color(0xFF00E5FF)
                            )
                        )
                    }
                )
        ) {
            // Inner counter-rotating bright core
            Box(
                modifier = Modifier
                    .size(16.dp)
                    .rotate(-rotation * 1.4f)
                    .clip(RoundedCornerShape(5.dp))
                    .background(Color.White.copy(alpha = if (muted) 0.25f else 0.88f))
            )
        }
    }
}

// ==================== GEMINI LIVE FULL-SCREEN OVERLAY ====================

@Composable
fun GeminiLiveOverlay(
    orbState: OrbState,
    audioLevel: Float,
    micMuted: Boolean,
    visionEnabled: Boolean,
    echoGuardEnabled: Boolean,
    statusText: String,
    latestCaption: String,
    onToggleMute: () -> Unit,
    onToggleVision: () -> Unit,
    onToggleEchoGuard: () -> Unit,
    onDiamondTap: () -> Unit,
    onClose: () -> Unit
) {
    val palette = LocalH4XPalette.current
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.56f))
    ) {
        GeminiAmbientGlow()

        Column(
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .padding(horizontal = 20.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            // Top Minimal Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(
                                when {
                                    micMuted -> palette.danger
                                    orbState == OrbState.SPEAKING -> palette.accentMagenta
                                    orbState == OrbState.THINKING -> palette.accentViolet
                                    else -> Color(0xFFA8C7FA)
                                }
                            )
                    )
                    Text(
                        text = "Sara Live",
                        style = H4XTypography.bodyMedium.copy(fontSize = 17.sp),
                        color = Color.White
                    )
                }

                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(99.dp))
                        .background(Color.White.copy(alpha = 0.12f))
                        .padding(horizontal = 12.dp, vertical = 5.dp)
                ) {
                    Text(
                        text = if (micMuted) "Muted" else statusText,
                        style = H4XTypography.captionMono.copy(fontWeight = FontWeight.SemiBold),
                        color = Color(0xFFE3E3E3),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            // Bottom Sleek Floating Voice Control Bar
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 14.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                if (latestCaption.isNotBlank()) {
                    Text(
                        text = latestCaption,
                        style = H4XTypography.bodyLight,
                        color = Color(0xFFEAF0FA),
                        textAlign = TextAlign.Center,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 10.dp)
                    )
                } else {
                    Text(
                        text = if (micMuted) "Microphone muted" else "Tap the diamond or speak naturally",
                        style = H4XTypography.captionMono,
                        color = Color(0xFFC4C7C5),
                        textAlign = TextAlign.Center
                    )
                }

                // Compact quick voice toggles (Vision & Echo Guard)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    MiniGlassPill(
                        label = if (visionEnabled) "Vision ON" else "Vision OFF",
                        active = visionEnabled,
                        activeColor = palette.accentViolet,
                        onClick = onToggleVision
                    )
                    MiniGlassPill(
                        label = if (echoGuardEnabled) "Guard ON" else "Duplex",
                        active = echoGuardEnabled,
                        activeColor = palette.success,
                        onClick = onToggleEchoGuard
                    )
                }

                // Main floating capsule control bar (matches HTML clone!)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp)
                        .clip(RoundedCornerShape(99.dp))
                        .background(GlassCardFillStrong)
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // Left: Mute / Unmute Mic
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(50.dp)
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = 0.12f))
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = onToggleMute
                            )
                    ) {
                        if (micMuted) {
                            H4XIcons.MicOff(color = Color(0xFFFF6B81), size = 22.dp)
                        } else {
                            H4XIcons.Mic(color = Color.White, size = 22.dp)
                        }
                    }

                    // Center: Rotating 4-sided morphing Diamond
                    LiveDiamondOrb(
                        orbState = orbState,
                        audioLevel = audioLevel,
                        muted = micMuted,
                        onClick = onDiamondTap
                    )

                    // Right: Hang-up / Close X
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(50.dp)
                            .clip(CircleShape)
                            .background(Color(0xFFEA4335))
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = onClose
                            )
                    ) {
                        GeminiCloseIcon(color = Color.White, size = 21.dp)
                    }
                }
            }
        }
    }
}

@Composable
private fun MiniGlassPill(
    label: String,
    active: Boolean,
    activeColor: Color,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(99.dp))
            .background(if (active) activeColor.copy(alpha = 0.22f) else Color.White.copy(alpha = 0.08f))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick
            )
            .padding(horizontal = 14.dp, vertical = 6.dp)
    ) {
        Text(
            text = label,
            style = H4XTypography.captionMono.copy(fontWeight = FontWeight.SemiBold),
            color = if (active) activeColor else Color(0xFFD0D4DC)
        )
    }
}

// ==================== DRAWER (HTML CLONE, TRANSLUCENT GLASS) ====================

@Composable
fun GeminiNavDrawer(
    visible: Boolean,
    activeView: SaraView,
    userName: String,
    licenseLabel: String,
    chatEntries: List<H4XController.ChatEntry>,
    onClose: () -> Unit,
    onNewChat: () -> Unit,
    onSelectView: (SaraView) -> Unit,
    onOpenTermux: () -> Unit,
    onSelectHistoryPrompt: (String) -> Unit,
    onOpenAccount: () -> Unit,
    onOpenSettings: () -> Unit
) {
    var searchOpen by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }

    val userPrompts = remember(chatEntries, searchQuery) {
        chatEntries
            .filter { it.role == H4XController.ChatRole.USER }
            .map { it.text.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .reversed()
            .filter { searchQuery.isBlank() || it.contains(searchQuery, ignoreCase = true) }
            .take(16)
    }

    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(180)),
        exit = fadeOut(tween(180))
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.45f))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onClose
                )
        )
    }

    AnimatedVisibility(
        visible = visible,
        enter = slideInHorizontally(tween(260)) { -it },
        exit = slideOutHorizontally(tween(220)) { -it }
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(GlassDrawerFill)
                .safeDrawingPadding()
        ) {
            // Drawer Header
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 14.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Sara",
                    style = H4XTypography.titleLight.copy(fontSize = 22.sp),
                    color = Color.White
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(38.dp)
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = if (searchOpen) 0.14f else 0.06f))
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null
                            ) {
                                searchOpen = !searchOpen
                                if (!searchOpen) searchQuery = ""
                            }
                    ) {
                        GeminiSearchIcon(color = Color(0xFFE3E3E3), size = 18.dp)
                    }
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(38.dp)
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = 0.06f))
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = onClose
                            )
                    ) {
                        GeminiCloseIcon(color = Color(0xFFE3E3E3), size = 18.dp)
                    }
                }
            }

            if (searchOpen) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp, vertical = 4.dp)
                        .clip(RoundedCornerShape(99.dp))
                        .background(GlassCardFillStrong)
                        .padding(horizontal = 16.dp, vertical = 10.dp)
                ) {
                    if (searchQuery.isEmpty()) {
                        Text(
                            text = "Search chats…",
                            style = H4XTypography.bodyLight,
                            color = Color(0xFF9AA0A6)
                        )
                    }
                    BasicTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        singleLine = true,
                        textStyle = H4XTypography.bodyLight.copy(color = Color.White),
                        cursorBrush = SolidColor(Color(0xFFA8C7FA)),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }

            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 14.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                DrawerNavItem("New chat", active = false, icon = { GeminiTempChatIcon(it, 18.dp) }) {
                    onNewChat()
                    onClose()
                }
                DrawerNavItem("Library", active = activeView == SaraView.LIBRARY, icon = { H4XIcons.Note(it, 18.dp) }) {
                    onSelectView(SaraView.LIBRARY)
                    onClose()
                }
                DrawerNavItem("Images", active = activeView == SaraView.IMAGES, icon = { H4XIcons.Spark(it, 18.dp) }) {
                    onSelectView(SaraView.IMAGES)
                    onClose()
                }
                DrawerNavItem("Scheduled", active = activeView == SaraView.SCHEDULED, icon = { H4XIcons.Cpu(it, 18.dp) }) {
                    onSelectView(SaraView.SCHEDULED)
                    onClose()
                }
                DrawerNavItem("Plugins & Skills", active = activeView == SaraView.PLUGINS, icon = { H4XIcons.Palette(it, 18.dp) }) {
                    onSelectView(SaraView.PLUGINS)
                    onClose()
                }
                DrawerNavItem("Videos", active = activeView == SaraView.VIDEOS, icon = { H4XIcons.Eye(it, 18.dp) }) {
                    onSelectView(SaraView.VIDEOS)
                    onClose()
                }
                DrawerNavItem("Termux Shell", active = false, icon = { H4XIcons.Terminal(Color(0xFF4DFFB8), 18.dp) }) {
                    onOpenTermux()
                    onClose()
                }

                Spacer(modifier = Modifier.height(14.dp))
                Text(
                    text = "Recent",
                    style = H4XTypography.captionMono.copy(fontWeight = FontWeight.SemiBold),
                    color = Color(0xFF9AA0A6),
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                )

                if (userPrompts.isEmpty()) {
                    Text(
                        text = if (searchQuery.isBlank()) "Your recent prompts will show here" else "No matching chats",
                        style = H4XTypography.captionMono,
                        color = Color(0xFF8B9098),
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                    )
                } else {
                    userPrompts.forEach { prompt ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .clickable {
                                    onSelectHistoryPrompt(prompt)
                                    onClose()
                                }
                                .padding(horizontal = 12.dp, vertical = 11.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = prompt,
                                style = H4XTypography.bodyLight,
                                color = Color.White,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }

            // Bottom Pinned Profile Bar (Rainbow avatar ring + Name + Settings gear)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color.Black.copy(alpha = 0.28f))
                    .padding(horizontal = 18.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier
                        .weight(1f)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) {
                            onClose()
                            onOpenAccount()
                        }
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(AvatarRingBrush)
                            .padding(2.dp)
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .fillMaxSize()
                                .clip(CircleShape)
                                .background(Color(0xFFB554D6))
                        ) {
                            Text(
                                text = userName.firstOrNull()?.uppercase() ?: "S",
                                style = H4XTypography.bodyMedium,
                                color = Color.White
                            )
                        }
                    }
                    Column {
                        Text(
                            text = userName.replaceFirstChar { it.uppercase() },
                            style = H4XTypography.bodyMedium,
                            color = Color.White,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = licenseLabel.uppercase(),
                            style = H4XTypography.captionMono,
                            color = Color(0xFFA8C7FA),
                            maxLines = 1
                        )
                    }
                }
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.08f))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) {
                            onClose()
                            onOpenSettings()
                        }
                ) {
                    H4XIcons.Settings(color = Color(0xFFE3E3E3), size = 19.dp)
                }
            }
        }
    }
}

@Composable
private fun DrawerNavItem(
    label: String,
    active: Boolean,
    icon: @Composable (Color) -> Unit,
    onClick: () -> Unit
) {
    val tint = if (active) Color(0xFFA8C7FA) else Color(0xFFE3E3E3)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(if (active) Color.White.copy(alpha = 0.11f) else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        icon(tint)
        Text(
            text = label,
            style = H4XTypography.bodyMedium.copy(fontWeight = if (active) FontWeight.Bold else FontWeight.Medium),
            color = if (active) Color.White else Color(0xFFE9ECF2)
        )
    }
}

// ==================== BOTTOM SHEETS & ACCOUNT MODAL ====================

@Composable
fun GeminiModelSheet(
    visible: Boolean,
    currentEngineMode: String,
    onSelect: (mode: String, label: String) -> Unit,
    onClose: () -> Unit
) {
    SheetOverlay(visible = visible, onClose = onClose) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = "Choose your engine",
                style = H4XTypography.bodyMedium.copy(fontSize = 16.sp),
                color = Color.White,
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp)
            )
            ModelOptionRow(
                title = "Sara Hybrid",
                subtitle = "Gemini Live + smart offline fallback",
                selected = currentEngineMode == "hybrid",
                onClick = { onSelect("hybrid", "Hybrid"); onClose() }
            )
            ModelOptionRow(
                title = "Gemini Live",
                subtitle = "Fast multimodal voice, vision & tools",
                selected = currentEngineMode == "gemini",
                onClick = { onSelect("gemini", "Gemini"); onClose() }
            )
            ModelOptionRow(
                title = "Qwen Offline",
                subtitle = "Local Termux llama.cpp private mode",
                selected = currentEngineMode == "qwen_offline",
                onClick = { onSelect("qwen_offline", "Qwen"); onClose() }
            )
        }
    }
}

@Composable
private fun ModelOptionRow(
    title: String,
    subtitle: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(if (selected) Color.White.copy(alpha = 0.14f) else Color.White.copy(alpha = 0.05f))
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 13.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, style = H4XTypography.bodyMedium, color = Color.White)
            Text(text = subtitle, style = H4XTypography.captionMono, color = Color(0xFFAAB0BC))
        }
        if (selected) {
            Box(
                modifier = Modifier
                    .size(10.dp)
                    .clip(CircleShape)
                    .background(Color(0xFFA8C7FA))
            )
        }
    }
}

@Composable
fun GeminiPlusSheet(
    visible: Boolean,
    onSelectView: (SaraView) -> Unit,
    onOpenTermux: () -> Unit,
    onToggleCoach: () -> Unit,
    onPaste: () -> Unit,
    onClose: () -> Unit
) {
    SheetOverlay(visible = visible, onClose = onClose) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceEvenly
        ) {
            PlusActionTile("Images", Color(0xFFC58AF9), { H4XIcons.Spark(it, 22.dp) }) {
                onClose(); onSelectView(SaraView.IMAGES)
            }
            PlusActionTile("Videos", Color(0xFFFF75A8), { H4XIcons.Eye(it, 22.dp) }) {
                onClose(); onSelectView(SaraView.VIDEOS)
            }
            PlusActionTile("Plugins", Color(0xFF4DFFB8), { H4XIcons.Cpu(it, 22.dp) }) {
                onClose(); onSelectView(SaraView.PLUGINS)
            }
            PlusActionTile("Termux", Color(0xFFA8C7FA), { H4XIcons.Terminal(it, 22.dp) }) {
                onClose(); onOpenTermux()
            }
        }
        Spacer(modifier = Modifier.height(6.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly
        ) {
            PlusActionTile("Library", Color(0xFFFFD166), { H4XIcons.Note(it, 22.dp) }) {
                onClose(); onSelectView(SaraView.LIBRARY)
            }
            PlusActionTile("Coach", Color(0xFF4CF0FF), { H4XIcons.Shield(it, 22.dp) }) {
                onClose(); onToggleCoach()
            }
            PlusActionTile("Tasks", Color(0xFFB388FF), { H4XIcons.Chat(it, 22.dp) }) {
                onClose(); onSelectView(SaraView.SCHEDULED)
            }
            PlusActionTile("Paste", Color(0xFFE3E3E3), { H4XIcons.Key(it, 22.dp) }) {
                onClose(); onPaste()
            }
        }
    }
}

@Composable
private fun PlusActionTile(
    label: String,
    accent: Color,
    icon: @Composable (Color) -> Unit,
    onClick: () -> Unit
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(7.dp),
        modifier = Modifier
            .width(74.dp)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick
            )
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(52.dp)
                .clip(RoundedCornerShape(18.dp))
                .background(accent.copy(alpha = 0.16f))
        ) {
            icon(accent)
        }
        Text(
            text = label,
            style = H4XTypography.captionMono,
            color = Color(0xFFDDE2EC),
            maxLines = 1
        )
    }
}

@Composable
fun GeminiAccountModal(
    visible: Boolean,
    userName: String,
    licenseLabel: String,
    apiSummary: String,
    talkMode: String,
    voiceGenderLabel: String,
    useCursive: Boolean,
    onClose: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenApiKeys: () -> Unit,
    onOpenPlugins: () -> Unit,
    onOpenPhoneControl: () -> Unit,
    onToggleTalkMode: () -> Unit,
    onToggleVoiceGender: () -> Unit,
    onToggleFont: () -> Unit
) {
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(200)),
        exit = fadeOut(tween(180))
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.68f))
                .safeDrawingPadding()
                .padding(horizontal = 18.dp, vertical = 14.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = 0.1f))
                            .clickable(onClick = onClose)
                    ) {
                        GeminiCloseIcon(color = Color.White, size = 19.dp)
                    }
                }

                // Card 1: Profile & API Keys
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(26.dp))
                        .background(GlassCardFillStrong)
                        .padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(54.dp)
                                .clip(CircleShape)
                                .background(AvatarRingBrush)
                                .padding(2.5.dp)
                        ) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .clip(CircleShape)
                                    .background(Color(0xFFB554D6))
                            ) {
                                Text(
                                    text = userName.firstOrNull()?.uppercase() ?: "S",
                                    style = H4XTypography.titleLight,
                                    color = Color.White
                                )
                            }
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = userName.replaceFirstChar { it.uppercase() },
                                style = H4XTypography.bodyMedium.copy(fontSize = 18.sp),
                                color = Color.White
                            )
                            Text(
                                text = "API: $apiSummary",
                                style = H4XTypography.captionMono,
                                color = Color(0xFFB9C0CC)
                            )
                            Text(
                                text = licenseLabel.uppercase(),
                                style = H4XTypography.captionMono.copy(fontWeight = FontWeight.Bold),
                                color = Color(0xFFA8C7FA)
                            )
                        }
                    }

                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(99.dp))
                            .background(Color.White.copy(alpha = 0.12f))
                            .clickable { onClose(); onOpenApiKeys() }
                            .padding(vertical = 11.dp)
                    ) {
                        Text(
                            text = "Manage Dual API Keys",
                            style = H4XTypography.statusMono.copy(fontWeight = FontWeight.Bold),
                            color = Color.White
                        )
                    }
                }

                // Card 2: Quick Voice / Mode Controls
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(26.dp))
                        .background(GlassCardFillStrong)
                ) {
                    ModalMenuRow("Talk Mode", if (talkMode == "personal") "Personal" else "Public", onClick = onToggleTalkMode)
                    ModalMenuRow("Voice Gender", voiceGenderLabel.replaceFirstChar { it.uppercase() }, onClick = onToggleVoiceGender)
                    ModalMenuRow("Font Style", if (useCursive) "Cursive" else "Normal", onClick = onToggleFont)
                }

                // Card 3: Core Navigation
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(26.dp))
                        .background(GlassCardFillStrong)
                ) {
                    ModalMenuRow("All Settings", "Open") { onClose(); onOpenSettings() }
                    ModalMenuRow("Plugins & Video Packs", "Studio") { onClose(); onOpenPlugins() }
                    ModalMenuRow("Phone Control (Accessibility)", "Fix / Check") { onClose(); onOpenPhoneControl() }
                }
            }
        }
    }
}

@Composable
private fun ModalMenuRow(label: String, trailing: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 14.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(text = label, style = H4XTypography.bodyMedium, color = Color.White)
        Text(text = trailing, style = H4XTypography.captionMono, color = Color(0xFFA8C7FA))
    }
}

@Composable
private fun SheetOverlay(
    visible: Boolean,
    onClose: () -> Unit,
    content: @Composable () -> Unit
) {
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(180)),
        exit = fadeOut(tween(160))
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.50f))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onClose
                )
        )
    }
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
        AnimatedVisibility(
            visible = visible,
            enter = slideInVertically(tween(240)) { it },
            exit = slideOutVertically(tween(200)) { it }
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp))
                    .background(GlassSheetFill)
                    .padding(horizontal = 20.dp, vertical = 16.dp)
            ) {
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterHorizontally)
                        .width(40.dp)
                        .height(4.dp)
                        .clip(RoundedCornerShape(99.dp))
                        .background(Color.White.copy(alpha = 0.25f))
                )
                Spacer(modifier = Modifier.height(14.dp))
                content()
                Spacer(modifier = Modifier.height(10.dp))
            }
        }
    }
}

// ==================== SUB-VIEWS: LIBRARY, IMAGES, VIDEOS, SCHEDULED ====================

@Composable
fun GeminiLibraryView(
    latestGenImage: ImageGenerator.GeneratedImage?,
    onOpenPrompt: (String) -> Unit,
    onOpenPlugins: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val notesStore = remember { NotesStore.get(context.applicationContext) }
    val notes by notesStore.notes.collectAsState()
    val fmt = remember { SimpleDateFormat("dd MMM yyyy, HH:mm", Locale.getDefault()) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(text = "Documents & Notes", style = H4XTypography.bodyMedium.copy(fontSize = 16.sp), color = Color.White)

        if (notes.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(20.dp))
                    .background(GlassCardFill)
                    .clickable { onOpenPrompt("Save a note: ") }
                    .padding(18.dp)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(text = "No saved notes yet", style = H4XTypography.bodyMedium, color = Color.White)
                    Text(
                        text = "Ask Sara to save notes or code snippets — they appear right here.",
                        style = H4XTypography.captionMono,
                        color = Color(0xFFB4BCC9)
                    )
                }
            }
        } else {
            notes.take(12).forEach { note ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .background(GlassCardFill)
                        .clickable { onOpenPrompt("Read note: ${note.title}") }
                        .padding(15.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    H4XIcons.Note(color = Color(0xFFA8C7FA), size = 20.dp)
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = note.title.ifBlank { "Untitled Note" },
                            style = H4XTypography.bodyMedium,
                            color = Color.White,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = fmt.format(Date(note.createdAt)),
                            style = H4XTypography.captionMono,
                            color = Color(0xFF9AA0A6)
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(6.dp))
        Text(text = "Media & Studio", style = H4XTypography.bodyMedium.copy(fontSize = 16.sp), color = Color.White)

        if (latestGenImage != null) {
            val bmp = remember(latestGenImage.id) {
                runCatching {
                    BitmapFactory.decodeByteArray(latestGenImage.bytes, 0, latestGenImage.bytes.size)?.asImageBitmap()
                }.getOrNull()
            }
            if (bmp != null) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(20.dp))
                        .background(GlassCardFill)
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Image(
                        bitmap = bmp,
                        contentDescription = latestGenImage.prompt,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(170.dp)
                            .clip(RoundedCornerShape(14.dp))
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = latestGenImage.prompt,
                            style = H4XTypography.captionMono,
                            color = Color.White,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        if (latestGenImage.shareUri != null) {
                            Text(
                                text = "Share",
                                style = H4XTypography.captionMono.copy(fontWeight = FontWeight.Bold),
                                color = Color(0xFFA8C7FA),
                                modifier = Modifier
                                    .clickable {
                                        val send = Intent(Intent.ACTION_SEND).apply {
                                            type = latestGenImage.mimeType
                                            putExtra(Intent.EXTRA_STREAM, latestGenImage.shareUri)
                                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                        }
                                        runCatching {
                                            context.startActivity(Intent.createChooser(send, "Share image").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                                        }
                                    }
                                    .padding(horizontal = 8.dp, vertical = 2.dp)
                            )
                        }
                    }
                }
            }
        }

        // Quick 3-tile shortcut grid matching the HTML clone Media feel
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MediaQuickTile("AI Images", listOf(Color(0xFF1F3A5F), Color(0xFF3E1E5C)), Modifier.weight(1f)) {
                onOpenPrompt("/img cyberpunk glowing neon portrait")
            }
            MediaQuickTile("Video Studio", listOf(Color(0xFF133A3E), Color(0xFF1F1226)), Modifier.weight(1f)) {
                onOpenPlugins()
            }
            MediaQuickTile("Termux", listOf(Color(0xFF0E2A22), Color(0xFF182436)), Modifier.weight(1f)) {
                onOpenPrompt("Show my Termux files")
            }
        }
        Spacer(modifier = Modifier.height(16.dp))
    }
}

@Composable
private fun MediaQuickTile(
    title: String,
    gradient: List<Color>,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Box(
        contentAlignment = Alignment.BottomStart,
        modifier = modifier
            .aspectRatio(1f)
            .clip(RoundedCornerShape(18.dp))
            .background(Brush.linearGradient(gradient.map { it.copy(alpha = 0.72f) }))
            .clickable(onClick = onClick)
            .padding(10.dp)
    ) {
        Text(
            text = title,
            style = H4XTypography.captionMono.copy(fontWeight = FontWeight.Bold),
            color = Color.White
        )
    }
}

@Composable
fun GeminiImagesView(
    onGeneratePrompt: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val templates = remember {
        listOf(
            Triple("Neon Cyber", listOf(Color(0xFF0D2D42), Color(0xFF3B1A5A)), "cyberpunk neon glowing city portrait, ultra detailed"),
            Triple("Anime Glow", listOf(Color(0xFF1A3A2C), Color(0xFF0E1D33)), "stunning anime character under glowing sakura moonlight"),
            Triple("Poster Pro", listOf(Color(0xFF4A251B), Color(0xFF1E1422)), "cinematic movie poster typography dark atmospheric lighting"),
            Triple("3D Icon", listOf(Color(0xFF1F385E), Color(0xFF0D1E2E)), "minimalist glossy 3D glass app icon on pure dark background"),
            Triple("Chibi Art", listOf(Color(0xFF5D3D4A), Color(0xFF28192A)), "cute stylized chibi cyberpunk mascot with glowing headset"),
            Triple("Wallpaper", listOf(Color(0xFF1A2844), Color(0xFF2A1438)), "ultra hd abstract liquid glass aurora wallpaper 9:16")
        )
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        GeminiSparkle(size = 38.dp)
        Spacer(modifier = Modifier.height(10.dp))
        Text(
            text = "Try a template or describe an idea in chat",
            style = H4XTypography.bodyMedium.copy(fontSize = 20.sp),
            color = Color.White,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 16.dp)
        )
        Text(
            text = "Powered by your Gemini API Keys",
            style = H4XTypography.captionMono,
            color = Color(0xFFC4C7C5),
            modifier = Modifier.padding(top = 4.dp, bottom = 18.dp)
        )

        templates.chunked(3).forEach { rowItems ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                rowItems.forEach { (title, colors, prompt) ->
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .aspectRatio(0.74f)
                            .clip(RoundedCornerShape(18.dp))
                            .background(Brush.verticalGradient(colors.map { it.copy(alpha = 0.78f) }))
                            .clickable { onGeneratePrompt("/img $prompt") }
                            .padding(10.dp),
                        contentAlignment = Alignment.BottomStart
                    ) {
                        Text(
                            text = title,
                            style = H4XTypography.captionMono.copy(fontWeight = FontWeight.Bold),
                            color = Color.White
                        )
                    }
                }
            }
        }
        Spacer(modifier = Modifier.height(16.dp))
    }
}

@Composable
fun GeminiVideosView(
    onOpenPluginsStudio: (pluginId: String?) -> Unit,
    onRunVideoPrompt: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val pluginManager = remember { PluginManager.get(context.applicationContext) }
    var activeFilter by remember { mutableStateOf("All") }
    var videoDraft by remember { mutableStateOf("") }
    val filters = listOf("All", "Reels", "Captions", "Thumbnails", "Tools")

    Column(
        modifier = modifier.fillMaxSize()
    ) {
        // Filter Pills
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            filters.forEach { filter ->
                val selected = filter == activeFilter
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(99.dp))
                        .background(if (selected) Color.White.copy(alpha = 0.18f) else GlassCardFill)
                        .clickable { activeFilter = filter }
                        .padding(horizontal = 16.dp, vertical = 7.dp)
                ) {
                    Text(
                        text = filter,
                        style = H4XTypography.captionMono.copy(fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal),
                        color = if (selected) Color.White else Color(0xFFD5DAE3)
                    )
                }
            }
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Hero card (directly opens integrated Video Reel Plugin inside Sara!)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 9f)
                    .clip(RoundedCornerShape(24.dp))
                    .background(
                        Brush.linearGradient(
                            listOf(Color(0xA61E140B), Color(0xB36E4922), Color(0xA63B3318))
                        )
                    )
                    .clickable { onOpenPluginsStudio("reel-video-editor") }
                    .padding(18.dp),
                contentAlignment = Alignment.BottomStart
            ) {
                Column {
                    Text(
                        text = "9:16 Reel Editor",
                        style = H4XTypography.bodyMedium.copy(fontSize = 18.sp),
                        color = Color.White
                    )
                    Text(
                        text = "Trim, crop, cyberpunk filters & speed via FFmpeg plugin",
                        style = H4XTypography.captionMono,
                        color = Color(0xFFE7DFD3)
                    )
                }
            }

            // 2-column plugin cards
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .aspectRatio(1.1f)
                        .clip(RoundedCornerShape(22.dp))
                        .background(Brush.verticalGradient(listOf(Color(0xB3283058), Color(0xA6101830))))
                        .clickable { onOpenPluginsStudio("auto-subtitle-maker") }
                        .padding(14.dp),
                    contentAlignment = Alignment.BottomStart
                ) {
                    Column {
                        Text("Auto Subtitles", style = H4XTypography.bodyMedium, color = Color.White)
                        Text("Generate .SRT", style = H4XTypography.captionMono, color = Color(0xFFC5CEE0))
                    }
                }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .aspectRatio(1.1f)
                        .clip(RoundedCornerShape(22.dp))
                        .background(Brush.verticalGradient(listOf(Color(0xB34A2A3B), Color(0xA61F1220))))
                        .clickable { onOpenPluginsStudio("thumbnail-poster-maker") }
                        .padding(14.dp),
                    contentAlignment = Alignment.BottomStart
                ) {
                    Column {
                        Text("Thumbnails", style = H4XTypography.bodyMedium, color = Color.White)
                        Text("YouTube / Reels", style = H4XTypography.captionMono, color = Color(0xFFE2CCD6))
                    }
                }
            }

            val plugins by pluginManager.plugins.collectAsState()
            val loadedCount = plugins.count { it.enabled }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(20.dp))
                    .background(GlassCardFill)
                    .clickable { onOpenPluginsStudio(null) }
                    .padding(14.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Open Full Plugins Studio", style = H4XTypography.bodyMedium, color = Color.White)
                        Text("$loadedCount plugins ON · import ZIP / GitHub / edit SKILL.md", style = H4XTypography.captionMono, color = Color(0xFFB4BCC9))
                    }
                    H4XIcons.ChevronRight(color = Color(0xFFA8C7FA), size = 16.dp)
                }
            }
        }

        // Bottom Floating Video Composer Card (HTML clone)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp)
                .clip(RoundedCornerShape(26.dp))
                .background(GlassPillFill)
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier
                    .clip(RoundedCornerShape(99.dp))
                    .background(Color.White.copy(alpha = 0.14f))
                    .padding(horizontal = 12.dp, vertical = 5.dp)
            ) {
                Text("Videos Plugin", style = H4XTypography.captionMono.copy(fontWeight = FontWeight.Bold), color = Color.White)
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(modifier = Modifier.weight(1f)) {
                    if (videoDraft.isEmpty()) {
                        Text(
                            text = "Describe edit or open studio…",
                            style = H4XTypography.bodyLight,
                            color = Color(0xFFB6BCC8)
                        )
                    }
                    BasicTextField(
                        value = videoDraft,
                        onValueChange = { videoDraft = it },
                        singleLine = true,
                        textStyle = H4XTypography.bodyLight.copy(color = Color.White),
                        cursorBrush = SolidColor(Color(0xFFA8C7FA)),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                        keyboardActions = KeyboardActions(
                            onSend = {
                                if (videoDraft.isNotBlank()) {
                                    onRunVideoPrompt(videoDraft.trim())
                                    videoDraft = ""
                                }
                            }
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(38.dp)
                        .clip(CircleShape)
                        .background(Color(0xFF2E3035))
                        .clickable {
                            if (videoDraft.isNotBlank()) {
                                onRunVideoPrompt(videoDraft.trim())
                                videoDraft = ""
                            } else {
                                onOpenPluginsStudio("reel-video-editor")
                            }
                        }
                ) {
                    GeminiArrowUpIcon(color = Color.White, size = 17.dp)
                }
            }
        }
    }
}

@Composable
fun GeminiScheduledView(
    onRunTask: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val suggestions = remember {
        listOf(
            "Check Termux health" to "Diagnose packages, disk space, and Python/FFmpeg setup in Termux.",
            "Daily coding recap" to "Summarize my latest notes and scripts saved inside Sara Library.",
            "YouTube video digest" to "Ask me for any YouTube link and break down the key commands.",
            "Reel editing pipeline" to "Check FFmpeg plugin setup and prepare 9:16 vertical export template.",
            "Accessibility check" to "Verify Sara phone control service and battery exemption status."
        )
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(
            text = "Let Sara handle routines, check Termux tools, and trigger smart tasks for you.",
            style = H4XTypography.bodyLight,
            color = Color(0xFFD0D5DF),
            modifier = Modifier.padding(bottom = 4.dp)
        )
        Text(
            text = "Suggested Tasks",
            style = H4XTypography.captionMono.copy(fontWeight = FontWeight.SemiBold),
            color = Color(0xFF9AA0A6)
        )
        suggestions.forEach { (title, desc) ->
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(20.dp))
                    .background(GlassCardFill)
                    .clickable { onRunTask("$title: $desc") }
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(text = title, style = H4XTypography.bodyMedium, color = Color.White)
                Text(text = desc, style = H4XTypography.captionMono, color = Color(0xFFAEB6C4))
            }
        }
        Spacer(modifier = Modifier.height(16.dp))
    }
}
