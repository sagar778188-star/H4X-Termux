package com.h4x.assistant.service

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.LinearLayout
import android.widget.TextView
import com.h4x.assistant.MainActivity
import com.h4x.assistant.tools.TermuxBridge
import com.h4x.assistant.tools.TermuxLiveBridge
import com.h4x.assistant.ui.orb.OrbState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * Draggable system-wide floating orb overlay hovering over Termux and other apps.
 * Displays live command / voice state and lets the user talk, mute, jump to Termux, or open H4X.
 */
class H4XFloatingOverlayService : Service() {

    private var windowManager: WindowManager? = null
    private var rootLayout: LinearLayout? = null
    private var orbView: FloatingOrbCanvasView? = null
    private var hudCard: LinearLayout? = null
    private var headerText: TextView? = null
    private var detailText: TextView? = null
    private var talkBtn: TextView? = null
    private var muteBtn: TextView? = null
    private var gameBtn: TextView? = null
    private var params: WindowManager.LayoutParams? = null

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var controller: H4XController

    private var hudExpanded = false
    private var dockedRight = true
    private var bubbleYRatio = 0.42f

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        controller = H4XController.getInstance(applicationContext)
        if (!Settings.canDrawOverlays(this)) {
            stopSelf()
            return
        }
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        buildOverlayView()
        observeState()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!Settings.canDrawOverlays(this) || !controller.prefs.isFloatingOverlayEnabled()) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (rootLayout == null) {
            windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
            buildOverlayView()
            observeState()
        }
        return START_STICKY
    }

    override fun onDestroy() {
        super.onDestroy()
        scope.cancel()
        orbView?.stopAnimator()
        runCatching {
            rootLayout?.let { windowManager?.removeView(it) }
        }
        rootLayout = null
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun buildOverlayView() {
        val density = resources.displayMetrics.density
        val bubblePx = (54 * density).toInt()
        val hudWidthPx = (268 * density).toInt()
        val marginPx = (10 * density).toInt()
        val screenW = resources.displayMetrics.widthPixels
        val screenH = resources.displayMetrics.heightPixels

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.END
        }

        val cardBg = GradientDrawable().apply {
            setColor(0xEE070C12.toInt())
            cornerRadius = 18f * density
        }

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = cardBg
            setPadding((12 * density).toInt(), (10 * density).toInt(), (12 * density).toInt(), (10 * density).toInt())
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(hudWidthPx, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = (8 * density).toInt()
            }
        }

        val header = TextView(this).apply {
            typeface = Typeface.MONOSPACE
            textSize = 11f
            setTextColor(0xFF38BDF8.toInt())
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            text = "sara · standby"
        }

        val detail = TextView(this).apply {
            typeface = Typeface.MONOSPACE
            textSize = 10.5f
            setTextColor(0xFFD6E2EE.toInt())
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, (4 * density).toInt(), 0, (8 * density).toInt())
            text = "tap orb to speak"
        }

        val actionsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val talk = makeChip("talk", 0x2E4ADE80, 0xFF4ADE80.toInt()) {
            controller.toggleManualSession()
        }
        val mute = makeChip("mute", 0x1EFFFFFF, 0xFFE2E8F0.toInt()) {
            controller.toggleMicMute()
        }.apply { visibility = View.GONE }
        val termBtn = makeChip("termux", 0x2638BDF8, 0xFF7EE7FF.toInt()) {
            TermuxBridge(applicationContext).openTermuxActivity()
        }
        val appBtn = makeChip("app", 0x1EFFFFFF, 0xFFE2E8F0.toInt()) {
            val launch = Intent(applicationContext, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            }
            runCatching { startActivity(launch) }
        }
        val game = makeChip("coach", 0x334DFFB8, 0xFF4DFFB8.toInt()) {
            controller.toggleGamingMode(launchGame = false)
        }
        gameBtn = game
        val minBtn = makeChip("−", 0x18FFFFFF, 0xFF94A3B8.toInt()) {
            setHudExpanded(false)
        }

        listOf(talk, mute, game, termBtn, appBtn, minBtn).forEachIndexed { idx, btn ->
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                if (idx > 0) marginStart = (5 * density).toInt()
            }
            actionsRow.addView(btn, lp)
        }

        card.addView(header)
        card.addView(detail)
        card.addView(actionsRow)

        val orb = FloatingOrbCanvasView(this).apply {
            layoutParams = LinearLayout.LayoutParams(bubblePx, bubblePx)
        }

        val touchSlop = ViewConfiguration.get(this).scaledTouchSlop
        var downRawX = 0f
        var downRawY = 0f
        var startX = 0
        var startY = 0
        var moved = false

        orb.setOnTouchListener { _, event ->
            val wm = windowManager ?: return@setOnTouchListener false
            val lp = params ?: return@setOnTouchListener false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = event.rawX
                    downRawY = event.rawY
                    startX = lp.x
                    startY = lp.y
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - downRawX).toInt()
                    val dy = (event.rawY - downRawY).toInt()
                    if (!moved && (abs(dx) > touchSlop || abs(dy) > touchSlop)) {
                        moved = true
                    }
                    if (moved) {
                        val widthNow = root.width.takeIf { it > 0 } ?: bubblePx
                        val heightNow = root.height.takeIf { it > 0 } ?: bubblePx
                        lp.x = (startX + dx).coerceIn(0, (screenW - widthNow).coerceAtLeast(0))
                        lp.y = (startY + dy).coerceIn(marginPx, (screenH - heightNow - marginPx).coerceAtLeast(marginPx))
                        bubbleYRatio = lp.y.toFloat() / screenH.coerceAtLeast(1)
                        runCatching { wm.updateViewLayout(root, lp) }
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (!moved) {
                        val eventDuration = event.eventTime - event.downTime
                        if (eventDuration >= 500L) {
                            setHudExpanded(!hudExpanded)
                        } else {
                            if (!controller.inLiveSession.value) {
                                controller.toggleManualSession()
                                setHudExpanded(true)
                            } else if (controller.orbState.value == OrbState.SPEAKING) {
                                controller.toggleManualSession()
                            } else {
                                setHudExpanded(!hudExpanded)
                            }
                        }
                    } else {
                        val centerX = lp.x + (root.width.takeIf { it > 0 } ?: bubblePx) / 2
                        dockedRight = centerX >= screenW / 2
                        snapToEdge()
                    }
                    true
                }
                else -> false
            }
        }

        root.addView(card)
        root.addView(orb)

        val windowType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            windowType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = screenW - bubblePx - marginPx
            y = (screenH * bubbleYRatio).toInt()
        }

        rootLayout = root
        orbView = orb
        hudCard = card
        headerText = header
        detailText = detail
        talkBtn = talk
        muteBtn = mute
        params = lp

        runCatching { windowManager?.addView(root, lp) }
    }

    private fun makeChip(label: String, bgColor: Int, fgColor: Int, onClick: () -> Unit): TextView {
        val density = resources.displayMetrics.density
        val bg = GradientDrawable().apply {
            setColor(bgColor)
            cornerRadius = 99f * density
        }
        return TextView(this).apply {
            text = label
            typeface = Typeface.MONOSPACE
            textSize = 10f
            setTextColor(fgColor)
            background = bg
            setPadding((8 * density).toInt(), (4 * density).toInt(), (8 * density).toInt(), (4 * density).toInt())
            setOnClickListener { onClick() }
        }
    }

    private fun setHudExpanded(expanded: Boolean) {
        hudExpanded = expanded
        rootLayout?.gravity = if (dockedRight) Gravity.END else Gravity.START
        hudCard?.visibility = if (expanded) View.VISIBLE else View.GONE
        rootLayout?.post { snapToEdge() }
    }

    private fun snapToEdge() {
        val wm = windowManager ?: return
        val root = rootLayout ?: return
        val lp = params ?: return
        val density = resources.displayMetrics.density
        val marginPx = (10 * density).toInt()
        val screenW = resources.displayMetrics.widthPixels
        val widthNow = root.width.takeIf { it > 0 } ?: (if (hudExpanded) (268 * density).toInt() else (54 * density).toInt())
        val targetX = if (dockedRight) (screenW - widthNow - marginPx).coerceAtLeast(0) else marginPx

        ValueAnimator.ofInt(lp.x, targetX).apply {
            duration = 160L
            interpolator = DecelerateInterpolator()
            addUpdateListener { anim ->
                lp.x = anim.animatedValue as Int
                runCatching { wm.updateViewLayout(root, lp) }
            }
            start()
        }
    }

    private fun observeState() {
        scope.launch {
            controller.gamingModeRunning.collect { gRunning ->
                gameBtn?.text = if (gRunning) "stop" else "coach"
                gameBtn?.setTextColor(if (gRunning) 0xFFFF6B81.toInt() else 0xFF4DFFB8.toInt())
            }
        }
        scope.launch {
            combine(
                controller.orbState,
                controller.audioLevel,
                controller.inLiveSession,
                controller.micMuted,
                TermuxLiveBridge.activeCommand
            ) { state, level, inSession, muted, activeCmd ->
                OverlaySnapshot(state, level, inSession, muted, activeCmd)
            }.collect { snap ->
                orbView?.updateTelemetry(snap.state, snap.audioLevel, !snap.activeCmd.isNullOrBlank())

                val statusLabel = when {
                    !snap.activeCmd.isNullOrBlank() -> "termux · \$ ${snap.activeCmd}"
                    snap.inSession && snap.muted && snap.state == OrbState.LISTENING -> "sara · muted"
                    else -> "sara · ${snap.state.statusLabel()}"
                }
                headerText?.text = statusLabel
                headerText?.setTextColor(
                    when {
                        !snap.activeCmd.isNullOrBlank() -> 0xFF4ADE80.toInt()
                        snap.state == OrbState.SPEAKING -> 0xFF4ADE80.toInt()
                        snap.state == OrbState.LISTENING -> 0xFF38BDF8.toInt()
                        else -> 0xFF94A3B8.toInt()
                    }
                )

                talkBtn?.text = if (snap.inSession) "stop" else "talk"
                muteBtn?.visibility = if (snap.inSession) View.VISIBLE else View.GONE
                muteBtn?.text = if (snap.muted) "unmute" else "mute"

                if (!snap.activeCmd.isNullOrBlank() && !hudExpanded) {
                    setHudExpanded(true)
                }
            }
        }

        scope.launch {
            combine(
                controller.chatEntries,
                TermuxLiveBridge.lines,
                TermuxLiveBridge.typingDraft
            ) { chats, lines, draft ->
                Triple(chats, lines, draft)
            }.collect { (chats, lines, draft) ->
                val text = when {
                    draft.isNotEmpty() -> "~ $ $draft▌"
                    TermuxLiveBridge.busy.value -> {
                        val lastOut = lines.lastOrNull()?.text.orEmpty()
                        lastOut.lines().lastOrNull { it.isNotBlank() } ?: "running command..."
                    }
                    chats.isNotEmpty() -> chats.last().text
                    else -> "tap orb to talk or run commands"
                }
                detailText?.text = text
            }
        }
    }

    private data class OverlaySnapshot(
        val state: OrbState,
        val audioLevel: Float,
        val inSession: Boolean,
        val muted: Boolean,
        val activeCmd: String?
    )

    companion object {
        fun sync(context: Context, enabled: Boolean) {
            val appCtx = context.applicationContext
            val intent = Intent(appCtx, H4XFloatingOverlayService::class.java)
            if (enabled && Settings.canDrawOverlays(appCtx)) {
                runCatching { appCtx.startService(intent) }
            } else {
                runCatching { appCtx.stopService(intent) }
            }
        }
    }
}

