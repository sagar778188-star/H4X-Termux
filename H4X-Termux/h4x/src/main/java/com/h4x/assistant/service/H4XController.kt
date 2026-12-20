package com.h4x.assistant.service

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import com.h4x.assistant.audio.OwnerVoiceGuard
import com.h4x.assistant.data.ConversationMemoryStore
import com.h4x.assistant.data.H4XPreferences
import com.h4x.assistant.live.LiveVoiceSession
import com.h4x.assistant.tools.ImageGenerator
import com.h4x.assistant.tools.ToolDispatcher
import com.h4x.assistant.tools.YouTubeAnalyzer
import com.h4x.assistant.ui.orb.OrbState
import com.h4x.assistant.wake.WakeWordEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong

/**
 * Serializes all microphone transitions, live chat transcripts, and voice/text session control.
 */
class H4XController private constructor(context: Context) {

    enum class ChatRole { USER, ASSISTANT, TOOL }

    data class ChatEntry(
        val id: Long,
        val role: ChatRole,
        val text: String
    )

    private val appContext = context.applicationContext
    val prefs = H4XPreferences(appContext)
    private val memoryStore = ConversationMemoryStore.get(appContext)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val micExecutor = Executors.newSingleThreadExecutor()
    private val qwenExecutor = Executors.newSingleThreadExecutor()

    @Volatile
    private var offlineTts: android.speech.tts.TextToSpeech? = null

    @Volatile
    private var offlineTtsReady: Boolean = false
    private val initialUiEntries = memoryStore.loadUiChat().mapNotNull { item ->
        val role = runCatching { ChatRole.valueOf(item.role) }.getOrNull() ?: return@mapNotNull null
        ChatEntry(item.id, role, item.text)
    }
    private val nextEntryId = AtomicLong((initialUiEntries.maxOfOrNull { it.id } ?: 0L) + 1L)

    private val wakeWordEngine = WakeWordEngine(appContext)
    private val toolDispatcher = ToolDispatcher(
        context = appContext,
        prefs = prefs,
        onVoiceSwitched = {
            activeSession?.requestVoiceReconnect()
        },
        onToolSummary = { tool, summary ->
            appendToolEntry(tool, summary)
        }
    )

    private val _orbState = MutableStateFlow(OrbState.STANDBY)
    val orbState: StateFlow<OrbState> = _orbState.asStateFlow()

    private val _audioLevel = MutableStateFlow(0f)
    val audioLevel: StateFlow<Float> = _audioLevel.asStateFlow()

    private val _transientError = MutableStateFlow<String?>(null)
    val transientError: StateFlow<String?> = _transientError.asStateFlow()

    private val _phoneTaskRunning = MutableStateFlow(false)
    val phoneTaskRunning: StateFlow<Boolean> = _phoneTaskRunning.asStateFlow()

    private val _inLiveSession = MutableStateFlow(false)
    val inLiveSession: StateFlow<Boolean> = _inLiveSession.asStateFlow()

    private val _micMuted = MutableStateFlow(false)
    val micMuted: StateFlow<Boolean> = _micMuted.asStateFlow()

    private val _chatEntries = MutableStateFlow(initialUiEntries)
    val chatEntries: StateFlow<List<ChatEntry>> = _chatEntries.asStateFlow()

    private val _speakerVerdict = MutableStateFlow(OwnerVoiceGuard.SpeakerVerdict.UNENROLLED)
    val speakerVerdict: StateFlow<OwnerVoiceGuard.SpeakerVerdict> = _speakerVerdict.asStateFlow()

    @Volatile
    private var activeSession: LiveVoiceSession? = null
    private var errorClearJob: Job? = null
    private var activeUserTranscriptId: Long? = null
    private var activeAssistantTranscriptId: Long? = null

    fun syncWakeWordServiceState() {
        val shouldRun = prefs.isWakeWordEnabled() && hasRecordAudioPermission()
        if (shouldRun) {
            val intent = Intent(appContext, H4XForegroundService::class.java)
            runCatching { ContextCompat.startForegroundService(appContext, intent) }
                .onFailure { ensureWakeListeningIfStandby() }
        } else {
            stopWakeWordOnly()
            if (activeSession == null) {
                runCatching { appContext.stopService(Intent(appContext, H4XForegroundService::class.java)) }
            }
        }
    }

