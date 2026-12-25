package com.h4x.assistant.telecom

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.h4x.assistant.service.H4XController
import com.h4x.assistant.ui.orb.H4XOrb
import com.h4x.assistant.ui.theme.H4XIcons
import com.h4x.assistant.ui.theme.H4XTheme
import com.h4x.assistant.ui.theme.LiveWallpaperBackground
import com.h4x.assistant.ui.theme.TextDropShadow
import kotlinx.coroutines.delay

private val SimGreen = Color(0xFF22C55E)
private val SimRed = Color(0xFFEF4444)
private val SimCyan = Color(0xFF4CF0FF)
private val SimControlBg = Color(0x38FFFFFF)
private val SimControlActiveBg = Color(0xE6FFFFFF)

/**
 * Lock-screen-capable real cellular call UI backed by H4XInCallService.
 * Includes Answer/Decline, live timer, Mute, Speaker, DTMF keypad, End Call,
 * and an optional Loudspeaker AI Assist toggle.
 */
class SimCallActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        configureLockScreenWindow()
        super.onCreate(savedInstanceState)

        val controller = H4XController.getInstance(applicationContext)

        setContent {
            val isDark by controller.prefs.isDarkThemeFlow.collectAsState()
            val callState by H4XInCallService.callStateFlow.collectAsState()
            val callerName by H4XInCallService.callerNameFlow.collectAsState()
            val callerNumber by H4XInCallService.callerNumberFlow.collectAsState()
            val connectedAt by H4XInCallService.connectedAtElapsedMsFlow.collectAsState()
            val muted by H4XInCallService.mutedFlow.collectAsState()
            val speakerOn by H4XInCallService.speakerOnFlow.collectAsState()
            val aiAssist by H4XInCallService.aiAssistActiveFlow.collectAsState()
            val orbState by controller.orbState.collectAsState()
            val audioLevel by controller.audioLevel.collectAsState()

            var keypadOpen by remember { mutableStateOf(false) }
            var dtmfDigits by remember { mutableStateOf("") }
            var sawCall by remember { mutableStateOf(callState != H4XInCallService.SimCallState.IDLE) }

            LaunchedEffect(callState) {
                if (callState != H4XInCallService.SimCallState.IDLE && callState != H4XInCallService.SimCallState.DISCONNECTED) {
                    sawCall = true
                }
                if (callState == H4XInCallService.SimCallState.DISCONNECTED) {
                    delay(900L)
                    H4XInCallService.resetIfIdle()
                    if (!isFinishing) finish()
                } else if (callState == H4XInCallService.SimCallState.IDLE) {
                    if (!sawCall) delay(800L)
                    if (H4XInCallService.callStateFlow.value == H4XInCallService.SimCallState.IDLE && !isFinishing) {
                        finish()
                    }
                }
            }

            BackHandler {
                if (keypadOpen) {
                    keypadOpen = false
                } else if (callState != H4XInCallService.SimCallState.RINGING) {
                    finish()
                }
            }

            var elapsedSec by remember(connectedAt) { mutableLongStateOf(0L) }
            LaunchedEffect(connectedAt, callState) {
                if (connectedAt <= 0L || callState == H4XInCallService.SimCallState.DISCONNECTED) {
                    elapsedSec = 0L
                    return@LaunchedEffect
                }
                while (true) {
                    elapsedSec = ((SystemClock.elapsedRealtime() - connectedAt) / 1000L).coerceAtLeast(0L)
                    delay(500L)
                }
            }

            val statusText = when (callState) {
                H4XInCallService.SimCallState.RINGING -> "Incoming SIM call"
                H4XInCallService.SimCallState.DIALING -> "Calling…"
                H4XInCallService.SimCallState.ACTIVE -> formatDuration(elapsedSec)
                H4XInCallService.SimCallState.HOLDING -> "On hold"
                H4XInCallService.SimCallState.DISCONNECTED -> "Call ended"
                H4XInCallService.SimCallState.IDLE -> ""
            }

            H4XTheme(isDark = isDark) {
                Box(modifier = Modifier.fillMaxSize()) {
                    LiveWallpaperBackground(scrimAlpha = 0.58f)
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(
                                Brush.verticalGradient(
                                    listOf(
                                        Color(0xB304070E),
                                        Color(0x8004070E),
                                        Color(0xD904070E)
                                    )
                                )
                            )
                    )

                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .safeDrawingPadding()
                            .padding(horizontal = 24.dp, vertical = 26.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.SpaceBetween
                    ) {
                        // Caller header
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier.padding(top = 18.dp)
                        ) {
                            Text(
                                text = statusText,
                                style = TextStyle(
                                    fontFamily = if (callState == H4XInCallService.SimCallState.ACTIVE) {
                                        FontFamily.Monospace
                                    } else {
                                        FontFamily.Default
                                    },
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = if (callState == H4XInCallService.SimCallState.ACTIVE) {
                                        Color(0xFF4DFFB8)
                                    } else {
                                        Color(0xCCFFFFFF)
                                    },
                                    shadow = TextDropShadow
                                )
                            )
                            Spacer(modifier = Modifier.height(10.dp))
                            Text(
                                text = callerName.ifBlank { "SIM Call" },
                                style = TextStyle(
                                    fontSize = 34.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = Color.White,
                                    shadow = TextDropShadow
                                ),
                                textAlign = TextAlign.Center,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (callerNumber.isNotBlank() && callerNumber != callerName) {
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = callerNumber,
                                    style = TextStyle(
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 15.sp,
                                        color = Color(0xB3FFFFFF),
                                        shadow = TextDropShadow
                                    )
                                )
                            }
                            if (aiAssist) {
                                Spacer(modifier = Modifier.height(8.dp))
                                Text(
                                    text = "AI Assist on Loudspeaker (Android blocks direct SIM audio)",
                                    style = TextStyle(
                                        fontSize = 11.5.sp,
                                        color = SimCyan,
                                        shadow = TextDropShadow
                                    ),
                                    textAlign = TextAlign.Center
                                )
                            }
                        }

                        // Center area: DTMF keypad OR AI orb OR avatar
                        when {
                            keypadOpen && callState != H4XInCallService.SimCallState.RINGING -> {
                                DtmfKeypadView(
                                    entered = dtmfDigits,
                                    onDigit = { ch ->
                                        dtmfDigits = (dtmfDigits + ch).takeLast(24)
                                        H4XInCallService.playDtmf(ch)
                                    }
                                )
                            }
                            aiAssist -> {
                                H4XOrb(
                                    state = orbState,
                                    audioLevel = audioLevel,
                                    pulseEnabled = true,
                                    size = 185.dp
                                )
                            }
                            else -> {
                                val initial = callerName.firstOrNull()?.uppercaseChar()?.toString() ?: "#"
                                Box(
                                    modifier = Modifier
                                        .size(124.dp)
                                        .clip(CircleShape)
                                        .background(Color(0x33FFFFFF))
                                        .border(2.dp, Color(0x88FFFFFF), CircleShape),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = initial,
                                        style = TextStyle(
                                            fontSize = 48.sp,
                                            fontWeight = FontWeight.Medium,
                                            color = Color.White,
                                            shadow = TextDropShadow
                                        )
                                    )
                                }
                            }
                        }

                        // Bottom controls
                        if (callState == H4XInCallService.SimCallState.RINGING) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(bottom = 26.dp),
                                horizontalArrangement = Arrangement.SpaceEvenly,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                SimRoundButton(
                                    label = "Decline",
                                    bgColor = SimRed,
                                    size = 74.dp,
                                    onClick = { H4XInCallService.declineOrHangupCall() }
                                ) {
                                    H4XIcons.PhoneEnd(color = Color.White, size = 32.dp)
                                }
                                SimRoundButton(
                                    label = "Answer",
                                    bgColor = SimGreen,
                                    size = 74.dp,
                                    onClick = { H4XInCallService.answerCall() }
                                ) {
                                    H4XIcons.PhoneAnswer(color = Color.White, size = 30.dp)
                                }
                            }
                        } else {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(22.dp),
                                modifier = Modifier.padding(bottom = 18.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceEvenly,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    SimRoundButton(
                                        label = if (muted) "Muted" else "Mute",
                                        bgColor = if (muted) SimControlActiveBg else SimControlBg,
                                        size = 58.dp,
                                        onClick = { H4XInCallService.toggleMute() }
                                    ) {
                                        if (muted) {
                                            H4XIcons.MicOff(Color(0xFF111827), 24.dp)
                                        } else {
                                            H4XIcons.Mic(Color.White, 24.dp)
                                        }
                                    }

                                    SimRoundButton(
                                        label = "Keypad",
                                        bgColor = if (keypadOpen) SimControlActiveBg else SimControlBg,
                                        size = 58.dp,
                                        onClick = { keypadOpen = !keypadOpen }
                                    ) {
                                        Text(
                                            text = "::: ",
                                            style = TextStyle(
                                                fontFamily = FontFamily.Monospace,
                                                fontWeight = FontWeight.Bold,
                                                fontSize = 14.sp,
                                                color = if (keypadOpen) Color(0xFF111827) else Color.White
                                            )
                                        )
                                    }

                                    SimRoundButton(
                                        label = "Speaker",
                                        bgColor = if (speakerOn) SimControlActiveBg else SimControlBg,
                                        size = 58.dp,
                                        onClick = { H4XInCallService.toggleSpeaker() }
                                    ) {
                                        H4XIcons.Spark(
                                            color = if (speakerOn) Color(0xFF111827) else Color.White,
                                            size = 24.dp
                                        )
                                    }

                                    SimRoundButton(
                                        label = if (aiAssist) "AI On" else "AI",
                                        bgColor = if (aiAssist) SimCyan else SimControlBg,
                                        size = 58.dp,
                                        onClick = { H4XInCallService.toggleAiAssist(this@SimCallActivity) }
                                    ) {
                                        H4XIcons.Chat(
                                            color = if (aiAssist) Color(0xFF06101B) else Color.White,
                                            size = 23.dp
                                        )
                                    }
                                }

                                SimRoundButton(
                                    label = "End Call",
                                    bgColor = SimRed,
                                    size = 72.dp,
                                    onClick = { H4XInCallService.declineOrHangupCall() }
                                ) {
                                    H4XIcons.PhoneEnd(color = Color.White, size = 31.dp)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    private fun configureLockScreenWindow() {
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
            )
        }
    }

    companion object {
        fun createIntent(context: Context): Intent {
            return Intent(context, SimCallActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS
            }
        }
    }
}

