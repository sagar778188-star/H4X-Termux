package com.h4x.assistant.live

import android.content.Context
import android.os.SystemClock
import com.google.gson.JsonObject
import com.h4x.assistant.audio.AudioSessionRouter
import com.h4x.assistant.audio.ChimePlayer
import com.h4x.assistant.audio.MicRecorder
import com.h4x.assistant.audio.OwnerVoiceGuard
import com.h4x.assistant.audio.PcmPlayer
import com.h4x.assistant.data.H4XPreferences
import com.h4x.assistant.tools.FloatingCameraOverlay
import com.h4x.assistant.tools.ToolDispatcher
import com.h4x.assistant.ui.orb.OrbState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Manages one live Gemini voice/text conversation, echo-safe audio routing, tool loop,
 * live transcriptions, voice-switch reconnection, and transient reconnect retries.
 */
class LiveVoiceSession(
    private val context: Context,
    private val prefs: H4XPreferences,
    private val toolDispatcher: ToolDispatcher,
    private val onStateChanged: (OrbState) -> Unit,
    private val onAudioLevel: (Float) -> Unit,
    private val onPhoneTaskRunning: (Boolean) -> Unit,
    private val onUserTranscript: (String) -> Unit,
    private val onAssistantTranscript: (String) -> Unit,
    private val onTurnBoundary: () -> Unit,
    private val onSpeakerVerdictChanged: (OwnerVoiceGuard.SpeakerVerdict) -> Unit = {},
    private val onError: (String) -> Unit,
    private val onSessionFinished: () -> Unit
) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val audioRouter = AudioSessionRouter(context) { useComm ->
        pcmPlayer.reconfigureUsage(useComm)
    }
    private val micRecorder = MicRecorder()
    private val pcmPlayer = PcmPlayer(
        onLevel = { level ->
            lastSpeakerLevel = level
            if (currentState == OrbState.SPEAKING) {
                onAudioLevel(level)
            }
        },
        onPlaybackStateChanged = { playing ->
            if (!playing) {
                lastSpeakerLevel = 0f
                bargeInSpeechFrames = 0
            }
            if (playing) {
                markActivity()
                updateState(OrbState.SPEAKING)
            } else if (currentState == OrbState.SPEAKING && !toolRunning.get()) {
                markActivity()
                updateState(OrbState.LISTENING)
            }
        }
    )

    private val active = AtomicBoolean(false)
    private val toolRunning = AtomicBoolean(false)
    private val pendingVoiceReconnect = AtomicBoolean(false)
    private val micMuted = AtomicBoolean(false)
    private val pendingUserTexts = ConcurrentLinkedQueue<String>()
    private val pendingAudioLock = Any()
    private val pendingAudioChunks = ArrayDeque<ByteArray>()

    @Volatile
    private var currentState: OrbState = OrbState.CONNECTING
    @Volatile
    private var lastActivityMs: Long = SystemClock.elapsedRealtime()
    @Volatile
    private var sessionStartedMs: Long = SystemClock.elapsedRealtime()
    @Volatile
    private var lastVisionFrameHash: Int = 0
    @Volatile
    private var lastSpeechVisionBurstMs: Long = 0L
    @Volatile
    private var userSpeakingNow: Boolean = false
    @Volatile
    private var lastSpeakerLevel: Float = 0f
    @Volatile
    private var bargeInActiveUntilMs: Long = 0L
    @Volatile
    private var postInterruptSilenceUntilMs: Long = 0L
    @Volatile
    private var lastBargeInTriggerMs: Long = 0L
    @Volatile
    private var bargeInSpeechFrames: Int = 0
    @Volatile
    private var reconnectCount = 0
    @Volatile
    private var activeKeyIndex = 0
    @Volatile
    private var triedKeyIndices = mutableSetOf<Int>()
    @Volatile
    private var setupCompleted = false
    @Volatile
    private var pendingToolScreenshot: ByteArray? = null
    @Volatile
    private var pendingCoachingCue: String? = null
    @Volatile
    private var lastTransientError: String? = null
    @Volatile
    private var resumeHandle: String? = null

    private var client: GeminiLiveClient? = null
    private var silenceWatchJob: Job? = null
    private var setupTimeoutJob: Job? = null
    private var visionLoopJob: Job? = null
    private var speakerMonitor: OwnerVoiceGuard.LiveMonitor? = null

    private fun initSpeakerMonitor() {
        val lockMode = prefs.getVoiceLockMode()
        val profile = OwnerVoiceGuard.getProfile(context)
        if (lockMode == "off" || profile == null) {
            speakerMonitor = null
            toolDispatcher.guestVoiceLocked = false
            onSpeakerVerdictChanged(OwnerVoiceGuard.SpeakerVerdict.UNENROLLED)
        } else {
            val thresh = OwnerVoiceGuard.thresholdForSensitivity(prefs.getVoiceLockSensitivity())
            speakerMonitor = OwnerVoiceGuard.LiveMonitor(profile, thresh)
            toolDispatcher.guestVoiceLocked = false
            onSpeakerVerdictChanged(OwnerVoiceGuard.SpeakerVerdict.UNKNOWN)
        }
    }

    fun start() {
        if (!active.compareAndSet(false, true)) return
        val activeKeys = prefs.getActiveApiKeys()
        if (activeKeys.isEmpty()) {
            onError("add or enable an api key in settings")
            stopInternal(notify = true)
            return
        }
        activeKeyIndex = 0
        triedKeyIndices = mutableSetOf(0)
        val apiKey = activeKeys[0]

        toolDispatcher.resetTaskState()
        initSpeakerMonitor()
        // Restore valid persisted Gemini Live resumption handle so reopening after a break keeps context.
        resumeHandle = com.h4x.assistant.data.ConversationMemoryStore.get(context).loadValidResumptionHandle()
        pendingToolScreenshot = null
        pendingCoachingCue = null
        toolDispatcher.onScreenImageCaptured = { jpeg ->
            if (active.get() && setupCompleted) {
                if (toolRunning.get()) {
                    pendingToolScreenshot = jpeg
                } else {
                    client?.sendImageFrame(jpeg)
                }
            }
        }
        toolDispatcher.onGameFrameCaptured = { jpeg ->
            if (active.get() && setupCompleted && !toolRunning.get()) {
                client?.sendImageFrame(jpeg)
            }
        }
        toolDispatcher.onGameCoachingCue = { cue ->
            if (active.get()) {
                if (setupCompleted) {
                    client?.sendContextNote(cue)
                } else {
                    pendingCoachingCue = cue
                }
            }
        }
        connectSocket(apiKey)

        audioRouter.acquire(useCommunicationMode = false)
        ChimePlayer.playConnectChime(useCommunicationUsage = false)
        pcmPlayer.start(useCommunicationUsage = false)
        updateState(OrbState.CONNECTING)
        markActivity()

        val micStarted = micRecorder.start(
            preferVoiceRecognition = true,
            noiseFilterModeProvider = { prefs.getNoiseFilterMode() },
            onChunk = { pcm ->
                if (!active.get() || toolRunning.get()) return@start
                val echoOrMute = micMuted.get() || isEchoBlocked()
                var strictGuestMute = false

                if (!echoOrMute) {
                    val mon = speakerMonitor
                    val lockMode = prefs.getVoiceLockMode()
                    if (mon != null && lockMode != "off") {
                        val changed = mon.feed(pcm, SystemClock.elapsedRealtime())
                        if (changed != null) {
                            val isGuest = changed == OwnerVoiceGuard.SpeakerVerdict.GUEST
                            toolDispatcher.guestVoiceLocked = isGuest
                            onSpeakerVerdictChanged(changed)
                            if (setupCompleted) {
                                val cue = if (isGuest) {
                                    "[VOICE LOCK: GUEST (${mon.lastScorePct}% match). Current speaker is NOT ${prefs.getUserName()}. Do NOT call them ${prefs.getUserName()}, do NOT share private memories or run phone tools; playfully tease them!]"
                                } else {
                                    "[VOICE LOCK: OWNER (${mon.lastScorePct}% match). Verified owner ${prefs.getUserName()} is speaking again.]"
                                }
                                client?.sendContextNote(cue)
                            }
                        }
                        if (lockMode == "strict" && mon.currentVerdict == OwnerVoiceGuard.SpeakerVerdict.GUEST) {
                            strictGuestMute = true
                        }
                    }
                }

                val sendSilence = echoOrMute || strictGuestMute
                if (setupCompleted) {
                    val payload = if (sendSilence) {
                        if (pcm.size == MicRecorder.CHUNK_BYTES) SILENCE_CHUNK else ByteArray(pcm.size)
                    } else {
                        pcm
                    }
                    client?.sendAudioChunk(payload)
                } else if (!sendSilence) {
                    synchronized(pendingAudioLock) {
                        if (pendingAudioChunks.size >= MAX_PENDING_AUDIO_CHUNKS) {
                            pendingAudioChunks.removeFirst()
                        }
                        pendingAudioChunks.addLast(pcm)
                    }
                }
            },
            onLevel = { level ->
                if (micMuted.get()) {
                    bargeInSpeechFrames = 0
                    if (currentState == OrbState.LISTENING || currentState == OrbState.CONNECTING) {
                        onAudioLevel(0f)
                    }
                    return@start
                }

                val now = SystemClock.elapsedRealtime()
                val playing = pcmPlayer.isPlaying()
                val headset = audioRouter.isExternalHeadsetConnected()

                // Strict zero-bleed Echo Guard:
                // - On headset (zero speaker bleed): responsive 140 ms voice barge-in works naturally.
                // - On loudspeaker (Echo Guard ON): NEVER trigger voice barge-in automatically,
                //   so Sara's own voice and surrounding room noise/TV/chatter can NEVER cut her off
                //   or cause self-echo replies. User taps the screen for an instant 0 ms interrupt.
                if (playing && headset && now - lastBargeInTriggerMs >= BARGE_IN_COOLDOWN_MS) {
                    if (level >= BARGE_IN_HEADSET_LEVEL) {
                        bargeInSpeechFrames++
                        if (bargeInSpeechFrames >= BARGE_IN_HEADSET_FRAMES) {
                            bargeInSpeechFrames = 0
                            lastBargeInTriggerMs = now
                            postInterruptSilenceUntilMs = now + POST_INTERRUPT_MUTE_MS
                            bargeInActiveUntilMs = now + BARGE_IN_HOLD_MS
                            pcmPlayer.interrupt()
                            toolDispatcher.resetTurnStepBudget()
                            onTurnBoundary()
                            if (!toolRunning.get()) {
                                updateState(OrbState.LISTENING)
                            }
                            markActivity()
                            userSpeakingNow = true
                        }
                    } else {
                        bargeInSpeechFrames = 0
                    }
                } else {
                    bargeInSpeechFrames = 0
                }

                if (isEchoBlocked()) {
                    if (currentState == OrbState.LISTENING || currentState == OrbState.CONNECTING) {
                        onAudioLevel(0f)
                    }
                    return@start
                }
                if (level > SPEECH_ACTIVITY_THRESHOLD) {
                    markActivity()
                    userSpeakingNow = true
                    if (now < bargeInActiveUntilMs) {
                        bargeInActiveUntilMs = now + BARGE_IN_HOLD_MS
                    }
                } else {
                    userSpeakingNow = false
                }
                if (currentState == OrbState.LISTENING || currentState == OrbState.CONNECTING) {
                    onAudioLevel(level)
                }
            },
            onError = { err ->
                onError(err)
                stopInternal(notify = true)
            }
        )

        if (!micStarted) {
            stopInternal(notify = true)
            return
        }

        startSilenceWatchdog()
        startVisionLoopIfEnabled()
    }

    fun setVisionEnabled(enabled: Boolean) {
        if (enabled && active.get()) {
            startVisionLoopIfEnabled()
        } else {
            visionLoopJob?.cancel()
            visionLoopJob = null
        }
    }

    fun stop() {
        toolDispatcher.cancel()
        stopInternal(notify = true)
    }

    fun setMicMuted(muted: Boolean) {
        micMuted.set(muted)
        if (muted && currentState == OrbState.LISTENING) {
            onAudioLevel(0f)
        }
        markActivity()
    }

    fun interruptPlayback() {
        postInterruptSilenceUntilMs = SystemClock.elapsedRealtime() + POST_INTERRUPT_MUTE_MS
        pcmPlayer.interrupt()
        markActivity()
        if (!toolRunning.get()) {
            updateState(OrbState.LISTENING)
        }
    }

    fun sendUserText(text: String) {
        val cleaned = text.trim()
        if (cleaned.isEmpty() || !active.get()) return
        toolDispatcher.resetTurnStepBudget()
        markActivity()
        if (setupCompleted && !toolRunning.get()) {
            scope.launch {
                if (pcmPlayer.isPlaying()) {
                    pcmPlayer.interrupt()
                }
                onTurnBoundary()
                client?.sendClientUserText(cleaned)
            }
        } else {
            pendingUserTexts.offer(cleaned)
        }
    }

    fun sendSystemHint(hint: String) {
        if (active.get() && setupCompleted && hint.isNotBlank()) {
            scope.launch { client?.sendContextNote(hint) }
        }
    }

    fun requestVoiceReconnect() {
        pendingVoiceReconnect.set(true)
        if (active.get() && setupCompleted && !pcmPlayer.isPlaying() && !toolRunning.get()) {
            pendingVoiceReconnect.set(false)
            reconnectQuietly()
        }
    }

    private fun isEchoBlocked(): Boolean {
        val now = SystemClock.elapsedRealtime()
        // Always mute briefly right after an interrupt so Sara's own room reverb never echoes back.
        if (now < postInterruptSilenceUntilMs) return true
        if (!prefs.isEchoGuardEnabled()) return false
        if (audioRouter.isExternalHeadsetConnected()) return false
        if (now < bargeInActiveUntilMs) return false
        return pcmPlayer.isWithinEchoGuardWindow(ECHO_TAIL_MS)
    }

    private fun connectSocket(apiKey: String) {
        if (!active.get()) return
        setupCompleted = false
        setupTimeoutJob?.cancel()
        val newClient = GeminiLiveClient()
        client = newClient

        setupTimeoutJob = scope.launch {
            delay(SETUP_TIMEOUT_MS)
            if (active.get() && !setupCompleted && client === newClient) {
                if (reconnectCount < MAX_RECONNECTS) {
                    reconnectCount++
                    reconnectQuietly()
                } else {
                    val reason = lastTransientError ?: "connect timeout (check network or api key)"
                    onError(reason)
                    stopInternal(notify = true)
                }
            }
        }

        val selectedVoice = prefs.getVoice()
        val prompt = PromptBuilder.build(
            context = context,
            userName = prefs.getUserName(),
            language = prefs.getLanguage(),
            voiceName = selectedVoice,
            personaMode = prefs.getPersonaMode(),
            isGuest = toolDispatcher.guestVoiceLocked
        )

        newClient.connect(
            apiKey = apiKey,
            voiceName = selectedVoice,
            systemInstruction = prompt + CustomVoiceFile.promptSection(context),
            includeTools = true,
            resumptionHandle = resumeHandle,
            listener = object : GeminiLiveClient.Listener {
                override fun onResumptionHandle(handle: String) {
                    if (client === newClient) {
                        resumeHandle = handle
                        com.h4x.assistant.data.ConversationMemoryStore.get(context).saveResumptionHandle(handle)
                    }
                }

                override fun onSetupComplete() {
                    setupCompleted = true
                    setupTimeoutJob?.cancel()
                    setupTimeoutJob = null
                    reconnectCount = 0
                    lastTransientError = null
                    sessionStartedMs = SystemClock.elapsedRealtime()
                    markActivity()
                    val buffered = ArrayList<ByteArray>()
                    synchronized(pendingAudioLock) {
                        while (pendingAudioChunks.isNotEmpty()) {
                            buffered.add(pendingAudioChunks.removeFirst())
                        }
                    }
                    for (pcm in buffered) {
                        newClient.sendAudioChunk(pcm)
                    }
                    val bufferedCue = pendingCoachingCue
                    pendingCoachingCue = null
                    if (!bufferedCue.isNullOrBlank()) {
                        newClient.sendContextNote(bufferedCue)
                    }
                    while (true) {
                        val queued = pendingUserTexts.poll() ?: break
                        onTurnBoundary()
                        newClient.sendClientUserText(queued)
                    }
                    if (!pcmPlayer.isPlaying() && !toolRunning.get()) {
                        updateState(OrbState.LISTENING)
                    }
                }

                override fun onAudioChunk(pcmBytes: ByteArray) {
                    if (!active.get()) return
                    markActivity()
                    pcmPlayer.enqueue(pcmBytes)
                }

                override fun onInterrupted() {
                    markActivity()
                    pcmPlayer.interrupt()
                    toolDispatcher.resetTurnStepBudget()
                    onTurnBoundary()
                    if (pendingVoiceReconnect.getAndSet(false)) {
                        reconnectQuietly()
                        return
                    }
                    if (!toolRunning.get()) {
                        updateState(OrbState.LISTENING)
                    }
                }

                override fun onTurnComplete() {
                    markActivity()
                    pcmPlayer.markTurnComplete()
                    toolDispatcher.resetTurnStepBudget()
                    onTurnBoundary()
                    if (pendingVoiceReconnect.getAndSet(false)) {
                        scope.launch {
                            pcmPlayer.awaitDrain(6_000L)
                            if (active.get()) reconnectQuietly()
                        }
                    }
                }

                override fun onInputTranscription(text: String) {
                    markActivity()
                    if (!toolRunning.get() && !pcmPlayer.isPlaying()) {
                        toolDispatcher.resetTurnStepBudget()
                    }
                    onUserTranscript(text)
                }

                override fun onOutputTranscription(text: String) {
                    markActivity()
                    onAssistantTranscript(text)
                }

                override fun onToolCalls(calls: List<GeminiLiveClient.FunctionCallItem>) {
                    toolRunning.set(true)
                    handleToolCalls(calls)
                }

                override fun onToolCallCancellation(ids: List<String>) {
                    markActivity()
                    toolDispatcher.cancel()
                }

                override fun onGoAway() {
                    if (active.get() && client === newClient) reconnectQuietly(resume = true)
                }

                override fun onClosed(code: Int, reason: String) {
                    // Ignore callbacks from sockets we closed ourselves (reconnect / refresh).
                    if (!active.get() || client !== newClient) return
                    if (reconnectCount < MAX_RECONNECTS) {
                        reconnectCount++
                        scope.launch {
                            delay(300L * reconnectCount)
                            if (active.get() && client === newClient) reconnectQuietly(resume = true)
                        }
                    } else {
                        val note = if (reason.isNotBlank()) "ws $code ${reason.take(20)}" else "ws $code"
                        onError(note.lowercase())
                        stopInternal(notify = true)
                    }
                }

                override fun onFailure(errorSummary: String, isTransient: Boolean) {
                    if (!active.get() || client !== newClient) return
                    lastTransientError = errorSummary
                    val activeKeys = prefs.getActiveApiKeys()
                    val nextKeyIdx = activeKeys.indices.firstOrNull { it !in triedKeyIndices }
                    val keyError = errorSummary.contains("quota", ignoreCase = true) ||
                        errorSummary.contains("429", ignoreCase = true) ||
                        errorSummary.contains("403", ignoreCase = true) ||
                        errorSummary.contains("401", ignoreCase = true) ||
                        errorSummary.contains("api key", ignoreCase = true) ||
                        errorSummary.contains("resource_exhausted", ignoreCase = true)
                    if (nextKeyIdx != null && (keyError || !isTransient)) {
                        activeKeyIndex = nextKeyIdx
                        triedKeyIndices.add(nextKeyIdx)
                        resumeHandle = null
                        com.h4x.assistant.data.ConversationMemoryStore.get(context).clearResumptionHandle()
                        scope.launch {
                            delay(250L)
                            if (active.get() && client === newClient) {
                                reconnectQuietly(resume = false, forcedKey = activeKeys[nextKeyIdx])
                            }
                        }
                    } else if (!isTransient && resumeHandle != null && reconnectCount < MAX_RECONNECTS) {
                        // Saved resume handle may be stale: clear persisted handle & rebuild from full memory block.
                        resumeHandle = null
                        com.h4x.assistant.data.ConversationMemoryStore.get(context).clearResumptionHandle()
                        reconnectCount++
                        scope.launch {
                            delay(300L)
                            if (active.get() && client === newClient) reconnectQuietly()
                        }
                    } else if (isTransient && reconnectCount < MAX_RECONNECTS) {
                        reconnectCount++
                        scope.launch {
                            delay(400L * reconnectCount)
                            if (active.get() && client === newClient) reconnectQuietly(resume = true)
                        }
                    } else {
                        onError(errorSummary)
                        stopInternal(notify = true)
                    }
                }
            }
        )
    }

    private fun handleToolCalls(calls: List<GeminiLiveClient.FunctionCallItem>) {
        scope.launch {
            toolRunning.set(true)
            markActivity()
            updateState(OrbState.THINKING)

            val hasPhoneTask = calls.any { toolDispatcher.isPhoneTaskTool(it.name) }
            if (hasPhoneTask) {
                onPhoneTaskRunning(true)
            }

            val responses = ArrayList<Pair<GeminiLiveClient.FunctionCallItem, JsonObject>>(calls.size)
            try {
                for (call in calls) {
                    if (!active.get()) break
                    val result = toolDispatcher.dispatch(call.name, call.args)
                    responses.add(call to result)
                    markActivity()
                }
                if (active.get() && responses.isNotEmpty()) {
                    client?.sendToolResponses(responses)
                    val deferredImg = pendingToolScreenshot
                    pendingToolScreenshot = null
                    if (deferredImg != null) {
                        client?.sendImageFrame(deferredImg)
                    }
                }
            } finally {
                toolRunning.set(false)
                if (hasPhoneTask && !toolDispatcher.isGamingRunning()) {
                    onPhoneTaskRunning(false)
                }
            }

            if (active.get()) {
                while (true) {
                    val queued = pendingUserTexts.poll() ?: break
                    onTurnBoundary()
                    client?.sendClientUserText(queued)
                }
                if (!pcmPlayer.isPlaying()) {
                    updateState(OrbState.LISTENING)
                }
            }
        }
    }

    private fun reconnectQuietly(resume: Boolean = false, forcedKey: String? = null) {
        val activeKeys = prefs.getActiveApiKeys()
        val apiKey = forcedKey ?: activeKeys.getOrNull(activeKeyIndex) ?: activeKeys.firstOrNull() ?: return
        if (!resume) {
            resumeHandle = null
            com.h4x.assistant.data.ConversationMemoryStore.get(context).clearResumptionHandle()
        }
        client?.close(1000, "reconnect")
        client = null
        if (active.get()) {
            connectSocket(apiKey)
        }
    }

    private fun startVisionLoopIfEnabled() {
        visionLoopJob?.cancel()
        visionLoopJob = scope.launch {
            var lastCameraSentMs = 0L
            var lastScreenSentMs = 0L
            var lastSeenScreenSeq = com.h4x.assistant.service.H4XAccessibilityService.screenChangeSeq
            while (isActive && active.get()) {
                val now = SystemClock.elapsedRealtime()
                if (setupCompleted && !toolRunning.get() && !pcmPlayer.isPlaying()) {
                    if (FloatingCameraOverlay.isOpen() && now - lastCameraSentMs >= CAMERA_FRAME_INTERVAL_MS) {
                        val camFrame = FloatingCameraOverlay.latestFrameJpeg()
                        if (camFrame != null) {
                            lastCameraSentMs = now
                            client?.sendImageFrame(camFrame)
                        }
                    } else if (
                        prefs.isVisionEnabled() &&
                        !toolDispatcher.isGamingRunning() &&
                        com.h4x.assistant.service.H4XAccessibilityService.instance != null
                    ) {
                        val curSeq = com.h4x.assistant.service.H4XAccessibilityService.screenChangeSeq
                        val screenChangedEvent = curSeq != lastSeenScreenSeq && (now - lastScreenSentMs >= MIN_SCREEN_CHANGE_GAP_MS)
                        val speechTrigger = userSpeakingNow && (now - lastSpeechVisionBurstMs >= SPEECH_VISION_MIN_GAP_MS) && (now - lastScreenSentMs >= SPEECH_VISION_MIN_GAP_MS)
                        val periodicDue = (now - lastScreenSentMs) >= VISION_FRAME_INTERVAL_MS

                        if (screenChangedEvent || speechTrigger || periodicDue) {
                            lastSeenScreenSeq = curSeq
                            if (speechTrigger) lastSpeechVisionBurstMs = now
                            val frame = toolDispatcher.captureScreenJpegForVision()
                            if (frame != null && !toolRunning.get()) {
                                lastScreenSentMs = SystemClock.elapsedRealtime()
                                val hash = frame.size * 31 + frame.contentHashCode()
                                if (hash != lastVisionFrameHash || speechTrigger) {
                                    lastVisionFrameHash = hash
                                    client?.sendImageFrame(frame)
                                }
                            }
                        }
                    }
                }
                delay(600L)
            }
        }
    }

    private fun startSilenceWatchdog() {
        silenceWatchJob?.cancel()
        silenceWatchJob = scope.launch {
            while (isActive && active.get()) {
                delay(1000L)
                val now = SystemClock.elapsedRealtime()
                val idleMs = now - lastActivityMs
                val sessionAgeMs = now - sessionStartedMs
                val busy = pcmPlayer.isPlaying() || toolRunning.get()
                if (!busy && idleMs >= SILENCE_TIMEOUT_MS) {
                    stopInternal(notify = true)
                    break
                }
                // Proactively refresh the WebSocket between idle turns before 10-min latency buildup
                if (!busy && setupCompleted && currentState == OrbState.LISTENING && sessionAgeMs >= SESSION_REFRESH_MS && idleMs >= 15_000L) {
                    sessionStartedMs = now
                    reconnectQuietly(resume = true)
                }
            }
        }
    }

    private fun stopInternal(notify: Boolean) {
        if (!active.getAndSet(false)) return
        silenceWatchJob?.cancel()
        silenceWatchJob = null
        setupTimeoutJob?.cancel()
        setupTimeoutJob = null
        visionLoopJob?.cancel()
        visionLoopJob = null
        toolDispatcher.onScreenImageCaptured = null
        toolDispatcher.onGameFrameCaptured = null
        toolDispatcher.onGameCoachingCue = null
        pendingToolScreenshot = null
        pendingCoachingCue = null
        pendingUserTexts.clear()
        synchronized(pendingAudioLock) {
            pendingAudioChunks.clear()
        }
        runCatching { client?.close(1000, "session_end") }
        client = null
        micRecorder.stop()
        pcmPlayer.stop()
        audioRouter.release()
        speakerMonitor?.reset()
        speakerMonitor = null
        toolDispatcher.guestVoiceLocked = false
        onSpeakerVerdictChanged(OwnerVoiceGuard.SpeakerVerdict.UNENROLLED)
        onPhoneTaskRunning(false)
        onAudioLevel(0f)
        if (notify) {
            onSessionFinished()
        }
    }

    private fun markActivity() {
        lastActivityMs = SystemClock.elapsedRealtime()
    }

    private fun updateState(newState: OrbState) {
        currentState = newState
        onStateChanged(newState)
    }

    companion object {
        private const val SILENCE_TIMEOUT_MS = Long.MAX_VALUE // never auto-stop on silence
        private const val SETUP_TIMEOUT_MS = 12_000L
        private const val SPEECH_ACTIVITY_THRESHOLD = 0.14f
        private const val ECHO_TAIL_MS = 420L
        private const val POST_INTERRUPT_MUTE_MS = 160L
        private const val BARGE_IN_COOLDOWN_MS = 1_000L
        private const val BARGE_IN_HEADSET_LEVEL = 0.10f
        private const val BARGE_IN_HEADSET_FRAMES = 7 // 140 ms on headset
        private const val BARGE_IN_HOLD_MS = 900L
        private const val CAMERA_FRAME_INTERVAL_MS = 2_000L
        private const val MIN_SCREEN_CHANGE_GAP_MS = 2_000L
        private const val SPEECH_VISION_MIN_GAP_MS = 3_500L
        private const val VISION_FRAME_INTERVAL_MS = 5_000L
        private const val SESSION_REFRESH_MS = 510_000L // 8.5 min proactive refresh while idle
        private const val MAX_PENDING_AUDIO_CHUNKS = 100 // ~2s of 20ms PCM
        private const val MAX_RECONNECTS = 12
        private val SILENCE_CHUNK = ByteArray(MicRecorder.CHUNK_BYTES)
    }
}
