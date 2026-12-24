package com.h4x.assistant.tools

import android.accessibilityservice.GestureDescription
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Path
import android.os.Build
import android.os.SystemClock
import android.view.Display
import androidx.core.content.ContextCompat
import com.google.gson.JsonObject
import com.h4x.assistant.service.H4XAccessibilityService
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlin.random.Random

/**
 * Calm, autonomous Free Fire tactical controller built strictly on Android AccessibilityService
 * touch gestures + on-device low-res screenshot analysis (no root, no memory hacks, no APK mods).
 *
 * Supports:
 * - Standard Free Fire / Free Fire Max launch (com.dts.freefireth / com.dts.freefiremax)
 * - Tactical styles: calm (safe zone + cover + heal + bursts), rush (SMG/MP40), sniper (AWM)
 * - Direct individual actions via [performAction]
 * - Instant stop via [stop]
 */
class FreeFireGameEngine(private val context: Context) {

    @Volatile
    var onStatusUpdate: ((String) -> Unit)? = null

    @Volatile
    var onRunningChanged: ((Boolean) -> Unit)? = null

    private val running = AtomicBoolean(false)
    private var workerThread: Thread? = null
    private var lastFrameBytes: IntArray? = null
    private var lastStatusMs = 0L
    private var activeStyle = "calm"
    private var shotsSinceReload = 0

    // Standard Free Fire landscape HUD coords (percentage 0..100).
    private object Hud {
        const val JOYSTICK_X = 16f
        const val JOYSTICK_Y = 72f
        const val JOYSTICK_RADIUS = 9f

        const val AIM_X = 66f
        const val AIM_Y = 44f

        const val FIRE_X = 86f
        const val FIRE_Y = 72f

        const val JUMP_X = 93f
        const val JUMP_Y = 55f

        const val CROUCH_X = 92f
        const val CROUCH_Y = 86f

        const val PRONE_X = 81f
        const val PRONE_Y = 88f

        const val GLOO_X = 76f
        const val GLOO_Y = 62f

        const val RELOAD_X = 84f
        const val RELOAD_Y = 14f

        const val HEAL_X = 9f
        const val HEAL_Y = 56f

        const val SCOPE_X = 94f
        const val SCOPE_Y = 39f

        const val LOOT_X = 70f
        const val LOOT_Y = 28f
    }

    fun isRunning(): Boolean = running.get()

    fun start(style: String = "calm", launchGame: Boolean = true): JsonObject {
        val service = H4XAccessibilityService.instance
            ?: return JsonObject().apply {
                addProperty("ok", false)
                addProperty("error", "accessibility_disabled")
                addProperty("hint", "Enable Sara Accessibility in Settings -> Phone Control first.")
            }

        activeStyle = when (style.lowercase().trim()) {
            "rush", "mp40", "aggressive" -> "rush"
            "sniper", "awm" -> "sniper"
            else -> "calm"
        }

        if (launchGame) {
            val launchedPkg = launchFreeFirePackage()
            if (launchedPkg == null) {
                return JsonObject().apply {
                    addProperty("ok", false)
                    addProperty("error", "game_not_installed")
                    addProperty("hint", "Free Fire or Free Fire Max was not found on this phone.")
                }
            }
        }

        if (running.getAndSet(true)) {
            emitStatus("Gaming mode updated to $activeStyle style.")
            return JsonObject().apply {
                addProperty("ok", true)
                addProperty("status", "already_running")
                addProperty("style", activeStyle)
                addProperty("message", "Free Fire gaming mode already running ($activeStyle style).")
            }
        }

        shotsSinceReload = 0
        lastFrameBytes = null
        onRunningChanged?.invoke(true)
        emitStatus("Free Fire gaming mode ON ($activeStyle).")

        workerThread = Thread({
            runTacticalLoop(service)
        }, "SaraFreeFireLoop").apply { start() }

        return JsonObject().apply {
            addProperty("ok", true)
            addProperty("style", activeStyle)
            addProperty(
                "message",
                "Free Fire gaming mode started ($activeStyle style). Say 'cover le', 'heal kar', 'rush kar', 'sniper mode', or 'ruk ja' anytime. Note: Accessibility touch control is best for Training Ground / practice, not competitive ranked."
            )
        }
    }

    fun stop(): JsonObject {
        val wasRunning = running.getAndSet(false)
        workerThread?.interrupt()
        workerThread = null
        lastFrameBytes = null
        onRunningChanged?.invoke(false)
        if (wasRunning) {
            emitStatus("Free Fire gaming mode stopped.")
        }
        return JsonObject().apply {
            addProperty("ok", true)
            addProperty("was_running", wasRunning)
            addProperty("message", if (wasRunning) "Gaming mode stopped." else "Gaming mode was not running.")
        }
    }

