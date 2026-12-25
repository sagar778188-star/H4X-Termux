package com.h4x.assistant.tools

import android.accessibilityservice.GestureDescription
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Path
import android.graphics.Point
import android.os.Build
import android.os.SystemClock
import android.view.Display
import android.view.Surface
import android.view.WindowManager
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
 * Key fixes in v0.152.0:
 * - Reads REAL physical display orientation & pixel size (never frozen portrait applicationContext metrics).
 * - Syncs gesture coordinates directly to live screenshot dimensions.
 * - Finds Free Fire MAX, Free Fire TH, Free Fire India, Advance Server, or any launcher label matching "free fire".
 * - Respects Android 11+ takeScreenshot() rate limits (>= 450 ms between captures).
 * - Proper equip-delay sit-up Gloo Wall deployment + smooth human-like movement, aim drag, jump, crouch, heal & reload.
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
    private var lastScreenshotAttemptMs = 0L
    private var activeStyle = "calm"
    private var shotsSinceReload = 0

    @Volatile
    private var liveScreenW = 0
    @Volatile
    private var liveScreenH = 0

    // Standard Free Fire landscape HUD coordinates (percentage 0..100).
    private object Hud {
        const val JOYSTICK_X = 16f
        const val JOYSTICK_Y = 72f
        const val JOYSTICK_RADIUS = 9.5f

        const val AIM_X = 64f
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
        // Fallback: scan all launchable apps by visible name (supports regional / cloned installs).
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

        activeStyle = when (style.lowercase().trim()) {
            "rush", "mp40", "aggressive" -> "rush"
            "sniper", "awm" -> "sniper"
            else -> "calm"
        }

        val foundPkg = findFreeFirePackage()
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
            emitStatus("Gaming mode style updated: $activeStyle.")
            return JsonObject().apply {
                addProperty("ok", true)
                addProperty("status", "already_running")
                addProperty("style", activeStyle)
                addProperty("package", foundPkg ?: "current_screen")
                addProperty("message", "Free Fire gaming mode already running ($activeStyle style).")
            }
        }

        shotsSinceReload = 0
        lastFrameBytes = null
        liveScreenW = 0
        liveScreenH = 0
        onRunningChanged?.invoke(true)
        emitStatus("Gaming mode ON ($activeStyle) · ${foundPkg ?: "active screen"}")

        workerThread = Thread({
            runTacticalLoop(service)
        }, "SaraFreeFireLoop").apply { start() }

        return JsonObject().apply {
            addProperty("ok", true)
            addProperty("style", activeStyle)
            addProperty("package", foundPkg ?: "current_screen")
            addProperty(
                "message",
                "Free Fire gaming mode started ($activeStyle style). Say 'gloo wall', 'cover le', 'heal kar', 'jump', 'crouch', 'rush kar', 'sniper mode', or 'ruk ja'. Note: standard Accessibility touch controls work best in Training Ground / practice; online anti-cheat warns against automation in ranked matches."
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
            emitStatus("Gaming mode stopped.")
        }
        return JsonObject().apply {
            addProperty("ok", true)
            addProperty("was_running", wasRunning)
            addProperty("message", if (wasRunning) "Gaming mode stopped." else "Gaming mode was not running.")
        }
    }

    fun performAction(rawAction: String, durationMs: Long = 260L): JsonObject {
        val service = H4XAccessibilityService.instance
            ?: return JsonObject().apply {
                addProperty("ok", false)
                addProperty("error", "accessibility_disabled")
                addProperty("hint", "Enable Sara Accessibility first.")
            }

        val action = rawAction.lowercase().trim()
        val dur = durationMs.coerceIn(90L, 1800L)
        val ok = when (action) {
            "move_forward", "forward", "run" -> dragJoystick(service, 0f, -1f, dur.coerceAtLeast(520L))
            "move_back", "back" -> dragJoystick(service, 0f, 1f, dur.coerceAtLeast(420L))
            "strafe_left", "left" -> dragJoystick(service, -1f, -0.25f, dur.coerceAtLeast(420L))
            "strafe_right", "right" -> dragJoystick(service, 1f, -0.25f, dur.coerceAtLeast(420L))
            "aim_left" -> swipePercent(service, Hud.AIM_X, Hud.AIM_Y, Hud.AIM_X - 11f, Hud.AIM_Y, 150L)
            "aim_right" -> swipePercent(service, Hud.AIM_X, Hud.AIM_Y, Hud.AIM_X + 11f, Hud.AIM_Y, 150L)
            "aim_up" -> swipePercent(service, Hud.AIM_X, Hud.AIM_Y, Hud.AIM_X, Hud.AIM_Y - 9f, 130L)
            "aim_down" -> swipePercent(service, Hud.AIM_X, Hud.AIM_Y, Hud.AIM_X, Hud.AIM_Y + 9f, 130L)
            "fire", "shoot" -> fireControlledBurst(service, if (activeStyle == "sniper") 120L else dur.coerceAtMost(420L))
            "scope", "ads" -> tapPercent(service, Hud.SCOPE_X, Hud.SCOPE_Y, 65L)
            "jump" -> tapPercent(service, Hud.JUMP_X, Hud.JUMP_Y, 65L)
            "crouch", "down" -> tapPercent(service, Hud.CROUCH_X, Hud.CROUCH_Y, 65L)
            "prone" -> tapPercent(service, Hud.PRONE_X, Hud.PRONE_Y, 70L)
            "gloo", "gloo_wall", "wall" -> deployGlooWall(service, sitUp = true)
            "cover" -> deployGlooWall(service, sitUp = true)
            "heal", "medkit" -> tapPercent(service, Hud.HEAL_X, Hud.HEAL_Y, 85L)
            "reload" -> {
                shotsSinceReload = 0
                tapPercent(service, Hud.RELOAD_X, Hud.RELOAD_Y, 65L)
            }
            "loot", "pickup" -> tapPercent(service, Hud.LOOT_X, Hud.LOOT_Y, 65L)
            "up" -> {
                tapPercent(service, Hud.JUMP_X, Hud.JUMP_Y, 65L)
                dragJoystick(service, 0f, -1f, 360L)
            }
            else -> return JsonObject().apply {
                addProperty("ok", false)
                addProperty("error", "unknown_action")
                addProperty(
                    "hint",
                    "Supported: move_forward, move_back, strafe_left, strafe_right, aim_left, aim_right, aim_up, aim_down, fire, scope, jump, up, down, crouch, prone, gloo_wall, cover, heal, reload, loot."
                )
            }
        }

        return JsonObject().apply {
            addProperty("ok", ok)
            addProperty("action", action)
        }
    }

    /** Proper Free Fire sit-up gloo wall sequence with equip delay & downward aim pull. */
    private fun deployGlooWall(service: H4XAccessibilityService, sitUp: Boolean): Boolean {
        val selected = tapPercent(service, Hud.GLOO_X, Hud.GLOO_Y, 60L)
        Thread.sleep(95L)
        swipePercent(service, Hud.AIM_X, Hud.AIM_Y, Hud.AIM_X, (Hud.AIM_Y + 9.5f).coerceAtMost(90f), 110L)
        if (sitUp) {
            tapPercent(service, Hud.CROUCH_X, Hud.CROUCH_Y, 55L)
            Thread.sleep(60L)
        }
        val placed = tapPercent(service, Hud.FIRE_X, Hud.FIRE_Y, 75L)
        return selected || placed
    }

    private fun runTacticalLoop(service: H4XAccessibilityService) {
        try {
            // Brief startup wait if game was just launched.
            Thread.sleep(1600L)
            var portraitWaitNotified = false
            while (running.get()) {
                val frame = captureDownscaledFrame(service)
                val (sw, sh) = getRealScreenSize()
                val isLandscape = sw >= sh

                if (!isLandscape) {
                    if (!portraitWaitNotified) {
                        portraitWaitNotified = true
                        emitStatus("Waiting for Free Fire to open in landscape…")
                    }
                    frame?.recycle()
                    Thread.sleep(850L)
                    continue
                }
                portraitWaitNotified = false

                if (frame == null) {
                    // Fallback alive movement when API < 30 or screenshot throttled briefly.
                    val moveRoll = Random.nextFloat()
                    when {
                        moveRoll < 0.55f -> dragJoystick(service, 0f, -1f, 520L)
                        moveRoll < 0.78f -> dragJoystick(service, -0.75f, -0.55f, 440L)
                        else -> dragJoystick(service, 0.75f, -0.55f, 440L)
                    }
                    val look = if (Random.nextBoolean()) 7f else -7f
                    swipePercent(service, Hud.AIM_X, Hud.AIM_Y, Hud.AIM_X + look, Hud.AIM_Y, 150L)
                    Thread.sleep(480L)
                    continue
                }

                val analysis = analyzeFrame(frame)
                frame.recycle()

                when {
                    analysis.hpLow -> {
                        emitStatus("Low HP — deploying gloo wall & healing.")
                        deployGlooWall(service, sitUp = true)
                        Thread.sleep(180L)
                        tapPercent(service, Hud.HEAL_X, Hud.HEAL_Y, 80L)
                        Thread.sleep(1700L)
                    }

                    analysis.targetMotion > MOTION_COMBAT_THRESHOLD -> {
                        val aimDx = analysis.motionBiasX * 8.5f
                        val dragUp = if (activeStyle == "sniper") -5.0f else -6.8f
                        swipePercent(service, Hud.AIM_X, Hud.AIM_Y, Hud.AIM_X + aimDx, Hud.AIM_Y + dragUp, 125L)

                        if (activeStyle == "sniper") {
                            tapPercent(service, Hud.SCOPE_X, Hud.SCOPE_Y, 55L)
                            Thread.sleep(140L)
                            fireControlledBurst(service, 115L)
                            tapPercent(service, Hud.SCOPE_X, Hud.SCOPE_Y, 55L)
                        } else {
                            fireControlledBurst(service, if (activeStyle == "rush") 330L else 220L)
                            val evasive = Random.nextFloat()
                            when {
                                evasive < 0.30f -> tapPercent(service, Hud.JUMP_X, Hud.JUMP_Y, 55L)
                                evasive < 0.55f -> tapPercent(service, Hud.CROUCH_X, Hud.CROUCH_Y, 55L)
                                evasive < 0.80f -> dragJoystick(service, if (Random.nextBoolean()) 1f else -1f, -0.15f, 360L)
                            }
                        }

                        shotsSinceReload++
                        if (shotsSinceReload >= 4) {
                            shotsSinceReload = 0
                            tapPercent(service, Hud.RELOAD_X, Hud.RELOAD_Y, 60L)
                            Thread.sleep(480L)
                        }
                        emitStatus("Engaging target ($activeStyle).")
                    }

                    else -> {
                        // Calm human-like patrol: move, look around, occasional jump/crouch & loot check.
                        val dir = Random.nextFloat()
                        when {
                            dir < 0.52f -> dragJoystick(service, 0f, -1f, 680L)
                            dir < 0.72f -> dragJoystick(service, -0.75f, -0.6f, 520L)
                            dir < 0.92f -> dragJoystick(service, 0.75f, -0.6f, 520L)
                            else -> dragJoystick(service, 0f, 1f, 320L)
                        }
                        val sweep = if (Random.nextBoolean()) 7.5f else -7.5f
                        swipePercent(service, Hud.AIM_X, Hud.AIM_Y, Hud.AIM_X + sweep, Hud.AIM_Y, 160L)
                        val actionRoll = Random.nextFloat()
                        when {
                            actionRoll < 0.16f -> tapPercent(service, Hud.JUMP_X, Hud.JUMP_Y, 55L)
                            actionRoll < 0.28f -> tapPercent(service, Hud.CROUCH_X, Hud.CROUCH_Y, 55L)
                            actionRoll < 0.45f -> tapPercent(service, Hud.LOOT_X, Hud.LOOT_Y, 55L)
                        }
                        Thread.sleep(360L)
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

        // 1. Estimate HP bar brightness/redness at bottom-center (y: 89%..94%, x: 35%..65%).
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
                if (lum > 180 || (Color.red(c) > 190 && Color.green(c) < 90)) brightHp++
                hpSamples++
            }
        }
        val hpRatio = if (hpSamples > 0) brightHp.toFloat() / hpSamples else 1f
        val hpLow = hpRatio < 0.14f

        // 2. Measure center-screen frame delta (enemy / action motion cue).
        val prev = lastFrameBytes
        lastFrameBytes = pixels
        var motionSum = 0f
        var leftMotion = 0f
        var rightMotion = 0f
        var count = 0
        if (prev != null && prev.size == pixels.size) {
            val cy0 = (h * 0.24f).toInt()
            val cy1 = (h * 0.68f).toInt()
            val cx0 = (w * 0.22f).toInt()
            val cx1 = (w * 0.78f).toInt()
            val midX = w / 2
            for (y in cy0 until cy1 step 2) {
                val row = y * w
                for (x in cx0 until cx1 step 2) {
                    val idx = row + x
                    val d = abs(Color.red(pixels[idx]) - Color.red(prev[idx])) +
                        abs(Color.green(pixels[idx]) - Color.green(prev[idx])) +
                        abs(Color.blue(pixels[idx]) - Color.blue(prev[idx]))
                    if (d > 44) {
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
        val now = SystemClock.elapsedRealtime()
        val gap = now - lastScreenshotAttemptMs
        if (gap < MIN_SCREENSHOT_GAP_MS) {
            runCatching { Thread.sleep(MIN_SCREENSHOT_GAP_MS - gap) }
        }
        lastScreenshotAttemptMs = SystemClock.elapsedRealtime()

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
                                // Record EXACT physical screen orientation & dimensions from the live screenshot!
                                liveScreenW = raw.width
                                liveScreenH = raw.height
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
        latch.await(950L, TimeUnit.MILLISECONDS)
        return result
    }

    /**
     * Returns the REAL current display pixel size matching screen rotation.
     * Prefers live screenshot dimensions when available, avoiding stale portrait app metrics.
     */
    @Suppress("DEPRECATION")
    private fun getRealScreenSize(): Pair<Int, Int> {
        val lw = liveScreenW
        val lh = liveScreenH
        if (lw > 0 && lh > 0) return lw to lh

        val wm = context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
        if (wm != null) {
            val baseSize = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val b = wm.maximumWindowMetrics.bounds
                b.width() to b.height()
            } else {
                val pt = Point()
                wm.defaultDisplay?.getRealSize(pt)
                pt.x to pt.y
            }
            val rot = wm.defaultDisplay?.rotation ?: Surface.ROTATION_0
            val landscapeRot = rot == Surface.ROTATION_90 || rot == Surface.ROTATION_270
            val a = baseSize.first.coerceAtLeast(1)
            val b = baseSize.second.coerceAtLeast(1)
            return if (landscapeRot) {
                maxOf(a, b) to minOf(a, b)
            } else {
                minOf(a, b) to maxOf(a, b)
            }
        }
        val m = context.resources.displayMetrics
        return m.widthPixels.coerceAtLeast(1) to m.heightPixels.coerceAtLeast(1)
    }

    private fun dragJoystick(service: H4XAccessibilityService, dirX: Float, dirY: Float, durationMs: Long): Boolean {
        val endX = (Hud.JOYSTICK_X + dirX * Hud.JOYSTICK_RADIUS).coerceIn(3f, 35f)
        val endY = (Hud.JOYSTICK_Y + dirY * Hud.JOYSTICK_RADIUS * 1.45f).coerceIn(40f, 92f)
        return swipePercent(service, Hud.JOYSTICK_X, Hud.JOYSTICK_Y, endX, endY, durationMs)
    }

    private fun fireControlledBurst(service: H4XAccessibilityService, durationMs: Long): Boolean {
        // Gentle upward drag for recoil control / headshot assist feel.
        return swipePercent(service, Hud.FIRE_X, Hud.FIRE_Y, Hud.FIRE_X, (Hud.FIRE_Y - 5.2f).coerceAtLeast(10f), durationMs)
    }

    private fun tapPercent(service: H4XAccessibilityService, xPct: Float, yPct: Float, durationMs: Long): Boolean {
        val (w, h) = getRealScreenSize()
        val x = (xPct.coerceIn(1f, 99f) / 100f) * w.toFloat()
        val y = (yPct.coerceIn(1f, 99f) / 100f) * h.toFloat()
        val path = Path().apply { moveTo(x, y) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0L, durationMs.coerceIn(45L, 1200L)))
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
        val (wInt, hInt) = getRealScreenSize()
        val w = wInt.toFloat()
        val h = hInt.toFloat()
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
        if (now - lastStatusMs < 3000L) return
        lastStatusMs = now
        onStatusUpdate?.invoke(msg)
    }

    companion object {
        private const val MOTION_COMBAT_THRESHOLD = 0.080f
        private const val MIN_SCREENSHOT_GAP_MS = 460L
    }
}
