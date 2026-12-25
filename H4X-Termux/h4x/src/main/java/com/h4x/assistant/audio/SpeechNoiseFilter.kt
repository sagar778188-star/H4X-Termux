package com.h4x.assistant.audio

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh

/**
 * Real-time 16 kHz mono PCM speech cleaner for noisy environments:
 * - High-pass filter (~105 Hz) removes wind, fan rumble, and handling noise.
 * - Band-weighted speech energy detector focuses on human voice frequencies (300-3400 Hz).
 * - Adaptive noise-floor tracker + smooth attack/release gate attenuates ambient crowd noise.
 * - Soft-knee peak limiter keeps close-mic speech crisp without clipping.
 */
class SpeechNoiseFilter {

    private var hpX1 = 0f
    private var hpX2 = 0f
    private var hpY1 = 0f
    private var hpY2 = 0f

    private var bpX1 = 0f
    private var bpX2 = 0f
    private var bpY1 = 0f
    private var bpY2 = 0f

    private var noiseFloor = 0.008f
    private var gateGain = 1.0f
    private var holdFrames = 0

    // Precomputed 2nd-order Butterworth HPF @ 105 Hz, fs = 16000 Hz
    private val hpB0: Float
    private val hpB1: Float
    private val hpB2: Float
    private val hpA1: Float
    private val hpA2: Float

    // Precomputed 2nd-order BPF centered @ 1250 Hz, Q = 0.75, fs = 16000 Hz
    private val bpB0: Float
    private val bpB1: Float
    private val bpB2: Float
    private val bpA1: Float
    private val bpA2: Float

    init {
        val fs = 16000.0
        val w0 = 2.0 * PI * 105.0 / fs
        val cosW = cos(w0)
        val alpha = sin(w0) / sqrt(2.0)
        val a0 = 1.0 + alpha
        hpB0 = ((1.0 + cosW) / 2.0 / a0).toFloat()
        hpB1 = (-(1.0 + cosW) / a0).toFloat()
        hpB2 = ((1.0 + cosW) / 2.0 / a0).toFloat()
        hpA1 = (-2.0 * cosW / a0).toFloat()
        hpA2 = ((1.0 - alpha) / a0).toFloat()

        val wBp = 2.0 * PI * 1250.0 / fs
        val alphaBp = sin(wBp) / (2.0 * 0.75)
        val a0Bp = 1.0 + alphaBp
        bpB0 = (alphaBp / a0Bp).toFloat()
        bpB1 = 0f
        bpB2 = (-alphaBp / a0Bp).toFloat()
        bpA1 = (-2.0 * cos(wBp) / a0Bp).toFloat()
        bpA2 = ((1.0 - alphaBp) / a0Bp).toFloat()
    }

    fun reset() {
        hpX1 = 0f; hpX2 = 0f; hpY1 = 0f; hpY2 = 0f
        bpX1 = 0f; bpX2 = 0f; bpY1 = 0f; bpY2 = 0f
        noiseFloor = 0.008f
        gateGain = 1.0f
        holdFrames = 0
    }

    /**
     * Cleans [pcm] in place (up to [length] bytes) and returns processed normalized RMS level.
     * [mode]: "off", "clean", or "max".
     */
    fun processInPlace(pcm: ByteArray, length: Int, mode: String): Float {
        val samples = length / 2
        if (samples <= 0) return 0f
        if (mode == "off") {
            return computeRawRms(pcm, length)
        }

        val floatBuf = FloatArray(samples)
        var sumSqSpeech = 0.0
        var sumSqHp = 0.0

        for (i in 0 until samples) {
            val idx = i * 2
            val lo = pcm[idx].toInt() and 0xFF
            val hi = pcm[idx + 1].toInt()
            val sample = ((hi shl 8) or lo) / 32768f

            // High-pass filter strips rumble / wind
            val hp = hpB0 * sample + hpB1 * hpX1 + hpB2 * hpX2 - hpA1 * hpY1 - hpA2 * hpY2
            hpX2 = hpX1; hpX1 = sample
            hpY2 = hpY1; hpY1 = hp
            floatBuf[i] = hp
            sumSqHp += hp * hp

            // Speech-band detector (300..3400 Hz energy)
            val bp = bpB0 * hp + bpB1 * bpX1 + bpB2 * bpX2 - bpA1 * bpY1 - bpA2 * bpY2
            bpX2 = bpX1; bpX1 = hp
            bpY2 = bpY1; bpY1 = bp
            sumSqSpeech += bp * bp
        }

        val hpRms = sqrt(sumSqHp / samples).toFloat()
        val speechRms = sqrt(sumSqSpeech / samples).toFloat()

        // Asymmetric noise floor estimate (ignores real speech peaks)
        val snrFactor = if (mode == "max") 3.20f else 2.60f
        val minGateThreshold = if (mode == "max") 0.026f else 0.018f
        if (speechRms < noiseFloor * 1.45f) {
            noiseFloor = noiseFloor * 0.90f + speechRms * 0.10f
        } else {
            noiseFloor = noiseFloor * 0.996f + speechRms * 0.004f
        }
        noiseFloor = noiseFloor.coerceIn(0.004f, 0.11f)

        val openThresh = maxOf(minGateThreshold, noiseFloor * snrFactor)
        // Require concentrated human voice-band energy (300..3400 Hz) so broadband room noise,
        // claps, dishes, wind, horns, and distant chatter do NOT open the mic gate.
        val voicePurity = speechRms / (hpRms + 0.0001f)
        val minPurity = if (mode == "max") 0.50f else 0.44f
        val isSpeech = speechRms >= openThresh && voicePurity >= minPurity

        val targetGain: Float
        if (isSpeech) {
            holdFrames = if (mode == "max") 6 else 7 // ~120-140ms hangover for trailing syllables
            targetGain = if (mode == "max") 1.15f else 1.08f
        } else if (holdFrames > 0) {
            holdFrames--
            targetGain = if (mode == "max") 0.55f else 0.72f
        } else {
            targetGain = if (mode == "max") 0.0f else 0.01f
        }

        val smoothing = if (targetGain > gateGain) 0.45f else 0.22f
        gateGain += (targetGain - gateGain) * smoothing

        var outSumSq = 0.0
        for (i in 0 until samples) {
            val amplified = floatBuf[i] * gateGain
            // Gentle soft limiter prevents distortion when speaking loud
            val limited = if (amplified > 0.72f || amplified < -0.72f) {
                0.88f * tanh((amplified / 0.88f).toDouble()).toFloat()
            } else {
                amplified
            }
            outSumSq += limited * limited
            val s = (limited * 32767f).toInt().coerceIn(-32768, 32767)
            val idx = i * 2
            pcm[idx] = (s and 0xFF).toByte()
            pcm[idx + 1] = ((s shr 8) and 0xFF).toByte()
        }

        val outRms = sqrt(outSumSq / samples).toFloat()
        return (outRms * 3.8f).coerceIn(0f, 1f)
    }

    private fun computeRawRms(pcm: ByteArray, length: Int): Float {
        val samples = length / 2
        if (samples <= 0) return 0f
        var sumSq = 0.0
        var i = 0
        while (i + 1 < length) {
            val lo = pcm[i].toInt() and 0xFF
            val hi = pcm[i + 1].toInt()
            val norm = ((hi shl 8) or lo) / 32768.0
            sumSq += norm * norm
            i += 2
        }
        return (sqrt(sumSq / samples).toFloat() * 3.8f).coerceIn(0f, 1f)
    }
}
