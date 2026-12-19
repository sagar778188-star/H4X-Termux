package com.h4x.assistant.live

import android.util.Base64
import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.h4x.assistant.data.H4XConstants
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import java.net.Inet4Address
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException

/**
 * Low-latency OkHttp WebSocket client for the Gemini Live BidiGenerateContent API.
 */
class GeminiLiveClient(
    private val okHttpClient: OkHttpClient = defaultClient()
) {

    data class FunctionCallItem(val id: String, val name: String, val args: JsonObject)

    interface Listener {
        fun onSetupComplete()
        fun onAudioChunk(pcmBytes: ByteArray)
        fun onInterrupted()
        fun onTurnComplete()
        fun onInputTranscription(text: String)
        fun onOutputTranscription(text: String)
        fun onToolCalls(calls: List<FunctionCallItem>)
        fun onToolCallCancellation(ids: List<String>) {}
        fun onResumptionHandle(handle: String) {}
        fun onGoAway()
        fun onClosed(code: Int, reason: String)
        fun onFailure(errorSummary: String, isTransient: Boolean)
    }

    private val gson = Gson()
    private var webSocket: WebSocket? = null

    fun connect(
        apiKey: String,
        voiceName: String,
        systemInstruction: String,
        includeTools: Boolean,
        listener: Listener,
        resumptionHandle: String? = null
    ) {
        val url = "${H4XConstants.GEMINI_WS_ENDPOINT}?key=$apiKey"
        val request = Request.Builder().url(url).build()

        webSocket = okHttpClient.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(ws: WebSocket, response: Response) {
                val setupPayload = buildSetupPayload(voiceName, systemInstruction, includeTools, resumptionHandle)
                ws.send(gson.toJson(setupPayload))
            }

            override fun onMessage(ws: WebSocket, text: String) {
                handleJsonMessage(text, listener)
            }

            override fun onMessage(ws: WebSocket, bytes: ByteString) {
                // Gemini Live sends UTF-8 JSON inside binary WebSocket frames.
                handleJsonMessage(bytes.utf8(), listener)
            }

            override fun onClosing(ws: WebSocket, code: Int, reason: String) {
                ws.close(code, reason)
                listener.onClosed(code, reason)
            }

            override fun onClosed(ws: WebSocket, code: Int, reason: String) {
                listener.onClosed(code, reason)
            }

            override fun onFailure(ws: WebSocket, t: Throwable, response: Response?) {
                val httpCode = response?.code
                val msg = when {
                    httpCode == 400 || httpCode == 401 || httpCode == 403 -> "invalid api key (http $httpCode)"
                    httpCode != null -> "http $httpCode"
                    t is UnknownHostException -> "no internet (dns failed)"
                    t is SocketTimeoutException -> "network timeout (check mobile data/wifi)"
                    t is SSLException -> "ssl connection failed (check date/network)"
                    !t.message.isNullOrBlank() -> t.message!!.take(64).lowercase()
                    else -> "socket failed"
                }
                val isTransient = httpCode == null || httpCode >= 500 || httpCode == 429
                listener.onFailure(msg, isTransient)
            }
        })
    }

    fun sendAudioChunk(pcmBytes: ByteArray) {
        val b64 = Base64.encodeToString(pcmBytes, Base64.NO_WRAP)
        val audio = JsonObject().apply {
            addProperty("mimeType", "audio/pcm;rate=16000")
            addProperty("data", b64)
        }
        val realtimeInput = JsonObject().apply {
            add("audio", audio)
        }
        val root = JsonObject().apply {
            add("realtimeInput", realtimeInput)
        }
        webSocket?.send(gson.toJson(root))
    }

    fun sendImageFrame(jpegBytes: ByteArray) {
        if (jpegBytes.isEmpty()) return
        val b64 = Base64.encodeToString(jpegBytes, Base64.NO_WRAP)
        val video = JsonObject().apply {
            addProperty("mimeType", "image/jpeg")
            addProperty("data", b64)
        }
        val realtimeInput = JsonObject().apply {
            add("video", video)
        }
        val root = JsonObject().apply {
            add("realtimeInput", realtimeInput)
        }
        webSocket?.send(gson.toJson(root))
    }

    fun sendClientUserText(text: String) {
        val realtimeInput = JsonObject().apply {
            addProperty("text", text)
        }
        val root = JsonObject().apply {
            add("realtimeInput", realtimeInput)
        }
        webSocket?.send(gson.toJson(root))
    }

    /** Injects background system context (e.g. speaker lock or incoming call) without forcing a turn. */
    fun sendContextNote(note: String) {
        val parts = JsonArray().apply {
            add(JsonObject().apply { addProperty("text", note) })
        }
        val turn = JsonObject().apply {
            addProperty("role", "user")
            add("parts", parts)
        }
        val clientContent = JsonObject().apply {
            add("turns", JsonArray().apply { add(turn) })
            addProperty("turnComplete", false)
        }
        val root = JsonObject().apply {
            add("clientContent", clientContent)
        }
        webSocket?.send(gson.toJson(root))
    }

    fun sendToolResponses(responses: List<Pair<FunctionCallItem, JsonObject>>) {
        val list = JsonArray()
        for ((call, resultObj) in responses) {
            val item = JsonObject().apply {
                if (call.id.isNotEmpty()) addProperty("id", call.id)
                addProperty("name", call.name)
                add("response", JsonObject().apply { add("result", resultObj) })
            }
            list.add(item)
        }
        val toolResponse = JsonObject().apply {
            add("functionResponses", list)
        }
        val root = JsonObject().apply {
            add("toolResponse", toolResponse)
        }
        webSocket?.send(gson.toJson(root))
    }

    fun close(code: Int = 1000, reason: String = "done") {
        val ws = webSocket
        webSocket = null
        ws?.close(code, reason)
    }

    private fun handleJsonMessage(raw: String, listener: Listener) {
        val root = runCatching { JsonParser.parseString(raw).asJsonObject }.getOrNull() ?: return

        if (root.has("error")) {
            val errObj = runCatching { root.getAsJsonObject("error") }.getOrNull()
            val code = errObj?.get("code")?.asInt
            val msg = errObj?.get("message")?.asString.orEmpty()
            val summary = buildString {
                if (code != null) append("err $code ")
                append(msg.ifBlank { "live api error" })
            }.trim().take(64).lowercase()
            listener.onFailure(summary, isTransient = false)
            return
        }

        if (root.has("setupComplete")) {
            listener.onSetupComplete()
        }

        if (root.has("sessionResumptionUpdate")) {
            val upd = runCatching { root.getAsJsonObject("sessionResumptionUpdate") }.getOrNull()
            val handle = upd?.get("newHandle")?.takeIf { !it.isJsonNull }?.asString.orEmpty()
            val resumable = upd?.get("resumable")?.takeIf { !it.isJsonNull }?.asBoolean ?: true
            if (handle.isNotBlank() && resumable) listener.onResumptionHandle(handle)
        }

        if (root.has("goAway")) {
            listener.onGoAway()
        }

        if (root.has("toolCall")) {
            val calls = parseToolCalls(root.getAsJsonObject("toolCall"))
            if (calls.isNotEmpty()) {
                listener.onToolCalls(calls)
            }
        }

        if (root.has("toolCallCancellation")) {
            val cancelObj = runCatching { root.getAsJsonObject("toolCallCancellation") }.getOrNull()
            val arr = cancelObj?.getAsJsonArray("ids")
            if (arr != null && arr.size() > 0) {
                val ids = arr.mapNotNull { runCatching { it.asString }.getOrNull() }
                if (ids.isNotEmpty()) {
                    listener.onToolCallCancellation(ids)
                }
            }
        }

        if (root.has("serverContent")) {
            val sc = root.getAsJsonObject("serverContent")
            if (sc.has("interrupted") && sc.get("interrupted").asBoolean) {
                listener.onInterrupted()
            }
            if (sc.has("inputTranscription")) {
                val txt = sc.getAsJsonObject("inputTranscription").get("text")?.asString.orEmpty()
                if (txt.isNotBlank()) {
                    listener.onInputTranscription(txt)
                }
            }
            if (sc.has("outputTranscription")) {
                val txt = sc.getAsJsonObject("outputTranscription").get("text")?.asString.orEmpty()
                if (txt.isNotBlank()) {
                    listener.onOutputTranscription(txt)
                }
            }
            if (sc.has("modelTurn")) {
                val modelTurn = sc.getAsJsonObject("modelTurn")
                val parts = modelTurn.getAsJsonArray("parts")
                if (parts != null) {
                    for (el in parts) {
                        val partObj = el.asJsonObject
                        if (partObj.get("thought")?.asBoolean == true) continue
                        if (partObj.has("inlineData")) {
                            val inline = partObj.getAsJsonObject("inlineData")
                            val mime = inline.get("mimeType")?.asString.orEmpty()
                            val data = inline.get("data")?.asString.orEmpty()
                            if (mime.startsWith("audio/pcm") && data.isNotEmpty()) {
                                val decoded = Base64.decode(data, Base64.DEFAULT)
                                listener.onAudioChunk(decoded)
                            }
                        }
                    }
                }
            }
            if (sc.has("turnComplete") && sc.get("turnComplete").asBoolean) {
                listener.onTurnComplete()
            }
        }
    }

    private fun parseToolCalls(toolCall: JsonObject): List<FunctionCallItem> {
        val arr = toolCall.getAsJsonArray("functionCalls") ?: return emptyList()
        val result = ArrayList<FunctionCallItem>(arr.size())
        for (el in arr) {
            val obj = el.asJsonObject
            val id = obj.get("id")?.asString.orEmpty()
            val name = obj.get("name")?.asString.orEmpty()
            val args = obj.getAsJsonObject("args") ?: JsonObject()
            if (name.isNotEmpty()) {
                result.add(FunctionCallItem(id, name, args))
            }
        }
        return result
    }

    private fun buildSetupPayload(
        voiceName: String,
        systemInstructionText: String,
        includeTools: Boolean,
        resumptionHandle: String? = null
    ): JsonObject {
        val prebuilt = JsonObject().apply { addProperty("voiceName", voiceName) }
        val voiceConfig = JsonObject().apply { add("prebuiltVoiceConfig", prebuilt) }
        val speechConfig = JsonObject().apply { add("voiceConfig", voiceConfig) }
        val modalities = JsonArray().apply { add("AUDIO") }
        val generationConfig = JsonObject().apply {
            add("responseModalities", modalities)
            add("speechConfig", speechConfig)
        }

        val setup = JsonObject().apply {
            addProperty("model", H4XConstants.GEMINI_MODEL)
            add("generationConfig", generationConfig)
            if (systemInstructionText.isNotBlank()) {
                val sysParts = JsonArray().apply {
                    add(JsonObject().apply { addProperty("text", systemInstructionText) })
                }
                add("systemInstruction", JsonObject().apply { add("parts", sysParts) })
            }
            val vad = JsonObject().apply {
                addProperty("disabled", false)
                addProperty("startOfSpeechSensitivity", "START_SENSITIVITY_HIGH")
                addProperty("endOfSpeechSensitivity", "END_SENSITIVITY_HIGH")
                addProperty("prefixPaddingMs", 40)
                addProperty("silenceDurationMs", 550)
            }
            add("realtimeInputConfig", JsonObject().apply {
                add("automaticActivityDetection", vad)
            })
            add("sessionResumption", JsonObject().apply {
                if (!resumptionHandle.isNullOrBlank()) addProperty("handle", resumptionHandle)
            })
            add("inputAudioTranscription", JsonObject())
            add("outputAudioTranscription", JsonObject())
            add("contextWindowCompression", JsonObject().apply {
                addProperty("triggerTokens", 64000)
                add("slidingWindow", JsonObject().apply {
                    addProperty("targetTokens", 32000)
                })
            })
            if (includeTools) {
                val toolEntry = JsonObject().apply {
                    add("functionDeclarations", ToolDeclarations.buildFunctionDeclarations())
                }
                add("tools", JsonArray().apply { add(toolEntry) })
            }
        }

        return JsonObject().apply { add("setup", setup) }
    }

    companion object {
        private val ipv4FirstDns = object : Dns {
            override fun lookup(hostname: String): List<InetAddress> {
                return Dns.SYSTEM.lookup(hostname).sortedBy { it !is Inet4Address }
            }
        }

        private val sharedHttpClient: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .dns(ipv4FirstDns)
                .connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(0, TimeUnit.MILLISECONDS)
                .writeTimeout(15, TimeUnit.SECONDS)
                .pingInterval(20, TimeUnit.SECONDS)
                .retryOnConnectionFailure(true)
                .build()
        }

        fun defaultClient(): OkHttpClient = sharedHttpClient

        suspend fun testConnection(apiKey: String): Boolean {
            return testConnectionDetailed(apiKey).first
        }

        suspend fun testConnectionDetailed(apiKey: String): Pair<Boolean, String> {
            val trimmed = apiKey.trim()
            if (trimmed.isEmpty()) return false to "empty key"
            val result = CompletableDeferred<Pair<Boolean, String>>()
            val client = GeminiLiveClient()
            client.connect(
                apiKey = trimmed,
                voiceName = H4XConstants.DEFAULT_VOICE,
                systemInstruction = "",
                includeTools = false,
                listener = object : Listener {
                    override fun onSetupComplete() {
                        result.complete(true to "ok")
                    }
                    override fun onAudioChunk(pcmBytes: ByteArray) {}
                    override fun onInterrupted() {}
                    override fun onTurnComplete() {}
                    override fun onInputTranscription(text: String) {}
                    override fun onOutputTranscription(text: String) {}
                    override fun onToolCalls(calls: List<FunctionCallItem>) {}
                    override fun onGoAway() {}
                    override fun onClosed(code: Int, reason: String) {
                        val note = if (reason.isNotBlank()) "ws $code ${reason.take(28)}" else "ws $code"
                        result.complete(false to note.lowercase())
                    }
                    override fun onFailure(errorSummary: String, isTransient: Boolean) {
                        result.complete(false to errorSummary)
                    }
                }
            )
            val outcome = withTimeoutOrNull(14_000L) { result.await() } ?: (false to "timeout")
            client.close()
            return outcome
        }
    }
}
