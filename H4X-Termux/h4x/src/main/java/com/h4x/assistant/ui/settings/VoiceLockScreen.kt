package com.h4x.assistant.ui.settings

import android.Manifest
import android.content.pm.PackageManager
import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.h4x.assistant.audio.MicRecorder
import com.h4x.assistant.audio.OwnerVoiceGuard
import com.h4x.assistant.data.H4XPreferences
import com.h4x.assistant.service.H4XController
import com.h4x.assistant.ui.theme.H4XTypography
import com.h4x.assistant.ui.theme.LocalH4XPalette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Owner Voice Lock setup:
 * - Record your own voice (around 4 seconds of clear speech) to build a local voiceprint.
 * - Live test bar shows match score for owner vs friends/strangers.
 * - Choose mode: off, protect & tease guests, or strict mute for unknown speakers.
 */
@Composable
fun VoiceLockScreen(onBack: () -> Unit) {
    val palette = LocalH4XPalette.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs = remember { H4XPreferences(context.applicationContext) }
    val controller = remember { H4XController.getInstance(context.applicationContext) }

    val profileVer by OwnerVoiceGuard.profileVersion.collectAsState()
    val profile = remember(profileVer) { OwnerVoiceGuard.getProfile(context) }

    var lockMode by remember(profileVer) { mutableStateOf(prefs.getVoiceLockMode()) }
    var sensitivity by remember { mutableStateOf(prefs.getVoiceLockSensitivity()) }
    var recording by remember { mutableStateOf(false) }
    var testing by remember { mutableStateOf(false) }
    var liveLevel by remember { mutableFloatStateOf(0f) }
    var voicedCollected by remember { mutableIntStateOf(0) }
    var testScore by remember { mutableIntStateOf(0) }
    var testVerdict by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("") }

    val recorder = remember { MicRecorder() }

    DisposableEffect(Unit) {
        onDispose {
            recorder.stop()
            controller.syncWakeWordServiceState()
        }
    }

    fun startRecordingSample() {
        if (recording || testing) return
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO)
            != PackageManager.PERMISSION_GRANTED
        ) {
            status = "mic permission needed first"
            return
        }
        recording = true
        voicedCollected = 0
        status = "speak naturally for 4-5 seconds: \"hey h4x, this is my real voice\""
        val builder = OwnerVoiceGuard.EnrollmentBuilder()

        scope.launch {
            withContext(Dispatchers.IO) {
                controller.stopAll()
                delay(250L)
            }
            val started = recorder.start(
                preferVoiceRecognition = false,
                noiseFilterModeProvider = { prefs.getNoiseFilterMode() },
                onChunk = { pcm ->
                    if (builder.addChunk(pcm)) {
                        voicedCollected = builder.frameCount
                    }
                },
                onLevel = { lvl -> liveLevel = lvl },
                onError = { err ->
                    recording = false
                    status = err
                }
            )
            if (!started) {
                recording = false
                return@launch
            }
            val startedAt = SystemClock.elapsedRealtime()
            while (recording && SystemClock.elapsedRealtime() - startedAt < 5500L) {
                if (builder.frameCount >= 95 && SystemClock.elapsedRealtime() - startedAt >= 3200L) {
                    break
                }
                delay(120L)
            }
            recorder.stop()
            liveLevel = 0f
            recording = false
            val built = builder.build()
            if (built != null) {
                OwnerVoiceGuard.saveProfile(context, built)
                lockMode = prefs.getVoiceLockMode()
                status = "voiceprint saved (${built.voicedFrames} frames, ${built.pitchMeanHz.toInt()} hz)"
            } else {
                status = "too little speech captured—try again in a clear voice"
            }
        }
    }

    fun toggleLiveTest() {
        if (recording) return
        if (testing) {
            recorder.stop()
            testing = false
            liveLevel = 0f
            controller.syncWakeWordServiceState()
            return
        }
        val activeProf = profile ?: run {
            status = "record your voice first"
            return
        }
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO)
            != PackageManager.PERMISSION_GRANTED
        ) {
            status = "mic permission needed first"
            return
        }
        testing = true
        testScore = 0
        testVerdict = "listening..."
        val monitor = OwnerVoiceGuard.LiveMonitor(
            activeProf,
            OwnerVoiceGuard.thresholdForSensitivity(sensitivity)
        )
        scope.launch {
            withContext(Dispatchers.IO) {
                controller.stopAll()
                delay(250L)
            }
            val ok = recorder.start(
                preferVoiceRecognition = false,
                noiseFilterModeProvider = { prefs.getNoiseFilterMode() },
                onChunk = { pcm ->
                    monitor.feed(pcm, SystemClock.elapsedRealtime())
                    if (monitor.lastScorePct > 0) {
                        testScore = monitor.lastScorePct
                        testVerdict = when (monitor.currentVerdict) {
                            OwnerVoiceGuard.SpeakerVerdict.OWNER -> "owner match (${monitor.lastScorePct}%)"
                            OwnerVoiceGuard.SpeakerVerdict.GUEST -> "guest/stranger (${monitor.lastScorePct}%)"
                            else -> "analyzing (${monitor.lastScorePct}%)"
                        }
                    }
                },
                onLevel = { lvl -> liveLevel = lvl },
                onError = { err ->
                    testing = false
                    status = err
                }
            )
            if (!ok) testing = false
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.background)
            .safeDrawingPadding()
            .padding(horizontal = 24.dp, vertical = 12.dp)
    ) {
        SettingsTopBar(title = "voice lock", backLabel = "done", onBack = onBack)
        Spacer(modifier = Modifier.height(8.dp))

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text(
                text = if (profile == null) {
                    "not enrolled yet. record your voice so H4X knows you vs your friends."
                } else {
                    "enrolled (${profile.voicedFrames} frames · ${profile.pitchMeanHz.toInt()} hz avg pitch)"
                },
                style = H4XTypography.bodyLight,
                color = palette.primary
            )

            // Live mic level bar
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(RoundedCornerShape(99.dp))
                    .background(palette.secondary.copy(alpha = 0.16f))
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(liveLevel.coerceIn(0.02f, 1f))
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(99.dp))
                        .background(palette.primary)
                )
            }

            if (recording) {
                Text(
                    text = "capturing voiced frames: $voicedCollected / 95...",
                    style = H4XTypography.statusMono,
                    color = palette.primary
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                VoiceLockPill(
                    label = if (recording) "recording..." else if (profile == null) "record my voice" else "re-record voice",
                    selected = recording,
                    onClick = { startRecordingSample() }
                )
                if (profile != null) {
                    VoiceLockPill(
                        label = if (testing) "stop test" else "test voice",
                        selected = testing,
                        onClick = { toggleLiveTest() }
                    )
                }
            }

            if (testing || testVerdict.isNotBlank()) {
                Text(
                    text = if (testVerdict.isBlank()) "match: $testScore%" else testVerdict,
                    style = H4XTypography.statusMono,
                    color = palette.primary
                )
            }

            if (status.isNotBlank()) {
                Text(
                    text = status,
                    style = H4XTypography.statusMono,
                    color = palette.secondary
                )
            }

            Text(
                text = "protection mode",
                style = H4XTypography.statusMono,
                color = palette.secondary
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(
                    "off" to "off",
                    "warn" to "protect & tease",
                    "strict" to "owner only"
                ).forEach { (id, label) ->
                    VoiceLockPill(
                        label = label,
                        selected = lockMode == id,
                        onClick = {
                            if (id != "off" && profile == null) {
                                status = "record your voice first"
                            } else {
                                lockMode = id
                                prefs.setVoiceLockMode(id)
                            }
                        }
                    )
                }
            }

            Text(
                text = when (lockMode) {
                    "warn" -> "teases friends/strangers and blocks phone/Termux/memory access until your voice returns."
                    "strict" -> "silently ignores voices that do not match your voiceprint."
                    else -> "responds to anyone speaking into the mic."
                },
                style = H4XTypography.statusMono,
                color = palette.secondary
            )

            Text(
                text = "match strictness",
                style = H4XTypography.statusMono,
                color = palette.secondary
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("relaxed", "balanced", "strict").forEach { s ->
                    VoiceLockPill(
                        label = s,
                        selected = sensitivity == s,
                        onClick = {
                            sensitivity = s
                            prefs.setVoiceLockSensitivity(s)
                        }
                    )
                }
            }

            if (profile != null) {
                Spacer(modifier = Modifier.height(8.dp))
                VoiceLockPill(
                    label = "clear saved voiceprint",
                    selected = false,
                    onClick = {
                        OwnerVoiceGuard.clearProfile(context)
                        lockMode = "off"
                        testVerdict = ""
                        status = "voiceprint cleared"
                    }
                )
            }
        }
    }
}

@Composable
private fun VoiceLockPill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    val palette = LocalH4XPalette.current
    Text(
        text = label,
        style = H4XTypography.statusMono,
        color = if (selected) palette.primary else palette.secondary,
        modifier = Modifier
            .clip(RoundedCornerShape(99.dp))
            .background(palette.secondary.copy(alpha = if (selected) 0.24f else 0.10f))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick
            )
            .padding(horizontal = 14.dp, vertical = 9.dp)
    )
}