/**
 * Lightweight 60fps canvas dot-orb + state glow ring for the system overlay bubble.
 */
private class FloatingOrbCanvasView(context: Context) : View(context) {

    private var orbState = OrbState.STANDBY
    private var audioLevel = 0f
    private var cmdRunning = false
    private var phase = 0f

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xEB070C12.toInt()
        style = Paint.Style.FILL
    }
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3.5f
    }
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val animator = ValueAnimator.ofFloat(0f, (2 * Math.PI).toFloat()).apply {
        duration = 2800L
        repeatCount = ValueAnimator.INFINITE
        addUpdateListener {
            phase = it.animatedValue as Float
            invalidate()
        }
    }

    init {
        animator.start()
    }

    fun updateTelemetry(state: OrbState, level: Float, runningCmd: Boolean) {
        orbState = state
        audioLevel = level.coerceIn(0f, 1f)
        cmdRunning = runningCmd
    }

    fun stopAnimator() {
        animator.cancel()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cx = width / 2f
        val cy = height / 2f
        val r = (minOf(width, height) / 2f) - 4f
        if (r <= 4f) return

        canvas.drawCircle(cx, cy, r, bgPaint)

        val accentColor = when {
            cmdRunning -> Color.parseColor("#4ADE80")
            orbState == OrbState.SPEAKING -> Color.parseColor("#4ADE80")
            orbState == OrbState.LISTENING -> Color.parseColor("#38BDF8")
            orbState == OrbState.THINKING -> Color.parseColor("#A78BFA")
            else -> Color.parseColor("#94A3B8")
        }

        val pulse = 1f + audioLevel * 0.14f + 0.03f * sin(phase)
        ringPaint.color = accentColor
        ringPaint.alpha = if (orbState == OrbState.STANDBY && !cmdRunning) 115 else 225
        canvas.drawCircle(cx, cy, (r - 2f).coerceAtLeast(4f), ringPaint)

        val dotRadiusMax = r * 0.56f * pulse
        val rings = 3
        for (ring in 0..rings) {
            if (ring == 0) {
                dotPaint.color = Color.WHITE
                dotPaint.alpha = 240
                canvas.drawCircle(cx, cy, r * 0.075f, dotPaint)
            } else {
                val count = ring * 6
                val dist = (ring.toFloat() / rings) * dotRadiusMax
                val rot = phase * (if (ring % 2 == 0) 0.35f else -0.25f)
                for (i in 0 until count) {
                    val a = rot + (i.toFloat() / count) * (2f * Math.PI.toFloat())
                    val dx = cx + cos(a) * dist
                    val dy = cy + sin(a) * dist
                    dotPaint.color = if (ring == rings && (orbState != OrbState.STANDBY || cmdRunning)) accentColor else Color.WHITE
                    dotPaint.alpha = (230 - ring * 35).coerceIn(90, 240)
                    canvas.drawCircle(dx, dy, r * (0.065f - ring * 0.01f), dotPaint)
                }
            }
        }
    }
}
