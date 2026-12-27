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
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Serializes all microphone transitions, live chat transcripts, and voice/text session control.
 */
class H4XController private constructor(context: Context) {

    enum class ChatRole { USER, ASSISTANT, TOOL }

    enum class CallUiState { IDLE, INCOMING, ACTIVE }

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

    private val offlineActive = AtomicBoolean(false)

    @Volatile
    private var offlineListenCancelled: Boolean = false

    @Volatile
    private var pendingOfflineSpeech: Pair<String, (() -> Unit)?>? = null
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

    private val _gamingModeRunning = MutableStateFlow(false)
    val gamingModeRunning: StateFlow<Boolean> = _gamingModeRunning.asStateFlow()

    private val _actionLog = MutableStateFlow<List<com.h4x.assistant.tools.ToolDispatcher.AuditEntry>>(emptyList())
    val actionLog: StateFlow<List<com.h4x.assistant.tools.ToolDispatcher.AuditEntry>> = _actionLog.asStateFlow()

    init {
        toolDispatcher.onAuditUpdated = { entries ->
            _actionLog.value = entries
        }
        toolDispatcher.onGamingRunningChanged = { running ->
            _gamingModeRunning.value = running
        }
        com.h4x.assistant.live.GeminiLiveClient.prewarmDns()
    }

    private val _inLiveSession = MutableStateFlow(false)
    val inLiveSession: StateFlow<Boolean> = _inLiveSession.asStateFlow()

    private val _callUiState = MutableStateFlow(CallUiState.IDLE)
    val callUiState: StateFlow<CallUiState> = _callUiState.asStateFlow()

