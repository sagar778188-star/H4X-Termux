package com.h4x.assistant.tools

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Build
import android.os.SystemClock
import android.view.Display
import androidx.core.content.ContextCompat
import com.google.gson.JsonObject
import com.h4x.assistant.service.H4XAccessibilityService
import java.io.ByteArrayOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Live AI Game Coach for Free Fire (and any game on screen).
 *
 * Replaces blind automated tapping with a safe, fair-play voice coach:
 * - ZERO automated touches / ZERO dispatchGesture() calls / ZERO anti-cheat ban risk.
 * - Captures compact live frames via AccessibilityService.takeScreenshot() every ~3.2 s
 *   and streams them to Gemini Live so Sara sees your real weapons, CS buy shop, HP bar,
 *   safe zone, cover, and sightlines.
 * - Sends a crisp tactical coaching hint so Sara gives brief 1-sentence Hindi/Hinglish callouts
 *   when something important happens (and stays quiet otherwise).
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

    fun isRunning(): Boolean = running.get()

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
        val service = H4XAccessibilityService.instance
            ?: return JsonObject().apply {
                addProperty("ok", false)
                addProperty("error", "accessibility_disabled")
                addProperty("hint", "Enable Sara Accessibility in Settings -> Phone Control first.")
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
        if (launchGame && foundPkg != null) {
            val launchIntent = context.packageManager.getLaunchIntentForPackage(foundPkg)
            if (launchIntent != null) {
                launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
                runCatching { context.startActivity(launchIntent) }
            }
        }

        if (running.getAndSet(true)) {
            sendCueForStyle(activeStyle)
            emitStatus("Coach style updated: $activeStyle.")
            return JsonObject().apply {
                addProperty("ok", true)
                addProperty("status", "already_running")
                addProperty("mode", "live_coach")
                addProperty("style", activeStyle)
                addProperty("message", "Live Game Coach is already active ($activeStyle). Watching screen only — no auto-taps.")
            }
        }

        lastFrameHash = 0
        onRunningChanged?.invoke(true)
        emitStatus("Live Game Coach ON ($activeStyle) · watching screen only")
        sendCueForStyle(activeStyle)

        workerThread = Thread({
            runCoachLoop(service)
        }, "SaraGameCoachLoop").apply { start() }

        return JsonObject().apply {
            addProperty("ok", true)
            addProperty("mode", "live_coach")
            addProperty("style", activeStyle)
            addProperty("package", foundPkg ?: "current_screen")
            addProperty(
                "message",
                "Live AI Game Coach started ($activeStyle). I will watch your screen and give short tactical Hindi/Hinglish callouts (guns/CS buy, cover, heal, gloo wall, zone rotation) while you play. Safe & zero automated taps."
            )
        }
    }

    fun stop(): JsonObject {
        val wasRunning = running.getAndSet(false)
        workerThread?.interrupt()
        workerThread = null
        lastFrameHash = 0
        onRunningChanged?.invoke(false)
        if (wasRunning) {
            onCoachingCue?.invoke("[GAME COACH OFF: Stop giving game callouts and return to normal chat.]")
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
                "Automated tapping was replaced by safe Live AI Game Coach. Give voice callouts for '$rawAction' instead of tapping the game screen."
            )
        }
    }

    private fun sendCueForStyle(style: String) {
        val focus = when (style) {
            "cs" -> "Focus on Clash Squad buy-phase picks (UMP/MP40/M1887 + vest/helmet/gloo), team trades, tight angles, and round economy."
            "rush" -> "Focus on aggressive close-range timing, gloo-wall cover before pushing, flanking, and quick reloads."
            "sniper" -> "Focus on high-ground angles, scope positioning, peek-and-cover rhythm, and switching secondary when pushed."
            else -> "Focus on calm survival: safe-zone rotation, cover/gloo reminders, low-HP healing, loot upgrades, and enemy awareness."
        }
        onCoachingCue?.invoke(
            "[GAME COACH MODE ON ($style): Live game screenshots are streaming every ~3 s. " +
                "Act as a sharp, calm Hindi/Hinglish Free Fire coach! $focus " +
                "Give ONLY short 1-sentence tactical callouts when you actually see something useful on screen (HP low, zone, buy shop, enemy angle, weapon upgrade). " +
                "If nothing important changed, stay quiet so you do not spam the player. Never claim to press buttons for them.]"
        )
    }

    private fun runCoachLoop(service: H4XAccessibilityService) {
        try {
            // Let the game finish switching to landscape / loading screen.
            Thread.sleep(1800L)
            while (running.get()) {
                val frameJpeg = captureCompactJpeg(service)
                if (frameJpeg != null && frameJpeg.isNotEmpty()) {
                    val hash = frameJpeg.size * 31 + frameJpeg.contentHashCode()
                    if (hash != lastFrameHash) {
                        lastFrameHash = hash
                        onFrameCaptured?.invoke(frameJpeg)
                    }
                }
                Thread.sleep(COACH_FRAME_INTERVAL_MS)
            }
        } catch (_: InterruptedException) {
        } catch (_: Throwable) {
            emitStatus("Live Game Coach paused.")
        } finally {
            running.set(false)
            onRunningChanged?.invoke(false)
        }
    }

    private fun captureCompactJpeg(service: H4XAccessibilityService): ByteArray? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        val latch = CountDownLatch(1)
        var jpegBytes: ByteArray? = null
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
                                    jpegBytes = out.toByteArray()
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
        return jpegBytes
    }

    private fun emitStatus(msg: String) {
        val now = SystemClock.elapsedRealtime()
        if (now - lastStatusMs < 3500L) return
        lastStatusMs = now
        onStatusUpdate?.invoke(msg)
    }

    companion object {
        private const val COACH_FRAME_INTERVAL_MS = 3_200L
        private const val COACH_MAX_DIM = 512
        private const val COACH_JPEG_QUALITY = 55
    }
}
