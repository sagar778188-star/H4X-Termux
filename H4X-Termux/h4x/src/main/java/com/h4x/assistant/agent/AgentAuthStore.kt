package com.h4x.assistant.agent

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.h4x.assistant.data.H4XPreferences
import com.h4x.assistant.tools.TermuxBridge
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File

/**
 * EncryptedSharedPreferences manager for multi-user AI provider credentials
 * (Google/Gemini, OpenAI/Codex, Anthropic Claude, OpenCode/Custom) and GitHub Cloud Build config.
 */
class AgentAuthStore(context: Context) {

    enum class AiProvider(
        val id: String,
        val displayName: String,
        val subtitle: String,
        val defaultModel: String,
        val availableModels: List<String>,
        val defaultEndpoint: String,
        val termuxInstallHint: String
    ) {
        GEMINI(
            id = "gemini",
            displayName = "Google / Gemini CLI",
            subtitle = "Google Account OAuth (separate from H4X voice key) or optional API key",
            defaultModel = "gemini-2.5-flash",
            availableModels = listOf("gemini-2.5-flash", "gemini-2.5-pro", "gemini-2.0-flash"),
            defaultEndpoint = "https://generativelanguage.googleapis.com/v1beta/models",
            termuxInstallHint = "export BROWSER=termux-open-url; command -v gemini >/dev/null 2>&1 || (pkg install -y nodejs-lts git && npm i -g @google/gemini-cli); gemini"
        ),
        OPENAI(
            id = "openai",
            displayName = "OpenAI / Codex",
            subtitle = "ChatGPT Account OAuth login or OpenAI API key",
            defaultModel = "gpt-4o-mini",
            availableModels = listOf("gpt-4o-mini", "gpt-4o", "o4-mini", "gpt-4.1-mini"),
            defaultEndpoint = "https://api.openai.com/v1",
            termuxInstallHint = "export BROWSER=termux-open-url; command -v codex >/dev/null 2>&1 || (pkg install -y nodejs-lts git && npm i -g @openai/codex); codex login"
        ),
        ANTHROPIC(
            id = "anthropic",
            displayName = "Anthropic Claude",
            subtitle = "Claude Account OAuth login or Anthropic API key",
            defaultModel = "claude-3-5-haiku-latest",
            availableModels = listOf(
                "claude-3-5-haiku-latest",
                "claude-sonnet-4-20250514",
                "claude-3-7-sonnet-latest"
            ),
            defaultEndpoint = "https://api.anthropic.com/v1",
            termuxInstallHint = "export BROWSER=termux-open-url; command -v claude >/dev/null 2>&1 || (pkg install -y nodejs-lts git && npm i -g @anthropic-ai/claude-code); claude"
        ),
        CUSTOM(
            id = "custom",
            displayName = "OpenCode / Custom",
            subtitle = "OpenCode CLI login or custom OpenAI-compatible URL",
            defaultModel = "deepseek/deepseek-chat",
            availableModels = listOf(
                "deepseek/deepseek-chat",
                "qwen/qwen-2.5-coder-32b-instruct",
                "llama3.2"
            ),
            defaultEndpoint = "https://openrouter.ai/api/v1",
            termuxInstallHint = "export BROWSER=termux-open-url; command -v opencode >/dev/null 2>&1 || (pkg install -y nodejs-lts git && npm i -g opencode-ai); opencode auth login"
        );

        companion object {
            fun fromId(raw: String?): AiProvider =
                entries.firstOrNull { it.id.equals(raw, ignoreCase = true) } ?: GEMINI
        }
    }

    enum class ConnectionStatus { CONNECTED, CLI_AUTH, NOT_LOGGED_IN }

    data class ProviderSnapshot(
        val provider: AiProvider,
        val status: ConnectionStatus,
        val maskedKey: String,
        val selectedModel: String,
        val endpointUrl: String,
        val cliAuthDetected: Boolean
    )