    private val _callStartedElapsedMs = MutableStateFlow(0L)
    val callStartedElapsedMs: StateFlow<Long> = _callStartedElapsedMs.asStateFlow()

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
            if (offlineActive.get()) {
                offlineListenCancelled = true
                if (_orbState.value != OrbState.LISTENING) {
                    stopOfflineTts()
                    _orbState.value = OrbState.STANDBY
                    _inLiveSession.value = false
                    _audioLevel.value = 0f
                    offlineActive.set(false)
                    ensureWakeListeningIfStandby()
                }
                return@execute
            }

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
            val offlineWanted = prefs.getAiEngineMode() == "qwen_offline" ||
                (prefs.getApiKey().isNullOrBlank() &&
                    com.h4x.assistant.tools.LocalQwenClient(appContext, prefs).findModelFile() != null)
            if (offlineWanted) {
                wakeWordEngine.stopSync()
                stopOfflineTts()
                startOfflineVoiceTurn()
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
            offlineListenCancelled = true
            stopOfflineTts()
            if (offlineActive.compareAndSet(true, false)) {
                _orbState.value = OrbState.STANDBY
                _inLiveSession.value = false
                _audioLevel.value = 0f
            }
            activeSession?.stop()
        }
    }

    fun triggerIncomingCall(launchUi: Boolean = true) {
        micExecutor.execute {
            if (activeSession != null || _inLiveSession.value) {
                if (_callUiState.value != CallUiState.ACTIVE) {
                    _callUiState.value = CallUiState.ACTIVE
                    if (_callStartedElapsedMs.value <= 0L) {
                        _callStartedElapsedMs.value = android.os.SystemClock.elapsedRealtime()
                    }
                }
                if (launchUi) {
                    runCatching {
                        appContext.startActivity(
                            com.h4x.assistant.ui.call.CallActivity.createIntent(appContext, autoAnswer = false)
                        )
                    }
                }
                return@execute
            }

            if (!hasRecordAudioPermission()) {
                showTransientError("mic permission needed")
                return@execute
            }

            val offlineWanted = prefs.getAiEngineMode() == "qwen_offline" ||
                (prefs.getApiKey().isNullOrBlank() &&
                    com.h4x.assistant.tools.LocalQwenClient(appContext, prefs).findModelFile() != null)
            if (!offlineWanted && prefs.getApiKey().isNullOrBlank()) {
                showTransientError("add your api key in settings")
                if (prefs.isWakeWordEnabled()) {
                    wakeWordEngine.start(
                        onWakeDetected = { onWakePhraseDetected() },
                        onError = { err -> showTransientError(err) }
                    )
                }
                return@execute
            }

            wakeWordEngine.stopSync()
            _callUiState.value = CallUiState.INCOMING
            _callStartedElapsedMs.value = 0L
            H4XForegroundService.showIncomingCallNotification(appContext)
            if (launchUi) {
                runCatching {
                    appContext.startActivity(
                        com.h4x.assistant.ui.call.CallActivity.createIntent(appContext, autoAnswer = false)
                    )
                }
            }
        }
    }

    fun answerIncomingCall() {
        micExecutor.execute {
            H4XForegroundService.dismissIncomingCallNotification(appContext)
            if (activeSession != null) {
                _callUiState.value = CallUiState.ACTIVE
                if (_callStartedElapsedMs.value <= 0L) {
                    _callStartedElapsedMs.value = android.os.SystemClock.elapsedRealtime()
                }
                return@execute
            }
            if (!hasRecordAudioPermission()) {
                _callUiState.value = CallUiState.IDLE
                showTransientError("mic permission needed")
                return@execute
            }
            val offlineWanted = prefs.getAiEngineMode() == "qwen_offline" ||
                (prefs.getApiKey().isNullOrBlank() &&
                    com.h4x.assistant.tools.LocalQwenClient(appContext, prefs).findModelFile() != null)
            if (offlineWanted) {
                _callUiState.value = CallUiState.ACTIVE
                _callStartedElapsedMs.value = android.os.SystemClock.elapsedRealtime()
                stopOfflineTts()
                startOfflineVoiceTurn()
                return@execute
            }
            if (prefs.getApiKey().isNullOrBlank()) {
                _callUiState.value = CallUiState.IDLE
                showTransientError("add your api key in settings")
                return@execute
            }
            wakeWordEngine.stopSync()
            _callUiState.value = CallUiState.ACTIVE
            _callStartedElapsedMs.value = android.os.SystemClock.elapsedRealtime()
            startLiveSessionInternal()
        }
    }

    fun declineIncomingCall() {
        micExecutor.execute {
            H4XForegroundService.dismissIncomingCallNotification(appContext)
            _callUiState.value = CallUiState.IDLE
            _callStartedElapsedMs.value = 0L
            if (activeSession == null && prefs.isWakeWordEnabled() && hasRecordAudioPermission()) {
                wakeWordEngine.start(
                    onWakeDetected = { onWakePhraseDetected() },
                    onError = { err -> showTransientError(err) }
                )
            }
        }
    }

    fun endActiveCall() {
        H4XForegroundService.dismissIncomingCallNotification(appContext)
        _callUiState.value = CallUiState.IDLE
        _callStartedElapsedMs.value = 0L
        endLiveSession()
    }

    fun toggleMicMute() {
        val next = !_micMuted.value
        _micMuted.value = next
        activeSession?.setMicMuted(next)
        if (activeSession != null) {
            if (next) {
                activeSession?.sendSystemHint("[User muted microphone — wait quietly until unmuted.]")
            } else {
                activeSession?.sendSystemHint("[User unmuted microphone — listening again.]")
            }
        }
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
            memoryStore.recordTurn("user", text)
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
        _gamingModeRunning.value = false
        H4XForegroundService.updateNotificationState(appContext, taskRunning = false)
        showTransientError("stopped by user")
    }

    fun toggleGamingMode(launchGame: Boolean = true, style: String = "calm") {
        micExecutor.execute {
            if (toolDispatcher.isGamingRunning()) {
                toolDispatcher.stopGamingMode()
                _gamingModeRunning.value = false
                showTransientError("game coach stopped")
                return@execute
            }
            // Live AI Game Coach needs a live voice session so Sara can see frames & give callouts!
            if (activeSession == null && hasRecordAudioPermission() && !prefs.getApiKey().isNullOrBlank()) {
                wakeWordEngine.stopSync()
                startLiveSessionInternal()
            }
            val res = toolDispatcher.startGamingMode(style = style, launchGame = launchGame)
            val ok = res.get("ok")?.asBoolean == true
            if (!ok) {
                val hint = res.get("hint")?.asString ?: "could not start game coach"
                showTransientError(hint)
            } else {
                _gamingModeRunning.value = true
                showTransientError("live game coach ON")
            }
        }
    }

    fun stopAll() {
        micExecutor.execute {
            H4XForegroundService.dismissIncomingCallNotification(appContext)
            offlineListenCancelled = true
            stopOfflineTts()
            offlineActive.set(false)
            activeSession?.stop()
            activeSession = null
            wakeWordEngine.stopSync()
            _inLiveSession.value = false
            _callUiState.value = CallUiState.IDLE
            _callStartedElapsedMs.value = 0L
            _micMuted.value = false
            _orbState.value = OrbState.STANDBY
            _audioLevel.value = 0f
            _phoneTaskRunning.value = false
        }
    }

    private fun onWakePhraseDetected() {
        micExecutor.execute {
            wakeWordEngine.stopSync()
            val offlineWanted = prefs.getAiEngineMode() == "qwen_offline" ||
                (prefs.getApiKey().isNullOrBlank() &&
                    com.h4x.assistant.tools.LocalQwenClient(appContext, prefs).findModelFile() != null)
            if (offlineWanted) {
                stopOfflineTts()
                startOfflineVoiceTurn()
                return@execute
            }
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
            resetStreamingTurnIds()
            val key = prefs.getApiKey()
            memoryStore.maybeSummarizeInBackground(key)
            if (prefs.isAutoLearnEnabled()) {
                com.h4x.assistant.data.AdaptiveLearningStore.get(appContext).maybeReflectInBackground(key, memoryStore)
            }
            H4XForegroundService.dismissIncomingCallNotification(appContext)
            activeSession = null
            _inLiveSession.value = false
            _callUiState.value = CallUiState.IDLE
            _callStartedElapsedMs.value = 0L
            _micMuted.value = false
            _orbState.value = OrbState.STANDBY
            _audioLevel.value = 0f
            _phoneTaskRunning.value = false
            _speakerVerdict.value = OwnerVoiceGuard.SpeakerVerdict.UNENROLLED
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
            val isGuest = _speakerVerdict.value == OwnerVoiceGuard.SpeakerVerdict.GUEST
            val autoLearn = prefs.isAutoLearnEnabled() && !isGuest
            // CRITICAL FIX: Persist the previous speaker's full turn BEFORE clearing its ID!
            if (role == ChatRole.USER) {
                val finishedAssistantId = activeAssistantTranscriptId
                if (finishedAssistantId != null) {
                    currentList.firstOrNull { it.id == finishedAssistantId }?.let {
                        memoryStore.recordTurn("assistant", it.text)
                        if (autoLearn) {
                            com.h4x.assistant.data.AdaptiveLearningStore.get(appContext)
                                .observeTurn("assistant", it.text, isGuest = false)
                        }
                    }
                    activeAssistantTranscriptId = null
                }
            } else {
                val finishedUserId = activeUserTranscriptId
                if (finishedUserId != null) {
                    currentList.firstOrNull { it.id == finishedUserId }?.let {
                        memoryStore.recordTurn("user", it.text)
                        if (autoLearn) {
                            com.h4x.assistant.data.AdaptiveLearningStore.get(appContext)
                                .observeTurn("user", it.text, isGuest = false)
                        }
                    }
                    activeUserTranscriptId = null
                }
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
        val isGuest = _speakerVerdict.value == OwnerVoiceGuard.SpeakerVerdict.GUEST
        val autoLearn = prefs.isAutoLearnEnabled() && !isGuest
        if (uId != null) {
            current.firstOrNull { it.id == uId }?.let {
                memoryStore.recordTurn("user", it.text)
                if (autoLearn) {
                    com.h4x.assistant.data.AdaptiveLearningStore.get(appContext)
                        .observeTurn("user", it.text, isGuest = false)
                }
            }
        }
        if (aId != null) {
            current.firstOrNull { it.id == aId }?.let {
                memoryStore.recordTurn("assistant", it.text)
                if (autoLearn) {
                    com.h4x.assistant.data.AdaptiveLearningStore.get(appContext)
                        .observeTurn("assistant", it.text, isGuest = false)
                }
            }
        }
        if (uId != null || aId != null) {
            val key = prefs.getApiKey()
            memoryStore.maybeSummarizeInBackground(key)
            if (autoLearn) {
                com.h4x.assistant.data.AdaptiveLearningStore.get(appContext)
                    .maybeReflectInBackground(key, memoryStore)
            }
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

    private fun startOfflineVoiceTurn() {
        if (!offlineActive.compareAndSet(false, true)) return
        offlineListenCancelled = false
        qwenExecutor.execute {
            com.h4x.assistant.license.LicenseManager.start(appContext)
            if (!com.h4x.assistant.license.LicenseManager.isAllowed()) {
                offlineActive.set(false)
                showTransientError("license locked")
                return@execute
            }
            val qwen = com.h4x.assistant.tools.LocalQwenClient(appContext, prefs)
            if (qwen.findModelFile() == null) {
                offlineActive.set(false)
                showTransientError("qwen gguf missing — open settings > offline qwen model")
                return@execute
            }

            _orbState.value = OrbState.LISTENING
            _inLiveSession.value = true
            H4XForegroundService.updateNotificationState(appContext, taskRunning = true)

            val spoken = captureOfflineSpeechText()
            _audioLevel.value = 0f

            if (spoken.isBlank()) {
                val wasCancelled = offlineListenCancelled
                _orbState.value = OrbState.STANDBY
                _inLiveSession.value = false
                offlineActive.set(false)
                H4XForegroundService.updateNotificationState(appContext, taskRunning = false)
                if (!wasCancelled) {
                    showTransientError("didn't catch speech — tap orb & speak cleanly")
                }
                ensureWakeListeningIfStandby()
                return@execute
            }

            appendExactEntry(ChatRole.USER, spoken)
            _orbState.value = OrbState.THINKING

            try {
                val systemPrompt = "You are Sara offline Qwen coding & Termux voice assistant. " +
                    "Give concise, accurate code, Linux/Termux CLI solutions, and cybersecurity guidance strictly for authorized testing and learning. " +
                    "Keep spoken explanations short and direct."
                val res = qwen.chatOnce(systemPrompt, spoken)
                if (res.isSuccess) {
                    val reply = res.getOrThrow().trim().ifBlank { "done." }
                    appendExactEntry(ChatRole.ASSISTANT, reply)
                    memoryStore.recordTurn("user", spoken)
                    memoryStore.recordTurn("assistant", reply)
                    _orbState.value = OrbState.SPEAKING
                    speakOfflineReply(reply) {
                        _orbState.value = OrbState.STANDBY
                        _inLiveSession.value = false
                        offlineActive.set(false)
                        ensureWakeListeningIfStandby()
                    }
                } else {
                    val err = res.exceptionOrNull()?.message ?: "local qwen failed"
                    showTransientError(err)
                    _orbState.value = OrbState.STANDBY
                    _inLiveSession.value = false
                    offlineActive.set(false)
                    ensureWakeListeningIfStandby()
                }
            } catch (t: Throwable) {
                showTransientError(t.message ?: "offline voice failed")
                _orbState.value = OrbState.STANDBY
                _inLiveSession.value = false
                offlineActive.set(false)
                ensureWakeListeningIfStandby()
            } finally {
                H4XForegroundService.updateNotificationState(appContext, taskRunning = false)
            }
        }
    }

    @android.annotation.SuppressLint("MissingPermission")
    private fun captureOfflineSpeechText(): String {
        val sampleRate = 16_000
        val readBytes = 3_200
        val model = runCatching { com.h4x.assistant.wake.VoskModelLoader.loadOrGet(appContext) }.getOrNull()
            ?: return ""
        val rec = runCatching { org.vosk.Recognizer(model, sampleRate.toFloat()) }.getOrNull()
            ?: return ""
        val minBuf = android.media.AudioRecord.getMinBufferSize(
            sampleRate,
            android.media.AudioFormat.CHANNEL_IN_MONO,
            android.media.AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBuf <= 0) {
            runCatching { rec.close() }
            return ""
        }
        val bufSize = maxOf(minBuf, readBytes * 4)
        var record = runCatching {
            android.media.AudioRecord(
                android.media.MediaRecorder.AudioSource.VOICE_RECOGNITION,
                sampleRate,
                android.media.AudioFormat.CHANNEL_IN_MONO,
                android.media.AudioFormat.ENCODING_PCM_16BIT,
                bufSize
            ).takeIf { it.state == android.media.AudioRecord.STATE_INITIALIZED }
        }.getOrNull() ?: runCatching {
            android.media.AudioRecord(
                android.media.MediaRecorder.AudioSource.MIC,
                sampleRate,
                android.media.AudioFormat.CHANNEL_IN_MONO,
                android.media.AudioFormat.ENCODING_PCM_16BIT,
                bufSize
            ).takeIf { it.state == android.media.AudioRecord.STATE_INITIALIZED }
        }.getOrNull()

        if (record == null) {
            runCatching { rec.close() }
            return ""
        }

        val acceptedParts = mutableListOf<String>()
        try {
            record.startRecording()
            val buf = ByteArray(readBytes)
            val startMs = System.currentTimeMillis()
            var heardSpeech = false
            var lastSpeechMs = startMs
            while (!offlineListenCancelled && System.currentTimeMillis() - startMs < 12_000L) {
                val n = record.read(buf, 0, buf.size)
                if (n <= 0) {
                    Thread.sleep(15L)
                    continue
                }
                var sumSq = 0.0
                var i = 0
                while (i + 1 < n) {
                    val sample = ((buf[i + 1].toInt() shl 8) or (buf[i].toInt() and 0xFF)).toShort().toDouble()
                    sumSq += sample * sample
                    i += 2
                }
                val rms = if (n >= 2) kotlin.math.sqrt(sumSq / (n / 2)) else 0.0
                _audioLevel.value = (rms / 3500.0).toFloat().coerceIn(0f, 1f)

                val accepted = rec.acceptWaveForm(buf, n)
                if (accepted) {
                    val phrase = extractVoskField(rec.result, "text")
                    if (phrase.isNotBlank()) {
                        acceptedParts.add(phrase)
                        heardSpeech = true
                        lastSpeechMs = System.currentTimeMillis()
                        break
                    }
                } else {
                    val partial = extractVoskField(rec.partialResult, "partial")
                    if (partial.isNotBlank() || rms > 600.0) {
                        heardSpeech = true
                        lastSpeechMs = System.currentTimeMillis()
                    }
                }

                val now = System.currentTimeMillis()
                if (heardSpeech && now - lastSpeechMs > 1_400L) {
                    break
                }
            }
            val tail = extractVoskField(rec.finalResult, "text")
            if (tail.isNotBlank()) acceptedParts.add(tail)
        } catch (_: Throwable) {
        } finally {
            runCatching { record.stop() }
            runCatching { record.release() }
            runCatching { rec.close() }
        }
        return acceptedParts.joinToString(" ").replace(Regex("\\s+"), " ").trim()
    }

    private fun extractVoskField(json: String?, key: String): String {
        if (json.isNullOrBlank()) return ""
        return runCatching {
            com.google.gson.JsonParser.parseString(json).asJsonObject.get(key)?.asString?.trim().orEmpty()
        }.getOrDefault("")
    }

    private fun handleOfflineQwenTurn(rawUserText: String, qwenPrompt: String) {
        qwenExecutor.execute {
            H4XForegroundService.updateNotificationState(appContext, taskRunning = true)
            _orbState.value = OrbState.THINKING
            try {
                val qwen = com.h4x.assistant.tools.LocalQwenClient(appContext, prefs)
                if (qwen.findModelFile() == null) {
                    _orbState.value = OrbState.STANDBY
                    showTransientError("qwen gguf missing — open settings > offline qwen model")
                    return@execute
                }
                val brain = com.h4x.assistant.data.AdaptiveLearningStore.get(appContext)
                val taughtHit = brain.matchTaughtRule(rawUserText)
                val ownerProfile = brain.buildAdaptiveProfileBlock(
                    userName = prefs.getUserName(),
                    isGuest = _speakerVerdict.value == OwnerVoiceGuard.SpeakerVerdict.GUEST,
                    factsCount = memoryStore.facts.value.size
                )
                val systemPrompt = buildString {
                    appendLine("You are Sara offline Qwen coding & Termux assistant for ${prefs.getUserName()}.")
                    appendLine("Give concise, accurate code, Linux/Termux CLI solutions, and cybersecurity guidance strictly for authorized testing and learning. Keep non-code explanations brief.")
                    if (ownerProfile.isNotBlank()) appendLine(ownerProfile)
                    if (taughtHit != null) {
                        appendLine("Owner specifically taught you: when '${taughtHit.trigger}', respond/follow: '${taughtHit.response}'.")
                    }
                }.trim()
                val res = qwen.chatOnce(systemPrompt, qwenPrompt)
                if (res.isSuccess) {
                    val reply = res.getOrThrow().trim().ifBlank { "done." }
                    appendExactEntry(ChatRole.ASSISTANT, reply)
                    memoryStore.recordTurn("user", rawUserText)
                    memoryStore.recordTurn("assistant", reply)
                    if (prefs.isAutoLearnEnabled() && _speakerVerdict.value != OwnerVoiceGuard.SpeakerVerdict.GUEST) {
                        brain.observeTurn("user", rawUserText, isGuest = false)
                        brain.observeTurn("assistant", reply, isGuest = false)
                    }
                    _orbState.value = OrbState.SPEAKING
                    speakOfflineReply(reply) {
                        if (!offlineActive.get() && activeSession == null) {
                            _orbState.value = OrbState.STANDBY
                        }
                    }
                } else {
                    val err = res.exceptionOrNull()?.message ?: "local qwen failed"
                    _orbState.value = OrbState.STANDBY
                    showTransientError(err)
                }
            } finally {
                H4XForegroundService.updateNotificationState(appContext, taskRunning = false)
            }
        }
    }

    private fun stopOfflineTts() {
        pendingOfflineSpeech = null
        runCatching { offlineTts?.stop() }
    }

    private fun speakOfflineReply(rawText: String, onDone: (() -> Unit)? = null) {
        val clean = rawText
            .replace(Regex("```[\\s\\S]*?```"), " code block shown on screen. ")
            .replace(Regex("[`*_#>]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
            .take(500)
        if (clean.isEmpty()) {
            onDone?.invoke()
            return
        }

        val female = com.h4x.assistant.data.H4XConstants.isFemaleVoice(prefs.getVoice())
        val pitch = if (female) 1.12f else 0.90f

        android.os.Handler(android.os.Looper.getMainLooper()).post {
            val existing = offlineTts
            val speakNow: (android.speech.tts.TextToSpeech) -> Unit = { tts ->
                val uttId = "h4x_qwen_${System.currentTimeMillis()}"
                tts.setOnUtteranceProgressListener(object : android.speech.tts.UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) {}
                    override fun onDone(utteranceId: String?) {
                        if (utteranceId == uttId) onDone?.invoke()
                    }
                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) {
                        if (utteranceId == uttId) onDone?.invoke()
                    }
                    override fun onError(utteranceId: String?, errorCode: Int) {
                        if (utteranceId == uttId) onDone?.invoke()
                    }
                })
                runCatching {
                    tts.language = java.util.Locale.getDefault()
                    tts.setSpeechRate(1.05f)
                    tts.setPitch(pitch)
                    val code = tts.speak(clean, android.speech.tts.TextToSpeech.QUEUE_FLUSH, null, uttId)
                    if (code != android.speech.tts.TextToSpeech.SUCCESS) {
                        onDone?.invoke()
                    }
                }.onFailure { onDone?.invoke() }
            }

            if (existing != null && offlineTtsReady) {
                speakNow(existing)
                return@post
            }
            pendingOfflineSpeech = clean to onDone
            if (existing == null) {
                var engine: android.speech.tts.TextToSpeech? = null
                engine = android.speech.tts.TextToSpeech(appContext) { status ->
                    if (status == android.speech.tts.TextToSpeech.SUCCESS) {
                        offlineTtsReady = true
                        val latest = pendingOfflineSpeech
                        pendingOfflineSpeech = null
                        val ttsObj = engine
                        if (ttsObj != null && latest != null) {
                            speakOfflineReply(latest.first, latest.second)
                        }
                    } else {
                        val cb = pendingOfflineSpeech?.second
                        pendingOfflineSpeech = null
                        cb?.invoke()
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
