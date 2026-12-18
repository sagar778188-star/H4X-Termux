package com.h4x.assistant.tools

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * Shared live terminal bridge synchronizing H4X's in-app Liquid Glass Terminal,
 * the floating overlay HUD, and the real Termux TerminalSession in TermuxService.
 */
object TermuxLiveBridge {

    enum class LiveLineKind { COMMAND, STDOUT, STDERR, INFO }

    data class LiveTerminalLine(
        val id: Long,
        val kind: LiveLineKind,
        val promptDir: String = "~",
        val text: String
    )

    interface NativeTerminalHost {
        fun hasReadySession(): Boolean
        fun ensureIdleSession(workdir: String?): Boolean
        fun writeToTargetSession(text: String)
        fun sendCtrlC()
        fun getTargetSessionTranscript(): String?
        fun getTargetSessionPid(): Int
        fun isTargetSessionBusy(): Boolean
        fun bringTermuxToFront()
    }

    private const val MAX_LINES = 200
    private val nextId = AtomicLong(4L)
    private val openSeq = AtomicInteger(0)

    @Volatile
    var nativeHost: NativeTerminalHost? = null
        private set

    private val _lines = MutableStateFlow(
        listOf(
            LiveTerminalLine(1L, LiveLineKind.INFO, "~", "Welcome to Termux!"),
            LiveTerminalLine(2L, LiveLineKind.INFO, "~", "Home: ${TermuxBridge.TERMUX_HOME}"),
            LiveTerminalLine(3L, LiveLineKind.INFO, "~", "Live-synced with Termux: run commands, 'cd <dir>', 'ai <prompt>', or 'clear'")
        )
    )
    val lines: StateFlow<List<LiveTerminalLine>> = _lines.asStateFlow()

    private val _typingDraft = MutableStateFlow("")
    val typingDraft: StateFlow<String> = _typingDraft.asStateFlow()

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    private val _activeCommand = MutableStateFlow<String?>(null)
    val activeCommand: StateFlow<String?> = _activeCommand.asStateFlow()

    private val _currentWorkdir = MutableStateFlow(TermuxBridge.TERMUX_HOME)
    val currentWorkdir: StateFlow<String> = _currentWorkdir.asStateFlow()

    private val _openTerminalSeq = MutableStateFlow(0)
    val openTerminalSeq: StateFlow<Int> = _openTerminalSeq.asStateFlow()

    fun registerHost(host: NativeTerminalHost?) {
        nativeHost = host
    }

    fun formatDir(path: String): String {
        val home = TermuxBridge.TERMUX_HOME
        return when {
            path == home || path == "$home/" -> "~"
            path.startsWith("$home/") -> "~" + path.removePrefix(home)
            else -> path.ifBlank { "~" }
        }
    }

    fun requestTerminalOpen() {
        _openTerminalSeq.value = openSeq.incrementAndGet()
    }

    fun updateTypingDraft(text: String) {
        _typingDraft.value = text
    }

    fun setBusy(isBusy: Boolean, cmdLabel: String? = null) {
        _busy.value = isBusy
        _activeCommand.value = if (isBusy) cmdLabel?.take(80) else null
    }

    fun updateWorkdir(path: String) {
        if (path.isNotBlank()) {
            _currentWorkdir.value = path
        }
    }

    fun appendLine(
        kind: LiveLineKind,
        text: String,
        promptDir: String = formatDir(_currentWorkdir.value)
    ) {
        val clean = text.trimEnd()
        if (clean.isEmpty()) return
        val entry = LiveTerminalLine(nextId.getAndIncrement(), kind, promptDir, clean)
        _lines.update { current ->
            (current + entry).let { list ->
                if (list.size > MAX_LINES) list.takeLast(MAX_LINES) else list
            }
        }
    }

    fun beginStreamingLine(
        kind: LiveLineKind = LiveLineKind.STDOUT,
        promptDir: String = formatDir(_currentWorkdir.value)
    ): Long {
        val id = nextId.getAndIncrement()
        val entry = LiveTerminalLine(id, kind, promptDir, "")
        _lines.update { current ->
            (current + entry).let { list ->
                if (list.size > MAX_LINES) list.takeLast(MAX_LINES) else list
            }
        }
        return id
    }

    fun updateStreamingLine(id: Long, text: String) {
        val clean = text.trimEnd()
        _lines.update { current ->
            val idx = current.indexOfLast { it.id == id }
            if (idx < 0) return@update current
            val mutable = current.toMutableList()
            mutable[idx] = mutable[idx].copy(text = clean)
            mutable
        }
    }

    fun removeLineIfBlank(id: Long) {
        _lines.update { current ->
            current.filterNot { it.id == id && it.text.isBlank() }
        }
    }

    fun clearLines() {
        _lines.value = emptyList()
    }

    fun sendCtrlC() {
        nativeHost?.sendCtrlC()
    }
}
