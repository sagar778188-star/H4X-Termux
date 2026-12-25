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
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.h4x.assistant.data.H4XPreferences

/**
 * Floating "note copy" notebook window drawn over any app (same overlay permission as the orb).
 * H4X writes notes, explanations, or generated code straight into it, auto-saves to Notes,
 * and lets the user edit, select, or copy with one tap.
 */
object AgentOverlay {

    private val main = Handler(Looper.getMainLooper())

    private var appContext: Context? = null
    private var windowManager: WindowManager? = null
    private var root: LinearLayout? = null
    private var params: WindowManager.LayoutParams? = null
    private var titleView: TextView? = null
    private var codeView: EditText? = null
    private var scrollView: ScrollView? = null
    private var stopBtn: TextView? = null
    private var editBtn: TextView? = null
    private var editableFocused = false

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

    /** Opens the Note Copy window ready for reading, editing, or dictation. */
    fun openBlankOrLatest(
        context: Context,
        initialTitle: String = "",
        initialContent: String? = null
    ): String? {
        val app = context.applicationContext
        if (!Settings.canDrawOverlays(app)) return "overlay_permission_needed"

        val latest = initialContent ?: lastOutput.ifBlank {
            NotesStore.get(app).notes.value.firstOrNull()?.content.orEmpty()
        }
        if (initialTitle.isNotBlank()) lastTask = initialTitle
        lastOutput = latest

        main.post {
            appContext = app
            ensureWindow(app)
            titleView?.text = if (initialTitle.isNotBlank()) {
                "note copy · ${initialTitle.take(28)}"
            } else {
                "note copy"
            }
            codeView?.setText(latest)
            stopBtn?.text = if (lastTask.isNotBlank()) "retry" else "clear"
        }
        return null
    }

    /** Writes or appends text/code directly into Note Copy and auto-saves it into Notes. */
    fun writeDirectToNote(
        context: Context,
        title: String,
        text: String,
        append: Boolean = true
    ): String? {
        val body = text.trimEnd()
        if (body.isBlank()) return null
        val app = context.applicationContext
        if (title.isNotBlank()) lastTask = title.trim()

        val next = if (append && lastOutput.isNotBlank()) {
            lastOutput.trimEnd() + "\n\n" + body
        } else {
            body
        }
        lastOutput = next
        val saved = NotesStore.get(app).add(
            title = title.ifBlank { lastTask.ifBlank { body.lineSequence().firstOrNull().orEmpty().take(40) } },
            content = next,
            source = "note copy"
        )

        if (Settings.canDrawOverlays(app)) {
            main.post {
                appContext = app
                ensureWindow(app)
                titleView?.text = "note copy · saved"
                codeView?.setText(next)
                scrollView?.post { scrollView?.fullScroll(View.FOCUS_DOWN) }
            }
        }
        return saved.title
    }

