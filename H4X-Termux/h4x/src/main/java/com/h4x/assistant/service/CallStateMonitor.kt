package com.h4x.assistant.service

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.telecom.TelecomManager
import android.telephony.PhoneStateListener
import android.telephony.TelephonyCallback
import android.telephony.TelephonyManager
import androidx.core.content.ContextCompat
import com.h4x.assistant.data.H4XPreferences

/**
 * Watches incoming cellular calls when READ_PHONE_STATE is granted.
 * - Notifies an active H4X voice session when a call rings.
 * - If "auto answer calls" is enabled (plus ANSWER_PHONE_CALLS granted), answers on
 *   loudspeaker and starts H4X voice mode so you can talk with H4X nearby.
 */
class CallStateMonitor(context: Context) {

    private val appContext = context.applicationContext
    private val tm = appContext.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager
    private var started = false
    private var lastState = TelephonyManager.CALL_STATE_IDLE

    private var telephonyCallback: TelephonyCallback? = null
    @Suppress("DEPRECATION")
    private var legacyListener: PhoneStateListener? = null

    @SuppressLint("MissingPermission")
    fun start() {
        val mgr = tm ?: return
        if (started) return
        if (ContextCompat.checkSelfPermission(appContext, Manifest.permission.READ_PHONE_STATE)
            != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        started = true
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val cb = object : TelephonyCallback(), TelephonyCallback.CallStateListener {
                override fun onCallStateChanged(state: Int) {
                    handleState(state)
                }
            }
            telephonyCallback = cb
            runCatching { mgr.registerTelephonyCallback(appContext.mainExecutor, cb) }
        } else {
            @Suppress("DEPRECATION")
            val listener = object : PhoneStateListener() {
                @Deprecated("Deprecated in Java")
                override fun onCallStateChanged(state: Int, phoneNumber: String?) {
                    handleState(state)
                }
            }
            legacyListener = listener
            @Suppress("DEPRECATION")
            runCatching { mgr.listen(listener, PhoneStateListener.LISTEN_CALL_STATE) }
        }
    }

    fun stop() {
        val mgr = tm ?: return
        if (!started) return
        started = false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            telephonyCallback?.let { runCatching { mgr.unregisterTelephonyCallback(it) } }
            telephonyCallback = null
        } else {
            @Suppress("DEPRECATION")
            legacyListener?.let { runCatching { mgr.listen(it, PhoneStateListener.LISTEN_NONE) } }
            legacyListener = null
        }
    }

    @SuppressLint("MissingPermission")
    @Suppress("DEPRECATION")
    private fun handleState(state: Int) {
        if (state == lastState) return
        lastState = state

        val controller = H4XController.getInstance(appContext)
        val prefs = H4XPreferences(appContext)

        when (state) {
            TelephonyManager.CALL_STATE_RINGING -> {
                controller.onIncomingCallRinging()
                if (prefs.isAutoAnswerCallsEnabled() &&
                    ContextCompat.checkSelfPermission(appContext, Manifest.permission.ANSWER_PHONE_CALLS)
                    == PackageManager.PERMISSION_GRANTED
                ) {
                    val telecom = appContext.getSystemService(Context.TELECOM_SERVICE) as? TelecomManager
                    val accepted = runCatching {
                        telecom?.acceptRingingCall()
                        true
                    }.getOrDefault(false)
                    if (accepted) {
                        enableLoudspeaker()
                        controller.startAssistantForCall()
                    }
                }
            }
            TelephonyManager.CALL_STATE_OFFHOOK -> {
                if (prefs.isAutoAnswerCallsEnabled()) {
                    enableLoudspeaker()
                }
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun enableLoudspeaker() {
        val am = appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val speaker = am.availableCommunicationDevices.firstOrNull {
                it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
            }
            if (speaker != null) {
                runCatching { am.setCommunicationDevice(speaker) }
            }
        } else {
            runCatching { am.isSpeakerphoneOn = true }
        }
    }
}
