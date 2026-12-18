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
 * Configures communication audio mode, dynamic headphone/Bluetooth routing via AudioDeviceCallback,
 * transient audio focus, and speakerphone fallback for AEC.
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
    private var scoStarted = false
    private var lastUseCommunicationUsage: Boolean = true

    private val deviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) {
            if (acquired) applyRouting()
        }

        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
            if (acquired) applyRouting()
        }
    }

    fun isExternalHeadsetConnected(): Boolean = hasExternalOutputHeadset()

    fun shouldUseCommunicationMode(): Boolean = !hasBluetoothA2dpOnly()

    fun acquire(useCommunicationMode: Boolean = true) {
        if (acquired) return
        acquired = true
        previousMode = audioManager.mode

        val effectiveComm = useCommunicationMode && !hasBluetoothA2dpOnly()
        lastUseCommunicationUsage = effectiveComm

        val usage = if (effectiveComm) {
            AudioAttributes.USAGE_VOICE_COMMUNICATION
        } else {
            AudioAttributes.USAGE_MEDIA
        }

        val attrs = AudioAttributes.Builder()
            .setUsage(usage)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()

        val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            .setAudioAttributes(attrs)
            .setOnAudioFocusChangeListener { }
            .build()
        focusRequest = request
        audioManager.requestAudioFocus(request)

        runCatching { audioManager.registerAudioDeviceCallback(deviceCallback, mainHandler) }
        applyRouting()
    }

    fun routeSpeakerIfNoHeadset() {
        applyRouting()
    }

    @Synchronized
    private fun applyRouting() {
        if (!acquired) return
        val a2dpOnly = hasBluetoothA2dpOnly()
        val useComm = !a2dpOnly

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            if (a2dpOnly) {
                runCatching { audioManager.clearCommunicationDevice() }
                runCatching { audioManager.mode = AudioManager.MODE_NORMAL }
            } else {
                runCatching { audioManager.mode = AudioManager.MODE_IN_COMMUNICATION }
                val commHeadset = findPreferredCommunicationHeadset()
                if (commHeadset != null) {
                    runCatching { audioManager.setCommunicationDevice(commHeadset) }
                } else {
                    val speaker = audioManager.availableCommunicationDevices.firstOrNull {
                        it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
                    }
                    if (speaker != null) {
                        runCatching { audioManager.setCommunicationDevice(speaker) }
                    }
                    boostSpeakerStreamIfLow(AudioManager.STREAM_VOICE_CALL)
                }
            }
        } else {
            val wiredOrUsb = hasWiredOrUsbHeadset()
            val btSco = hasBluetoothScoHeadset()
            when {
                wiredOrUsb -> {
                    stopScoIfNeeded()
                    runCatching { audioManager.mode = AudioManager.MODE_IN_COMMUNICATION }
                    @Suppress("DEPRECATION")
                    runCatching { audioManager.isSpeakerphoneOn = false }
                }
                btSco -> {
                    runCatching { audioManager.mode = AudioManager.MODE_IN_COMMUNICATION }
                    @Suppress("DEPRECATION")
                    runCatching {
                        audioManager.isSpeakerphoneOn = false
                        if (!scoStarted) {
                            audioManager.startBluetoothSco()
                            scoStarted = true
                        }
                        audioManager.isBluetoothScoOn = true
                    }
                }
                a2dpOnly -> {
                    stopScoIfNeeded()
                    runCatching { audioManager.mode = AudioManager.MODE_NORMAL }
                    @Suppress("DEPRECATION")
                    runCatching { audioManager.isSpeakerphoneOn = false }
                }
                else -> {
                    stopScoIfNeeded()
                    runCatching { audioManager.mode = AudioManager.MODE_IN_COMMUNICATION }
                    @Suppress("DEPRECATION")
                    runCatching { audioManager.isSpeakerphoneOn = true }
                    boostSpeakerStreamIfLow(AudioManager.STREAM_VOICE_CALL)
                }
            }
        }

        if (!hasExternalOutputHeadset() && !useComm) {
            boostSpeakerStreamIfLow(AudioManager.STREAM_MUSIC)
        }

        if (useComm != lastUseCommunicationUsage) {
            lastUseCommunicationUsage = useComm
            onCommunicationUsageChanged?.invoke(useComm)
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
        stopScoIfNeeded()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            runCatching { audioManager.clearCommunicationDevice() }
        } else {
            @Suppress("DEPRECATION")
            runCatching { audioManager.isSpeakerphoneOn = false }
        }

        runCatching { audioManager.mode = previousMode }
        focusRequest?.let { req ->
            runCatching { audioManager.abandonAudioFocusRequest(req) }
        }
        focusRequest = null
    }

    private fun stopScoIfNeeded() {
        if (!scoStarted) return
        scoStarted = false
        @Suppress("DEPRECATION")
        runCatching {
            audioManager.isBluetoothScoOn = false
            audioManager.stopBluetoothSco()
        }
    }

    private fun findPreferredCommunicationHeadset(): AudioDeviceInfo? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return null
        val available = runCatching { audioManager.availableCommunicationDevices }.getOrNull().orEmpty()
        val priority = intArrayOf(
            AudioDeviceInfo.TYPE_BLE_HEADSET,
            AudioDeviceInfo.TYPE_WIRED_HEADSET,
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
            AudioDeviceInfo.TYPE_USB_HEADSET,
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO
        )
        for (type in priority) {
            val match = available.firstOrNull { it.type == type }
            if (match != null) return match
        }
        return null
    }

    private fun hasWiredOrUsbHeadset(): Boolean {
        val outputs = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        return outputs.any { d ->
            d.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                d.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
                d.type == AudioDeviceInfo.TYPE_USB_HEADSET
        }
    }

    private fun hasBluetoothScoHeadset(): Boolean {
        val outputs = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        return outputs.any { d ->
            d.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && d.type == AudioDeviceInfo.TYPE_BLE_HEADSET)
        }
    }

    private fun hasBluetoothA2dpOnly(): Boolean {
        val outputs = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        val hasA2dp = outputs.any { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP }
        if (!hasA2dp) return false
        return !hasWiredOrUsbHeadset() && !hasBluetoothScoHeadset()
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
