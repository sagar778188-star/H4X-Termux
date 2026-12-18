package com.h4x.assistant.audio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.audiofx.LoudnessEnhancer
import android.os.Process
import android.os.SystemClock
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.math.tanh

/**
 * Receives 24 kHz mono 16-bit PCM chunks from Gemini Live, resamples cleanly to 16 kHz
 * to match MicRecorder for hardware AEC, applies soft-limited loudness gain, and streams
 * with low-underrun prebuffering.
 */
class PcmPlayer(
    private val onLevel: (Float) -> Unit,
    private val onPlaybackStateChanged: (Boolean) -> Unit
) {

    private data class AudioChunk(val generation: Int, val pcm: ByteArray)

    private val generation = AtomicInteger(0)
    private val queue = LinkedBlockingQueue<AudioChunk>()
    private val running = AtomicBoolean(false)
    private val activelyWriting = AtomicBoolean(false)
    private val turnCompleted = AtomicBoolean(false)
    private val lastAudioEndElapsedMs = AtomicLong(0L)
    private val lastChunkQueuedElapsedMs = AtomicLong(0L)
    private val resampleLock = Any()
    private var resamplePhase = 0.0
    private var prevSample = 0
    private var hasPrevSample = false

    @Volatile
    private var requestedUsageFlag: Boolean? = null
    private var currentUsageFlag: Boolean = false
    private var track: AudioTrack? = null
    private var loudnessEnhancer: LoudnessEnhancer? = null
    private var playThread: Thread? = null

    fun start(useCommunicationUsage: Boolean = false) {
        if (running.get()) return
        currentUsageFlag = useCommunicationUsage
        requestedUsageFlag = null

        val audioTrack = buildAudioTrack(useCommunicationUsage)
        audioTrack.play()
        track = audioTrack
        attachLoudnessEnhancer(audioTrack, useCommunicationUsage)

        resetResampler()
        turnCompleted.set(false)
        running.set(true)

        val thread = Thread({
            Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
            var emptySinceMs = 0L
            while (running.get()) {
                val pendingUsage = requestedUsageFlag
                if (pendingUsage != null && pendingUsage != currentUsageFlag) {
                    requestedUsageFlag = null
                    swapTrackUsage(pendingUsage)
                }

                val chunk = queue.poll(POLL_INTERVAL_MS, TimeUnit.MILLISECONDS)
                if (chunk == null) {
                    if (activelyWriting.get()) {
                        if (emptySinceMs == 0L) {
                            emptySinceMs = SystemClock.elapsedRealtime()
                        }
                        val idleGapMs = SystemClock.elapsedRealtime() - emptySinceMs
                        if (turnCompleted.get() || idleGapMs >= DRAIN_GRACE_MS) {
                            if (activelyWriting.getAndSet(false)) {
                                lastAudioEndElapsedMs.set(SystemClock.elapsedRealtime())
                                onLevel(0f)
                                onPlaybackStateChanged(false)
                            }
                            emptySinceMs = 0L
                        }
                    }
                    continue
                }

                emptySinceMs = 0L
                val currentGen = generation.get()
                if (chunk.generation != currentGen) {
                    continue
                }

                val activeTrack = track ?: continue
                if (!activelyWriting.getAndSet(true)) {
                    onPlaybackStateChanged(true)
                    val burst = collectInitialBurst(chunk, currentGen)
                    for (item in burst) {
                        if (!running.get() || item.generation != generation.get()) break
                        onLevel(computeRmsLevel(item.pcm))
                        writeChunk(activeTrack, item)
                    }
                } else {
                    onLevel(computeRmsLevel(chunk.pcm))
                    writeChunk(activeTrack, chunk)
                }
            }
            onLevel(0f)
            onPlaybackStateChanged(false)
        }, "H4XPcmPlayer")
        playThread = thread
        thread.start()
    }

    fun reconfigureUsage(useCommunicationUsage: Boolean) {
        if (!running.get()) return
        requestedUsageFlag = useCommunicationUsage
    }

    private fun swapTrackUsage(useCommunicationUsage: Boolean) {
        releaseEnhancer()
        val old = track
        track = null
        if (old != null) {
            runCatching {
                old.pause()
                old.flush()
                old.stop()
                old.release()
            }
        }
        val replacement = buildAudioTrack(useCommunicationUsage)
        replacement.play()
        track = replacement
        currentUsageFlag = useCommunicationUsage
        attachLoudnessEnhancer(replacement, useCommunicationUsage)
    }

    private fun buildAudioTrack(useCommunicationUsage: Boolean): AudioTrack {
        val minBuf = AudioTrack.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(SAMPLE_RATE / 5)

        val bufferSizeBytes = maxOf(minBuf * 3, TARGET_BUFFER_BYTES)

        val attrs = AudioAttributes.Builder()
            .setUsage(
                if (useCommunicationUsage) {
                    AudioAttributes.USAGE_VOICE_COMMUNICATION
                } else {
                    AudioAttributes.USAGE_MEDIA
                }
            )
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()

        val format = AudioFormat.Builder()
            .setSampleRate(SAMPLE_RATE)
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
            .build()

        return AudioTrack.Builder()
            .setAudioAttributes(attrs)
            .setAudioFormat(format)
            .setBufferSizeInBytes(bufferSizeBytes)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_NONE)
            .build().apply {
                setVolume(AudioTrack.getMaxVolume())
            }
    }

    private fun attachLoudnessEnhancer(audioTrack: AudioTrack, useCommunicationUsage: Boolean) {
        releaseEnhancer()
        runCatching {
            val gainMb = if (useCommunicationUsage) LOUDNESS_GAIN_COMM_MB else LOUDNESS_GAIN_MEDIA_MB
            loudnessEnhancer = LoudnessEnhancer(audioTrack.audioSessionId).apply {
                setTargetGain(gainMb)
                enabled = true
            }
        }
    }

    private fun releaseEnhancer() {
        val le = loudnessEnhancer
        loudnessEnhancer = null
        if (le != null) {
            runCatching {
                le.enabled = false
                le.release()
            }
        }
    }

    fun enqueue(pcmBytes: ByteArray) {
        if (!running.get() || pcmBytes.isEmpty()) return
        val resampled16k = resample24kTo16k(pcmBytes)
        if (resampled16k.isEmpty()) return
        turnCompleted.set(false)
        lastChunkQueuedElapsedMs.set(SystemClock.elapsedRealtime())
        queue.offer(AudioChunk(generation.get(), resampled16k))
    }

    fun markTurnComplete() {
        turnCompleted.set(true)
    }

    fun isWithinEchoGuardWindow(tailMs: Long = 200L): Boolean {
        if (isPlaying()) return true
        val endedAt = lastAudioEndElapsedMs.get()
        if (endedAt <= 0L) return false
        return SystemClock.elapsedRealtime() - endedAt < tailMs
    }

    /**
     * Immediately interrupts playback on barge-in: increments generation, drains queue,
     * and calls pause() + flush() + play().
     */
    fun interrupt() {
        generation.incrementAndGet()
        resetResampler()
        turnCompleted.set(false)
        queue.clear()
        val t = track
        if (t != null && t.state == AudioTrack.STATE_INITIALIZED) {
            runCatching {
                t.pause()
                t.flush()
                t.play()
            }
        }
        activelyWriting.set(false)
        lastAudioEndElapsedMs.set(0L)
        onLevel(0f)
        onPlaybackStateChanged(false)
    }

    fun isPlaying(): Boolean = activelyWriting.get() || queue.isNotEmpty()

    fun awaitDrain(timeoutMs: Long = 8_000L): Boolean {
        val deadline = SystemClock.elapsedRealtime() + timeoutMs
        while (SystemClock.elapsedRealtime() < deadline && running.get()) {
            if (!isPlaying()) return true
            Thread.sleep(40)
        }
        return !isPlaying()
    }

    fun stop() {
        running.set(false)
        generation.incrementAndGet()
        queue.clear()
        runCatching { playThread?.join(500) }
        playThread = null
        releaseEnhancer()
        val t = track
        track = null
        if (t != null) {
            runCatching {
                t.pause()
                t.flush()
                t.stop()
                t.release()
            }
        }
        activelyWriting.set(false)
        turnCompleted.set(false)
        onLevel(0f)
        onPlaybackStateChanged(false)
    }

    private fun collectInitialBurst(firstChunk: AudioChunk, currentGen: Int): List<AudioChunk> {
        val burst = ArrayList<AudioChunk>(8)
        burst.add(firstChunk)
        var bufferedBytes = firstChunk.pcm.size
        val startMs = SystemClock.elapsedRealtime()

        while (
            running.get() &&
            generation.get() == currentGen &&
            bufferedBytes < PREBUFFER_BYTES &&
            !turnCompleted.get()
        ) {
            val elapsed = SystemClock.elapsedRealtime() - startMs
            if (elapsed >= PREBUFFER_MAX_WAIT_MS) break
            val waitSlice = minOf(25L, PREBUFFER_MAX_WAIT_MS - elapsed)
            val next = queue.poll(waitSlice, TimeUnit.MILLISECONDS) ?: continue
            if (next.generation == currentGen) {
                burst.add(next)
                bufferedBytes += next.pcm.size
            }
        }
        return burst
    }

    private fun writeChunk(audioTrack: AudioTrack, chunk: AudioChunk) {
        var offset = 0
        val data = chunk.pcm
        while (offset < data.size && running.get() && chunk.generation == generation.get()) {
            val written = audioTrack.write(data, offset, data.size - offset, AudioTrack.WRITE_BLOCKING)
            if (written <= 0) break
            offset += written
        }
    }

    private fun resetResampler() {
        synchronized(resampleLock) {
            resamplePhase = 0.0
            prevSample = 0
            hasPrevSample = false
        }
    }

    private fun resample24kTo16k(pcm24k: ByteArray): ByteArray {
        val inCount = pcm24k.size / 2
        if (inCount <= 0) return ByteArray(0)

        fun readSample(index: Int): Int {
            val b = index * 2
            val lo = pcm24k[b].toInt() and 0xFF
            val hi = pcm24k[b + 1].toInt()
            return (hi shl 8) or lo
        }

        synchronized(resampleLock) {
            val maxOut = ((inCount * 2) / 3) + 4
            val out = ByteArray(maxOut * 2)
            var outIdx = 0
            var pos = if (hasPrevSample) resamplePhase else 0.0

            while (pos < inCount - 1.0 && outIdx < maxOut) {
                val raw = if (pos < 0.0) {
                    val frac = pos + 1.0
                    val s0 = prevSample
                    val s1 = readSample(0)
                    s0 + frac * (s1 - s0)
                } else {
                    val idx = pos.toInt()
                    val frac = pos - idx
                    val s0 = readSample(idx)
                    val s1 = readSample(idx + 1)
                    s0 + frac * (s1 - s0)
                }
                val boosted = softBoostSample(raw)

                out[outIdx * 2] = (boosted and 0xFF).toByte()
                out[outIdx * 2 + 1] = ((boosted shr 8) and 0xFF).toByte()
                outIdx++
                pos += RESAMPLE_STEP
            }

            prevSample = readSample(inCount - 1)
            hasPrevSample = true
            resamplePhase = pos - inCount

            return if (outIdx == maxOut) out else out.copyOf(outIdx * 2)
        }
    }

    private fun softBoostSample(rawSample: Double): Int {
        val norm = (rawSample / 32768.0) * PCM_GAIN
        val absNorm = abs(norm)
        val limited = if (absNorm <= SOFT_KNEE) {
            norm
        } else {
            val sign = if (norm >= 0.0) 1.0 else -1.0
            sign * (SOFT_KNEE + SOFT_HEADROOM * tanh((absNorm - SOFT_KNEE) / SOFT_HEADROOM))
        }
        return (limited * 32767.0).toInt().coerceIn(-32768, 32767)
    }

    private fun computeRmsLevel(pcm: ByteArray): Float {
        val samples = pcm.size / 2
        if (samples <= 0) return 0f
        var sumSq = 0.0
        var i = 0
        while (i + 1 < pcm.size) {
            val lo = pcm[i].toInt() and 0xFF
            val hi = pcm[i + 1].toInt()
            val sample = (hi shl 8) or lo
            val norm = sample / 32768.0
            sumSq += norm * norm
            i += 2
        }
        val rms = sqrt(sumSq / samples).toFloat()
        return (rms * 2.4f).coerceIn(0f, 1f)
    }

    companion object {
        const val SAMPLE_RATE = 16_000
        private const val RESAMPLE_STEP = 1.5 // 24000 / 16000
        private const val PCM_GAIN = 2.6
        private const val SOFT_KNEE = 0.75
        private const val SOFT_HEADROOM = 0.23
        private const val LOUDNESS_GAIN_COMM_MB = 1100
        private const val LOUDNESS_GAIN_MEDIA_MB = 1050
        private const val TARGET_BUFFER_BYTES = SAMPLE_RATE * 2 * 200 / 1000 // 200 ms @ 16 kHz mono
        private const val PREBUFFER_BYTES = SAMPLE_RATE * 2 * 50 / 1000 // 50 ms jitter prebuffer
        private const val PREBUFFER_MAX_WAIT_MS = 50L
        private const val POLL_INTERVAL_MS = 40L
        private const val DRAIN_GRACE_MS = 120L
    }
}
