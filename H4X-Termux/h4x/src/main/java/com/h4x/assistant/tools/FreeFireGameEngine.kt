package com.h4x.assistant.tools

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Build
import android.os.SystemClock
import android.view.Display
import androidx.core.content.ContextCompat
import com.google.gson.JsonObject
import com.h4x.assistant.data.ConversationMemoryStore
import com.h4x.assistant.service.H4XAccessibilityService
import java.io.ByteArrayOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Safe Live AI Game Coach for Free Fire (and any game on screen).
 *
 * Key fixes in v0.155.0:
 * - Anti-hallucination foreground gate: waits until Free Fire is ACTUALLY open & in landscape
 *   before sending any coaching cue (never claims "main CS mode me hun / gun le rahi hun" on Home/loading screen!).
 * - Watch-and-Learn integration: pulls saved "game_lesson" facts learned from YouTube gameplay videos
 *   or user instructions straight from ConversationMemoryStore and applies them during live coaching.
 * - ZERO automated touches / ZERO dispatchGesture() calls / ZERO anti-cheat ban risk.
 */
class FreeFireGameEngine(private val context: Context) {

    @Volatile
    var onStatusUpdate: ((String) -> Unit)? = null

    @Volatile
    var onRunningChanged: ((Boolean) -> Unit)? = null

    @Volatile
    var onFrameCaptured: ((ByteArray) -> Unit)? = null

    @Volatile
    var onCoachingCue: ((String) -> Unit)? = null

    private val running = AtomicBoolean(false)
    private var workerThread: Thread? = null
    private var activeStyle = "calm"
    private var lastFrameHash = 0
    private var lastStatusMs = 0L
    private var targetPackage: String? = null
    private var coachingCueSentForGame = false

    fun isRunning(): Boolean = running.get()

    fun isFreeFirePkg(pkg: String): Boolean {
        val p = pkg.lowercase().trim()
        if (p.isEmpty()) return false
        return p.contains("freefire") || (targetPackage != null && p.equals(targetPackage, ignoreCase = true))
    }

    fun findFreeFirePackage(): String? {
        val pm = context.packageManager
        val knownPackages = listOf(
            "com.dts.freefiremax",
            "com.dts.freefireth",
            "com.dts.freefireind",
            "com.dts.freefireadv",
            "com.dts.freefire"
        )
        for (pkg in knownPackages) {
            if (pm.getLaunchIntentForPackage(pkg) != null) return pkg
        }
        return runCatching {
            val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            val activities = pm.queryIntentActivities(launcher, 0)
            activities.firstOrNull { info ->
                val label = info.loadLabel(pm)?.toString().orEmpty().lowercase()
                val pkg = info.activityInfo?.packageName.orEmpty().lowercase()
                label.contains("free fire") || label.contains("freefire") ||
                    label == "ff max" || pkg.contains("freefire")
            }?.activityInfo?.packageName
        }.getOrNull()
    }

    fun start(style: String = "calm", launchGame: Boolean = true): JsonObject {
        val service = H4XAccessibilityService.instance ?: run {
            com.h4x.assistant.service.AccessibilityGuardian.tryQuickRecover(context)
            H4XAccessibilityService.instance
        } ?: run {
            val diag = H4XAccessibilityService.diagnose(context)
            val hint = when {
                !diag.isMasterEnabled && diag.isListedInSettings ->
                    "System Accessibility master switch is OFF. Open Settings -> Accessibility and turn it ON."
                diag.isListedInSettings || diag.isReportedBySystem ->
                    "Sara Accessibility was suspended by Android. Toggle Sara OFF and back ON in Settings -> Accessibility (or tap Phone Control in Sara Settings)."
                else ->
                    "Enable Sara Accessibility in Settings -> Phone Control first. On Android 13-15 APKs: App Info -> 3 dots -> Allow restricted settings."
            }
            return JsonObject().apply {
                addProperty("ok", false)
                addProperty("error", "accessibility_disabled")
                addProperty("hint", hint)
            }
        }

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            return JsonObject().apply {
                addProperty("ok", false)
                addProperty("error", "android_version_unsupported")
                addProperty("hint", "Live screen coaching requires Android 11 or newer.")
            }
        }

        activeStyle = when (style.lowercase().trim()) {
            "rush", "mp40", "aggressive" -> "rush"
            "sniper", "awm" -> "sniper"
            "cs", "clash", "clash_squad" -> "cs"
            else -> "calm"
        }

        val foundPkg = findFreeFirePackage()
        targetPackage = foundPkg

