package com.h4x.assistant.live

import android.content.Context
import com.h4x.assistant.audio.AudioSessionRouter
import com.h4x.assistant.audio.PcmPlayer
import com.h4x.assistant.data.H4XPreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Previews a chosen voice by opening a short Gemini Live session and streaming a single sample line.
 */
class VoicePreviewPlayer(
    private val context: Context,
    private val prefs: H4XPreferences
) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var currentClient: GeminiLiveClient? = null
    private var currentPlayer: PcmPlayer? = null
    private var currentRouter: AudioSessionRouter? = null
    private var timeoutJob: Job? = null

    fun playPreview(
        voiceName: String,
        onState: (playingVoice: String?) -> Unit,
        onError: (String) -> Unit
    ) {
        stop()
        prefs.setVoice(voiceName)

        val apiKey = prefs.getApiKey()
        if (apiKey.isNullOrBlank()) {
            onError("add your api key in settings")
            onState(null)
            return
        }

        onState(voiceName)
        val router = AudioSessionRouter(context)
        router.acquire(useCommunicationMode = false)
        val player = PcmPlayer(onLevel = {}, onPlaybackStateChanged = {}).also { it.start(useCommunicationUsage = false) }
        val client = GeminiLiveClient()

        currentRouter = router
        currentPlayer = player
        currentClient = client

        timeoutJob = scope.launch {
            delay(16_000L)
            stop()
            onState(null)
        }

        val gender = com.h4x.assistant.data.H4XConstants.voiceGenderLabel(voiceName)
        client.connect(
            apiKey = apiKey,
            voiceName = voiceName,
            systemInstruction = "You are Sara. Speak concisely and naturally in a clear $gender voice.",
            includeTools = false,
            listener = object : GeminiLiveClient.Listener {
                override fun onSetupComplete() {
                    client.sendClientUserText("Say only: Hey, I am Sara in my $gender voice.")
                }

                override fun onAudioChunk(pcmBytes: ByteArray) {
                    player.enqueue(pcmBytes)
                }

                override fun onInterrupted() {
                    player.interrupt()
                }

                override fun onTurnComplete() {
                    player.markTurnComplete()
                    scope.launch {
                        player.awaitDrain(6_000L)
                        stop()
                        onState(null)
                    }
                }

                override fun onInputTranscription(text: String) {}
                override fun onOutputTranscription(text: String) {}
                override fun onToolCalls(calls: List<GeminiLiveClient.FunctionCallItem>) {}
                override fun onGoAway() {}

                override fun onClosed(code: Int, reason: String) {
                    stop()
                    onState(null)
                }

                override fun onFailure(errorSummary: String, isTransient: Boolean) {
                    stop()
                    onError(errorSummary)
                    onState(null)
                }
            }
        )
    }

    fun stop() {
        timeoutJob?.cancel()
        timeoutJob = null
        runCatching { currentClient?.close(1000, "preview_done") }
        currentClient = null
        runCatching { currentPlayer?.stop() }
        currentPlayer = null
        runCatching { currentRouter?.release() }
        currentRouter = null
    }
}