    fun ensureWakeListeningIfStandby() {
        micExecutor.execute {
            if (activeSession != null) return@execute
            if (!prefs.isWakeWordEnabled() || !hasRecordAudioPermission()) {
                wakeWordEngine.stopSync()
                return@execute
            }
            if (!wakeWordEngine.isRunning()) {
                wakeWordEngine.start(
                    onWakeDetected = { onWakePhraseDetected() },
                    onError = { err -> showTransientError(err) }
                )
            }
        }
    }

    fun stopWakeWordOnly() {
        micExecutor.execute {
            wakeWordEngine.stopSync()
        }
    }

    fun toggleManualSession() {
        micExecutor.execute {
            val running = activeSession
            if (running != null) {
                if (_orbState.value == OrbState.SPEAKING) {
                    running.interruptPlayback()
                } else {
                    running.stop()
                }
                return@execute
            }
            if (!hasRecordAudioPermission()) {
                showTransientError("mic permission needed")
                return@execute
            }
            if (prefs.getAiEngineMode() == "qwen_offline") {
                showTransientError("qwen offline active — type in chat or switch to hybrid for live voice")
                return@execute
            }

            if (prefs.getApiKey().isNullOrBlank()) {
                showTransientError("add your api key in settings")
                return@execute
            }
            wakeWordEngine.stopSync()
            startLiveSessionInternal()
        }
    }

    fun endLiveSession() {
        micExecutor.execute {
            activeSession?.stop()
        }
    }

    fun toggleMicMute() {
        val next = !_micMuted.value
        _micMuted.value = next
        activeSession?.setMicMuted(next)
    }

    fun toggleEchoGuard() {
        val next = !prefs.isEchoGuardEnabled()
        prefs.setEchoGuardEnabled(next)
    }

    fun setVoiceGender(female: Boolean) {
        prefs.setVoiceGender(female)
        activeSession?.requestVoiceReconnect()
    }

    fun selectVoice(voiceName: String) {
        prefs.setVoice(voiceName)
        activeSession?.requestVoiceReconnect()
    }

    fun setPersonaMode(mode: String) {
        prefs.setPersonaMode(mode)
        activeSession?.requestVoiceReconnect()
    }

    fun togglePersonaMode() {
        val next = if (prefs.getPersonaMode() == "personal") "public" else "personal"
        setPersonaMode(next)
    }

    fun onIncomingCallRinging() {
        activeSession?.sendSystemHint(
            "[INCOMING CALL RINGING on ${prefs.getUserName()}'s phone! Tell them playfully if you are listening, and if they say pick up/utha le, call answer_call().]"
        )
    }

    fun startAssistantForCall() {
        micExecutor.execute {
            if (activeSession != null) {
                activeSession?.sendSystemHint(
                    "[CALL ANSWERED on loudspeaker! Greet the caller politely/playfully and help while ${prefs.getUserName()} is nearby.]"
                )
                return@execute
            }
            if (!hasRecordAudioPermission() || prefs.getApiKey().isNullOrBlank()) return@execute
            wakeWordEngine.stopSync()
            startLiveSessionInternal(
                initialUserText = "An incoming phone call was just answered on loudspeaker. Greet the caller naturally and listen carefully."
            )
        }
    }

    fun toggleVision() {
        val next = !prefs.isVisionEnabled()
        if (next && H4XAccessibilityService.instance == null) {
            showTransientError("enable phone control for screen vision")
            return
        }
        prefs.setVisionEnabled(next)
        activeSession?.setVisionEnabled(next)
    }

    fun clearChatHistory() {
        scope.launch {
            activeUserTranscriptId = null
            activeAssistantTranscriptId = null
            _chatEntries.value = emptyList()
            memoryStore.persistUiChat(emptyList())
        }
    }

