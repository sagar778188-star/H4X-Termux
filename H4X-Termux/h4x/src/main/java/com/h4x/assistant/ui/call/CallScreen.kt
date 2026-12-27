package com.h4x.assistant.ui.call

import android.os.SystemClock
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.h4x.assistant.R
import com.h4x.assistant.service.H4XController
import com.h4x.assistant.ui.orb.H4XOrb
import com.h4x.assistant.ui.orb.OrbState
import com.h4x.assistant.ui.theme.H4XIcons
import com.h4x.assistant.ui.theme.LiveWallpaperBackground
import com.h4x.assistant.ui.theme.TextDropShadow
import androidx.compose.ui.text.TextStyle
import kotlinx.coroutines.delay

private val CallGreen = Color(0xFF22C55E)
private val CallRed = Color(0xFFEF4444)
private val CallMutedBg = Color(0xE6FFFFFF)
private val CallControlBg = Color(0x40FFFFFF)

/**
 * Full-screen native-Android-style incoming & active call UI layered on top of
 * the existing Gemini Live voice assistant without altering voice/AI behavior.
 */
@Composable
fun CallScreen(
    callState: H4XController.CallUiState,
    orbState: OrbState,
    audioLevel: Float,
    micMuted: Boolean,
    callStartedElapsedMs: Long,
    latestCaption: String?,
    transientError: String?,
    onAnswer: () -> Unit,
    onDecline: () -> Unit,
    onToggleMute: () -> Unit,
    onEndCall: () -> Unit,
    onMinimize: () -> Unit
) {
    val callCtx = androidx.compose.ui.platform.LocalContext.current
    val callPrefs = remember(callCtx) { com.h4x.assistant.data.H4XPreferences(callCtx.applicationContext) }
    val callWallId = remember(callPrefs) { callPrefs.getWallpaperId() }
    val callWallMotion = remember(callPrefs) { callPrefs.isWallpaperMotionEnabled() }
    val callCustomUri = remember(callPrefs) { callPrefs.getCustomWallpaperUri() }
    Box(modifier = Modifier.fillMaxSize()) {
        // Keep chosen live wallpaper visible behind a subtle dark frosted tint for crisp call contrast.
        LiveWallpaperBackground(
            scrimAlpha = 0.52f,
            wallpaperId = callWallId,
            motionEnabled = callWallMotion,
            customUri = callCustomUri
        )
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            Color(0x9904070E),
                            Color(0x6604070E),
                            Color(0xCC04070E)
                        )
                    )
                )
        )

        AnimatedContent(
            targetState = callState,
            transitionSpec = {
                fadeIn(tween(220)) togetherWith fadeOut(tween(180))
            },
            label = "h4x_call_state",
            modifier = Modifier.fillMaxSize()
        ) { state ->
            when (state) {
                H4XController.CallUiState.INCOMING -> IncomingCallContent(
                    onAnswer = onAnswer,
                    onDecline = onDecline
                )
                H4XController.CallUiState.ACTIVE -> ActiveCallContent(
                    orbState = orbState,
                    audioLevel = audioLevel,
                    micMuted = micMuted,
                    callStartedElapsedMs = callStartedElapsedMs,
                    latestCaption = latestCaption,
                    transientError = transientError,
                    onToggleMute = onToggleMute,
                    onEndCall = onEndCall,
                    onMinimize = onMinimize
                )
                H4XController.CallUiState.IDLE -> Box(modifier = Modifier.fillMaxSize())
            }
        }
    }
}

