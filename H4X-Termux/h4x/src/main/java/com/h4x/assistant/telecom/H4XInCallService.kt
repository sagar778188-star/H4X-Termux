package com.h4x.assistant.telecom

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.ContactsContract
import android.telecom.Call
import android.telecom.CallAudioState
import android.telecom.InCallService
import android.telecom.VideoProfile
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.h4x.assistant.R
import com.h4x.assistant.service.H4XController
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Real cellular InCallService so H4X/Sara can act as Android's Default Phone App:
 * - Handles incoming, outgoing, active, holding, and disconnected SIM calls.
 * - Shows a lock-screen-capable call UI (SimCallActivity) and high-priority notification.
 * - Provides Answer, Reject/Hangup, Mute, Speaker, DTMF Keypad, and Loudspeaker AI Assist toggle.
 *
 * Note: Non-rooted Android blocks direct modem audio injection (VOICE_UPLINK/DOWNLINK),
 * so AI Assist operates via loudspeaker bridge (best in a quiet room).
 */
class H4XInCallService : InCallService() {

    private var trackedCall: Call? = null

    private val callCallback = object : Call.Callback() {
        override fun onStateChanged(call: Call, state: Int) {
            if (call !== trackedCall) return
            updateFromCall(call, state)
        }

        override fun onDetailsChanged(call: Call, details: Call.Details) {
            if (call !== trackedCall) return
            updateFromCall(call, readCallState(call))
        }
    }

    override fun onCreate() {
        super.onCreate()
        instance = this
        ensureChannel(this)
    }

    override fun onDestroy() {
        trackedCall?.unregisterCallback(callCallback)
        trackedCall = null
        if (instance === this) {
            instance = null
        }
        clearNotification(this)
        super.onDestroy()
    }

    override fun onCallAdded(call: Call) {
        super.onCallAdded(call)
        trackedCall?.unregisterCallback(callCallback)
        trackedCall = call
        call.registerCallback(callCallback)

        val state = readCallState(call)
        updateFromCall(call, state)
        postSimCallNotification(this, state)
        runCatching {
            startActivity(SimCallActivity.createIntent(this))
        }
    }

    override fun onCallRemoved(call: Call) {
        super.onCallRemoved(call)
        call.unregisterCallback(callCallback)
        if (call === trackedCall) {
            trackedCall = null
            if (_aiAssistActive.value) {
                _aiAssistActive.value = false
                runCatching { H4XController.getInstance(applicationContext).endLiveSession() }
            }
            _callState.value = SimCallState.DISCONNECTED
            _connectedAtElapsedMs.value = 0L
            clearNotification(this)
        }
    }

    @Suppress("DEPRECATION")
    override fun onCallAudioStateChanged(audioState: CallAudioState?) {
        super.onCallAudioStateChanged(audioState)
        if (audioState == null) return
        _muted.value = audioState.isMuted
        _speakerOn.value = audioState.route == CallAudioState.ROUTE_SPEAKER
    }

    private fun updateFromCall(call: Call, rawState: Int) {
        val number = call.details?.handle?.schemeSpecificPart.orEmpty()
        val displayHint = call.details?.callerDisplayName.orEmpty()
        val resolvedName = displayHint.ifBlank { resolveContactName(this, number) }
            .ifBlank { if (number.isNotBlank()) number else "Unknown" }

        _callerName.value = resolvedName
        _callerNumber.value = number

        val mapped = when (rawState) {
            Call.STATE_RINGING -> SimCallState.RINGING
            Call.STATE_DIALING, Call.STATE_CONNECTING, Call.STATE_SELECT_PHONE_ACCOUNT -> SimCallState.DIALING
            Call.STATE_ACTIVE -> SimCallState.ACTIVE
            Call.STATE_HOLDING -> SimCallState.HOLDING
            Call.STATE_DISCONNECTING, Call.STATE_DISCONNECTED -> SimCallState.DISCONNECTED
            else -> SimCallState.DIALING
        }

        if (mapped == SimCallState.ACTIVE && _connectedAtElapsedMs.value <= 0L) {
            _connectedAtElapsedMs.value = SystemClock.elapsedRealtime()
        } else if (mapped == SimCallState.DISCONNECTED) {
            _connectedAtElapsedMs.value = 0L
        }

        _callState.value = mapped
        if (mapped == SimCallState.DISCONNECTED) {
            clearNotification(this)
        } else {
            postSimCallNotification(this, rawState)
        }
    }