    fun submitUserTextOrLink(rawText: String) {
        val text = rawText.trim()
        if (text.isEmpty()) return

        stopOfflineTts()

        val forceQwen = text.startsWith("/qwen ", ignoreCase = true) || text.equals("/qwen", ignoreCase = true)
        val offlineEngine = prefs.getAiEngineMode() == "qwen_offline"
        val fallbackOffline = prefs.getApiKey().isNullOrBlank() &&
            com.h4x.assistant.tools.LocalQwenClient(appContext, prefs).findModelFile() != null &&
            !text.startsWith("/img", ignoreCase = true)

        if (forceQwen || offlineEngine || fallbackOffline) {
            val qwenPrompt = if (forceQwen) text.drop(5).trim() else text
            appendExactEntry(ChatRole.USER, text)
            if (qwenPrompt.isEmpty()) {
                appendExactEntry(ChatRole.ASSISTANT, "usage: /qwen <coding, termux, or authorized lab question>")
                return
            }
            handleOfflineQwenTurn(text, qwenPrompt)
            return
        }

        if (prefs.getApiKey().isNullOrBlank()) {
            showTransientError("add your api key in settings (or load qwen gguf)")
            return
        }

        appendExactEntry(ChatRole.USER, text)

        if (text.startsWith("/img ", ignoreCase = true) || text.equals("/img", ignoreCase = true)) {
            val imgPrompt = text.drop(4).trim()
            if (imgPrompt.isEmpty()) {
                showTransientError("write an image description after /img")
                return
            }
            appendToolEntry("generate_image", "generating image: ${imgPrompt.take(40)}...")
            micExecutor.execute {
                val res = ImageGenerator(appContext, prefs).generate(imgPrompt)
                if (res.get("ok")?.asBoolean == true) {
                    appendToolEntry("generate_image", "saved: ${res.get("saved_to")?.asString.orEmpty()}")
                } else {
                    val hint = res.get("hint")?.asString ?: "image generation failed"
                    showTransientError(hint)
                }
            }
            return
        }

        val promptToSend = if (
            Regex("""^https?://\S+$""").matches(text) &&
            YouTubeAnalyzer.extractVideoId(text) != null
        ) {
            "Analyze this YouTube video using analyze_youtube_video, research 1-2 extra technical steps/flags via search_web_docs or inspect_github_repo if it involves any tool, summarize concisely, and guide me step-by-step: $text"
        } else if (Regex("""^https?://(?:www\.)?github\.com/\S+$""", RegexOption.IGNORE_CASE).matches(text)) {
            "Inspect this GitHub repository first with inspect_github_repo to read its README and dependencies, research any Termux setup tips if needed, then guide/install it cleanly in Termux: $text"
        } else {
            text
        }

        micExecutor.execute {
            val running = activeSession
            if (running != null) {
                running.sendUserText(promptToSend)
                return@execute
            }
            if (!hasRecordAudioPermission()) {
                showTransientError("mic permission needed")
                return@execute
            }
            wakeWordEngine.stopSync()
            startLiveSessionInternal(initialUserText = promptToSend)
        }
    }

    fun cancelActiveTask() {
        toolDispatcher.cancel()
        _phoneTaskRunning.value = false
        H4XForegroundService.updateNotificationState(appContext, taskRunning = false)
    }

    fun stopAll() {
        micExecutor.execute {
            activeSession?.stop()
            activeSession = null
            wakeWordEngine.stopSync()
            _inLiveSession.value = false
            _micMuted.value = false
            _orbState.value = OrbState.STANDBY
            _audioLevel.value = 0f
            _phoneTaskRunning.value = false
        }
    }

    private fun onWakePhraseDetected() {
        micExecutor.execute {
            wakeWordEngine.stopSync()
            if (prefs.getApiKey().isNullOrBlank()) {
                showTransientError("add your api key in settings")
                if (prefs.isWakeWordEnabled() && hasRecordAudioPermission()) {
                    wakeWordEngine.start(
                        onWakeDetected = { onWakePhraseDetected() },
                        onError = { err -> showTransientError(err) }
                    )
                }
                return@execute
            }
            startLiveSessionInternal()
        }
    }

