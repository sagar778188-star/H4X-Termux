package com.h4x.assistant.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper

/**
 * Configures high-clarity media audio mode (loudspeaker by default, automatic wired/USB/Bluetooth
 * headphone routing via Android's media router + AudioDeviceCallback) and transient audio focus.
 */
class AudioSessionRouter(
    context: Context,
    private val onCommunicationUsageChanged: ((useCommunicationUsage: Boolean) -> Unit)? = null
) {

    private val audioManager =
        context.applicationContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val mainHandler = Handler(Looper.getMainLooper())

    private var focusRequest: AudioFocusRequest? = null
    private var previousMode: Int = AudioManager.MODE_NORMAL
    private var acquired = false

    private val deviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) {
            if (acquired) applyRouting()
        }

        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
            if (acquired) applyRouting()
        }
    }

    fun isExternalHeadsetConnected(): Boolean = hasExternalOutputHeadset()

    fun shouldUseCommunicationMode(): Boolean = false

    fun acquire(@Suppress("UNUSED_PARAMETER") useCommunicationMode: Boolean = false) {
        if (acquired) return
        acquired = true
        previousMode = audioManager.mode

        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()

        val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            .setAudioAttributes(attrs)
            .setOnAudioFocusChangeListener { }
            .build()
        focusRequest = request
        runCatching { audioManager.requestAudioFocus(request) }

        runCatching { audioManager.registerAudioDeviceCallback(deviceCallback, mainHandler) }
        applyRouting()
    }

    fun routeSpeakerIfNoHeadset() {
        applyRouting()
    }

    @Synchronized
    private fun applyRouting() {
        if (!acquired) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            runCatching { audioManager.clearCommunicationDevice() }
        } else {
            @Suppress("DEPRECATION")
            runCatching { audioManager.isBluetoothScoOn = false }
            @Suppress("DEPRECATION")
            runCatching { audioManager.isSpeakerphoneOn = false }
        }
        runCatching { audioManager.mode = AudioManager.MODE_NORMAL }

        if (!hasExternalOutputHeadset()) {
            boostSpeakerStreamIfLow(AudioManager.STREAM_MUSIC)
        }
    }

    private fun boostSpeakerStreamIfLow(stream: Int) {
        if (hasExternalOutputHeadset()) return
        runCatching {
            val max = audioManager.getStreamMaxVolume(stream)
            val current = audioManager.getStreamVolume(stream)
            val targetFloor = ((max * 0.90f).toInt()).coerceIn(1, max)
            if (current < targetFloor) {
                audioManager.setStreamVolume(stream, targetFloor, 0)
            }
        }
    }

    fun release() {
        if (!acquired) return
        acquired = false

        runCatching { audioManager.unregisterAudioDeviceCallback(deviceCallback) }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            runCatching { audioManager.clearCommunicationDevice() }
        }
        runCatching { audioManager.mode = previousMode }
        focusRequest?.let { req ->
            runCatching { audioManager.abandonAudioFocusRequest(req) }
        }
        focusRequest = null
    }

    private fun hasExternalOutputHeadset(): Boolean {
        val outputs = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        return outputs.any { device ->
            when (device.type) {
                AudioDeviceInfo.TYPE_WIRED_HEADSET,
                AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
                AudioDeviceInfo.TYPE_USB_HEADSET,
                AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
                AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> true
                else -> Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                    device.type == AudioDeviceInfo.TYPE_BLE_HEADSET
            }
        }
    }
}