        if (launchGame) {
            if (foundPkg == null) {
                return JsonObject().apply {
                    addProperty("ok", false)
                    addProperty("error", "game_not_installed")
                    addProperty("hint", "Free Fire / Free Fire Max was not found in launcher apps.")
                }
            }
            val launchIntent = context.packageManager.getLaunchIntentForPackage(foundPkg)
            if (launchIntent == null) {
                return JsonObject().apply {
                    addProperty("ok", false)
                    addProperty("error", "launch_failed")
                    addProperty("hint", "Could not create launch intent for $foundPkg.")
                }
            }
            launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
            val launched = runCatching {
                context.startActivity(launchIntent)
                true
            }.getOrDefault(false)
            if (!launched) {
                return JsonObject().apply {
                    addProperty("ok", false)
                    addProperty("error", "launch_failed")
                    addProperty("hint", "Failed to open $foundPkg.")
                }
            }
        }

        if (running.getAndSet(true)) {
            if (coachingCueSentForGame) {
                sendRealGameCue(activeStyle)
            }
            emitStatus("Coach style updated: $activeStyle.")
            return JsonObject().apply {
                addProperty("ok", true)
                addProperty("status", "already_running")
                addProperty("mode", "live_coach")
                addProperty("style", activeStyle)
                addProperty("message", "Live Game Coach already running ($activeStyle). Watching real screen only.")
            }
        }

        lastFrameHash = 0
        coachingCueSentForGame = false
        onRunningChanged?.invoke(true)
        emitStatus("Waiting for Free Fire screen to open…")

        // Send a strict WAITING note (NOT "CS mode"!) so Sara never hallucinates before the game opens.
        onCoachingCue?.invoke(
            "[GAME COACH STARTING: Free Fire is opening right now. " +
                "Do NOT say you are in CS mode, buying guns, or playing a match! " +
                "Just say briefly that you are opening Free Fire and waiting for the screen to load.]"
        )

        workerThread = Thread({
            runCoachLoop(service, expectGamePkg = launchGame && foundPkg != null)
        }, "SaraGameCoachLoop").apply { start() }