    private fun startLiveSessionInternal(initialUserText: String? = null) {
        if (activeSession != null) return
        com.h4x.assistant.license.LicenseManager.start(appContext)
        if (!com.h4x.assistant.license.LicenseManager.isAllowed()) {
            showTransientError("access is blocked")
            return
        }
        _micMuted.value = false
        _inLiveSession.value = true
        val session = LiveVoiceSession(
            context = appContext,
            prefs = prefs,
            toolDispatcher = toolDispatcher,
            onStateChanged = { state -> _orbState.value = state },
            onAudioLevel = { level -> _audioLevel.value = level },
            onPhoneTaskRunning = { running ->
                _phoneTaskRunning.value = running
                if (prefs.isWakeWordEnabled()) {
                    H4XForegroundService.updateNotificationState(appContext, taskRunning = running)
                }
            },
            onUserTranscript = { chunk -> streamTranscript(ChatRole.USER, chunk) },
            onAssistantTranscript = { chunk -> streamTranscript(ChatRole.ASSISTANT, chunk) },
            onTurnBoundary = { resetStreamingTurnIds() },
            onSpeakerVerdictChanged = { verdict -> _speakerVerdict.value = verdict },
            onError = { err -> showTransientError(err) },
            onSessionFinished = { handleSessionFinished() }
        )
        activeSession = session
        session.start()
        if (!initialUserText.isNullOrBlank()) {
            session.sendUserText(initialUserText)
        }
    }

    private fun handleSessionFinished() {
        micExecutor.execute {
            activeSession = null
            _inLiveSession.value = false
            _micMuted.value = false
            _orbState.value = OrbState.STANDBY
            _audioLevel.value = 0f
            _phoneTaskRunning.value = false
            _speakerVerdict.value = OwnerVoiceGuard.SpeakerVerdict.UNENROLLED
            resetStreamingTurnIds()
            if (prefs.isWakeWordEnabled() && hasRecordAudioPermission()) {
                H4XForegroundService.updateNotificationState(appContext, taskRunning = false)
                wakeWordEngine.start(
                    onWakeDetected = { onWakePhraseDetected() },
                    onError = { err -> showTransientError(err) }
                )
            }
        }
    }

    private fun streamTranscript(role: ChatRole, chunk: String) {
        if (chunk.isBlank()) return
        scope.launch {
            val currentList = _chatEntries.value.toMutableList()
            val targetId = if (role == ChatRole.USER) activeUserTranscriptId else activeAssistantTranscriptId
            if (role == ChatRole.USER) {
                activeAssistantTranscriptId = null
            } else {
                activeUserTranscriptId = null
            }

            val existingIdx = targetId?.let { id -> currentList.indexOfLast { it.id == id } } ?: -1
            if (existingIdx >= 0) {
                val old = currentList[existingIdx]
                val joined = mergeTranscriptPieces(old.text, chunk)
                currentList[existingIdx] = old.copy(text = joined)
            } else {
                val newId = nextEntryId.getAndIncrement()
                if (role == ChatRole.USER) {
                    activeUserTranscriptId = newId
                } else {
                    activeAssistantTranscriptId = newId
                }
                currentList.add(ChatEntry(newId, role, chunk.trimStart()))
            }

            if (currentList.size > MAX_CHAT_ENTRIES) {
                val trimmed = currentList.takeLast(MAX_CHAT_ENTRIES)
                _chatEntries.value = trimmed
                persistUiEntriesAsync(trimmed)
            } else {
                _chatEntries.value = currentList
                persistUiEntriesAsync(currentList)
            }
        }
    }

    private fun appendExactEntry(role: ChatRole, text: String) {
        scope.launch {
            resetStreamingTurnIds()
            val currentList = _chatEntries.value.toMutableList()
            currentList.add(ChatEntry(nextEntryId.getAndIncrement(), role, text.trim()))
            val trimmed = currentList.takeLast(MAX_CHAT_ENTRIES)
            _chatEntries.value = trimmed
            persistUiEntriesAsync(trimmed)
        }
    }

    private fun persistUiEntriesAsync(list: List<ChatEntry>) {
        micExecutor.execute {
            memoryStore.persistUiChat(
                list.map { ConversationMemoryStore.PersistedChatItem(it.id, it.role.name, it.text) }
            )
        }
    }

    private fun appendToolEntry(tool: String, summary: String) {
        val prefix = when (tool) {
            "termux_run_command", "termux_type" -> "[termux] "
            "analyze_youtube_video" -> "[youtube] "
            "chat_send_message" -> "[chat] "
            else -> "[$tool] "
        }
        appendExactEntry(ChatRole.TOOL, prefix + summary.trim())
    }