    @Suppress("DEPRECATION")
    private fun readCallState(call: Call): Int {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            call.details?.state ?: call.state
        } else {
            call.state
        }
    }

    private fun resolveContactName(context: Context, number: String): String {
        if (number.isBlank()) return ""
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            return ""
        }
        return runCatching {
            val uri = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number))
            context.contentResolver.query(
                uri,
                arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0).orEmpty() else ""
            }.orEmpty()
        }.getOrDefault("")
    }

    enum class SimCallState {
        IDLE,
        RINGING,
        DIALING,
        ACTIVE,
        HOLDING,
        DISCONNECTED
    }

    companion object {
        private const val CHANNEL_ID = "h4x_sim_call_channel"
        private const val NOTIF_ID = 2001

        const val ACTION_SIM_ANSWER = "com.h4x.assistant.SIM_CALL_ANSWER"
        const val ACTION_SIM_DECLINE = "com.h4x.assistant.SIM_CALL_DECLINE"
        const val ACTION_SIM_HANGUP = "com.h4x.assistant.SIM_CALL_HANGUP"

        @Volatile
        private var instance: H4XInCallService? = null

        private val _callState = MutableStateFlow(SimCallState.IDLE)
        val callStateFlow: StateFlow<SimCallState> = _callState.asStateFlow()

        private val _callerName = MutableStateFlow("")
        val callerNameFlow: StateFlow<String> = _callerName.asStateFlow()

        private val _callerNumber = MutableStateFlow("")
        val callerNumberFlow: StateFlow<String> = _callerNumber.asStateFlow()

        private val _connectedAtElapsedMs = MutableStateFlow(0L)
        val connectedAtElapsedMsFlow: StateFlow<Long> = _connectedAtElapsedMs.asStateFlow()

        private val _muted = MutableStateFlow(false)
        val mutedFlow: StateFlow<Boolean> = _muted.asStateFlow()

        private val _speakerOn = MutableStateFlow(false)
        val speakerOnFlow: StateFlow<Boolean> = _speakerOn.asStateFlow()

        private val _aiAssistActive = MutableStateFlow(false)
        val aiAssistActiveFlow: StateFlow<Boolean> = _aiAssistActive.asStateFlow()

        fun hasLiveCall(): Boolean = instance?.trackedCall != null

        fun answerCall() {
            val call = instance?.trackedCall ?: return
            runCatching { call.answer(VideoProfile.STATE_AUDIO_ONLY) }
        }

        fun declineOrHangupCall() {
            val svc = instance ?: return
            val call = svc.trackedCall ?: return
            val state = svc.readCallState(call)
            runCatching {
                if (state == Call.STATE_RINGING) {
                    call.reject(false, null)
                } else {
                    call.disconnect()
                }
            }
        }

        @Suppress("DEPRECATION")
        fun toggleMute() {
            val svc = instance ?: return
            val next = !_muted.value
            runCatching {
                svc.setMuted(next)
                _muted.value = next
            }
        }

        @Suppress("DEPRECATION")
        fun toggleSpeaker() {
            val svc = instance ?: return
            val nextSpeaker = !_speakerOn.value
            setSpeaker(svc, nextSpeaker)
        }

        @Suppress("DEPRECATION")
        private fun setSpeaker(svc: H4XInCallService, enabled: Boolean) {
            runCatching {
                val route = if (enabled) CallAudioState.ROUTE_SPEAKER else CallAudioState.ROUTE_EARPIECE
                svc.setAudioRoute(route)
                _speakerOn.value = enabled
            }
        }

        fun toggleHold() {
            val svc = instance ?: return
            val call = svc.trackedCall ?: return
            val state = svc.readCallState(call)
            runCatching {
                if (state == Call.STATE_HOLDING) call.unhold() else call.hold()
            }
        }

        fun playDtmf(digit: Char) {
            val call = instance?.trackedCall ?: return
            runCatching {
                call.playDtmfTone(digit)
                android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                    runCatching { call.stopDtmfTone() }
                }, 140L)
            }
        }

        fun stopDtmf() {
            val call = instance?.trackedCall ?: return
            runCatching { call.stopDtmfTone() }
        }

        /**
         * Turns on loudspeaker and starts/stops the existing Gemini Live assistant session
         * alongside the active SIM call.
         */
        fun toggleAiAssist(context: Context) {
            val svc = instance
            val controller = H4XController.getInstance(context.applicationContext)
            if (_aiAssistActive.value) {
                _aiAssistActive.value = false
                controller.endLiveSession()
            } else {
                if (svc != null) {
                    setSpeaker(svc, true)
                }
                _aiAssistActive.value = true
                controller.startAssistantForCall()
            }
        }

        fun resetIfIdle() {
            if (instance?.trackedCall == null && _callState.value == SimCallState.DISCONNECTED) {
                _callState.value = SimCallState.IDLE
                _callerName.value = ""
                _callerNumber.value = ""
                _connectedAtElapsedMs.value = 0L
                _muted.value = false
                _speakerOn.value = false
                _aiAssistActive.value = false
            }
        }

        private fun ensureChannel(context: Context) {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                val ch = NotificationChannel(
                    CHANNEL_ID,
                    "SIM Calls",
                    NotificationManager.IMPORTANCE_HIGH
                ).apply {
                    description = "Real incoming and active cellular call controls"
                    lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                    setShowBadge(false)
                    setSound(null, null)
                    enableVibration(true)
                }
                nm.createNotificationChannel(ch)
            }
        }

        @SuppressLint("MissingPermission")
        private fun postSimCallNotification(context: Context, rawState: Int) {
            ensureChannel(context)
            val fullScreenIntent = SimCallActivity.createIntent(context)
            val fullScreenPending = PendingIntent.getActivity(
                context,
                21,
                fullScreenIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val name = _callerName.value.ifBlank { "SIM Call" }
            val subtitle = when (rawState) {
                Call.STATE_RINGING -> "Incoming SIM call"
                Call.STATE_DIALING, Call.STATE_CONNECTING -> "Calling…"
                Call.STATE_ACTIVE -> "Ongoing call"
                Call.STATE_HOLDING -> "On hold"
                else -> "SIM call"
            }

            val builder = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_h4x_notif)
                .setContentTitle(name)
                .setContentText(subtitle)
                .setCategory(NotificationCompat.CATEGORY_CALL)
                .setPriority(NotificationCompat.PRIORITY_MAX)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setOngoing(true)
                .setAutoCancel(false)
                .setContentIntent(fullScreenPending)
                .setFullScreenIntent(fullScreenPending, rawState == Call.STATE_RINGING)

            if (rawState == Call.STATE_RINGING) {
                val declinePending = PendingIntent.getBroadcast(
                    context,
                    22,
                    Intent(context, SimCallActionReceiver::class.java).apply { action = ACTION_SIM_DECLINE },
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                val answerPending = PendingIntent.getBroadcast(
                    context,
                    23,
                    Intent(context, SimCallActionReceiver::class.java).apply { action = ACTION_SIM_ANSWER },
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                builder.addAction(0, "Decline", declinePending)
                builder.addAction(0, "Answer", answerPending)
            } else {
                val hangupPending = PendingIntent.getBroadcast(
                    context,
                    24,
                    Intent(context, SimCallActionReceiver::class.java).apply { action = ACTION_SIM_HANGUP },
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                builder.addAction(0, "Hang up", hangupPending)
            }

            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            runCatching { nm.notify(NOTIF_ID, builder.build()) }
        }

        private fun clearNotification(context: Context) {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            runCatching { nm.cancel(NOTIF_ID) }
        }
    }
}
