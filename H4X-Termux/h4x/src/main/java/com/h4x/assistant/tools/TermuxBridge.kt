package com.h4x.assistant.tools

import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Build
import android.os.IBinder
import android.system.Os
import androidx.core.content.ContextCompat
import com.google.gson.JsonObject
import com.h4x.assistant.service.H4XAccessibilityService
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Executes shell commands live-mirrored in both the H4X terminal overlay and the real Termux
 * TerminalSession when running inside com.termux, with RUN_COMMAND / Accessibility fallback.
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
        val host = TermuxLiveBridge.nativeHost
        if (insideTermux && host != null) {
            host.bringTermuxToFront()
            return true
        }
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
        workdir: String = TERMUX_HOME,
        silent: Boolean = false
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
            if (silent) {
                return runDirectProcess(cmd, workdir, mirrorLive = false)
            }
            // Prefer rock-solid direct bash execution mirrored live in Sara overlay whenever
            // running in background (avoids PTY prompt-matching hangs & empty stdout).
            // Use interactive Termux PTY mirroring only when explicitly foregrounding Termux.
            if (background || TermuxLiveBridge.nativeHost == null) {
                TermuxLiveBridge.requestTerminalOpen()
                return synchronized(LIVE_EXEC_LOCK) {
                    runDirectProcess(cmd, workdir, mirrorLive = true)
                }
            }
            return synchronized(LIVE_EXEC_LOCK) {
                runLiveMirroredInApp(cmd, background, workdir)
            }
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

    private fun runLiveMirroredInApp(cmd: String, background: Boolean, workdir: String): JsonObject {
        TermuxLiveBridge.requestTerminalOpen()

        val host = ensureBoundLiveHost()
        if (host == null || !host.ensureIdleSession(workdir)) {
            return runDirectProcess(cmd, workdir, mirrorLive = true)
        }

        if (!background) {
            host.bringTermuxToFront()
        }

        // Give a freshly spawned shell a brief beat to render its initial prompt if transcript is empty
        var beforeText = host.getTargetSessionTranscript().orEmpty()
        if (beforeText.isBlank()) {
            val readyDeadline = System.currentTimeMillis() + 650L
            while (System.currentTimeMillis() < readyDeadline) {
                Thread.sleep(60L)
                beforeText = host.getTargetSessionTranscript().orEmpty()
                if (beforeText.isNotBlank()) break
            }
        }

        val shellPid = host.getTargetSessionPid()
        val cwdBefore = readProcCwd(shellPid) ?: workdir.ifBlank { TERMUX_HOME }
        val promptDir = TermuxLiveBridge.formatDir(cwdBefore)
        TermuxLiveBridge.updateWorkdir(cwdBefore)

        // Type live character-by-character into both H4X prompt and real Termux PTY
        TermuxLiveBridge.setBusy(true, cmd)
        typeLiveCommand(host, cmd)
        Thread.sleep(90L)

        TermuxLiveBridge.updateTypingDraft("")
        TermuxLiveBridge.appendLine(TermuxLiveBridge.LiveLineKind.COMMAND, cmd, promptDir)
        host.writeToTargetSession("\r")

        val streamId = TermuxLiveBridge.beginStreamingLine(TermuxLiveBridge.LiveLineKind.STDOUT, promptDir)
        val firstCmdLine = cmd.lineSequence().firstOrNull()?.trim().orEmpty()

        val startMs = System.currentTimeMillis()
        var lastChangeMs = startMs
        var lastRawTranscript = beforeText
        var lastDelta = ""

        while (System.currentTimeMillis() - startMs < LIVE_WAIT_TIMEOUT_MS) {
            Thread.sleep(LIVE_POLL_MS)
            val now = System.currentTimeMillis()
            val latest = host.getTargetSessionTranscript().orEmpty()
            val childBusy = host.isTargetSessionBusy()
            val delta = extractDeltaOutput(beforeText, firstCmdLine, latest, stripTrailingPrompt = !childBusy)

            if (latest != lastRawTranscript || delta != lastDelta) {
                lastRawTranscript = latest
                lastDelta = delta
                lastChangeMs = now
                TermuxLiveBridge.updateStreamingLine(streamId, delta)
            }

            readProcCwd(shellPid)?.let { TermuxLiveBridge.updateWorkdir(it) }

            val elapsed = now - startMs
            val idleFor = now - lastChangeMs
            if (!childBusy && elapsed >= 260L) {
                if ((delta.isNotBlank() && idleFor >= 220L) || idleFor >= 450L) {
                    break
                }
            }
        }

        val finalChildBusy = host.isTargetSessionBusy()
        val finalTranscript = host.getTargetSessionTranscript().orEmpty()
        val finalOutput = extractDeltaOutput(
            beforeText,
            firstCmdLine,
            finalTranscript,
            stripTrailingPrompt = !finalChildBusy
        )
        TermuxLiveBridge.updateStreamingLine(streamId, finalOutput)
        if (finalOutput.isBlank()) {
            TermuxLiveBridge.removeLineIfBlank(streamId)
        }

        val cwdAfter = readProcCwd(shellPid) ?: cwdBefore
        TermuxLiveBridge.updateWorkdir(cwdAfter)

        if (finalChildBusy) {
            spawnBackgroundTailer(host, beforeText, firstCmdLine, streamId, shellPid)
            return JsonObject().apply {
                addProperty("ok", true)
                addProperty("running", true)
                addProperty("mode", "live_termux_session")
                addProperty("cwd", cwdAfter)
                addProperty("stdout", trimOutputTail(finalOutput, MAX_STDOUT_CHARS))
                addProperty("note", "Command is still running live in both H4X terminal and Termux.")
            }
        }

        TermuxLiveBridge.setBusy(false, null)
        return JsonObject().apply {
            addProperty("ok", true)
            addProperty("mode", "live_termux_session")
            addProperty("exit_code", 0)
            addProperty("cwd", cwdAfter)
            addProperty("stdout", trimOutputTail(finalOutput, MAX_STDOUT_CHARS))
        }
    }

    private fun spawnBackgroundTailer(
        host: TermuxLiveBridge.NativeTerminalHost,
        beforeText: String,
        firstCmdLine: String,
        streamId: Long,
        shellPid: Int
    ) {
        Thread {
            val deadline = System.currentTimeMillis() + 90_000L
            while (System.currentTimeMillis() < deadline) {
                Thread.sleep(250L)
                val busy = host.isTargetSessionBusy()
                val latest = host.getTargetSessionTranscript().orEmpty()
                val delta = extractDeltaOutput(beforeText, firstCmdLine, latest, stripTrailingPrompt = !busy)
                TermuxLiveBridge.updateStreamingLine(streamId, delta)
                readProcCwd(shellPid)?.let { TermuxLiveBridge.updateWorkdir(it) }
                if (!busy) {
                    if (delta.isBlank()) TermuxLiveBridge.removeLineIfBlank(streamId)
                    break
                }
            }
            TermuxLiveBridge.setBusy(false, null)
        }.apply {
            isDaemon = true
            start()
        }
    }

    private fun typeLiveCommand(host: TermuxLiveBridge.NativeTerminalHost, cmd: String) {
        val normalized = cmd.replace("\r\n", "\n")
        val chunkSize = when {
            normalized.length <= 28 -> 1
            normalized.length <= 80 -> 2
            else -> 4
        }
        val delayMs = when {
            normalized.length <= 28 -> 18L
            normalized.length <= 80 -> 12L
            else -> 8L
        }
        val typed = StringBuilder()
        var idx = 0
        while (idx < normalized.length) {
            val end = (idx + chunkSize).coerceAtMost(normalized.length)
            val slice = normalized.substring(idx, end)
            typed.append(slice)
            TermuxLiveBridge.updateTypingDraft(typed.toString())
            host.writeToTargetSession(slice.replace("\n", "\r"))
            idx = end
            Thread.sleep(delayMs)
        }
    }

    private fun ensureBoundLiveHost(): TermuxLiveBridge.NativeTerminalHost? {
        TermuxLiveBridge.nativeHost?.let { return it }
        if (!insideTermux) return null

        var conn = boundServiceConn
        if (conn == null) {
            val latch = CountDownLatch(1)
            val serviceIntent = Intent().apply {
                setClassName(TERMUX_PACKAGE, "com.termux.app.TermuxService")
            }
            val newConn = object : ServiceConnection {
                override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
                    latch.countDown()
                }

                override fun onServiceDisconnected(name: ComponentName?) {
                    boundServiceConn = null
                }
            }
            val bound = runCatching {
                appContext.bindService(serviceIntent, newConn, Context.BIND_AUTO_CREATE)
            }.getOrDefault(false)
            if (bound) {
                boundServiceConn = newConn
                conn = newConn
                runCatching { latch.await(1600L, TimeUnit.MILLISECONDS) }
            }
        }
        return TermuxLiveBridge.nativeHost
    }

    private fun extractDeltaOutput(
        beforeText: String,
        firstCmdLine: String,
        latestText: String,
        stripTrailingPrompt: Boolean
    ): String {
        val ansiRegex = Regex("\u001B\\[[;?0-9]*[A-Za-z]")
        val cleanLatest = latestText.replace(ansiRegex, "")
        val cleanBefore = beforeText.replace(ansiRegex, "")
        val afterLines = cleanLatest.lines().toMutableList()
        if (afterLines.isEmpty()) return ""

        val beforeLines = if (cleanBefore.isEmpty()) emptyList() else cleanBefore.lines()
        val searchFrom = (beforeLines.size - 2).coerceAtLeast(0)
        var startIdx = (beforeLines.size - 1).coerceAtLeast(0)

        if (firstCmdLine.isNotEmpty()) {
            val probe = firstCmdLine.take(36)
            for (i in searchFrom until afterLines.size) {
                if (afterLines[i].contains(probe)) {
                    startIdx = i + 1
                    break
                }
            }
        }

        val sliced = if (startIdx <= afterLines.size) {
            afterLines.subList(startIdx, afterLines.size).toMutableList()
        } else {
            mutableListOf()
        }

        while (sliced.isNotEmpty() && sliced.last().isBlank()) {
            sliced.removeAt(sliced.lastIndex)
        }
        if (stripTrailingPrompt && sliced.isNotEmpty()) {
            val tail = sliced.last().trim()
            val looksLikePrompt = tail == "$" || tail == "#" ||
                tail.endsWith(" $") || tail.endsWith(" #") ||
                tail.endsWith("$") && tail.length <= 48 && (tail.startsWith("~") || tail.startsWith("/"))
            if (looksLikePrompt) {
                sliced.removeAt(sliced.lastIndex)
            }
        }
        while (sliced.isNotEmpty() && sliced.last().isBlank()) {
            sliced.removeAt(sliced.lastIndex)
        }
        return sliced.joinToString("\n").trimEnd()
    }

    private fun readProcCwd(pid: Int): String? {
        if (pid <= 0) return null
        return runCatching {
            Os.readlink("/proc/$pid/cwd")
        }.getOrNull()?.takeIf { it.startsWith("/") }
    }

    private fun runDirectProcess(cmd: String, workdir: String, mirrorLive: Boolean): JsonObject {
        val cwdPath = workdir.ifBlank { TERMUX_HOME }
        val promptDir = TermuxLiveBridge.formatDir(cwdPath)
        var streamId = -1L

        if (mirrorLive) {
            TermuxLiveBridge.setBusy(true, cmd)
            val typed = StringBuilder()
            for (ch in cmd) {
                typed.append(ch)
                TermuxLiveBridge.updateTypingDraft(typed.toString())
                Thread.sleep(10L)
            }
            TermuxLiveBridge.updateTypingDraft("")
            TermuxLiveBridge.appendLine(TermuxLiveBridge.LiveLineKind.COMMAND, cmd, promptDir)
            streamId = TermuxLiveBridge.beginStreamingLine(TermuxLiveBridge.LiveLineKind.STDOUT, promptDir)
        }

        return runCatching {
            val homeDir = File(TERMUX_HOME).apply { mkdirs() }
            val cwd = File(cwdPath).takeIf { it.isDirectory } ?: homeDir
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
                val baseLib = "$TERMUX_PREFIX/lib"
                val existingLib = env["LD_LIBRARY_PATH"].orEmpty()
                env["LD_LIBRARY_PATH"] = if (existingLib.isNotBlank()) "$baseLib:$existingLib" else baseLib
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
                        val buf = CharArray(1024)
                        var n: Int
                        while (reader.read(buf).also { n = it } != -1) {
                            if (outBuf.length < MAX_CAPTURE_CHARS) {
                                outBuf.append(buf, 0, n)
                                if (mirrorLive && streamId >= 0) {
                                    TermuxLiveBridge.updateStreamingLine(streamId, outBuf.toString())
                                }
                            }
                        }
                    }
                }
            }.apply { isDaemon = true; start() }

            val errThread = Thread {
                runCatching {
                    proc.errorStream.bufferedReader().use { reader ->
                        val buf = CharArray(1024)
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
                if (mirrorLive) {
                    TermuxLiveBridge.appendLine(TermuxLiveBridge.LiveLineKind.STDERR, "Timed out after ${DIRECT_TIMEOUT_MS / 1000}s.", promptDir)
                    TermuxLiveBridge.setBusy(false, null)
                }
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

            if (mirrorLive) {
                if (streamId >= 0 && outBuf.isEmpty()) {
                    TermuxLiveBridge.removeLineIfBlank(streamId)
                }
                if (stderr.isNotBlank()) {
                    TermuxLiveBridge.appendLine(TermuxLiveBridge.LiveLineKind.STDERR, stderr, promptDir)
                }
                TermuxLiveBridge.setBusy(false, null)
            }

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
            if (mirrorLive) TermuxLiveBridge.setBusy(false, null)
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

        private val LIVE_EXEC_LOCK = Any()
        @Volatile
        private var boundServiceConn: ServiceConnection? = null

        private const val TERMUX_RUN_SERVICE = "com.termux.app.RunCommandService"
        private const val ACTION_RUN_COMMAND = "com.termux.RUN_COMMAND"
        private const val EXTRA_PATH = "com.termux.RUN_COMMAND_PATH"
        private const val EXTRA_ARGUMENTS = "com.termux.RUN_COMMAND_ARGUMENTS"
        private const val EXTRA_WORKDIR = "com.termux.RUN_COMMAND_WORKDIR"
        private const val EXTRA_BACKGROUND = "com.termux.RUN_COMMAND_BACKGROUND"
        private const val EXTRA_PENDING_INTENT = "com.termux.RUN_COMMAND_PENDING_INTENT"

        private const val COMMAND_TIMEOUT_MS = 6_000L
        private const val DIRECT_TIMEOUT_MS = 25_000L
        private const val LIVE_WAIT_TIMEOUT_MS = 24_000L
        private const val LIVE_POLL_MS = 85L
        private const val MAX_CAPTURE_CHARS = 32_000
        private const val MAX_STDOUT_CHARS = 6_000
        private const val MAX_STDERR_CHARS = 2_000
    }
}
