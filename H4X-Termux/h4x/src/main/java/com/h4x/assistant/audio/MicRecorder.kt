package com.h4x.assistant.audio

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.NoiseSuppressor
import android.os.Process
import android.os.SystemClock
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Captures 16 kHz mono 16-bit PCM audio in 20 ms chunks (640 bytes) with hardware
 * AEC + NS + AGC plus software DSP speech cleaning for noisy environments.
 */
class MicRecorder {

    private val running = AtomicBoolean(false)
    private var recordThread: Thread? = null
    private var audioRecord: AudioRecord? = null
    private var aec: AcousticEchoCanceler? = null
    private var ns: NoiseSuppressor? = null
    private var agc: AutomaticGainControl? = null
    private val noiseFilter = SpeechNoiseFilter()

    @SuppressLint("MissingPermission")
    fun start(
        preferVoiceRecognition: Boolean = false,
        noiseFilterModeProvider: () -> String = { "clean" },
        onChunk: (pcmBytes: ByteArray) -> Unit,
        onLevel: (Float) -> Unit,
        onError: (String) -> Unit
    ): Boolean {
        if (running.get()) return true
        noiseFilter.reset()

        val minBuf = AudioRecord.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBuf <= 0) {
            onError("mic unavailable")
            return false
        }
        val bufferSize = maxOf(minBuf, CHUNK_BYTES * 4)

        val primarySource = if (preferVoiceRecognition) {
            MediaRecorder.AudioSource.VOICE_RECOGNITION
        } else {
            MediaRecorder.AudioSource.VOICE_COMMUNICATION
        }
        val record = openAndStartRecord(primarySource, bufferSize)
            ?: openAndStartRecord(MediaRecorder.AudioSource.MIC, bufferSize)

        if (record == null) {
            onError("mic failed")
            return false
        }

        audioRecord = record
        enableAudioEffects(record.audioSessionId)
        running.set(true)

        val startedAtMs = SystemClock.elapsedRealtime()
        val thread = Thread({
            Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
            val buffer = ByteArray(CHUNK_BYTES)
            while (running.get()) {
                val read = readFullChunk(record, buffer)
                if (read <= 0) {
                    if (running.get()) {
                        Thread.sleep(5)
                    }
                    continue
                }
                val level = noiseFilter.processInPlace(buffer, read, noiseFilterModeProvider())
                onLevel(level)

                // Mute sending for the first 180 ms so the connect chime does not echo.
                if (SystemClock.elapsedRealtime() - startedAtMs >= MUTE_INITIAL_MS) {
                    val payload = if (read == buffer.size) buffer.copyOf() else buffer.copyOf(read)
                    onChunk(payload)
                }
            }
            onLevel(0f)
        }, "H4XMicRecorder")
        recordThread = thread
        thread.start()
        return true
    }

    fun stop() {
        running.set(false)
        runCatching { audioRecord?.stop() }
        runCatching { recordThread?.join(500) }
        recordThread = null
        runCatching { aec?.release() }
        aec = null
        runCatching { ns?.release() }
        ns = null
        runCatching { agc?.release() }
        agc = null
        runCatching { audioRecord?.release() }
        audioRecord = null
    }

    @SuppressLint("MissingPermission")
    private fun openAndStartRecord(source: Int, bufferSize: Int): AudioRecord? {
        val candidate = runCatching {
            AudioRecord(
                source,
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                bufferSize
            )
        }.getOrNull() ?: return null

        if (candidate.state != AudioRecord.STATE_INITIALIZED) {
            runCatching { candidate.release() }
            return null
        }

        val started = runCatching {
            candidate.startRecording()
            candidate.recordingState == AudioRecord.RECORDSTATE_RECORDING
        }.getOrDefault(false)

        if (!started) {
            runCatching { candidate.stop() }
            runCatching { candidate.release() }
            return null
        }
        return candidate
    }

    private fun enableAudioEffects(sessionId: Int) {
        if (AcousticEchoCanceler.isAvailable()) {
            runCatching {
                aec = AcousticEchoCanceler.create(sessionId)?.apply { enabled = true }
            }
        }
        if (NoiseSuppressor.isAvailable()) {
            runCatching {
                ns = NoiseSuppressor.create(sessionId)?.apply { enabled = true }
            }
        }
        if (AutomaticGainControl.isAvailable()) {
            // Keep AGC explicitly OFF: AGC cranks up background room noise & speaker echo during quiet gaps.
            runCatching {
                agc = AutomaticGainControl.create(sessionId)?.apply { enabled = false }
            }
        }
    }

    private fun readFullChunk(record: AudioRecord, buffer: ByteArray): Int {
        var offset = 0
        while (offset < buffer.size && running.get()) {
            val n = record.read(buffer, offset, buffer.size - offset)
            if (n <= 0) break
            offset += n
        }
        return offset
    }

    companion object {
        const val SAMPLE_RATE = 16_000
        const val CHUNK_BYTES = 640 // 20 ms @ 16 kHz mono 16-bit
        private const val MUTE_INITIAL_MS = 200L
    }
}
