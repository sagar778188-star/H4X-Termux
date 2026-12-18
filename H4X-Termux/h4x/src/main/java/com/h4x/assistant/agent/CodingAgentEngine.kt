package com.h4x.assistant.agent

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.h4x.assistant.agent.AgentAuthStore.AiProvider
import com.h4x.assistant.tools.TermuxBridge
import okhttp3.Dns
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.Inet4Address
import java.net.InetAddress
import java.util.concurrent.TimeUnit

/**
 * Stateless multi-provider AI coding client (Gemini, OpenAI/Codex, Anthropic Claude,
 * OpenCode/Custom OpenAI-compatible, plus Termux CLI fallback when logged in locally).
 */
class CodingAgentEngine(
    private val authStore: AgentAuthStore,
    private val termuxBridge: TermuxBridge
) {

    data class ChatTurn(
        val isUser: Boolean,
        val text: String
    )

    data class AgentResponse(
        val ok: Boolean,
        val text: String,
        val proposedCommand: String? = null,
        val isDestructive: Boolean = false,
        val error: String? = null
    )

    private val client = OkHttpClient.Builder()
        .dns(object : Dns {
            override fun lookup(hostname: String): List<InetAddress> =
                Dns.SYSTEM.lookup(hostname).sortedBy { it !is Inet4Address }
        })
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .build()

    fun complete(
        history: List<ChatTurn>,
        userPrompt: String,
        agentMode: Boolean,
        projectDir: String
    ): AgentResponse {
        val provider = authStore.getActiveProvider()
        val apiKey = authStore.getApiKey(provider)
        val model = authStore.getSelectedModel(provider)
        val endpoint = authStore.getEndpoint(provider)
        val cliReady = authStore.state.value.providers[provider]?.cliAuthDetected == true

        if (apiKey.isBlank() && !cliReady &&
            !(provider == AiProvider.CUSTOM && endpoint.startsWith("http://127.0.0.1"))
        ) {
            return AgentResponse(
                ok = false,
                text = "",
                error = "${provider.displayName} is not logged in. Tap 'login' above to add your API key or run Termux CLI auth."
            )
        }

        val systemPrompt = buildSystemPrompt(agentMode, projectDir)

        val isLocalServer = provider == AiProvider.CUSTOM && endpoint.startsWith("http://127.0.0.1")
        val rawResult = if (apiKey.isNotBlank() || isLocalServer) {
            when (provider) {
                AiProvider.GEMINI -> callGeminiRest(apiKey, model, endpoint, systemPrompt, history, userPrompt)
                AiProvider.ANTHROPIC -> callAnthropicRest(apiKey, model, endpoint, systemPrompt, history, userPrompt)
                AiProvider.OPENAI, AiProvider.CUSTOM -> callOpenAiCompatible(apiKey, model, endpoint, systemPrompt, history, userPrompt)
            }
        } else {
            callTermuxCliFallback(provider, model, systemPrompt, userPrompt, projectDir)
        }

        return rawResult.fold(
            onSuccess = { reply -> parseResponse(reply, agentMode) },
            onFailure = { err ->
                AgentResponse(
                    ok = false,
                    text = "",
                    error = err.message ?: "Request failed."
                )
            }
        )
    }

    private fun buildSystemPrompt(agentMode: Boolean, projectDir: String): String {
        val base = """
            You are H4X Coding Agent running inside H4X-Termux on Android.
            Active Termux project directory: $projectDir
            Keep explanations crisp, practical, and formatted with Markdown fenced code blocks (```bash, ```kotlin, etc.).
        """.trimIndent()

        if (!agentMode) return base

        return """
            $base

            TERMUX AGENT MODE ENABLED:
            - When the user wants to inspect files, create a project, edit files, install packages, or fix an error in Termux, propose ONE clear bash command inside:
              <TERMUX_CMD>command here</TERMUX_CMD>
            - The app UI will ask the user Allow/Deny before executing the command in live Termux.
            - Wait for command output before proposing the next step. Never include dangerous system wipes (`rm -rf /`).
        """.trimIndent()
    }

    private fun parseResponse(raw: String, agentMode: Boolean): AgentResponse {
        val cleanedRaw = raw.trim()
        var extractedCmd: String? = null
        var displayText = cleanedRaw

        if (agentMode) {
            val match = Regex("""<TERMUX_CMD>(.*?)</TERMUX_CMD>""", RegexOption.DOT_MATCHES_ALL)
                .find(cleanedRaw)
            if (match != null) {
                extractedCmd = match.groupValues[1].trim()
                displayText = cleanedRaw.replace(match.value, "").trim()
                    .ifBlank { "Ready to run command in Termux:" }
            }
        }

        val destructive = extractedCmd != null && isPotentiallyDestructive(extractedCmd)
        return AgentResponse(
            ok = true,
            text = displayText,
            proposedCommand = extractedCmd,
            isDestructive = destructive
        )
    }

    private fun isPotentiallyDestructive(cmd: String): Boolean {
        val lower = cmd.lowercase()
        val markers = listOf(
            "rm ", "mv ", "rmdir", "chmod ", "chown ", ">", ">>", "tee ",
            "pkg install", "apt install", "pip install", "npm i", "npm install",
            "git push", "git reset", "git checkout", "sed -i", "write-b64", "curl ", "wget "
        )
        return markers.any { lower.contains(it) }
    }

    private fun callGeminiRest(
        apiKey: String,
        model: String,
        baseEndpoint: String,
        systemPrompt: String,
        history: List<ChatTurn>,
        userPrompt: String
    ): Result<String> = runCatching {
        val url = "$baseEndpoint/$model:generateContent?key=$apiKey"
        val contents = JsonArray()
        for (turn in history.takeLast(12)) {
            contents.add(JsonObject().apply {
                addProperty("role", if (turn.isUser) "user" else "model")
                add("parts", JsonArray().apply {
                    add(JsonObject().apply { addProperty("text", turn.text) })
                })
            })
        }
        contents.add(JsonObject().apply {
            addProperty("role", "user")
            add("parts", JsonArray().apply {
                add(JsonObject().apply { addProperty("text", userPrompt) })
            })
        })

        val payload = JsonObject().apply {
            add("systemInstruction", JsonObject().apply {
                add("parts", JsonArray().apply {
                    add(JsonObject().apply { addProperty("text", systemPrompt) })
                })
            })
            add("contents", contents)
        }.toString()

        val req = Request.Builder()
            .url(url)
            .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()

        client.newCall(req).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                error(extractApiError(body, "Gemini HTTP ${resp.code}"))
            }
            val root = JsonParser.parseString(body).asJsonObject
            val candidates = root.getAsJsonArray("candidates")
            val parts = candidates?.firstOrNull()?.asJsonObject
                ?.getAsJsonObject("content")?.getAsJsonArray("parts")
            parts?.mapNotNull { it.asJsonObject.get("text")?.asString }?.joinToString("")
                ?.takeIf { it.isNotBlank() } ?: error("Empty response from Gemini.")
        }
    }

    private fun callOpenAiCompatible(
        apiKey: String,
        model: String,
        baseEndpoint: String,
        systemPrompt: String,
        history: List<ChatTurn>,
        userPrompt: String
    ): Result<String> = runCatching {
        val url = "${baseEndpoint.trimEnd('/')}/chat/completions"
        val messages = JsonArray().apply {
            add(JsonObject().apply {
                addProperty("role", "system")
                addProperty("content", systemPrompt)
            })
            for (turn in history.takeLast(12)) {
                add(JsonObject().apply {
                    addProperty("role", if (turn.isUser) "user" else "assistant")
                    addProperty("content", turn.text)
                })
            }
            add(JsonObject().apply {
                addProperty("role", "user")
                addProperty("content", userPrompt)
            })
        }

        val payload = JsonObject().apply {
            addProperty("model", model)
            add("messages", messages)
        }.toString()

        val reqBuilder = Request.Builder()
            .url(url)
            .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
        if (apiKey.isNotBlank()) {
            reqBuilder.header("Authorization", "Bearer $apiKey")
        }

        client.newCall(reqBuilder.build()).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                error(extractApiError(body, "API HTTP ${resp.code}"))
            }
            val root = JsonParser.parseString(body).asJsonObject
            val choices = root.getAsJsonArray("choices")
            choices?.firstOrNull()?.asJsonObject
                ?.getAsJsonObject("message")
                ?.get("content")?.asString
                ?.takeIf { it.isNotBlank() } ?: error("Empty response from provider.")
        }
    }

    private fun callAnthropicRest(
        apiKey: String,
        model: String,
        baseEndpoint: String,
        systemPrompt: String,
        history: List<ChatTurn>,
        userPrompt: String
    ): Result<String> = runCatching {
        val url = "${baseEndpoint.trimEnd('/')}/messages"
        val messages = JsonArray().apply {
            for (turn in history.takeLast(12)) {
                add(JsonObject().apply {
                    addProperty("role", if (turn.isUser) "user" else "assistant")
                    addProperty("content", turn.text)
                })
            }
            add(JsonObject().apply {
                addProperty("role", "user")
                addProperty("content", userPrompt)
            })
        }

        val payload = JsonObject().apply {
            addProperty("model", model)
            addProperty("max_tokens", 2048)
            addProperty("system", systemPrompt)
            add("messages", messages)
        }.toString()

        val req = Request.Builder()
            .url(url)
            .header("x-api-key", apiKey)
            .header("anthropic-version", "2023-06-01")
            .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()

        client.newCall(req).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                error(extractApiError(body, "Claude HTTP ${resp.code}"))
            }
            val root = JsonParser.parseString(body).asJsonObject
            val content = root.getAsJsonArray("content")
            content?.mapNotNull { it.asJsonObject.get("text")?.asString }?.joinToString("")
                ?.takeIf { it.isNotBlank() } ?: error("Empty response from Claude.")
        }
    }

    private fun callTermuxCliFallback(
        provider: AiProvider,
        model: String,
        systemPrompt: String,
        userPrompt: String,
        projectDir: String
    ): Result<String> = runCatching {
        val safePrompt = "$systemPrompt\n\nUser request: $userPrompt".replace("'", "'\\''")
        val safeModel = model.replace("'", "'\\''")
        val cmd = when (provider) {
            AiProvider.GEMINI -> "gemini -m '$safeModel' -p '$safePrompt'"
            AiProvider.OPENAI -> "codex exec '$safePrompt'"
            AiProvider.ANTHROPIC -> "claude -p '$safePrompt' --model '$safeModel'"
            AiProvider.CUSTOM -> "opencode run '$safePrompt'"
        }
        val res = termuxBridge.runCommand(
            command = cmd,
            background = true,
            workdir = projectDir,
            silent = true,
            timeoutMs = 75_000L
        )
        if (res.get("ok")?.asBoolean != true) {
            error(res.get("hint")?.asString ?: "Termux CLI call failed.")
        }
        res.get("stdout")?.asString?.trim().orEmpty()
            .ifBlank { error("No output from Termux ${provider.displayName} CLI.") }
    }

    private fun extractApiError(body: String, fallback: String): String {
        return runCatching {
            val obj = JsonParser.parseString(body).asJsonObject
            obj.getAsJsonObject("error")?.get("message")?.asString
                ?: obj.get("message")?.asString
                ?: fallback
        }.getOrDefault(fallback)
    }
}