@Composable
private fun DtmfKeypadView(
    entered: String,
    onDigit: (Char) -> Unit
) {
    val rows = listOf(
        listOf('1', '2', '3'),
        listOf('4', '5', '6'),
        listOf('7', '8', '9'),
        listOf('*', '0', '#')
    )
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(
            text = entered.ifBlank { "Keypad" },
            style = TextStyle(
                fontFamily = FontFamily.Monospace,
                fontSize = 22.sp,
                color = Color.White,
                shadow = TextDropShadow
            ),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        rows.forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                row.forEach { ch ->
                    Box(
                        modifier = Modifier
                            .size(64.dp)
                            .clip(CircleShape)
                            .background(Color(0x2EFFFFFF))
                            .clickable { onDigit(ch) },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = ch.toString(),
                            style = TextStyle(
                                fontSize = 26.sp,
                                fontWeight = FontWeight.Medium,
                                color = Color.White
                            )
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SimRoundButton(
    label: String,
    bgColor: Color,
    size: Dp,
    onClick: () -> Unit,
    icon: @Composable () -> Unit
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Box(
            modifier = Modifier
                .size(size)
                .clip(CircleShape)
                .background(bgColor)
                .clickable(onClick = onClick),
            contentAlignment = Alignment.Center
        ) {
            icon()
        }
        Text(
            text = label,
            style = TextStyle(
                fontSize = 12.5.sp,
                fontWeight = FontWeight.Medium,
                color = Color.White,
                shadow = TextDropShadow
            )
        )
    }
}

private fun formatDuration(totalSeconds: Long): String {
    val hours = totalSeconds / 3600L
    val minutes = (totalSeconds % 3600L) / 60L
    val seconds = totalSeconds % 60L
    return if (hours > 0L) {
        "%02d:%02d:%02d".format(hours, minutes, seconds)
    } else {
        "%02d:%02d".format(minutes, seconds)
    }
}
