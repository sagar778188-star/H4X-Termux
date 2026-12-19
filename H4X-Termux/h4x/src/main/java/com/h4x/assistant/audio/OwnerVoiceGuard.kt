package com.h4x.assistant.audio

import android.content.Context
import com.google.gson.Gson
import com.h4x.assistant.data.H4XPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.sqrt

/**
 * Lightweight on-device owner voiceprint engine (16 kHz mono PCM):
 * - Extracts 14 normalized Mel-frequency cepstral coefficients (MFCC 1..14) + pitch (F0)
 *   only on periodic voiced speech frames (ignoring silence, breaths, and noise).
 * - Enrolls from 3 short spoken samples and verifies live speakers in real time.
 */
object OwnerVoiceGuard {

    enum class SpeakerVerdict {
        UNENROLLED,
        UNKNOWN,
        OWNER,
        GUEST
    }

    data class VoiceProfile(
        val mfccMean: FloatArray,
        val mfccStd: FloatArray,
        val pitchMeanHz: Float,
        val pitchStdHz: Float,
        val voicedFrames: Int,
        val updatedAtMs: Long
    )

    private const val KEY_PROFILE = "owner_voice_profile_v1"
    private const val SAMPLE_RATE = 16000
    private const val NUM_BANDS = 16
    private const val NUM_MFCC = 14

    private val BAND_FREQS = floatArrayOf(
        120f, 200f, 300f, 430f,
        590f, 780f, 1010f, 1290f,
        1630f, 2040f, 2530f, 3120f,
        3820f, 4640f, 5600f, 6750f
    )

    private val gson = Gson()
    private val _profileVersion = MutableStateFlow(0)
    val profileVersion: StateFlow<Int> = _profileVersion.asStateFlow()

    @Volatile
    private var cachedProfile: VoiceProfile? = null

    fun isEnrolled(context: Context): Boolean = getProfile(context) != null

    fun getProfile(context: Context): VoiceProfile? {
        cachedProfile?.let { return it }
        val raw = H4XPreferences(context.applicationContext).secureGet(KEY_PROFILE) ?: return null
        return runCatching {
            gson.fromJson(raw, VoiceProfile::class.java)?.takeIf {
                it.mfccMean.size == NUM_MFCC && it.mfccStd.size == NUM_MFCC
            }
        }.getOrNull()?.also { cachedProfile = it }
    }

    fun saveProfile(context: Context, profile: VoiceProfile) {
        val prefs = H4XPreferences(context.applicationContext)
        prefs.securePut(KEY_PROFILE, gson.toJson(profile))
        cachedProfile = profile
        if (prefs.getVoiceLockMode() == "off") {
            prefs.setVoiceLockMode("warn")
        }
        _profileVersion.value++
    }

    fun clearProfile(context: Context) {
        val prefs = H4XPreferences(context.applicationContext)
        prefs.securePut(KEY_PROFILE, null)
        cachedProfile = null
        prefs.setVoiceLockMode("off")
        _profileVersion.value++
    }

    fun thresholdForSensitivity(sensitivity: String): Int {
        return when (sensitivity) {
            "strict" -> 76
            "relaxed" -> 60
            else -> 68 // balanced
        }
    }