    fun performAction(rawAction: String, durationMs: Long = 220L): JsonObject {
        val service = H4XAccessibilityService.instance
            ?: return JsonObject().apply {
                addProperty("ok", false)
                addProperty("error", "accessibility_disabled")
                addProperty("hint", "Enable Sara Accessibility first.")
            }

        val action = rawAction.lowercase().trim()
        val dur = durationMs.coerceIn(80L, 1800L)
        val ok = when (action) {
            "move_forward", "forward", "run" -> dragJoystick(service, 0f, -1f, dur.coerceAtLeast(450L))
            "move_back", "back" -> dragJoystick(service, 0f, 1f, dur.coerceAtLeast(350L))
            "strafe_left", "left" -> dragJoystick(service, -1f, -0.25f, dur.coerceAtLeast(350L))
            "strafe_right", "right" -> dragJoystick(service, 1f, -0.25f, dur.coerceAtLeast(350L))
            "aim_left" -> swipePercent(service, Hud.AIM_X, Hud.AIM_Y, Hud.AIM_X - 10f, Hud.AIM_Y, 160L)
            "aim_right" -> swipePercent(service, Hud.AIM_X, Hud.AIM_Y, Hud.AIM_X + 10f, Hud.AIM_Y, 160L)
            "aim_up" -> swipePercent(service, Hud.AIM_X, Hud.AIM_Y, Hud.AIM_X, Hud.AIM_Y - 8f, 140L)
            "fire", "shoot" -> fireControlledBurst(service, if (activeStyle == "sniper") 120L else dur.coerceAtMost(420L))
            "scope", "ads" -> tapPercent(service, Hud.SCOPE_X, Hud.SCOPE_Y, 60L)
            "jump" -> tapPercent(service, Hud.JUMP_X, Hud.JUMP_Y, 60L)
            "crouch" -> tapPercent(service, Hud.CROUCH_X, Hud.CROUCH_Y, 60L)
            "prone" -> tapPercent(service, Hud.PRONE_X, Hud.PRONE_Y, 60L)
            "gloo", "gloo_wall", "wall" -> tapPercent(service, Hud.GLOO_X, Hud.GLOO_Y, 60L) &&
                tapPercent(service, Hud.FIRE_X, Hud.FIRE_Y, 70L)
            "heal", "medkit" -> tapPercent(service, Hud.HEAL_X, Hud.HEAL_Y, 80L)
            "reload" -> {
                shotsSinceReload = 0
                tapPercent(service, Hud.RELOAD_X, Hud.RELOAD_Y, 60L)
            }
            "loot", "pickup" -> tapPercent(service, Hud.LOOT_X, Hud.LOOT_Y, 60L)
            "cover" -> {
                tapPercent(service, Hud.CROUCH_X, Hud.CROUCH_Y, 60L)
                tapPercent(service, Hud.GLOO_X, Hud.GLOO_Y, 60L)
            }
            else -> return JsonObject().apply {
                addProperty("ok", false)
                addProperty("error", "unknown_action")
                addProperty("hint", "Supported: move_forward, move_back, strafe_left, strafe_right, aim_left, aim_right, aim_up, fire, scope, jump, crouch, prone, gloo_wall, heal, reload, loot, cover.")
            }
        }

        return JsonObject().apply {
            addProperty("ok", ok)
            addProperty("action", action)
        }
    }

