package com.h4x.assistant.ui.call

import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.Ringtone
import android.media.RingtoneManager
import android.os.Build
import android.os.Bundle
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.h4x.assistant.service.H4XController
import com.h4x.assistant.ui.theme.H4XTheme
import kotlinx.coroutines.delay

/**
 * Dedicated lock-screen-capable incoming & active call Activity for H4X.
 * Displays over the keyguard like a native phone call without exposing Termux/Settings.
 */
class CallActivity : ComponentActivity() {

    private lateinit var controller: H4XController
    private var ringtone: Ringtone? = null
    private var vibrator: Vibrator? = null
    private var ringingActive = false

    override fun onCreate(savedInstanceState: Bundle?) {
        configureLockScreenWindow()
        super.onCreate(savedInstanceState)
        controller = H4XController.getInstance(applicationContext)
        handleCallIntent(intent)

        setContent {
            val isDark by controller.prefs.isDarkThemeFlow.collectAsState()
            val callState by controller.callUiState.collectAsState()
            val orbState by controller.orbState.collectAsState()
            val audioLevel by controller.audioLevel.collectAsState()
            val micMuted by controller.micMuted.collectAsState()
            val callStartedElapsedMs by controller.callStartedElapsedMs.collectAsState()
            val chatEntries by controller.chatEntries.collectAsState()
            val transientError by controller.transientError.collectAsState()

            var sawNonIdle by remember { mutableStateOf(callState != H4XController.CallUiState.IDLE) }

            LaunchedEffect(callState) {
                when (callState) {
                    H4XController.CallUiState.INCOMING -> {
                        sawNonIdle = true
                        startRinging()
                    }
                    H4XController.CallUiState.ACTIVE -> {
                        sawNonIdle = true
                        stopRinging()
                    }
                    H4XController.CallUiState.IDLE -> {
                        stopRinging()
                        if (!sawNonIdle) {
                            // Give async answer/trigger transitions a moment on cold start.
                            delay(1500L)
                        }
                        if (controller.callUiState.value == H4XController.CallUiState.IDLE && !isFinishing) {
                            finish()
                        }
                    }
                }
            }

            BackHandler {
                if (callState == H4XController.CallUiState.ACTIVE) {
                    finish()
                }
            }

            H4XTheme(isDark = isDark) {
                CallScreen(
                    callState = callState,
                    orbState = orbState,
                    audioLevel = audioLevel,
                    micMuted = micMuted,
                    callStartedElapsedMs = callStartedElapsedMs,
                    latestCaption = chatEntries.lastOrNull()?.text,
                    transientError = transientError,
                    onAnswer = {
                        stopRinging()
                        controller.answerIncomingCall()
                    },
                    onDecline = {
                        stopRinging()
                        controller.declineIncomingCall()
                        finish()
                    },
                    onToggleMute = { controller.toggleMicMute() },
                    onEndCall = {
                        stopRinging()
                        controller.endActiveCall()
                        finish()
                    },
                    onMinimize = { finish() }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleCallIntent(intent)
    }

    override fun onDestroy() {
        stopRinging()
        super.onDestroy()
    }

    private fun handleCallIntent(intent: Intent?) {
        if (intent == null) return
        if (intent.getBooleanExtra(EXTRA_AUTO_ANSWER, false)) {
            intent.removeExtra(EXTRA_AUTO_ANSWER)
            stopRinging()
            controller.answerIncomingCall()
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

    private fun startRinging() {
        if (ringingActive) return
        ringingActive = true
        runCatching {
            val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
            val rt = RingtoneManager.getRingtone(applicationContext, uri)
            if (rt != null) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                    rt.audioAttributes = AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    rt.isLooping = true
                }
                rt.play()
                ringtone = rt
            }
        }
        runCatching {
            val vib = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val vm = getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager
                vm.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
            }
            vibrator = vib
            val pattern = longArrayOf(0, 650, 900)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                vib.vibrate(VibrationEffect.createWaveform(pattern, 0))
            } else {
                @Suppress("DEPRECATION")
                vib.vibrate(pattern, 0)
            }
        }
    }

    private fun stopRinging() {
        ringingActive = false
        runCatching { ringtone?.stop() }
        ringtone = null
        runCatching { vibrator?.cancel() }
        vibrator = null
    }

    companion object {
        const val EXTRA_AUTO_ANSWER = "extra_auto_answer"

        fun createIntent(context: Context, autoAnswer: Boolean = false): Intent {
            return Intent(context, CallActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS
                if (autoAnswer) {
                    putExtra(EXTRA_AUTO_ANSWER, true)
                }
            }
        }
    }
}
