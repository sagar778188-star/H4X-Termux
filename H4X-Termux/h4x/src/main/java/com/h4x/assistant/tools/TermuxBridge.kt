package com.h4x.assistant.tools

import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import com.google.gson.JsonObject
import com.h4x.assistant.service.H4XAccessibilityService
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Executes shell commands directly via the in-app Termux bash environment when running inside
 * com.termux, or via Termux's RUN_COMMAND API / Accessibility fallback when external.
 */
class TermuxBridge(
    private val context: Context,
    private val screenInspector: ScreenInspector? = null
) {

    data class TermuxStatus(
        val installed: Boolean,
        val versionName: String,
        val runCommandPermissionGranted: Boolean,
        val accessibilityEnabled: Boolean,
        val bootstrapReady: Boolean
    )

    private val appContext = context.applicationContext
    private val insideTermux: Boolean get() = appContext.packageName == TERMUX_PACKAGE

    fun diagnoseStatus(): TermuxStatus {
        val pkgInfo = getTermuxPackageInfo()
        val permGranted = insideTermux || ContextCompat.checkSelfPermission(
            appContext,
            PERM_RUN_COMMAND
        ) == PackageManager.PERMISSION_GRANTED
        return TermuxStatus(
            installed = insideTermux || pkgInfo != null,
            versionName = pkgInfo?.versionName.orEmpty(),
            runCommandPermissionGranted = permGranted,
            accessibilityEnabled = H4XAccessibilityService.isEnabled(appContext),
            bootstrapReady = File(TERMUX_BASH).exists()
        )
    }

    fun openTermuxActivity(): Boolean {
        val intent = Intent().apply {
            setClassName(TERMUX_PACKAGE, TERMUX_ACTIVITY)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching {
            appContext.startActivity(intent)
            true
        }.getOrDefault(false)
    }

    fun runCommand(
        command: String,
        background: Boolean = true,
        workdir: String = TERMUX_HOME
    ): JsonObject {
        val cmd = command.trim()
        if (cmd.isEmpty()) {
            return fail("invalid_arg", "command is required.")
        }
        if (!insideTermux && !isTermuxInstalled()) {
            return fail("termux_not_installed", "Termux (com.termux) is not installed on this phone.")
        }

        if (insideTermux) {
            if (!File(TERMUX_BASH).exists()) {
                return fail(
                    "termux_not_ready",
                    "Termux setup is not complete yet. Open the Termux icon once so packages finish installing, then try again."
                )
            }
            return runDirectInApp(cmd, workdir)
        }

        val granted = hasRunCommandPermission() || runBlocking {
            PermissionProxyActivity.ensurePermissions(appContext, arrayOf(PERM_RUN_COMMAND))
        }
        if (!granted) {
            return tryFallbackOrFail(
                command = cmd,
                primaryError = "permission_denied",
                primaryHint = "Allow H4X's 'Run commands in Termux environment' permission in Android App Info -> Permissions -> Additional permissions."
            )
        }

        val (execId, deferred) = TermuxResultReceiver.registerPending()
        val resultIntent = Intent(appContext, TermuxResultReceiver::class.java).apply {
            action = TermuxResultReceiver.ACTION_TERMUX_RESULT
            putExtra(TermuxResultReceiver.EXTRA_EXEC_ID, execId)
        }
        val piFlags = PendingIntent.FLAG_UPDATE_CURRENT or
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
        val pendingIntent = PendingIntent.getBroadcast(appContext, execId, resultIntent, piFlags)

        val serviceIntent = Intent(ACTION_RUN_COMMAND).apply {
            component = ComponentName(TERMUX_PACKAGE, TERMUX_RUN_SERVICE)
            putExtra(EXTRA_PATH, TERMUX_BASH)
            putExtra(EXTRA_ARGUMENTS, arrayOf("-lc", cmd))
            putExtra(EXTRA_WORKDIR, workdir.ifBlank { TERMUX_HOME })
            putExtra(EXTRA_BACKGROUND, background)
            putExtra(EXTRA_PENDING_INTENT, pendingIntent)
        }

        val started = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                appContext.startForegroundService(serviceIntent)
            } else {
                appContext.startService(serviceIntent)
            }
        }.recoverCatching {
            appContext.startService(serviceIntent)
        }

        if (started.isFailure) {
            TermuxResultReceiver.cancelPending(execId)
            val err = started.exceptionOrNull()?.message ?: "Could not start Termux RunCommandService."
            return tryFallbackOrFail(
                command = cmd,
                primaryError = "termux_launch_failed",
                primaryHint = "$err Set allow-external-apps = true in ~/.termux/termux.properties and run termux-reload-settings."
            )
        }

        val result = runBlocking {
            withTimeoutOrNull(COMMAND_TIMEOUT_MS) { deferred.await() }
        }
        if (result == null) {
            TermuxResultReceiver.cancelPending(execId)
            return tryFallbackOrFail(
                command = cmd,
                primaryError = "termux_timeout",
                primaryHint = "Termux did not reply in time. Make sure allow-external-apps = true is set in ~/.termux/termux.properties and run termux-reload-settings."
            )
        }

        if (result.errCode != 0 && result.errMsg.isNotBlank()) {
            return tryFallbackOrFail(
                command = cmd,
                primaryError = "termux_error",
                primaryHint = result.errMsg.take(600)
            )
        }

        return JsonObject().apply {
            addProperty("ok", result.exitCode == 0)
            addProperty("mode", "run_command")
            addProperty("exit_code", result.exitCode)
            addProperty("stdout", trimOutputTail(result.stdout, MAX_STDOUT_CHARS))
            if (result.stderr.isNotBlank()) {
                addProperty("stderr", trimOutputTail(result.stderr, MAX_STDERR_CHARS))
            }
        }
    }

    private fun runDirectInApp(cmd: String, workdir: String): JsonObject {
        return runCatching {
            val homeDir = File(TERMUX_HOME).apply { mkdirs() }
            val cwd = File(workdir.ifBlank { TERMUX_HOME }).takeIf { it.isDirectory } ?: homeDir
            val pb = ProcessBuilder(TERMUX_BASH, "-lc", cmd).apply {
                directory(cwd)
                val env = environment()
                env["HOME"] = TERMUX_HOME
                env["PREFIX"] = TERMUX_PREFIX
                env["TMPDIR"] = "$TERMUX_PREFIX/tmp"
                env["TERM"] = "xterm-256color"
                env["COLORTERM"] = "truecolor"
                env["LANG"] = "en_US.UTF-8"
                val basePath = "$TERMUX_PREFIX/bin:$TERMUX_PREFIX/bin/applets"
                val existingPath = env["PATH"].orEmpty()
                env["PATH"] = if (existingPath.isNotBlank()) "$basePath:$existingPath" else "$basePath:/system/bin:/system/xbin"
                val execLib = "$TERMUX_PREFIX/lib/libtermux-exec.so"
                if (File(execLib).exists()) {
                    env["LD_PRELOAD"] = execLib
                }
            }

            val proc = pb.start()
            val outBuf = StringBuilder()
            val errBuf = StringBuilder()
            val outThread = Thread {
                runCatching {
                    proc.inputStream.bufferedReader().use { reader ->
                        val buf = CharArray(2048)
                        var n: Int
                        while (reader.read(buf).also { n = it } != -1) {
                            if (outBuf.length < MAX_CAPTURE_CHARS) {
                                outBuf.append(buf, 0, n)
                            }
                        }
                    }
                }
            }.apply { isDaemon = true; start() }

            val errThread = Thread {
                runCatching {
                    proc.errorStream.bufferedReader().use { reader ->
                        val buf = CharArray(2048)
                        var n: Int
                        while (reader.read(buf).also { n = it } != -1) {
                            if (errBuf.length < MAX_CAPTURE_CHARS) {
                                errBuf.append(buf, 0, n)
                            }
                        }
                    }
                }
            }.apply { isDaemon = true; start() }

            val finished = proc.waitFor(DIRECT_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            if (!finished) {
                proc.destroyForcibly()
                outThread.join(300)
                errThread.join(300)
                return fail(
                    "termux_timeout",
                    "Command timed out after ${DIRECT_TIMEOUT_MS / 1000}s. Use Full Termux for long interactive sessions."
                )
            }

            outThread.join(500)
            errThread.join(500)
            val exitCode = proc.exitValue()
            val stdout = trimOutputTail(outBuf.toString(), MAX_STDOUT_CHARS)
            val stderr = trimOutputTail(errBuf.toString(), MAX_STDERR_CHARS)

            JsonObject().apply {
                addProperty("ok", exitCode == 0)
                addProperty("mode", "in_app_bash")
                addProperty("exit_code", exitCode)
                addProperty("stdout", stdout)
                if (stderr.isNotBlank()) {
                    addProperty("stderr", stderr)
                }
            }
        }.getOrElse { ex ->
            fail("termux_exec_error", ex.message ?: "Failed to execute Termux command.")
        }
    }

    private fun tryFallbackOrFail(
        command: String,
        primaryError: String,
        primaryHint: String
    ): JsonObject {
        val inspector = screenInspector
        if (inspector != null && H4XAccessibilityService.instance != null) {
            val fallback = inspector.termuxSendAndRead(command, submit = true, waitMs = 700L)
            if (fallback.get("ok")?.asBoolean == true) {
                fallback.addProperty("mode", "screen_fallback")
                fallback.addProperty("run_command_note", primaryHint)
                return fallback
            }
        }
        return fail(primaryError, primaryHint)
    }

    fun hasRunCommandPermission(): Boolean {
        if (insideTermux) return true
        return ContextCompat.checkSelfPermission(
            appContext,
            PERM_RUN_COMMAND
        ) == PackageManager.PERMISSION_GRANTED
    }

    private fun isTermuxInstalled(): Boolean = insideTermux || getTermuxPackageInfo() != null

    private fun getTermuxPackageInfo() = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            appContext.packageManager.getPackageInfo(
                TERMUX_PACKAGE,
                PackageManager.PackageInfoFlags.of(0)
            )
        } else {
            @Suppress("DEPRECATION")
            appContext.packageManager.getPackageInfo(TERMUX_PACKAGE, 0)
        }
    }.getOrNull()

    private fun trimOutputTail(text: String, maxChars: Int): String {
        val clean = text.trimEnd()
        if (clean.length <= maxChars) return clean
        return "...[truncated]\n" + clean.takeLast(maxChars)
    }

    private fun fail(error: String, hint: String): JsonObject {
        return JsonObject().apply {
            addProperty("ok", false)
            addProperty("error", error)
            addProperty("hint", hint)
        }
    }

    companion object {
        const val TERMUX_PACKAGE = "com.termux"
        const val TERMUX_ACTIVITY = "com.termux.app.TermuxActivity"
        const val PERM_RUN_COMMAND = "com.termux.permission.RUN_COMMAND"
        const val TERMUX_HOME = "/data/data/com.termux/files/home"
        const val TERMUX_PREFIX = "/data/data/com.termux/files/usr"
        const val TERMUX_BASH = "$TERMUX_PREFIX/bin/bash"
        const val SETUP_COMMAND =
            """mkdir -p ~/.termux && touch ~/.termux/termux.properties && (grep -qxF "allow-external-apps = true" ~/.termux/termux.properties || echo "allow-external-apps = true" >> ~/.termux/termux.properties) && termux-reload-settings"""

        private const val TERMUX_RUN_SERVICE = "com.termux.app.RunCommandService"
        private const val ACTION_RUN_COMMAND = "com.termux.RUN_COMMAND"
        private const val EXTRA_PATH = "com.termux.RUN_COMMAND_PATH"
        private const val EXTRA_ARGUMENTS = "com.termux.RUN_COMMAND_ARGUMENTS"
        private const val EXTRA_WORKDIR = "com.termux.RUN_COMMAND_WORKDIR"
        private const val EXTRA_BACKGROUND = "com.termux.RUN_COMMAND_BACKGROUND"
        private const val EXTRA_PENDING_INTENT = "com.termux.RUN_COMMAND_PENDING_INTENT"

        private const val COMMAND_TIMEOUT_MS = 6_000L
        private const val DIRECT_TIMEOUT_MS = 25_000L
        private const val MAX_CAPTURE_CHARS = 32_000
        private const val MAX_STDOUT_CHARS = 6_000
        private const val MAX_STDERR_CHARS = 2_000
    }
}
