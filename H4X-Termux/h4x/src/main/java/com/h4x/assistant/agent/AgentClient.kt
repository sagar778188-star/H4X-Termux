package com.h4x.assistant.agent

import android.content.Context
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.h4x.assistant.auth.AccountStore
import com.h4x.assistant.auth.GoogleAuth
import com.h4x.assistant.data.H4XConstants
import com.h4x.assistant.data.H4XPreferences
import com.h4x.assistant.tools.LocalQwenClient
import com.h4x.assistant.tools.TermuxBridge
import java.io.File
import okhttp3.Call
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.util.concurrent.TimeUnit

object AgentProviders {
    const val GEMINI = "gemini"
    const val DEEPSEEK = "deepseek"
    const val OPENAI = "openai"
    const val ANTHROPIC = "anthropic"
    const val QWEN_LOCAL = "qwen_local"

    val all = listOf(GEMINI, DEEPSEEK, QWEN_LOCAL, OPENAI, ANTHROPIC)

    fun label(provider: String): String = when (provider) {
        GEMINI -> "gemini"
        DEEPSEEK -> "deepseek"
        QWEN_LOCAL -> "qwen offline"
        OPENAI -> "codex / openai"
        ANTHROPIC -> "claude"
        else -> provider
    }

    fun defaultModel(provider: String): String = when (provider) {
        GEMINI -> H4XConstants.GEMINI_REST_MODEL
        DEEPSEEK -> "deepseek-chat"
        QWEN_LOCAL -> "qwen2.5-coder-1.5b-instruct-q5_0.gguf"
        OPENAI -> "gpt-4.1"
        ANTHROPIC -> "claude-sonnet-5-5"
        else -> ""
    }

    /** Maps a spoken or typed agent name to a provider id. */
    fun resolve(name: String?, fallback: String): String {
        val n = name.orEmpty().lowercase()
        return when {
            n.contains("deepseek") || n.contains("deep seek") -> DEEPSEEK
            n.contains("qwen") || n.contains("local") || n.contains("offline") || n.contains("queen") -> QWEN_LOCAL
            n.contains("codex") || n.contains("openai") || n.contains("gpt") -> OPENAI
            n.contains("claude") || n.contains("anthropic") -> ANTHROPIC
            n.contains("gemini") || n.contains("antigravity") || n.contains("google") -> GEMINI
            else -> fallback
        }
    }
}

/**
 * Streams code from a model straight over HTTPS (no Termux, no CLI).
 * Gemini uses the signed-in Google account when available and falls back to the API key.
 */
class AgentClient(context: Context, private val prefs: H4XPreferences) {

    private val appContext = context.applicationContext

    @Volatile
    private var call: Call? = null

    @Volatile
    private var cancelled = false

    fun cancel() {
        cancelled = true
        runCatching { call?.cancel() }
    }

    /** Blocking. Calls [onDelta] with each new piece of text. Returns the full text or a failure. */
    fun generate(provider: String, task: String, onDelta: (String) -> Unit): Result<String> {
        cancelled = false
        val out = StringBuilder()
        val sink: (String) -> Unit = { piece ->
            if (piece.isNotEmpty()) {
                out.append(piece)
                onDelta(piece)
            }
        }
        return try {
            when {
                provider == AgentProviders.GEMINI -> runGemini(task, sink)
                provider == AgentProviders.DEEPSEEK -> runOpenAiCompatible(
                    provider = AgentProviders.DEEPSEEK,
                    endpoint = "https://api.deepseek.com/chat/completions",
                    missingKeyMsg = "add the deepseek api key in accounts",
                    task = task,
                    sink = sink
                )
                provider == AgentProviders.QWEN_LOCAL || prefs.getAiEngineMode() == "qwen_offline" ->
                    runLocalQwen(task, sink)
                provider == AgentProviders.OPENAI -> runOpenAiCompatible(
                    provider = AgentProviders.OPENAI,
                    endpoint = "https://api.openai.com/v1/chat/completions",
                    missingKeyMsg = "add the openai api key in accounts",
                    task = task,
                    sink = sink
                )
                provider == AgentProviders.ANTHROPIC -> runAnthropic(task, sink)
                else -> runGemini(task, sink)
            }
            if (cancelled) Result.failure(IllegalStateException("stopped"))
            else if (out.isBlank()) Result.failure(IllegalStateException("empty reply"))
            else Result.success(out.toString())
        } catch (t: Throwable) {
            if (cancelled) Result.failure(IllegalStateException("stopped"))
            else Result.failure(t)
        }
    }