    /**
     * Extracts [mfcc(14), pitchHz] from a 20ms (320 samples) PCM buffer if it contains
     * clear periodic voiced speech; returns null for silence/unvoiced/noise frames.
     */
    internal fun extractVoicedFrame(pcm: ByteArray, length: Int = pcm.size): Pair<FloatArray, Float>? {
        val n = length / 2
        if (n < 280) return null
        val x = FloatArray(n)
        var sumSq = 0.0
        var zcr = 0
        var prevSign = false
        for (i in 0 until n) {
            val idx = i * 2
            val lo = pcm[idx].toInt() and 0xFF
            val hi = pcm[idx + 1].toInt()
            val v = ((hi shl 8) or lo) / 32768f
            x[i] = v
            sumSq += v * v
            val s = v >= 0f
            if (i > 0 && s != prevSign) zcr++
            prevSign = s
        }
        val rms = sqrt(sumSq / n).toFloat()
        if (rms < 0.015f) return null
        val zcrRate = zcr.toFloat() / n
        if (zcrRate > 0.38f) return null // unvoiced fricatives / hiss

        // Pitch via normalized autocorrelation across 75..360 Hz (lag 44..213)
        var bestLag = -1
        var bestCorr = 0f
        val maxLag = minOf(213, n - 40)
        for (lag in 44..maxLag) {
            var num = 0.0
            var e1 = 0.0
            var e2 = 0.0
            val limit = n - lag
            var i = 0
            while (i < limit) {
                val a = x[i].toDouble()
                val b = x[i + lag].toDouble()
                num += a * b
                e1 += a * a
                e2 += b * b
                i += 2
            }
            val denom = sqrt(e1 * e2)
            if (denom > 1e-8) {
                val corr = (num / denom).toFloat()
                if (corr > bestCorr) {
                    bestCorr = corr
                    bestLag = lag
                }
            }
        }
        if (bestLag <= 0 || bestCorr < 0.44f) return null
        val pitchHz = SAMPLE_RATE.toFloat() / bestLag

        // Apply Hann window + pre-emphasis before Goertzel log-Mel bank
        val w = FloatArray(n)
        for (i in 0 until n) {
            val prev = if (i > 0) x[i - 1] else 0f
            val pre = x[i] - 0.95f * prev
            val hann = (0.5 - 0.5 * cos(2.0 * PI * i / (n - 1))).toFloat()
            w[i] = pre * hann
        }

        val logBands = FloatArray(NUM_BANDS)
        for (b in 0 until NUM_BANDS) {
            val k = BAND_FREQS[b] * n / SAMPLE_RATE.toFloat()
            val omega = (2.0 * PI * k / n)
            val coeff = (2.0 * cos(omega)).toFloat()
            var q1 = 0f
            var q2 = 0f
            for (i in 0 until n) {
                val q0 = coeff * q1 - q2 + w[i]
                q2 = q1
                q1 = q0
            }
            val power = (q1 * q1 + q2 * q2 - q1 * q2 * coeff).coerceAtLeast(1e-8f)
            logBands[b] = ln(power + 1e-5f)
        }

        // DCT-II over logBands -> MFCC 1..14 (drops C0 energy offset)
        val mfcc = FloatArray(NUM_MFCC)
        val scale = sqrt(2.0 / NUM_BANDS).toFloat()
        var normSq = 0f
        for (m in 1..NUM_MFCC) {
            var sum = 0.0
            for (b in 0 until NUM_BANDS) {
                sum += logBands[b] * cos(PI * m * (b + 0.5) / NUM_BANDS)
            }
            val c = sum.toFloat() * scale
            mfcc[m - 1] = c
            normSq += c * c
        }
        val norm = sqrt(normSq).coerceAtLeast(1e-5f)
        for (m in 0 until NUM_MFCC) mfcc[m] /= norm
        return mfcc to pitchHz
    }

    /** Accumulates voiced frames during enrollment and produces a [VoiceProfile]. */
    class EnrollmentBuilder {
        private val mfccs = ArrayList<FloatArray>()
        private val pitches = ArrayList<Float>()

        val frameCount: Int get() = mfccs.size

        fun addChunk(pcm: ByteArray, length: Int = pcm.size): Boolean {
            val frame = extractVoicedFrame(pcm, length) ?: return false
            mfccs.add(frame.first)
            pitches.add(frame.second)
            return true
        }

        fun build(): VoiceProfile? {
            if (mfccs.size < 25) return null
            val n = mfccs.size.toFloat()
            val mean = FloatArray(NUM_MFCC)
            for (f in mfccs) {
                for (i in 0 until NUM_MFCC) mean[i] += f[i]
            }
            for (i in 0 until NUM_MFCC) mean[i] /= n

            val std = FloatArray(NUM_MFCC)
            for (f in mfccs) {
                for (i in 0 until NUM_MFCC) {
                    val d = f[i] - mean[i]
                    std[i] += d * d
                }
            }
            for (i in 0 until NUM_MFCC) std[i] = sqrt(std[i] / n).coerceIn(0.04f, 0.45f)

            // Robust trimmed mean for pitch
            val sortedP = pitches.sorted()
            val trim = (sortedP.size * 0.15f).toInt()
            val coreP = sortedP.subList(trim, (sortedP.size - trim).coerceAtLeast(trim + 1))
            val pMean = coreP.average().toFloat()
            val pVar = coreP.map { (it - pMean) * (it - pMean) }.average().toFloat()
            val pStd = sqrt(pVar).coerceIn(10f, 55f)

            return VoiceProfile(
                mfccMean = mean,
                mfccStd = std,
                pitchMeanHz = pMean,
                pitchStdHz = pStd,
                voicedFrames = mfccs.size,
                updatedAtMs = System.currentTimeMillis()
            )
        }
    }