@Composable
private fun IncomingCallContent(
    onAnswer: () -> Unit,
    onDecline: () -> Unit
) {
    val infinite = rememberInfiniteTransition(label = "incoming_ring")
    val ring1 by infinite.animateFloat(
        initialValue = 1.0f,
        targetValue = 1.55f,
        animationSpec = infiniteRepeatable(
            animation = tween(1500, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "ring1"
    )
    val ring1Alpha by infinite.animateFloat(
        initialValue = 0.55f,
        targetValue = 0.0f,
        animationSpec = infiniteRepeatable(
            animation = tween(1500, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "ring1_alpha"
    )
    val ring2 by infinite.animateFloat(
        initialValue = 1.0f,
        targetValue = 1.38f,
        animationSpec = infiniteRepeatable(
            animation = tween(1500, delayMillis = 450, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "ring2"
    )
    val ring2Alpha by infinite.animateFloat(
        initialValue = 0.45f,
        targetValue = 0.0f,
        animationSpec = infiniteRepeatable(
            animation = tween(1500, delayMillis = 450, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "ring2_alpha"
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .padding(horizontal = 28.dp, vertical = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.padding(top = 28.dp)
        ) {
            Text(
                text = "Incoming voice call",
                style = TextStyle(
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium,
                    letterSpacing = 0.6.sp,
                    color = Color(0xCCFFFFFF),
                    shadow = TextDropShadow
                )
            )
            Spacer(modifier = Modifier.height(10.dp))
            Text(
                text = "H4X",
                style = TextStyle(
                    fontSize = 42.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 1.2.sp,
                    color = Color.White,
                    shadow = TextDropShadow
                )
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "Gemini Live Assistant",
                style = TextStyle(
                    fontSize = 14.sp,
                    color = Color(0xB3FFFFFF),
                    shadow = TextDropShadow
                )
            )
        }

        // Pulsing circular caller avatar
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.size(230.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(136.dp)
                    .scale(ring1)
                    .clip(CircleShape)
                    .border(2.dp, CallGreen.copy(alpha = ring1Alpha), CircleShape)
            )
            Box(
                modifier = Modifier
                    .size(136.dp)
                    .scale(ring2)
                    .clip(CircleShape)
                    .border(2.dp, Color.White.copy(alpha = ring2Alpha), CircleShape)
            )
            Box(
                modifier = Modifier
                    .size(136.dp)
                    .clip(CircleShape)
                    .border(3.dp, Color(0xCCFFFFFF), CircleShape)
                    .background(Color(0xFF101828)),
                contentAlignment = Alignment.Center
            ) {
                Image(
                    painter = painterResource(id = R.drawable.h4x_icon_face),
                    contentDescription = "H4X avatar",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxSize()
                        .clip(CircleShape)
                )
            }
        }

        // Bottom native-style Decline (red) / Answer (green) action buttons
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 28.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            CircularCallButton(
                label = "Decline",
                backgroundColor = CallRed,
                size = 74.dp,
                onClick = onDecline
            ) {
                H4XIcons.PhoneEnd(color = Color.White, size = 32.dp)
            }

            CircularCallButton(
                label = "Answer",
                backgroundColor = CallGreen,
                size = 74.dp,
                onClick = onAnswer
            ) {
                H4XIcons.PhoneAnswer(color = Color.White, size = 30.dp)
            }
        }
    }
}

@Composable
private fun ActiveCallContent(
    orbState: OrbState,
    audioLevel: Float,
    micMuted: Boolean,
    callStartedElapsedMs: Long,
    latestCaption: String?,
    transientError: String?,
    onToggleMute: () -> Unit,
    onEndCall: () -> Unit,
    onMinimize: () -> Unit
) {
    var elapsedSec by remember(callStartedElapsedMs) { mutableLongStateOf(0L) }
    LaunchedEffect(callStartedElapsedMs) {
        if (callStartedElapsedMs <= 0L) {
            elapsedSec = 0L
            return@LaunchedEffect
        }
        while (true) {
            val sec = ((SystemClock.elapsedRealtime() - callStartedElapsedMs) / 1000L).coerceAtLeast(0L)
            elapsedSec = sec
            delay(500L)
        }
    }

    val statusLabel = when {
        !transientError.isNullOrBlank() -> transientError.replaceFirstChar { it.uppercase() }
        micMuted -> "Mic muted"
        orbState == OrbState.CONNECTING -> "Connecting…"
        orbState == OrbState.SPEAKING -> "Speaking"
        orbState == OrbState.THINKING -> "Thinking…"
        orbState == OrbState.LISTENING -> "Listening"
        else -> "Connected"
    }

    val statusColor = when {
        !transientError.isNullOrBlank() -> Color(0xFFFF8A80)
        micMuted -> Color(0xFFFFD166)
        orbState == OrbState.SPEAKING -> Color(0xFF4CF0FF)
        orbState == OrbState.LISTENING -> Color(0xFF4DFFB8)
        orbState == OrbState.THINKING -> Color(0xFFC4A1FF)
        else -> Color(0xCCFFFFFF)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .padding(horizontal = 24.dp, vertical = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        // Top header with minimize button, H4X caller label, and live 00:00 timer
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = onMinimize
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    H4XIcons.Back(color = Color.White, size = 20.dp)
                }

                Text(
                    text = "Voice call",
                    style = TextStyle(
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        color = Color(0xB3FFFFFF),
                        shadow = TextDropShadow
                    )
                )

                Spacer(modifier = Modifier.size(40.dp))
            }

            Spacer(modifier = Modifier.height(10.dp))

            Text(
                text = "H4X",
                style = TextStyle(
                    fontSize = 36.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 1.0.sp,
                    color = Color.White,
                    shadow = TextDropShadow
                )
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = formatCallDuration(elapsedSec),
                style = TextStyle(
                    fontFamily = FontFamily.Monospace,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Medium,
                    color = Color(0xE6FFFFFF),
                    shadow = TextDropShadow
                )
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = statusLabel,
                style = TextStyle(
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    color = statusColor,
                    shadow = TextDropShadow
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        // Reuse existing pulsing orb animation for speaking / listening feedback
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            H4XOrb(
                state = orbState,
                audioLevel = if (micMuted && orbState == OrbState.LISTENING) 0f else audioLevel,
                pulseEnabled = true,
                size = 220.dp,
                onClick = null
            )

            if (!latestCaption.isNullOrBlank()) {
                Text(
                    text = latestCaption,
                    style = TextStyle(
                        fontSize = 15.sp,
                        lineHeight = 21.sp,
                        color = Color(0xE6FFFFFF),
                        shadow = TextDropShadow
                    ),
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .fillMaxWidth(0.9f)
                        .padding(horizontal = 8.dp)
                )
            }
        }

        // Bottom in-call controls: Mute + End Call
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 30.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            CircularCallButton(
                label = if (micMuted) "Muted" else "Mute",
                backgroundColor = if (micMuted) CallMutedBg else CallControlBg,
                size = 66.dp,
                onClick = onToggleMute
            ) {
                if (micMuted) {
                    H4XIcons.MicOff(color = Color(0xFF111827), size = 28.dp)
                } else {
                    H4XIcons.Mic(color = Color.White, size = 28.dp)
                }
            }

            CircularCallButton(
                label = "End Call",
                backgroundColor = CallRed,
                size = 74.dp,
                onClick = onEndCall
            ) {
                H4XIcons.PhoneEnd(color = Color.White, size = 32.dp)
            }
        }
    }
}

@Composable
private fun CircularCallButton(
    label: String,
    backgroundColor: Color,
    size: Dp,
    onClick: () -> Unit,
    icon: @Composable () -> Unit
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Box(
            modifier = Modifier
                .size(size)
                .clip(CircleShape)
                .background(backgroundColor)
                .clickable(onClick = onClick),
            contentAlignment = Alignment.Center
        ) {
            icon()
        }
        Text(
            text = label,
            style = TextStyle(
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                color = Color.White,
                shadow = TextDropShadow
            )
        )
    }
}

private fun formatCallDuration(totalSeconds: Long): String {
    val hours = totalSeconds / 3600L
    val minutes = (totalSeconds % 3600L) / 60L
    val seconds = totalSeconds % 60L
    return if (hours > 0L) {
        "%02d:%02d:%02d".format(hours, minutes, seconds)
    } else {
        "%02d:%02d".format(minutes, seconds)
    }
}