    private fun resetStreamingTurnIds() {
        val current = _chatEntries.value
        val uId = activeUserTranscriptId
        val aId = activeAssistantTranscriptId
        activeUserTranscriptId = null
        activeAssistantTranscriptId = null
        if (uId != null) {
            current.firstOrNull { it.id == uId }?.let { memoryStore.recordTurn("user", it.text) }
        }
        if (aId != null) {
            current.firstOrNull { it.id == aId }?.let { memoryStore.recordTurn("assistant", it.text) }
        }
    }

    private fun mergeTranscriptPieces(existing: String, chunk: String): String {
        if (existing.isEmpty()) return chunk.trimStart()
        val needsSpace = !existing.endsWith(" ") &&
            !chunk.startsWith(" ") &&
            chunk.firstOrNull()?.let { it.isLetterOrDigit() } == true &&
            existing.lastOrNull()?.let { it.isLetterOrDigit() || it in ".!?,:;" } == true
        return if (needsSpace) "$existing $chunk" else "$existing$chunk"
    }

    private fun showTransientError(message: String) {
        val cleaned = message.lowercase()
        appendExactEntry(ChatRole.TOOL, "[error] $cleaned")
        scope.launch {
            errorClearJob?.cancel()
            _transientError.value = cleaned
            errorClearJob = launch {
                delay(6_500L)
                _transientError.value = null
            }
        }
    }

    private fun hasRecordAudioPermission(): Boolean {
        return ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
    }

    private fun handleOfflineQwenTurn(rawUserText: String, qwenPrompt: String) {
        qwenExecutor.execute {
            H4XForegroundService.updateNotificationState(appContext, taskRunning = true)
            try {
                val qwen = com.h4x.assistant.tools.LocalQwenClient(appContext, prefs)
                if (qwen.findModelFile() == null) {
                    showTransientError("qwen gguf missing — open settings > offline qwen model")
                    return@execute
                }
                val systemPrompt = "You are H4X offline Qwen coding & Termux assistant. " +
                    "Give concise, accurate code, Linux/Termux CLI solutions, and cybersecurity guidance strictly for authorized testing and learning. " +
                    "Keep non-code explanations brief."
                val res = qwen.chatOnce(systemPrompt, qwenPrompt)
                if (res.isSuccess) {
                    val reply = res.getOrThrow().trim().ifBlank { "done." }
                    appendExactEntry(ChatRole.ASSISTANT, reply)
                    memoryStore.recordTurn("user", rawUserText)
                    memoryStore.recordTurn("assistant", reply)
                    speakOfflineReply(reply)
                } else {
                    val err = res.exceptionOrNull()?.message ?: "local qwen failed"
                    showTransientError(err)
                }
            } finally {
                H4XForegroundService.updateNotificationState(appContext, taskRunning = false)
            }
        }
    }

    private fun stopOfflineTts() {
        runCatching { offlineTts?.stop() }
    }

    private fun speakOfflineReply(rawText: String) {
        val clean = rawText
            .replace(Regex("```[\\s\\S]*?```"), " code block shown on screen. ")
            .replace(Regex("[`*_#>]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
            .take(500)
        if (clean.isEmpty()) return

        android.os.Handler(android.os.Looper.getMainLooper()).post {
            val existing = offlineTts
            if (existing != null && offlineTtsReady) {
                runCatching {
                    existing.speak(
                        clean,
                        android.speech.tts.TextToSpeech.QUEUE_FLUSH,
                        null,
                        "h4x_qwen_${System.currentTimeMillis()}"
                    )
                }
                return@post
            }
            if (existing == null) {
                var engine: android.speech.tts.TextToSpeech? = null
                engine = android.speech.tts.TextToSpeech(appContext) { status ->
                    if (status == android.speech.tts.TextToSpeech.SUCCESS) {
                        offlineTtsReady = true
                        runCatching {
                            engine?.language = java.util.Locale.getDefault()
                            engine?.setSpeechRate(1.05f)
                            engine?.speak(
                                clean,
                                android.speech.tts.TextToSpeech.QUEUE_FLUSH,
                                null,
                                "h4x_qwen_${System.currentTimeMillis()}"
                            )
                        }
                    }
                }
                offlineTts = engine
            }
        }
    }

    companion object {
        private const val MAX_CHAT_ENTRIES = 80

        @Volatile
        private var instance: H4XController? = null

        fun getInstance(context: Context): H4XController {
            return instance ?: synchronized(this) {
                instance ?: H4XController(context.applicationContext).also { instance = it }
            }
        }
    }
}