    private fun runTacticalLoop(service: H4XAccessibilityService) {
        try {
            // Give the game a moment to open into landscape.
            Thread.sleep(2200L)
            while (running.get()) {
                val frame = captureDownscaledFrame(service)
                val metrics = context.resources.displayMetrics
                val isLandscape = metrics.widthPixels >= metrics.heightPixels

                if (!isLandscape) {
                    // Wait calmly while game loads or rotates to landscape.
                    Thread.sleep(900L)
                    continue
                }

                if (frame == null) {
                    // Without screenshots (API < 30 or transient failure), perform gentle alive movement only.
                    dragJoystick(service, 0f, -1f, 480L)
                    Thread.sleep(850L)
                    continue
                }

                val analysis = analyzeFrame(frame)
                frame.recycle()

                when {
                    analysis.hpLow -> {
                        emitStatus("Low HP detected — taking cover and healing.")
                        tapPercent(service, Hud.CROUCH_X, Hud.CROUCH_Y, 55L)
                        tapPercent(service, Hud.GLOO_X, Hud.GLOO_Y, 55L)
                        Thread.sleep(160L)
                        tapPercent(service, Hud.HEAL_X, Hud.HEAL_Y, 70L)
                        Thread.sleep(1800L)
                    }

                    analysis.targetMotion > MOTION_COMBAT_THRESHOLD -> {
                        val aimDx = analysis.motionBiasX * 7.5f
                        val dragUp = if (activeStyle == "sniper") -4.5f else -6.0f
                        swipePercent(service, Hud.AIM_X, Hud.AIM_Y, Hud.AIM_X + aimDx, Hud.AIM_Y + dragUp, 130L)
                        if (activeStyle == "sniper") {
                            tapPercent(service, Hud.SCOPE_X, Hud.SCOPE_Y, 50L)
                            Thread.sleep(140L)
                            fireControlledBurst(service, 110L)
                            tapPercent(service, Hud.SCOPE_X, Hud.SCOPE_Y, 50L)
                        } else {
                            fireControlledBurst(service, if (activeStyle == "rush") 340L else 220L)
                            if (Random.nextFloat() < 0.45f) {
                                dragJoystick(service, if (Random.nextBoolean()) 1f else -1f, -0.1f, 340L)
                            }
                        }
                        shotsSinceReload++
                        if (shotsSinceReload >= 4) {
                            shotsSinceReload = 0
                            tapPercent(service, Hud.RELOAD_X, Hud.RELOAD_Y, 55L)
                            Thread.sleep(500L)
                        }
                        emitStatus("Engaging target calmly ($activeStyle).")
                    }

                    else -> {
                        // Calm tactical rotation: move smoothly, sweep view gently, check loot.
                        val dir = Random.nextFloat()
                        when {
                            dir < 0.60f -> dragJoystick(service, 0f, -1f, 650L)
                            dir < 0.80f -> dragJoystick(service, -0.7f, -0.6f, 520L)
                            else -> dragJoystick(service, 0.7f, -0.6f, 520L)
                        }
                        val sweep = if (Random.nextBoolean()) 6f else -6f
                        swipePercent(service, Hud.AIM_X, Hud.AIM_Y, Hud.AIM_X + sweep, Hud.AIM_Y, 170L)
                        if (Random.nextFloat() < 0.25f) {
                            tapPercent(service, Hud.LOOT_X, Hud.LOOT_Y, 50L)
                        }
                        Thread.sleep(520L)
                    }
                }
            }
        } catch (_: InterruptedException) {
        } catch (_: Throwable) {
            emitStatus("Gaming loop paused.")
        } finally {
            running.set(false)
            onRunningChanged?.invoke(false)
        }
    }

    private data class FrameAnalysis(
        val hpLow: Boolean,
        val targetMotion: Float,
        val motionBiasX: Float
    )

    private fun analyzeFrame(bmp: Bitmap): FrameAnalysis {
        val w = bmp.width
        val h = bmp.height
        val pixels = IntArray(w * h)
        bmp.getPixels(pixels, 0, w, 0, 0, w, h)

        // 1. Estimate HP bar red/white ratio at bottom-center (y: 89%..94%, x: 35%..65%).
        var brightHp = 0
        var hpSamples = 0
        val y0 = (h * 0.89f).toInt().coerceIn(0, h - 1)
        val y1 = (h * 0.94f).toInt().coerceIn(y0, h - 1)
        val x0 = (w * 0.35f).toInt().coerceIn(0, w - 1)
        val x1 = (w * 0.65f).toInt().coerceIn(x0, w - 1)
        for (y in y0..y1) {
            val row = y * w
            for (x in x0..x1) {
                val c = pixels[row + x]
                val lum = (Color.red(c) + Color.green(c) + Color.blue(c)) / 3
                if (lum > 185 || (Color.red(c) > 190 && Color.green(c) < 90)) brightHp++
                hpSamples++
            }
        }
        val hpRatio = if (hpSamples > 0) brightHp.toFloat() / hpSamples else 1f
        val hpLow = hpRatio < 0.14f

        // 2. Measure center-screen frame delta (rough enemy/action motion cue).
        val prev = lastFrameBytes
        lastFrameBytes = pixels
        var motionSum = 0f
        var leftMotion = 0f
        var rightMotion = 0f
        var count = 0
        if (prev != null && prev.size == pixels.size) {
            val cy0 = (h * 0.25f).toInt()
            val cy1 = (h * 0.68f).toInt()
            val cx0 = (w * 0.25f).toInt()
            val cx1 = (w * 0.75f).toInt()
            val midX = w / 2
            for (y in cy0 until cy1 step 2) {
                val row = y * w
                for (x in cx0 until cx1 step 2) {
                    val idx = row + x
                    val d = abs(Color.red(pixels[idx]) - Color.red(prev[idx])) +
                        abs(Color.green(pixels[idx]) - Color.green(prev[idx])) +
                        abs(Color.blue(pixels[idx]) - Color.blue(prev[idx]))
                    if (d > 48) {
                        val norm = d / 765f
                        motionSum += norm
                        if (x < midX) leftMotion += norm else rightMotion += norm
                    }
                    count++
                }
            }
        }
        val avgMotion = if (count > 0) motionSum / count else 0f
        val totalSide = leftMotion + rightMotion
        val biasX = if (totalSide > 0.01f) ((rightMotion - leftMotion) / totalSide).coerceIn(-1f, 1f) else 0f
        return FrameAnalysis(hpLow = hpLow, targetMotion = avgMotion, motionBiasX = biasX)
    }

