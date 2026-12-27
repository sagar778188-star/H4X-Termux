package com.h4x.assistant.data

import android.content.Context
import android.content.Intent
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicLong

/**
 * Real-time voice & chat bridge between Sara (Voice Assistant) and the standalone
 * `Plugin Sara` 3rd launcher app. Mirrors chat bubbles, active video/plugin state,
 * tab navigation, and live FFmpeg render outputs.
 */
object PluginStudioBridge {

    enum class StudioTab(val key: String, val label: String) {
        CHAT("chat", "Chat"),
        PLUGINS("plugins", "Plugins"),
        SKILLS("skills", "Skills")
    }

    enum class BubbleRole { USER, SARA, STATUS }

    data class ChatBubble(
        val id: Long,
        val role: BubbleRole,
        val text: String,
        val badge: String = "",
        val outputPath: String = "",
        val isError: Boolean = false,
        val atMs: Long = System.currentTimeMillis()
    )

    private val nextId = AtomicLong(1L)

    private val _activeTab = MutableStateFlow(StudioTab.CHAT)
    val activeTab: StateFlow<StudioTab> = _activeTab.asStateFlow()

    private val _selectedPluginId = MutableStateFlow("reel-video-editor")
    val selectedPluginId: StateFlow<String> = _selectedPluginId.asStateFlow()

    private val _selectedVideoPath = MutableStateFlow("")
    val selectedVideoPath: StateFlow<String> = _selectedVideoPath.asStateFlow()

    private val _selectedAction = MutableStateFlow("reels")
    val selectedAction: StateFlow<String> = _selectedAction.asStateFlow()

    private val _statusBanner = MutableStateFlow("")
    val statusBanner: StateFlow<String> = _statusBanner.asStateFlow()

    private val _openPluginsSeq = MutableStateFlow(0)
    val openPluginsSeq: StateFlow<Int> = _openPluginsSeq.asStateFlow()

    private val _chatMessages = MutableStateFlow<List<ChatBubble>>(
        listOf(
            ChatBubble(
                id = nextId.getAndIncrement(),
                role = BubbleRole.SARA,
                badge = "READY",
                text = "Welcome to Plugin Sara! Attach a video or upload a plugin (.zip / .md / GitHub), or just tell me what to edit — e.g. \"make 9:16 reel\", \"cyberpunk filter\", \"trim 5 15\", or \"make thumbnail\"."
            )
        )
    )
    val chatMessages: StateFlow<List<ChatBubble>> = _chatMessages.asStateFlow()

    fun setTab(tab: StudioTab) {
        _activeTab.value = tab
    }

    fun setTabByName(raw: String) {
        val q = raw.trim().lowercase()
        _activeTab.value = when {
            q.contains("plugin") -> StudioTab.PLUGINS
            q.contains("skill") || q.contains("code") || q.contains("md") -> StudioTab.SKILLS
            else -> StudioTab.CHAT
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

    fun addChatBubble(
        role: BubbleRole,
        text: String,
        badge: String = "",
        outputPath: String = "",
        isError: Boolean = false
    ) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        val bubble = ChatBubble(
            id = nextId.getAndIncrement(),
            role = role,
            text = clean.take(1200),
            badge = badge,
            outputPath = outputPath,
            isError = isError
        )
        _chatMessages.value = (_chatMessages.value + bubble).takeLast(120)
    }

    fun appendLog(source: String, ok: Boolean, message: String) {
        addChatBubble(
            role = if (ok) BubbleRole.SARA else BubbleRole.STATUS,
            text = message,
            badge = source.uppercase().take(16),
            isError = !ok
        )
    }

    fun clearChat() {
        _chatMessages.value = listOf(
            ChatBubble(
                id = nextId.getAndIncrement(),
                role = BubbleRole.SARA,
                badge = "READY",
                text = "Chat cleared. Attach a video, upload a plugin, or tell me what to do!"
            )
        )
    }

    /** Switches the already-open Sara UI straight to Plugins Studio without re-launching an Activity. */
    fun triggerOpenPluginsInPlace(tabName: String? = null, pluginId: String? = null) {
        if (!tabName.isNullOrBlank()) setTabByName(tabName)
        if (!pluginId.isNullOrBlank()) selectPlugin(pluginId)
        _openPluginsSeq.value = _openPluginsSeq.value + 1
    }

    /** Opens the integrated Plugins Studio right inside Sara (2 apps total: Termux + Sara). */
    fun openPluginSaraApp(context: Context, tabName: String? = null, pluginId: String? = null): Boolean {
        triggerOpenPluginsInPlace(tabName, pluginId)
        val intent = Intent().apply {
            setClassName(context.packageName, "com.h4x.assistant.MainActivity")
            putExtra("open_plugins", true)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        return runCatching {
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }
}
