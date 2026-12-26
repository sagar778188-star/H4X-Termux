package com.h4x.assistant.data

import android.content.Context
import android.content.Intent
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Real-time voice-control bridge between Sara (Voice Assistant) and the standalone
 * `Plugin Sara` 3rd launcher app. Lets Sara open any tab, select a video/plugin,
 * mirror FFmpeg edits live, and update logs in real time.
 */
object PluginStudioBridge {

    enum class StudioTab(val key: String, val label: String) {
        PLUGINS("plugins", "Plugins"),
        EDITOR("editor", "Video Editor"),
        SKILLS("skills", "Skill Editor"),
        LOGS("logs", "Output Log")
    }

    data class LogEntry(
        val atMs: Long,
        val source: String,
        val ok: Boolean,
        val message: String
    )

    private val _activeTab = MutableStateFlow(StudioTab.PLUGINS)
    val activeTab: StateFlow<StudioTab> = _activeTab.asStateFlow()

    private val _selectedPluginId = MutableStateFlow("reel-video-editor")
    val selectedPluginId: StateFlow<String> = _selectedPluginId.asStateFlow()

    private val _selectedVideoPath = MutableStateFlow("")
    val selectedVideoPath: StateFlow<String> = _selectedVideoPath.asStateFlow()

    private val _selectedAction = MutableStateFlow("reels")
    val selectedAction: StateFlow<String> = _selectedAction.asStateFlow()

    private val _statusBanner = MutableStateFlow("")
    val statusBanner: StateFlow<String> = _statusBanner.asStateFlow()

    private val _logs = MutableStateFlow<List<LogEntry>>(emptyList())
    val logs: StateFlow<List<LogEntry>> = _logs.asStateFlow()

    fun setTab(tab: StudioTab) {
        _activeTab.value = tab
    }

    fun setTabByName(raw: String) {
        val q = raw.trim().lowercase()
        _activeTab.value = when {
            q.contains("video") || q.contains("edit") || q.contains("reel") -> StudioTab.EDITOR
            q.contains("skill") || q.contains("code") || q.contains("md") -> StudioTab.SKILLS
            q.contains("log") || q.contains("out") -> StudioTab.LOGS
            else -> StudioTab.PLUGINS
        }
    }

    fun selectPlugin(id: String) {
        if (id.isNotBlank()) _selectedPluginId.value = id.trim()
    }

    fun setVideoPath(path: String) {
        _selectedVideoPath.value = path.trim()
    }

    fun setAction(action: String) {
        if (action.isNotBlank()) _selectedAction.value = action.trim().lowercase()
    }

    fun setStatus(msg: String) {
        _statusBanner.value = msg.trim()
    }

    fun appendLog(source: String, ok: Boolean, message: String) {
        val entry = LogEntry(System.currentTimeMillis(), source, ok, message.trim().take(800))
        _logs.value = (listOf(entry) + _logs.value).take(60)
    }

    fun clearLogs() {
        _logs.value = emptyList()
    }

    /** Launches the standalone `Plugin Sara` app directly (also used by Sara voice tool!). */
    fun openPluginSaraApp(context: Context, tabName: String? = null, pluginId: String? = null): Boolean {
        if (!tabName.isNullOrBlank()) setTabByName(tabName)
        if (!pluginId.isNullOrBlank()) selectPlugin(pluginId)
        val intent = Intent().apply {
            setClassName(context.packageName, "com.h4x.assistant.PluginSaraActivity")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        return runCatching {
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }
}
