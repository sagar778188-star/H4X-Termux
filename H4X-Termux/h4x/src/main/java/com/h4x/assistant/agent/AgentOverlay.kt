package com.h4x.assistant.agent

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.h4x.assistant.data.H4XPreferences

/**
 * Floating "agent" window drawn over any app (same overlay permission as the orb).
 * The voice assistant opens it with a coding task; the model streams code into it,
 * and the buttons (or voice tools) copy the code or save it into Notes.
 */
object AgentOverlay {

    private val main = Handler(Looper.getMainLooper())

    private var appContext: Context? = null
    private var windowManager: WindowManager? = null
    private var root: LinearLayout? = null
    private var params: WindowManager.LayoutParams? = null
    private var titleView: TextView? = null
    private var codeView: TextView? = null
    private var scrollView: ScrollView? = null
    private var stopBtn: TextView? = null

    @Volatile
    private var client: AgentClient? = null

    @Volatile
    private var running = false

    @Volatile
    var lastOutput: String = ""
        private set

    @Volatile
    var lastTask: String = ""
        private set

    @Volatile
    var lastProvider: String = AgentProviders.GEMINI
        private set

    fun isRunning(): Boolean = running

    /** Only the fenced code blocks (joined); the whole text when there are none. */
    fun lastCode(): String {
        val text = lastOutput
        val regex = Regex("```[a-zA-Z0-9_+#.-]*\\r?\\n([\\s\\S]*?)(```|$)")
        val blocks = regex.findAll(text).map { it.groupValues[1].trimEnd() }.filter { it.isNotBlank() }.toList()
        return if (blocks.isEmpty()) text.trim() else blocks.joinToString("\n\n")
    }

    /** Opens the window and starts writing. Returns an error string, or null when started. */
    fun open(context: Context, task: String, providerName: String?): String? {
        val app = context.applicationContext
        if (!Settings.canDrawOverlays(app)) return "overlay_permission_needed"
        val prefs = H4XPreferences(app)
        val provider = AgentProviders.resolve(providerName, prefs.getAgentProvider())
        if (task.isBlank()) return "empty_task"

        main.post {
            appContext = app
            ensureWindow(app)
            startRun(app, prefs, provider, task)
        }
        return null
    }

    fun close() {
        main.post {
            client?.cancel()
            running = false
            root?.let { v -> runCatching { windowManager?.removeView(v) } }
            root = null
            titleView = null
            codeView = null
            scrollView = null
            stopBtn = null
        }
    }