    /** Sliding-window speaker scorer used during live sessions and Voice Lock testing. */
    class LiveMonitor(private val profile: VoiceProfile, private val thresholdPct: Int) {

        private val window = ArrayDeque<Pair<FloatArray, Float>>(MAX_FRAMES)
        private var lastVoicedMs = 0L
        private var consecutiveGuest = 0
        private var consecutiveOwner = 0

        @Volatile
        var currentVerdict: SpeakerVerdict = SpeakerVerdict.UNKNOWN
            private set

        @Volatile
        var lastScorePct: Int = 0
            private set

        fun reset() {
            window.clear()
            lastVoicedMs = 0L
            consecutiveGuest = 0
            consecutiveOwner = 0
            currentVerdict = SpeakerVerdict.UNKNOWN
            lastScorePct = 0
        }

        /** Feeds a 20ms PCM chunk. Returns newly stabilized verdict, or null if no state change. */
        fun feed(pcm: ByteArray, nowMs: Long, length: Int = pcm.size): SpeakerVerdict? {
            if (lastVoicedMs > 0 && nowMs - lastVoicedMs > TURN_RESET_MS) {
                window.clear()
                consecutiveGuest = 0
                consecutiveOwner = 0
                if (currentVerdict != SpeakerVerdict.UNKNOWN) {
                    currentVerdict = SpeakerVerdict.UNKNOWN
                }
            }

            val frame = extractVoicedFrame(pcm, length) ?: return null
            lastVoicedMs = nowMs
            if (window.size >= MAX_FRAMES) window.removeFirst()
            window.addLast(frame)

            if (window.size < MIN_FRAMES_FOR_DECISION) return null

            val score = computeMatchPct()
            lastScorePct = score
            val prev = currentVerdict
            if (score >= thresholdPct) {
                consecutiveOwner++
                consecutiveGuest = 0
                if (prev != SpeakerVerdict.OWNER && (prev == SpeakerVerdict.UNKNOWN || consecutiveOwner >= 2)) {
                    currentVerdict = SpeakerVerdict.OWNER
                    return SpeakerVerdict.OWNER
                }
            } else {
                consecutiveGuest++
                consecutiveOwner = 0
                if (prev != SpeakerVerdict.GUEST && consecutiveGuest >= 3) {
                    currentVerdict = SpeakerVerdict.GUEST
                    return SpeakerVerdict.GUEST
                }
            }
            return null
        }

        private fun computeMatchPct(): Int {
            val count = window.size.toFloat()
            val curMean = FloatArray(NUM_MFCC)
            var pitchSum = 0.0
            for ((mfcc, pitch) in window) {
                for (i in 0 until NUM_MFCC) curMean[i] += mfcc[i]
                pitchSum += pitch
            }
            var normSq = 0f
            for (i in 0 until NUM_MFCC) {
                curMean[i] /= count
                normSq += curMean[i] * curMean[i]
            }
            val norm = sqrt(normSq).coerceAtLeast(1e-5f)
            for (i in 0 until NUM_MFCC) curMean[i] /= norm

            // Cosine similarity (main timbre match) + inverse-variance Mahalanobis score
            var dot = 0f
            var profNormSq = 0f
            var zDistSq = 0f
            for (i in 0 until NUM_MFCC) {
                val p = profile.mfccMean[i]
                dot += curMean[i] * p
                profNormSq += p * p
                val diff = curMean[i] - p
                val std = profile.mfccStd[i].coerceAtLeast(0.05f)
                zDistSq += (diff * diff) / (std * std)
            }
            val cosSim = (dot / sqrt(profNormSq).coerceAtLeast(1e-5f)).coerceIn(0f, 1f)
            val mahaSim = exp(-0.14 * (zDistSq / NUM_MFCC)).toFloat()

            // Pitch similarity (normalized semitone / Hz distance)
            val curPitch = (pitchSum / count).toFloat()
            val pitchDiffRatio = abs(curPitch - profile.pitchMeanHz) / maxOf(22f, profile.pitchMeanHz * 0.18f)
            val pitchSim = exp(-0.55 * pitchDiffRatio * pitchDiffRatio).toFloat()

            val combined = (0.50f * cosSim + 0.30f * mahaSim + 0.20f * pitchSim)
            return (combined * 100f).toInt().coerceIn(0, 100)
        }

        companion object {
            private const val MAX_FRAMES = 32 // ~0.64s active voiced speech
            private const val MIN_FRAMES_FOR_DECISION = 10
            private const val TURN_RESET_MS = 2200L
        }
    }
}