        return JsonObject().apply {
            addProperty("ok", true)
            addProperty("mode", "live_coach")
            addProperty("style", activeStyle)
            addProperty("package", foundPkg ?: "current_screen")
            addProperty(
                "message",
                "Opening Free Fire for Live AI Game Coach ($activeStyle). Waiting for the actual game screen before giving callouts. Zero auto-taps, zero fake match claims."
            )
        }
    }

    fun stop(): JsonObject {
        val wasRunning = running.getAndSet(false)
        workerThread?.interrupt()
        workerThread = null
        lastFrameHash = 0
        coachingCueSentForGame = false
        onRunningChanged?.invoke(false)
        if (wasRunning) {
            onCoachingCue?.invoke("[GAME COACH OFF: Stop giving game callouts and return to normal conversation.]")
            emitStatus("Live Game Coach stopped.")
        }
        return JsonObject().apply {
            addProperty("ok", true)
            addProperty("was_running", wasRunning)
            addProperty("message", if (wasRunning) "Live Game Coach stopped." else "Live Game Coach was not running.")
        }
    }

    fun performAction(rawAction: String, @Suppress("UNUSED_PARAMETER") durationMs: Long = 0L): JsonObject {
        return JsonObject().apply {
            addProperty("ok", false)
            addProperty("mode", "live_coach")
            addProperty("error", "auto_tap_disabled")
            addProperty(
                "hint",
                "Automated combat tapping is disabled (slow Android screenshots + anti-cheat ban risk). Give honest voice coaching for '$rawAction' instead."
            )
        }
    }

    private fun sendRealGameCue(style: String) {
        val learnedLessons = runCatching {
            ConversationMemoryStore.get(context).facts.value
                .filter { it.category.equals("game_lesson", ignoreCase = true) || it.category.equals("game", ignoreCase = true) }
                .take(16)
                .joinToString("\n") { "- ${it.fact}" }
        }.getOrDefault("")
        val brainLessons = runCatching {
            com.h4x.assistant.data.AdaptiveLearningStore.get(context).getGameLessonsText(limit = 10)
        }.getOrDefault("")

        val combinedLessons = listOf(learnedLessons, brainLessons)
            .filter { it.isNotBlank() }
            .joinToString("\n")
        val lessonBlock = if (combinedLessons.isNotBlank()) {
            "\nSaved lessons learned from past videos/training:\n$combinedLessons"
        } else {
            ""
        }

        val focus = when (style) {
            "cs" -> "When CS buy phase is visibly open, suggest smart picks (UMP/MP40/M1887 + vest/helmet/gloo). When in lobby, say lobby."
            "rush" -> "Focus on close-range timing, gloo-wall cover before pushing, flanking, and quick reloads."
            "sniper" -> "Focus on high-ground angles, peek-and-cover timing, and secondary weapon switching."
            else -> "Focus on calm survival: safe-zone rotation, cover/gloo reminders, low-HP healing, loot upgrades, and enemy awareness."
        }
        onCoachingCue?.invoke(
            "[REAL GAME SCREEN NOW VISIBLE ($style): " +
                "STRICT HONESTY RULE: ONLY describe what is LITERALLY visible in the screenshot! " +
                "If it is a loading screen, login screen, or main lobby, say so calmly — NEVER pretend to be in CS mode, buying guns, or fighting enemies! " +
                "Do NOT say 'I am pressing' or 'I am playing' — you are a voice coach watching the player's screen. " +
                "Give ONLY short 1-sentence Hindi/Hinglish callouts when something actually matters. $focus$lessonBlock]"
        )
    }

    private fun runCoachLoop(service: H4XAccessibilityService, expectGamePkg: Boolean) {
        try {
            Thread.sleep(1600L)
            var waitingNoticeSent = false
            while (running.get()) {
                val fgPkg = H4XAccessibilityService.currentForegroundPackage
                val inGame = !expectGamePkg || fgPkg.isEmpty() || isFreeFirePkg(fgPkg)

                val captured = captureCompactJpeg(service)
                if (captured != null) {
                    val (jpegBytes, isLandscape) = captured
                    if (!inGame || (expectGamePkg && !isLandscape)) {
                        if (!waitingNoticeSent) {
                            waitingNoticeSent = true
                            emitStatus("Waiting for Free Fire match/landscape screen…")
                        }
                        Thread.sleep(1200L)
                        continue
                    }

                    // First confirmed real game frame -> send the anti-hallucination coach cue ONCE!
                    if (!coachingCueSentForGame) {
                        coachingCueSentForGame = true
                        emitStatus("Free Fire detected — Live Coach v2 watching ($activeStyle).")
                        sendRealGameCue(activeStyle)
                    }

                    val hash = jpegBytes.size * 31 + jpegBytes.contentHashCode()
                    if (hash != lastFrameHash) {
                        lastFrameHash = hash
                        onFrameCaptured?.invoke(jpegBytes)
                    }
                }
                Thread.sleep(COACH_FRAME_INTERVAL_MS)
            }
        } catch (_: InterruptedException) {
        } catch (_: Throwable) {
            emitStatus("Live Game Coach paused.")
        } finally {
            running.set(false)
            coachingCueSentForGame = false
            onRunningChanged?.invoke(false)
        }
    }

    private fun captureCompactJpeg(service: H4XAccessibilityService): Pair<ByteArray, Boolean>? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        val latch = CountDownLatch(1)
        var result: Pair<ByteArray, Boolean>? = null
        val executor = ContextCompat.getMainExecutor(context)
        runCatching {
            service.takeScreenshot(
                Display.DEFAULT_DISPLAY,
                executor,
                object : android.accessibilityservice.AccessibilityService.TakeScreenshotCallback {
                    override fun onSuccess(screenshot: android.accessibilityservice.AccessibilityService.ScreenshotResult) {
                        val hw = screenshot.hardwareBuffer
                        try {
                            val raw = Bitmap.wrapHardwareBuffer(hw, screenshot.colorSpace)
                            if (raw != null) {
                                val isLandscape = raw.width >= raw.height
                                val sw = raw.copy(Bitmap.Config.ARGB_8888, false)
                                raw.recycle()
                                if (sw != null) {
                                    val maxSide = maxOf(sw.width, sw.height).coerceAtLeast(1)
                                    val scaled = if (maxSide > COACH_MAX_DIM) {
                                        val s = COACH_MAX_DIM.toFloat() / maxSide.toFloat()
                                        Bitmap.createScaledBitmap(
                                            sw,
                                            (sw.width * s).toInt().coerceAtLeast(1),
                                            (sw.height * s).toInt().coerceAtLeast(1),
                                            true
                                        )
                                    } else {
                                        sw
                                    }
                                    val out = ByteArrayOutputStream()
                                    scaled.compress(Bitmap.CompressFormat.JPEG, COACH_JPEG_QUALITY, out)
                                    if (scaled !== sw) scaled.recycle()
                                    sw.recycle()
                                    result = out.toByteArray() to isLandscape
                                }
                            }
                        } catch (_: Throwable) {
                        } finally {
                            runCatching { hw.close() }
                            latch.countDown()
                        }
                    }

                    override fun onFailure(errorCode: Int) {
                        latch.countDown()
                    }
                }
            )
        }.onFailure { latch.countDown() }
        latch.await(1100L, TimeUnit.MILLISECONDS)
        return result
    }

    private fun emitStatus(msg: String) {
        val now = SystemClock.elapsedRealtime()
        if (now - lastStatusMs < 3000L) return
        lastStatusMs = now
        onStatusUpdate?.invoke(msg)
    }

    companion object {
        private const val COACH_FRAME_INTERVAL_MS = 1_800L
        private const val COACH_MAX_DIM = 720
        private const val COACH_JPEG_QUALITY = 68
    }
}