    private fun runLocalQwen(task: String, sink: (String) -> Unit) {
        val res = LocalQwenClient(appContext, prefs).streamChatCompletion(SYSTEM_PROMPT, task, sink)
        if (res.isFailure) {
            throw res.exceptionOrNull() ?: IllegalStateException("local qwen error")
        }
    }

    // ---------------- Gemini ----------------
    private fun runGemini(task: String, sink: (String) -> Unit) {
        val model = prefs.getAgentModel(AgentProviders.GEMINI) ?: AgentProviders.defaultModel(AgentProviders.GEMINI)
        val activeKeys = prefs.getActiveApiKeys()
        val account = AccountStore.get(appContext).active()
        val bearer = account?.let { GoogleAuth.freshAccessToken(appContext, it) }

        val body = JsonObject().apply {
            add("systemInstruction", textContent(null, SYSTEM_PROMPT))
            add("contents", JsonArray().apply { add(textContent("user", task)) })
        }.toString().toRequestBody(JSON)

        val base = "${H4XConstants.GEMINI_REST_BASE}/$model:streamGenerateContent?alt=sse"
        var lastError: String? = null

        for (apiKey in activeKeys) {
            val req = Request.Builder().url("$base&key=$apiKey").post(body).build()
            val err = stream(req, sink) { data -> geminiText(data) }
            if (err == null) return
            lastError = err
        }
        if (bearer != null) {
            val req = Request.Builder().url(base)
                .header("Authorization", "Bearer $bearer")
                .post(body).build()
            val ok = stream(req, sink) { data -> geminiText(data) }
            if (ok == null) return
            lastError = ok
        }
        val cliCreds = File("/data/data/com.termux/files/home/.gemini/oauth_creds.json")
        if (cliCreds.exists()) {
            val escaped = "$SYSTEM_PROMPT\n\nTask: $task".replace("'", "'\\''")
            val res = TermuxBridge(appContext).runCommand(
                command = "gemini -p '$escaped'",
                background = true,
                silent = true
            )
            val out = res.get("stdout")?.asString?.trim().orEmpty()
            if (res.get("ok")?.asBoolean == true && out.isNotEmpty()) {
                sink(out)
                return
            }
            val stderr = res.get("stderr")?.asString?.trim().orEmpty()
            if (stderr.isNotEmpty()) lastError = stderr.take(80)
        }
        throw IllegalStateException(lastError ?: "sign in with Google, Gemini CLI, or add the Gemini api key")
    }

    private fun geminiText(data: String): String {
        val root = runCatching { JsonParser.parseString(data).asJsonObject }.getOrNull() ?: return ""
        val parts = root.getAsJsonArray("candidates")?.firstOrNull()?.asJsonObject
            ?.getAsJsonObject("content")?.getAsJsonArray("parts") ?: return ""
        val sb = StringBuilder()
        for (p in parts) {
            val t = p.asJsonObject.get("text")
            if (t != null && !t.isJsonNull) sb.append(t.asString)
        }
        return sb.toString()
    }

