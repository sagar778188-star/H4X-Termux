package com.h4x.assistant.ui.settings

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.webkit.ConsoleMessage
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity

/**
 * Sandboxed Live Code Preview for HTML/CSS/JS/SVG snippets from Notes, Note Copy, or Chat.
 * File access and content URI access are disabled so untrusted snippets cannot read app files.
 */
class CodePreviewActivity : ComponentActivity() {

    private var webView: WebView? = null
    private var consoleView: TextView? = null
    private var currentHtml: String = ""

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val title = intent.getStringExtra(EXTRA_TITLE).orEmpty().ifBlank { "Live Preview" }
        val rawCode = intent.getStringExtra(EXTRA_CODE).orEmpty()
        currentHtml = buildPreviewHtml(rawCode)

        val d = resources.displayMetrics.density
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFF0A0F18.toInt())
        }

        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(0xFF0F172A.toInt())
            setPadding((14 * d).toInt(), (10 * d).toInt(), (14 * d).toInt(), (10 * d).toInt())
        }
        val titleTv = TextView(this).apply {
            text = title.take(36)
            setTextColor(0xFFE2E8F0.toInt())
            textSize = 14f
            typeface = Typeface.MONOSPACE
            maxLines = 1
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val reloadBtn = barPill("reload", d) {
            consoleView?.visibility = View.GONE
            webView?.loadDataWithBaseURL("https://preview.local/", currentHtml, "text/html", "UTF-8", null)
        }
        val closeBtn = barPill("close", d) { finish() }
        topBar.addView(titleTv)
        topBar.addView(reloadBtn)
        topBar.addView(closeBtn)

        val wv = WebView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
            )
            setBackgroundColor(0xFFFFFFFF.toInt())
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = false
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            settings.cacheMode = WebSettings.LOAD_NO_CACHE
            webViewClient = WebViewClient()
            webChromeClient = object : WebChromeClient() {
                override fun onConsoleMessage(msg: ConsoleMessage): Boolean {
                    if (msg.messageLevel() == ConsoleMessage.MessageLevel.ERROR) {
                        consoleView?.apply {
                            text = "JS Error (line ${msg.lineNumber()}): ${msg.message()}"
                            visibility = View.VISIBLE
                        }
                    }
                    return true
                }
            }
        }
        webView = wv

        val console = TextView(this).apply {
            visibility = View.GONE
            typeface = Typeface.MONOSPACE
            textSize = 11f
            setTextColor(0xFFFFB4B4.toInt())
            setBackgroundColor(0xFF2B1115.toInt())
            setPadding((12 * d).toInt(), (8 * d).toInt(), (12 * d).toInt(), (8 * d).toInt())
        }
        consoleView = console

        root.addView(topBar)
        root.addView(wv)
        root.addView(console)
        setContentView(root)

        wv.loadDataWithBaseURL("https://preview.local/", currentHtml, "text/html", "UTF-8", null)
    }

    override fun onDestroy() {
        webView?.let { w ->
            w.stopLoading()
            w.destroy()
        }
        webView = null
        super.onDestroy()
    }

    private fun barPill(label: String, d: Float, onClick: () -> Unit): TextView {
        return TextView(this).apply {
            text = label
            typeface = Typeface.MONOSPACE
            textSize = 11f
            setTextColor(0xFF38BDF8.toInt())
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

    companion object {
        const val EXTRA_TITLE = "extra_title"
        const val EXTRA_CODE = "extra_code"

        fun launch(context: Context, title: String, code: String) {
            val intent = Intent(context, CodePreviewActivity::class.java).apply {
                putExtra(EXTRA_TITLE, title)
                putExtra(EXTRA_CODE, code)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }

        /** Checks whether raw text/code looks previewable as HTML/CSS/JS/SVG. */
        fun isPreviewable(text: String, lang: String = ""): Boolean {
            val l = lang.lowercase()
            if (l in setOf("html", "htm", "svg", "css", "js", "javascript")) return true
            val t = text.lowercase()
            return t.contains("<html") || t.contains("<body") || t.contains("<div") ||
                t.contains("<svg") || t.contains("<!doctype") || t.contains("<script") || t.contains("<style")
        }

        /** Assembles separate ```html / ```css / ```js blocks or wraps raw snippets safely. */
        fun buildPreviewHtml(raw: String): String {
            val trimmed = raw.trim()
            val fenceRegex = Regex("```([a-zA-Z0-9_+#.-]*)\\r?\\n([\\s\\S]*?)(```|$)")
            val matches = fenceRegex.findAll(trimmed).toList()

            if (matches.isEmpty()) {
                return if (trimmed.contains("<html", ignoreCase = true) || trimmed.contains("<!doctype", ignoreCase = true)) {
                    trimmed
                } else {
                    wrapSnippet(bodyHtml = trimmed)
                }
            }

            val htmlParts = mutableListOf<String>()
            val cssParts = mutableListOf<String>()
            val jsParts = mutableListOf<String>()
            for (m in matches) {
                val lang = m.groupValues[1].lowercase()
                val code = m.groupValues[2].trimEnd()
                when (lang) {
                    "html", "htm", "svg", "xml" -> htmlParts.add(code)
                    "css" -> cssParts.add(code)
                    "js", "javascript" -> jsParts.add(code)
                    else -> {
                        if (code.contains("<html", true) || code.contains("<div", true) || code.contains("<svg", true)) {
                            htmlParts.add(code)
                        }
                    }
                }
            }

            val html = htmlParts.joinToString("\n")
            if (html.contains("<html", ignoreCase = true) || html.contains("<!doctype", ignoreCase = true)) {
                return html
            }
            if (htmlParts.isEmpty() && cssParts.isEmpty() && jsParts.isEmpty()) {
                return wrapSnippet(bodyHtml = "<pre style='white-space:pre-wrap;font-family:monospace;padding:12px;'>${escapeHtml(trimmed)}</pre>")
            }
            return wrapSnippet(
                css = cssParts.joinToString("\n"),
                bodyHtml = html,
                js = jsParts.joinToString("\n")
            )
        }

        private fun wrapSnippet(css: String = "", bodyHtml: String = "", js: String = ""): String {
            return """
                <!doctype html>
                <html>
                <head>
                  <meta charset="utf-8" />
                  <meta name="viewport" content="width=device-width, initial-scale=1.0" />
                  <style>
                    body { margin: 12px; font-family: system-ui, sans-serif; color: #111827; background: #ffffff; }
                    $css
                  </style>
                </head>
                <body>
                  $bodyHtml
                  ${if (js.isNotBlank()) "<script>$js</script>" else ""}
                </body>
                </html>
            """.trimIndent()
        }

        private fun escapeHtml(s: String): String =
            s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
    }
}