    data class GitHubBuildConfig(
        val repo: String,
        val branch: String,
        val workflowFile: String,
        val projectDir: String,
        val maskedToken: String,
        val hasToken: Boolean
    )

    data class AuthState(
        val activeProvider: AiProvider,
        val providers: Map<AiProvider, ProviderSnapshot>,
        val github: GitHubBuildConfig
    )

    private val appContext = context.applicationContext

    private val securePrefs: SharedPreferences by lazy {
        runCatching {
            val masterKey = MasterKey.Builder(appContext)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()
            EncryptedSharedPreferences.create(
                appContext,
                SECURE_PREFS_NAME,
                masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
            )
        }.getOrElse {
            appContext.getSharedPreferences(FALLBACK_PREFS_NAME, Context.MODE_PRIVATE)
        }
    }

    private val _state = MutableStateFlow(buildState())
    val state: StateFlow<AuthState> = _state.asStateFlow()

    fun refresh() {
        _state.value = buildState()
    }

    fun getActiveProvider(): AiProvider =
        AiProvider.fromId(securePrefs.getString(KEY_ACTIVE_PROVIDER, AiProvider.GEMINI.id))

    fun setActiveProvider(provider: AiProvider) {
        securePrefs.edit().putString(KEY_ACTIVE_PROVIDER, provider.id).apply()
        refresh()
    }

    fun getApiKey(provider: AiProvider): String {
        // Strictly kept separate from the voice assistant API key in H4XPreferences.
        return securePrefs.getString(keyForToken(provider), null)?.trim().orEmpty()
    }

    fun saveProviderConfig(
        provider: AiProvider,
        apiKey: String?,
        model: String?,
        endpointUrl: String?
    ) {
        val ed = securePrefs.edit()
        if (apiKey != null) {
            val cleaned = apiKey.trim()
            if (cleaned.isEmpty()) {
                ed.remove(keyForToken(provider))
            } else {
                ed.putString(keyForToken(provider), cleaned)
            }
        }
        if (!model.isNullOrBlank()) {
            ed.putString(keyForModel(provider), model.trim())
        }
        if (!endpointUrl.isNullOrBlank()) {
            ed.putString(keyForEndpoint(provider), endpointUrl.trim().trimEnd('/'))
        }
        ed.apply()
        refresh()
    }

    fun getSelectedModel(provider: AiProvider): String {
        return securePrefs.getString(keyForModel(provider), provider.defaultModel)
            ?.trim().orEmpty().ifBlank { provider.defaultModel }
    }

    fun getEndpoint(provider: AiProvider): String {
        return securePrefs.getString(keyForEndpoint(provider), provider.defaultEndpoint)
            ?.trim().orEmpty().trimEnd('/').ifBlank { provider.defaultEndpoint }
    }

    fun getGitHubToken(): String =
        securePrefs.getString(KEY_GH_TOKEN, null)?.trim().orEmpty()

    fun getGitHubConfig(): GitHubBuildConfig {
        val tok = getGitHubToken()
        return GitHubBuildConfig(
            repo = securePrefs.getString(KEY_GH_REPO, "")?.trim().orEmpty(),
            branch = securePrefs.getString(KEY_GH_BRANCH, "main")?.trim().orEmpty().ifBlank { "main" },
            workflowFile = securePrefs.getString(KEY_GH_WORKFLOW, "build.yml")?.trim().orEmpty().ifBlank { "build.yml" },
            projectDir = securePrefs.getString(KEY_GH_PROJECT_DIR, "${TermuxBridge.TERMUX_HOME}/projects")
                ?.trim().orEmpty().ifBlank { "${TermuxBridge.TERMUX_HOME}/projects" },
            maskedToken = maskSecret(tok),
            hasToken = tok.isNotEmpty()
        )
    }