    /** Opens the Note Copy window and starts streaming generated code into it. */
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
            editableFocused = false
            root?.let { v -> runCatching { windowManager?.removeView(v) } }
            root = null
            params = null
            titleView = null
            codeView = null
            scrollView = null
            stopBtn = null
            editBtn = null
        }
    }

    fun copyCode(context: Context): Boolean {
        val currentText = codeView?.text?.toString()?.takeIf { it.isNotBlank() } ?: lastOutput
        val extracted = lastCode().ifBlank { currentText }
        if (extracted.isBlank()) return false
        main.post {
            val cm = context.applicationContext.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("h4x note copy", extracted))
            toast(context, "copied from note")
        }
        return true
    }

    /** Saves the current Note Copy output (or [content] when given) into Notes. Returns the saved title. */
    fun saveToNotes(context: Context, title: String, content: String?): String? {
        val editorText = codeView?.text?.toString()?.takeIf { it.isNotBlank() }
        val body = content?.takeIf { it.isNotBlank() } ?: editorText ?: lastCode()
        if (body.isBlank()) return null
        val note = NotesStore.get(context).add(
            title = title.ifBlank { lastTask.take(40) },
            content = body,
            source = "note copy"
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
        codeView?.setText("")
        titleView?.text = "note copy · writing"
        stopBtn?.text = "stop"

        Thread {
            val result = c.generate(provider, task) { piece ->
                lastOutput += piece
                main.post {
                    if (client === c) {
                        codeView?.setText(lastOutput)
                        scrollView?.post { scrollView?.fullScroll(View.FOCUS_DOWN) }
                    }
                }
            }
            main.post {
                if (client !== c) return@post
                running = false
                result.onSuccess {
                    titleView?.text = "note copy · saved"
                    val clean = lastCode().ifBlank { lastOutput }
                    if (clean.isNotBlank()) {
                        NotesStore.get(app).add(
                            title = task.take(40),
                            content = clean,
                            source = "note copy"
                        )
                    }
                }.onFailure { e ->
                    val msg = (e.message ?: "failed").take(70)
                    titleView?.text = "note copy · $msg"
                    if (lastOutput.isBlank()) codeView?.setText(msg)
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
            text = "note copy"
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val closeBtn = pill(app, "x", d) { close() }
        titleRow.addView(title)
        titleRow.addView(closeBtn)

        val code = EditText(app).apply {
            typeface = Typeface.MONOSPACE
            textSize = 11.5f
            setTextColor(0xFFE6EDF3.toInt())
            setHintTextColor(0x779AA4B2.toInt())
            hint = "speak or tap edit to write in note copy..."
            background = null
            setTextIsSelectable(true)
            isFocusable = false
            isFocusableInTouchMode = false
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
        val editToggle = pill(app, "edit", d) {
            toggleEditFocus(app)
        }
        val copyBtn = pill(app, "copy", d) {
            lastOutput = codeView?.text?.toString().orEmpty()
            if (!copyCode(app)) toast(app, "note copy is empty")
        }
        val saveBtn = pill(app, "save", d) {
            lastOutput = codeView?.text?.toString().orEmpty()
            val t = saveToNotes(app, "", lastOutput)
            if (t == null) toast(app, "nothing to save yet")
        }
        val previewBtn = pill(app, "run", d) {
            val content = codeView?.text?.toString().orEmpty().ifBlank { lastOutput }
            if (content.isBlank()) {
                toast(app, "nothing to preview")
            } else {
                com.h4x.assistant.ui.settings.CodePreviewActivity.launch(
                    app,
                    lastTask.ifBlank { "Live Preview" },
                    content
                )
            }
        }
        val stop = pill(app, "clear", d) {
            if (running) {
                client?.cancel()
            } else if (lastTask.isNotBlank() && lastOutput.isBlank()) {
                startRun(app, H4XPreferences(app), lastProvider, lastTask)
            } else {
                lastOutput = ""
                lastTask = ""
                codeView?.setText("")
                titleView?.text = "note copy"
            }
        }
        buttons.addView(editToggle)
        buttons.addView(previewBtn)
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
        editBtn = editToggle
    }

    private fun toggleEditFocus(app: Context) {
        val lp = params ?: return
        val wm = windowManager ?: return
        val v = root ?: return
        val ed = codeView ?: return
        editableFocused = !editableFocused
        if (editableFocused) {
            lp.flags = lp.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv()
            ed.isFocusable = true
            ed.isFocusableInTouchMode = true
            runCatching { wm.updateViewLayout(v, lp) }
            ed.requestFocus()
            editBtn?.text = "lock"
            toast(app, "edit mode on")
        } else {
            lastOutput = ed.text?.toString().orEmpty()
            lp.flags = lp.flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
            ed.clearFocus()
            ed.isFocusable = false
            ed.isFocusableInTouchMode = false
            runCatching { wm.updateViewLayout(v, lp) }
            editBtn?.text = "edit"
            toast(app, "note locked")
        }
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