    private fun captureDownscaledFrame(service: H4XAccessibilityService): Bitmap? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        val latch = CountDownLatch(1)
        var result: Bitmap? = null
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
                                    result = Bitmap.createScaledBitmap(sw, 160, 90, true)
                                    sw.recycle()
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
        latch.await(900L, TimeUnit.MILLISECONDS)
        return result
    }

    private fun launchFreeFirePackage(): String? {
        val candidates = listOf("com.dts.freefiremax", "com.dts.freefireth")
        for (pkg in candidates) {
            val intent = context.packageManager.getLaunchIntentForPackage(pkg) ?: continue
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val started = runCatching {
                context.startActivity(intent)
                true
            }.getOrDefault(false)
            if (started) return pkg
        }
        return null
    }

    private fun dragJoystick(service: H4XAccessibilityService, dirX: Float, dirY: Float, durationMs: Long): Boolean {
        val endX = (Hud.JOYSTICK_X + dirX * Hud.JOYSTICK_RADIUS).coerceIn(3f, 35f)
        val endY = (Hud.JOYSTICK_Y + dirY * Hud.JOYSTICK_RADIUS * 1.4f).coerceIn(40f, 92f)
        return swipePercent(service, Hud.JOYSTICK_X, Hud.JOYSTICK_Y, endX, endY, durationMs)
    }

    private fun fireControlledBurst(service: H4XAccessibilityService, durationMs: Long): Boolean {
        // Gentle upward recoil pull while firing.
        return swipePercent(service, Hud.FIRE_X, Hud.FIRE_Y, Hud.FIRE_X, (Hud.FIRE_Y - 4.5f).coerceAtLeast(10f), durationMs)
    }

    private fun tapPercent(service: H4XAccessibilityService, xPct: Float, yPct: Float, durationMs: Long): Boolean {
        val m = context.resources.displayMetrics
        val x = (xPct.coerceIn(1f, 99f) / 100f) * m.widthPixels.coerceAtLeast(1)
        val y = (yPct.coerceIn(1f, 99f) / 100f) * m.heightPixels.coerceAtLeast(1)
        val path = Path().apply { moveTo(x, y) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0L, durationMs.coerceIn(40L, 1200L)))
            .build()
        return dispatchBlocking(service, gesture)
    }

    private fun swipePercent(
        service: H4XAccessibilityService,
        sxPct: Float,
        syPct: Float,
        exPct: Float,
        eyPct: Float,
        durationMs: Long
    ): Boolean {
        val m = context.resources.displayMetrics
        val w = m.widthPixels.coerceAtLeast(1).toFloat()
        val h = m.heightPixels.coerceAtLeast(1).toFloat()
        val path = Path().apply {
            moveTo((sxPct.coerceIn(1f, 99f) / 100f) * w, (syPct.coerceIn(1f, 99f) / 100f) * h)
            lineTo((exPct.coerceIn(1f, 99f) / 100f) * w, (eyPct.coerceIn(1f, 99f) / 100f) * h)
        }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0L, durationMs.coerceIn(80L, 1800L)))
            .build()
        return dispatchBlocking(service, gesture)
    }

    private fun dispatchBlocking(service: H4XAccessibilityService, gesture: GestureDescription): Boolean {
        val latch = CountDownLatch(1)
        var ok = false
        val started = runCatching {
            service.dispatchGesture(
                gesture,
                object : android.accessibilityservice.AccessibilityService.GestureResultCallback() {
                    override fun onCompleted(gestureDescription: GestureDescription?) {
                        ok = true
                        latch.countDown()
                    }

                    override fun onCancelled(gestureDescription: GestureDescription?) {
                        ok = false
                        latch.countDown()
                    }
                },
                null
            )
        }.getOrDefault(false)
        if (!started) return false
        latch.await(2000L, TimeUnit.MILLISECONDS)
        return ok
    }

    private fun emitStatus(msg: String) {
        val now = SystemClock.elapsedRealtime()
        if (now - lastStatusMs < 3500L) return
        lastStatusMs = now
        onStatusUpdate?.invoke(msg)
    }

    companion object {
        private const val MOTION_COMBAT_THRESHOLD = 0.085f
    }
}
