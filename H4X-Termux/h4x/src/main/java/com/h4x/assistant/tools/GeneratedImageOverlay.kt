package com.h4x.assistant.tools

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.WindowManager
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

/**
 * Floating draggable preview window for images generated with Gemini API.
 */
object GeneratedImageOverlay {

    private val main = Handler(Looper.getMainLooper())
    private var windowManager: WindowManager? = null
    private var root: LinearLayout? = null
    private var imageView: ImageView? = null
    private var titleView: TextView? = null

    @Volatile
    private var currentShareUri: Uri? = null

    fun show(context: Context, prompt: String, imageBytes: ByteArray, shareUri: Uri?) {
        val app = context.applicationContext
        currentShareUri = shareUri
        if (!Settings.canDrawOverlays(app)) return

        main.post {
            val bmp = BitmapFactory.decodeByteArray(imageBytes, 0, imageBytes.size) ?: return@post
            ensureWindow(app)
            titleView?.text = "image · ${prompt.take(28)}"
            imageView?.setImageBitmap(bmp)
        }
    }

    fun close() {
        main.post {
            root?.let { v -> runCatching { windowManager?.removeView(v) } }
            root = null
            imageView = null
            titleView = null
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun ensureWindow(app: Context) {
        if (root != null) return
        val wm = app.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        windowManager = wm
        val d = app.resources.displayMetrics.density
        val screenW = app.resources.displayMetrics.widthPixels

        val container = LinearLayout(app).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                setColor(0xF2080D14.toInt())
                cornerRadius = 18f * d
            }
            setPadding((10 * d).toInt(), (10 * d).toInt(), (10 * d).toInt(), (10 * d).toInt())
        }

        val header = LinearLayout(app).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val title = TextView(app).apply {
            typeface = Typeface.MONOSPACE
            textSize = 11f
            setTextColor(0xFFE6EDF3.toInt())
            maxLines = 1
            text = "generated image"
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        fun pill(label: String, onClick: () -> Unit): TextView = TextView(app).apply {
            text = label
            typeface = Typeface.MONOSPACE
            textSize = 11f
            setTextColor(0xFFE6EDF3.toInt())
            background = GradientDrawable().apply {
                setColor(0x22FFFFFF)
                cornerRadius = 99f * d
            }
            setPadding((10 * d).toInt(), (5 * d).toInt(), (10 * d).toInt(), (5 * d).toInt())
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginStart = (6 * d).toInt() }
            setOnClickListener { onClick() }
        }

        val shareBtn = pill("share") {
            val uri = currentShareUri
            if (uri != null) {
                val intent = Intent(Intent.ACTION_SEND).apply {
                    type = "image/*"
                    putExtra(Intent.EXTRA_STREAM, uri)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                runCatching {
                    app.startActivity(Intent.createChooser(intent, "Share image").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
            } else {
                Toast.makeText(app, "saved in Pictures/H4X", Toast.LENGTH_SHORT).show()
            }
        }
        val closeBtn = pill("×") { close() }

        header.addView(title)
        header.addView(shareBtn)
        header.addView(closeBtn)

        val img = ImageView(app).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            adjustViewBounds = true
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                (screenW * 0.78f).toInt()
            ).apply { topMargin = (8 * d).toInt() }
        }

        container.addView(header)
        container.addView(img)

        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }
        val lp = WindowManager.LayoutParams(
            (screenW * 0.86f).toInt(),
            WindowManager.LayoutParams.WRAP_CONTENT,
            type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = (90 * d).toInt()
        }

        var sx = 0; var sy = 0; var tx = 0f; var ty = 0f
        header.setOnTouchListener { _, ev ->
            when (ev.action) {
                MotionEvent.ACTION_DOWN -> { sx = lp.x; sy = lp.y; tx = ev.rawX; ty = ev.rawY; true }
                MotionEvent.ACTION_MOVE -> {
                    lp.x = sx + (ev.rawX - tx).toInt()
                    lp.y = sy + (ev.rawY - ty).toInt()
                    runCatching { wm.updateViewLayout(container, lp) }
                    true
                }
                else -> false
            }
        }

        runCatching { wm.addView(container, lp) }
        root = container
        imageView = img
        titleView = title
    }
}
