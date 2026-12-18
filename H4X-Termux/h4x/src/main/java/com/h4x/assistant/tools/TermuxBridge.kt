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

/**
 * Executes shell commands through F-Droid Termux's RUN_COMMAND API with stdout/stderr capture,
 * and falls back automatically to foreground Termux Accessibility execution if RUN_COMMAND fails.
 */
class TermuxBridge(
    private val context: Context,
    private val screenInspector: ScreenInspector? = null
) {

    data class TermuxStatus(
        val installed: Boolean,
        val versionName: String,
        val runCommandPermissionGranted: Boolean,
        val accessibilityEnabled: Boolean
    )

    private val appContext = context.applicationContext

    fun diagnoseStatus(): TermuxStatus {
        val pkgInfo = getTermuxPackageInfo()
        val permGranted = ContextCompat.checkSelfPermission(
            appContext,
            PERM_RUN_COMMAND
        ) == PackageManager.PERMISSION_GRANTED
        return TermuxStatus(
            installed = pkgInfo != null,
            versionName = pkgInfo?.versionName.orEmpty(),
            runCommandPermissionGranted = permGranted,
            accessibilityEnabled = H4XAccessibilityService.isEnabled(appContext)
        )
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
        if (!isTermuxInstalled()) {
            return fail("termux_not_installed", "Termux (com.termux) is not installed on this phone.")
        }

        if (insideTermux && !java.io.File(TERMUX_BASH).exists()) {
            return fail(
                "termux_not_ready",
                "Termux setup is not complete yet. Open the Termux icon first and let setup finish, then try again."
            )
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

    private val insideTermux: Boolean get() = appContext.packageName == TERMUX_PACKAGE

    fun hasRunCommandPermission(): Boolean {
        if (insideTermux) return true
        return ContextCompat.checkSelfPermission(
            appContext,
            PERM_RUN_COMMAND
        ) == PackageManager.PERMISSION_GRANTED
    }

    private fun isTermuxInstalled(): Boolean = getTermuxPackageInfo() != null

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
        const val PERM_RUN_COMMAND = "com.termux.permission.RUN_COMMAND"
        const val SETUP_COMMAND =
            """mkdir -p ~/.termux && touch ~/.termux/termux.properties && (grep -qxF "allow-external-apps = true" ~/.termux/termux.properties || echo "allow-external-apps = true" >> ~/.termux/termux.properties) && termux-reload-settings"""

        private const val TERMUX_RUN_SERVICE = "com.termux.app.RunCommandService"
        private const val ACTION_RUN_COMMAND = "com.termux.RUN_COMMAND"
        private const val EXTRA_PATH = "com.termux.RUN_COMMAND_PATH"
        private const val EXTRA_ARGUMENTS = "com.termux.RUN_COMMAND_ARGUMENTS"
        private const val EXTRA_WORKDIR = "com.termux.RUN_COMMAND_WORKDIR"
        private const val EXTRA_BACKGROUND = "com.termux.RUN_COMMAND_BACKGROUND"
        private const val EXTRA_PENDING_INTENT = "com.termux.RUN_COMMAND_PENDING_INTENT"

        private const val TERMUX_BASH = "/data/data/com.termux/files/usr/bin/bash"
        private const val TERMUX_HOME = "/data/data/com.termux/files/home"
        private const val COMMAND_TIMEOUT_MS = 6_000L
        private const val MAX_STDOUT_CHARS = 3500
        private const val MAX_STDERR_CHARS = 1200
    }
}