    fun copyCode(context: Context): Boolean {
        val code = lastCode()
        if (code.isBlank()) return false
        main.post {
            val cm = context.applicationContext.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("h4x code", code))
            toast(context, "code copied")
        }
        return true
    }

    /** Saves the last agent output (or [content] when given) into Notes. Returns the saved title. */
    fun saveToNotes(context: Context, title: String, content: String?): String? {
        val body = content?.takeIf { it.isNotBlank() } ?: lastCode()
        if (body.isBlank()) return null
        val note = NotesStore.get(context).add(
            title = title.ifBlank { lastTask.take(40) },
            content = body,
            source = AgentProviders.label(lastProvider)
        )
        main.post { toast(context, "saved in notes") }
        return note.title
    }

    // ---------------------------------------------------------------- internals

    private fun startRun(app: Context, prefs: H4XPreferences, provider: String, task: String) {
        client?.cancel()
        val c = AgentClient(app, prefs)
        client = c
        running = true
        lastTask = task
        lastProvider = provider
        lastOutput = ""
        codeView?.text = ""
        titleView?.text = "agent · ${AgentProviders.label(provider)} · writing"
        stopBtn?.text = "stop"

        Thread {
            val result = c.generate(provider, task) { piece ->
                lastOutput += piece
                main.post {
                    if (client === c) {
                        codeView?.text = lastOutput
                        scrollView?.post { scrollView?.fullScroll(View.FOCUS_DOWN) }
                    }
                }
            }
            main.post {
                if (client !== c) return@post
                running = false
                result.onSuccess {
                    titleView?.text = "agent · ${AgentProviders.label(provider)} · done"
                }.onFailure { e ->
                    val msg = (e.message ?: "failed").take(70)
                    titleView?.text = "agent · ${AgentProviders.label(provider)} · $msg"
                    if (lastOutput.isBlank()) codeView?.text = msg
                }
                stopBtn?.text = "retry"
            }
        }.start()
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun ensureWindow(app: Context) {
        if (root != null) return
        val wm = app.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        windowManager = wm
        val d = app.resources.displayMetrics.density
        val screenW = app.resources.displayMetrics.widthPixels
        val screenH = app.resources.displayMetrics.heightPixels

        val bg = GradientDrawable().apply {
            setColor(0xF2070C12.toInt())
            cornerRadius = 18f * d
            setStroke((1 * d).toInt(), 0x5538BDF8)
        }
        val container = LinearLayout(app).apply {
            orientation = LinearLayout.VERTICAL
            background = bg
            setPadding((12 * d).toInt(), (10 * d).toInt(), (12 * d).toInt(), (10 * d).toInt())
        }

        val titleRow = LinearLayout(app).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val title = TextView(app).apply {
            typeface = Typeface.MONOSPACE
            textSize = 11.5f
            setTextColor(0xFF38BDF8.toInt())
            maxLines = 1
            text = "agent"
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val closeBtn = pill(app, "x", d) { close() }
        titleRow.addView(title)
        titleRow.addView(closeBtn)

        val code = TextView(app).apply {
            typeface = Typeface.MONOSPACE
            textSize = 11f
            setTextColor(0xFFE6EDF3.toInt())
            setPadding(0, (8 * d).toInt(), 0, (8 * d).toInt())
        }
        val scroll = ScrollView(app).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
            )
            addView(code)
        }

        val buttons = LinearLayout(app).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
        }
        val copyBtn = pill(app, "copy code", d) {
            if (!copyCode(app)) toast(app, "nothing to copy yet")
        }
        val saveBtn = pill(app, "save note", d) {
            val t = saveToNotes(app, "", null)
            if (t == null) toast(app, "nothing to save yet")
        }
        val stop = pill(app, "stop", d) {
            if (running) {
                client?.cancel()
            } else if (lastTask.isNotBlank()) {
                startRun(app, H4XPreferences(app), lastProvider, lastTask)
            }
        }
        buttons.addView(copyBtn)
        buttons.addView(saveBtn)
        buttons.addView(stop)

        container.addView(titleRow)
        container.addView(scroll)
        container.addView(buttons)

        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }
        val lp = WindowManager.LayoutParams(
            (screenW * 0.94f).toInt(),
            (screenH * 0.55f).toInt(),
            type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = (screenW * 0.03f).toInt()
            y = (screenH * 0.12f).toInt()
        }

        // Drag the window by its title row.
        var startX = 0
        var startY = 0
        var touchX = 0f
        var touchY = 0f
        titleRow.setOnTouchListener { _, ev ->
            when (ev.action) {
                MotionEvent.ACTION_DOWN -> {
                    startX = lp.x; startY = lp.y
                    touchX = ev.rawX; touchY = ev.rawY
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    lp.x = startX + (ev.rawX - touchX).toInt()
                    lp.y = startY + (ev.rawY - touchY).toInt()
                    runCatching { wm.updateViewLayout(container, lp) }
                    true
                }
                else -> false
            }
        }

        runCatching { wm.addView(container, lp) }
        root = container
        params = lp
        titleView = title
        codeView = code
        scrollView = scroll
        stopBtn = stop
    }

    private fun pill(ctx: Context, label: String, d: Float, onClick: () -> Unit): TextView {
        return TextView(ctx).apply {
            text = label
            typeface = Typeface.MONOSPACE
            textSize = 11f
            setTextColor(0xFFE6EDF3.toInt())
            background = GradientDrawable().apply {
                setColor(0x2238BDF8)
                cornerRadius = 99f * d
            }
            setPadding((12 * d).toInt(), (6 * d).toInt(), (12 * d).toInt(), (6 * d).toInt())
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginStart = (8 * d).toInt() }
            setOnClickListener { onClick() }
        }
    }

    private fun toast(context: Context, text: String) {
        Toast.makeText(context.applicationContext, text, Toast.LENGTH_SHORT).show()
    }
}
