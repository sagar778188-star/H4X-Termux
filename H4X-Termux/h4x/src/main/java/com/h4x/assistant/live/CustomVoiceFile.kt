package com.h4x.assistant.live

import android.content.Context
import android.os.Build
import android.os.Environment
import java.io.File

/**
 * User-editable voice replies (`awaaz.txt`) and speaking style (`sara_style.txt`).
 * Uses `/sdcard/H4X/<name>` when shared storage access is available (Android < 11 or
 * All-Files access granted on Android 11+), and seamlessly falls back to app-private
 * storage (`getExternalFilesDir("H4X")` / `filesDir/H4X`) so editing & saving inside
 * Sara ALWAYS works on Android 11-16 without requiring legacy WRITE_EXTERNAL_STORAGE.
 */
object CustomVoiceFile {
    const val REPLIES_FILE = "awaaz.txt"
    const val STYLE_FILE = "sara_style.txt"
    private const val MAX_REPLIES_CHARS = 8000
    private const val MAX_STYLE_CHARS = 20000

    private val TEMPLATE = """
        # Sara की आवाज़ फ़ाइल
        # '#' से शुरू होने वाली लाइन पढ़ी नहीं जाती।
        # ऐसे लिखें (उदाहरण से '#' हटा दें):
        # इनपुट: तुम कौन हो
        # आउटपुट: मैं सारा हूँ, आपकी असिस्टेंट।
    """.trimIndent() + "\n"

    fun hasSharedStorageAccess(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Environment.isExternalStorageManager()
        } else {
            true
        }
    }

    private fun sharedFile(name: String): File =
        File(Environment.getExternalStorageDirectory(), "H4X/$name")

    private fun appFallbackFile(context: Context, name: String): File {
        val base = context.getExternalFilesDir("H4X") ?: File(context.filesDir, "H4X")
        return File(base, name)
    }

    private fun resolveReadableFile(context: Context?, name: String): File? {
        if (hasSharedStorageAccess()) {
            val shared = sharedFile(name)
            if (shared.exists() && shared.canRead()) return shared
        }
        if (context != null) {
            val fallback = appFallbackFile(context, name)
            if (fallback.exists() && fallback.canRead()) return fallback
        }
        return null
    }

    private fun resolveWritableFile(context: Context?, name: String): File {
        if (hasSharedStorageAccess()) {
            val shared = sharedFile(name)
            val parentOk = runCatching { shared.parentFile?.mkdirs(); true }.getOrDefault(false)
            if (parentOk && (shared.parentFile?.canWrite() == true || shared.canWrite())) {
                return shared
            }
        }
        if (context != null) {
            val fallback = appFallbackFile(context, name)
            runCatching { fallback.parentFile?.mkdirs() }
            return fallback
        }
        return sharedFile(name)
    }

    fun displayPath(context: Context, name: String): String {
        return if (hasSharedStorageAccess()) {
            "/sdcard/H4X/$name"
        } else {
            appFallbackFile(context, name).absolutePath
        }
    }

    fun read(name: String, default: String, context: Context? = null): String = try {
        val file = resolveReadableFile(context, name)
        if (file != null) {
            val content = file.readText()
            if (content.isNotBlank()) content else default
        } else {
            default
        }
    } catch (_: Exception) {
        default
    }

    fun save(name: String, text: String, context: Context? = null): Boolean = try {
        val target = resolveWritableFile(context, name)
        target.parentFile?.mkdirs()
        target.writeText(text)
        true
    } catch (_: Exception) {
        if (context != null) {
            runCatching {
                val internal = File(File(context.filesDir, "H4X"), name)
                internal.parentFile?.mkdirs()
                internal.writeText(text)
                true
            }.getOrDefault(false)
        } else {
            false
        }
    }

    fun repliesDefault(): String = TEMPLATE

    /** Personality and speaking style, pre-filled from the app so the user can edit it. */
    fun style(default: String, context: Context? = null): String = try {
        val existing = resolveReadableFile(context, STYLE_FILE)
        val content = existing?.readText()?.takeIf { it.isNotBlank() }
        if (content != null) {
            content.take(MAX_STYLE_CHARS)
        } else {
            save(STYLE_FILE, default, context)
            default.take(MAX_STYLE_CHARS)
        }
    } catch (_: Exception) {
        default
    }

    fun promptSection(context: Context? = null): String = try {
        val existing = resolveReadableFile(context, REPLIES_FILE)
        val raw = if (existing != null) {
            existing.readText()
        } else {
            save(REPLIES_FILE, TEMPLATE, context)
            TEMPLATE
        }
        val body = raw.lineSequence()
            .filterNot { it.trimStart().startsWith("#") }
            .joinToString("\n")
            .trim()
            .take(MAX_REPLIES_CHARS)
        if (body.isEmpty()) {
            ""
        } else {
            "\n\nThe user wrote these custom replies. 'इनपुट' is what the user says, " +
                "'आउटपुट' is your answer. When speech matches an इनपुट in meaning, " +
                "say its आउटपुट as written:\n" + body
        }
    } catch (_: Exception) {
        ""
    }
}