    // ---------------- OpenAI / Codex / DeepSeek ----------------
    private fun runOpenAiCompatible(
        provider: String,
        endpoint: String,
        missingKeyMsg: String,
        task: String,
        sink: (String) -> Unit
    ) {
        val key = prefs.getAgentKey(provider)
            ?: throw IllegalStateException(missingKeyMsg)
        val model = prefs.getAgentModel(provider) ?: AgentProviders.defaultModel(provider)
        val msgs = JsonArray().apply {
            add(JsonObject().apply { addProperty("role", "system"); addProperty("content", SYSTEM_PROMPT) })
            add(JsonObject().apply { addProperty("role", "user"); addProperty("content", task) })
        }
        val body = JsonObject().apply {
            addProperty("model", model)
            addProperty("stream", true)
            add("messages", msgs)
        }.toString().toRequestBody(JSON)
        val req = Request.Builder().url(endpoint)
            .header("Authorization", "Bearer $key")
            .post(body).build()
        val err = stream(req, sink) { data ->
            if (data == "[DONE]") "" else {
                val root = runCatching { JsonParser.parseString(data).asJsonObject }.getOrNull()
                val delta = root?.getAsJsonArray("choices")?.firstOrNull()?.asJsonObject?.getAsJsonObject("delta")
                val c = delta?.get("content")
                if (c != null && !c.isJsonNull) c.asString else ""
            }
        }
        if (err != null) throw IllegalStateException(err)
    }

    // ---------------- Anthropic / Claude ----------------
    private fun runAnthropic(task: String, sink: (String) -> Unit) {
        val key = prefs.getAgentKey(AgentProviders.ANTHROPIC)
            ?: throw IllegalStateException("add the claude api key in accounts")
        val model = prefs.getAgentModel(AgentProviders.ANTHROPIC) ?: AgentProviders.defaultModel(AgentProviders.ANTHROPIC)
        val msgs = JsonArray().apply {
            add(JsonObject().apply { addProperty("role", "user"); addProperty("content", task) })
        }
        val body = JsonObject().apply {
            addProperty("model", model)
            addProperty("max_tokens", 8000)
            addProperty("stream", true)
            addProperty("system", SYSTEM_PROMPT)
            add("messages", msgs)
        }.toString().toRequestBody(JSON)
        val req = Request.Builder().url("https://api.anthropic.com/v1/messages")
            .header("x-api-key", key)
            .header("anthropic-version", "2023-06-01")
            .post(body).build()
        val err = stream(req, sink) { data ->
            val root = runCatching { JsonParser.parseString(data).asJsonObject }.getOrNull()
            if (root?.get("type")?.asString == "content_block_delta") {
                val t = root?.getAsJsonObject("delta")?.get("text")
                if (t != null && !t.isJsonNull) t.asString else ""
            } else ""
        }
        if (err != null) throw IllegalStateException(err)
    }

    // ---------------- shared SSE reader ----------------
    /** Returns null on success, or a short error string. */
    private fun stream(req: Request, sink: (String) -> Unit, extract: (String) -> String): String? {
        val c = http.newCall(req)
        call = c
        var resp: Response? = null
        return try {
            resp = c.execute()
            if (!resp.isSuccessful) {
                val txt = resp.body?.string().orEmpty()
                val msg = runCatching {
                    JsonParser.parseString(txt).asJsonObject.getAsJsonObject("error")?.get("message")?.asString
                }.getOrNull()
                return "http ${resp.code} ${(msg ?: txt).take(80)}".trim()
            }
            val source = resp.body?.source() ?: return "empty response"
            while (!cancelled) {
                val line = source.readUtf8Line() ?: break
                if (!line.startsWith("data:")) continue
                val data = line.removePrefix("data:").trim()
                if (data.isEmpty()) continue
                sink(extract(data))
            }
            null
        } catch (t: Throwable) {
            if (cancelled) null else (t.message ?: "network error").take(80)
        } finally {
            runCatching { resp?.close() }
        }
    }

    private fun textContent(role: String?, text: String): JsonObject {
        return JsonObject().apply {
            if (role != null) addProperty("role", role)
            add("parts", JsonArray().apply { add(JsonObject().apply { addProperty("text", text) }) })
        }
    }

    companion object {
        private val JSON = "application/json; charset=utf-8".toMediaType()

        private val http: OkHttpClient by lazy {
            com.h4x.assistant.live.GeminiLiveClient.restClient().newBuilder()
                .connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(120, TimeUnit.SECONDS)
                .build()
        }

        private const val SYSTEM_PROMPT =
            "You are a coding agent inside the H4X phone assistant. Write complete, working code for the " +
                "request. Put all code in fenced markdown blocks with the language tag. Keep explanations to " +
                "at most three short lines, written in the same language as the request. Do not ask questions; " +
                "make sensible assumptions."
    }
}