    fun saveGitHubConfig(token: String?, repo: String, branch: String, workflowFile: String, projectDir: String) {
        val ed = securePrefs.edit()
        if (token != null) {
            val cleaned = token.trim()
            if (cleaned.isEmpty()) ed.remove(KEY_GH_TOKEN) else ed.putString(KEY_GH_TOKEN, cleaned)
        }
        ed.putString(KEY_GH_REPO, repo.trim().removePrefix("https://github.com/").removeSuffix(".git").trim('/'))
        ed.putString(KEY_GH_BRANCH, branch.trim().ifBlank { "main" })
        ed.putString(KEY_GH_WORKFLOW, workflowFile.trim().ifBlank { "build.yml" })
        ed.putString(KEY_GH_PROJECT_DIR, projectDir.trim().ifBlank { "${TermuxBridge.TERMUX_HOME}/projects" })
        ed.apply()
        refresh()
    }

    fun clearProvider(provider: AiProvider) {
        securePrefs.edit()
            .remove(keyForToken(provider))
            .remove(keyForModel(provider))
            .remove(keyForEndpoint(provider))
            .apply()
        refresh()
    }

    fun logoutAll() {
        securePrefs.edit().clear().apply()
        refresh()
    }

    private fun buildState(): AuthState {
        val active = getActiveProvider()
        val snapshots = AiProvider.entries.associateWith { p ->
            val token = getApiKey(p)
            val cliDetected = detectTermuxCliAuth(p)
            val status = when {
                token.isNotEmpty() -> ConnectionStatus.CONNECTED
                cliDetected -> ConnectionStatus.CLI_AUTH
                p == AiProvider.CUSTOM && getEndpoint(p).startsWith("http://127.0.0.1") -> ConnectionStatus.CONNECTED
                else -> ConnectionStatus.NOT_LOGGED_IN
            }
            ProviderSnapshot(
                provider = p,
                status = status,
                maskedKey = maskSecret(token),
                selectedModel = getSelectedModel(p),
                endpointUrl = getEndpoint(p),
                cliAuthDetected = cliDetected
            )
        }
        return AuthState(
            activeProvider = active,
            providers = snapshots,
            github = getGitHubConfig()
        )
    }

    private fun detectTermuxCliAuth(provider: AiProvider): Boolean {
        val home = TermuxBridge.TERMUX_HOME
        return when (provider) {
            AiProvider.GEMINI -> File("$home/.gemini/oauth_creds.json").exists() ||
                File("$home/.gemini/google_accounts.json").exists()
            AiProvider.OPENAI -> File("$home/.codex/auth.json").exists()
            AiProvider.ANTHROPIC -> File("$home/.claude/.credentials.json").exists() ||
                File("$home/.claude.json").exists()
            AiProvider.CUSTOM -> File("$home/.config/opencode").exists() ||
                File("$home/.local/share/opencode/auth.json").exists() ||
                File("$home/.local/share/opencode").exists()
        }
    }

    private fun maskSecret(secret: String): String {
        if (secret.isBlank()) return "not set"
        return if (secret.length <= 6) "••••••" else "${secret.take(3)}••••${secret.takeLast(4)}"
    }

    private fun keyForToken(p: AiProvider) = "token_${p.id}"
    private fun keyForModel(p: AiProvider) = "model_${p.id}"
    private fun keyForEndpoint(p: AiProvider) = "endpoint_${p.id}"

    companion object {
        private const val SECURE_PREFS_NAME = "h4x_agent_auth_prefs"
        private const val FALLBACK_PREFS_NAME = "h4x_agent_auth_fallback"
        private const val KEY_ACTIVE_PROVIDER = "active_provider"
        private const val KEY_GH_TOKEN = "gh_token"
        private const val KEY_GH_REPO = "gh_repo"
        private const val KEY_GH_BRANCH = "gh_branch"
        private const val KEY_GH_WORKFLOW = "gh_workflow"
        private const val KEY_GH_PROJECT_DIR = "gh_project_dir"
    }
}
