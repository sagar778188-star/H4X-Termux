package com.h4x.assistant.data

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Manages user settings and stores the Gemini API key in EncryptedSharedPreferences
 * with a safe private-prefs fallback if Android Keystore fails on OEM devices.
 */
class H4XPreferences(context: Context) {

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
            appContext.getSharedPreferences(SECURE_FALLBACK_PREFS_NAME, Context.MODE_PRIVATE)
        }
    }

    private val prefs: SharedPreferences =
        appContext.getSharedPreferences(SETTINGS_PREFS_NAME, Context.MODE_PRIVATE)

    private val _maskedApiKeyFlow = MutableStateFlow(computeMaskedKeySummary())
    val maskedApiKeyFlow: StateFlow<String> = _maskedApiKeyFlow.asStateFlow()

    private val _maskedApiKey1Flow = MutableStateFlow(maskKey(getApiKey1()))
    val maskedApiKey1Flow: StateFlow<String> = _maskedApiKey1Flow.asStateFlow()

    private val _maskedApiKey2Flow = MutableStateFlow(maskKey(getApiKey2()))
    val maskedApiKey2Flow: StateFlow<String> = _maskedApiKey2Flow.asStateFlow()

    private val _apiKey1EnabledFlow = MutableStateFlow(isApiKey1Enabled())
    val apiKey1EnabledFlow: StateFlow<Boolean> = _apiKey1EnabledFlow.asStateFlow()

    private val _apiKey2EnabledFlow = MutableStateFlow(isApiKey2Enabled())
    val apiKey2EnabledFlow: StateFlow<Boolean> = _apiKey2EnabledFlow.asStateFlow()

    private val _hasApiKeyFlow = MutableStateFlow(getActiveApiKeys().isNotEmpty())
    val hasApiKeyFlow: StateFlow<Boolean> = _hasApiKeyFlow.asStateFlow()

    private val _voiceFlow = MutableStateFlow(getVoice())
    val voiceFlow: StateFlow<String> = _voiceFlow.asStateFlow()

    private val _wakeWordEnabledFlow = MutableStateFlow(isWakeWordEnabled())
    val wakeWordEnabledFlow: StateFlow<Boolean> = _wakeWordEnabledFlow.asStateFlow()

    private val _isDarkThemeFlow = MutableStateFlow(isDarkTheme())
    val isDarkThemeFlow: StateFlow<Boolean> = _isDarkThemeFlow.asStateFlow()

    private val _echoGuardFlow = MutableStateFlow(isEchoGuardEnabled())
    val echoGuardFlow: StateFlow<Boolean> = _echoGuardFlow.asStateFlow()

    private val _visionEnabledFlow = MutableStateFlow(isVisionEnabled())
    val visionEnabledFlow: StateFlow<Boolean> = _visionEnabledFlow.asStateFlow()

    private val _userNameFlow = MutableStateFlow(getUserName())
    val userNameFlow: StateFlow<String> = _userNameFlow.asStateFlow()

    private val _floatingOverlayEnabledFlow = MutableStateFlow(isFloatingOverlayEnabled())
    val floatingOverlayEnabledFlow: StateFlow<Boolean> = _floatingOverlayEnabledFlow.asStateFlow()

    private val _personaModeFlow = MutableStateFlow(getPersonaMode())
    val personaModeFlow: StateFlow<String> = _personaModeFlow.asStateFlow()

    private val _aiEngineModeFlow = MutableStateFlow(getAiEngineMode())
    val aiEngineModeFlow: StateFlow<String> = _aiEngineModeFlow.asStateFlow()

    private val _wallpaperIdFlow = MutableStateFlow(getWallpaperId())
    val wallpaperIdFlow: StateFlow<String> = _wallpaperIdFlow.asStateFlow()

    private val _wallpaperMotionFlow = MutableStateFlow(isWallpaperMotionEnabled())
    val wallpaperMotionFlow: StateFlow<Boolean> = _wallpaperMotionFlow.asStateFlow()

    private val _customWallpaperUriFlow = MutableStateFlow(getCustomWallpaperUri())
    val customWallpaperUriFlow: StateFlow<String?> = _customWallpaperUriFlow.asStateFlow()

    private val _autoLearnEnabledFlow = MutableStateFlow(isAutoLearnEnabled())
    val autoLearnEnabledFlow: StateFlow<Boolean> = _autoLearnEnabledFlow.asStateFlow()

    private val _useCursiveFontFlow: MutableStateFlow<Boolean> = getSharedCursiveFlow(prefs)
    val useCursiveFontFlow: StateFlow<Boolean> = _useCursiveFontFlow.asStateFlow()

    /** Returns all currently enabled non-blank Gemini API keys in priority order (Key 1, Key 2). */
    fun getActiveApiKeys(): List<String> {
        val list = ArrayList<String>(2)
        if (isApiKey1Enabled()) getApiKey1()?.let { list.add(it) }
        if (isApiKey2Enabled()) getApiKey2()?.let { list.add(it) }
        return list
    }

    /** Returns the active Gemini API key (respecting both Key 1 & Key 2 ON/OFF switches). */
    fun getApiKey(): String? = getActiveApiKeys().firstOrNull()

    fun getApiKey1(): String? = runCatching {
        securePrefs.getString(KEY_API_KEY, null)?.trim()?.ifBlank { null }
    }.getOrElse {
        appContext.getSharedPreferences(SECURE_FALLBACK_PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_API_KEY, null)?.trim()?.ifBlank { null }
    }

    fun getApiKey2(): String? = runCatching {
        securePrefs.getString(KEY_API_KEY_2, null)?.trim()?.ifBlank { null }
    }.getOrElse {
        appContext.getSharedPreferences(SECURE_FALLBACK_PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_API_KEY_2, null)?.trim()?.ifBlank { null }
    }

    fun isApiKey1Enabled(): Boolean = prefs.getBoolean(KEY_API_KEY_1_ENABLED, true)

    fun setApiKey1Enabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_API_KEY_1_ENABLED, enabled).apply()
        refreshKeyFlows()
    }

    fun isApiKey2Enabled(): Boolean = prefs.getBoolean(KEY_API_KEY_2_ENABLED, true)

    fun setApiKey2Enabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_API_KEY_2_ENABLED, enabled).apply()
        refreshKeyFlows()
    }

    fun setApiKey(rawKey: String) = setApiKey1(rawKey)

    fun setApiKey1(rawKey: String) {
        val cleaned = rawKey.trim()
        if (cleaned.isEmpty()) {
            clearApiKey1()
            return
        }
        runCatching {
            securePrefs.edit().putString(KEY_API_KEY, cleaned).apply()
        }.onFailure {
            appContext.getSharedPreferences(SECURE_FALLBACK_PREFS_NAME, Context.MODE_PRIVATE)
                .edit().putString(KEY_API_KEY, cleaned).apply()
        }
        refreshKeyFlows()
    }

    fun setApiKey2(rawKey: String) {
        val cleaned = rawKey.trim()
        if (cleaned.isEmpty()) {
            clearApiKey2()
            return
        }
        runCatching {
            securePrefs.edit().putString(KEY_API_KEY_2, cleaned).apply()
        }.onFailure {
            appContext.getSharedPreferences(SECURE_FALLBACK_PREFS_NAME, Context.MODE_PRIVATE)
                .edit().putString(KEY_API_KEY_2, cleaned).apply()
        }
        refreshKeyFlows()
    }

    fun clearApiKey() = clearApiKey1()

    fun clearApiKey1() {
        runCatching { securePrefs.edit().remove(KEY_API_KEY).apply() }
        runCatching {
            appContext.getSharedPreferences(SECURE_FALLBACK_PREFS_NAME, Context.MODE_PRIVATE)
                .edit().remove(KEY_API_KEY).apply()
        }
        refreshKeyFlows()
    }

    fun clearApiKey2() {
        runCatching { securePrefs.edit().remove(KEY_API_KEY_2).apply() }
        runCatching {
            appContext.getSharedPreferences(SECURE_FALLBACK_PREFS_NAME, Context.MODE_PRIVATE)
                .edit().remove(KEY_API_KEY_2).apply()
        }
        refreshKeyFlows()
    }

    fun getVoice(): String {
        val saved = prefs.getString(KEY_VOICE, H4XConstants.DEFAULT_VOICE)
        return if (saved != null && saved in H4XConstants.ALL_VOICES) {
            saved
        } else {
            H4XConstants.DEFAULT_VOICE
        }
    }

    fun setVoice(voiceName: String) {
        if (voiceName !in H4XConstants.ALL_VOICES) return
        val editor = prefs.edit().putString(KEY_VOICE, voiceName)
        if (H4XConstants.isFemaleVoice(voiceName)) {
            editor.putString(KEY_LAST_FEMALE_VOICE, voiceName)
        } else {
            editor.putString(KEY_LAST_MALE_VOICE, voiceName)
        }
        editor.apply()
        _voiceFlow.value = voiceName
    }

    fun setVoiceGender(female: Boolean): String {
        val current = getVoice()
        if (H4XConstants.isFemaleVoice(current) == female) return current
        val target = if (female) {
            prefs.getString(KEY_LAST_FEMALE_VOICE, H4XConstants.DEFAULT_VOICE)
                ?.takeIf { it in H4XConstants.FEMALE_VOICES }
                ?: H4XConstants.DEFAULT_VOICE
        } else {
            prefs.getString(KEY_LAST_MALE_VOICE, H4XConstants.DEFAULT_MALE_VOICE)
                ?.takeIf { it in H4XConstants.MALE_VOICES }
                ?: H4XConstants.DEFAULT_MALE_VOICE
        }
        setVoice(target)
        return target
    }

    fun isWakeWordEnabled(): Boolean = prefs.getBoolean(KEY_WAKE_WORD, true)

    fun setWakeWordEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_WAKE_WORD, enabled).apply()
        _wakeWordEnabledFlow.value = enabled
    }

    fun isDarkTheme(): Boolean = prefs.getBoolean(KEY_DARK_THEME, true)

    fun setDarkTheme(isDark: Boolean) {
        prefs.edit().putBoolean(KEY_DARK_THEME, isDark).apply()
        _isDarkThemeFlow.value = isDark
    }

    fun isEchoGuardEnabled(): Boolean = prefs.getBoolean(KEY_ECHO_GUARD, true)

    fun setEchoGuardEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_ECHO_GUARD, enabled).apply()
        _echoGuardFlow.value = enabled
    }

    fun isVisionEnabled(): Boolean = prefs.getBoolean(KEY_VISION_ENABLED, false)

    fun setVisionEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_VISION_ENABLED, enabled).apply()
        _visionEnabledFlow.value = enabled
    }

    fun getUserName(): String {
        return prefs.getString(KEY_USER_NAME, DEFAULT_OWNER_NAME)
            ?.trim()
            .orEmpty()
            .ifBlank { DEFAULT_OWNER_NAME }
    }

    fun setUserName(name: String) {
        val cleaned = name.trim().ifBlank { DEFAULT_OWNER_NAME }
        prefs.edit().putString(KEY_USER_NAME, cleaned).apply()
        _userNameFlow.value = cleaned
    }

    fun getLanguage(): String = prefs.getString(KEY_LANGUAGE, "auto")?.trim().orEmpty().ifBlank { "auto" }

    fun hasShownBatteryPrompt(): Boolean = prefs.getBoolean(KEY_BATTERY_PROMPT_SHOWN, false)

    fun markBatteryPromptShown() {
        prefs.edit().putBoolean(KEY_BATTERY_PROMPT_SHOWN, true).apply()
    }

    fun isFloatingOverlayEnabled(): Boolean = prefs.getBoolean(KEY_FLOATING_OVERLAY, true)

    fun setFloatingOverlayEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_FLOATING_OVERLAY, enabled).apply()
        _floatingOverlayEnabledFlow.value = enabled
    }

    fun hasShownOverlayPrompt(): Boolean = prefs.getBoolean(KEY_OVERLAY_PROMPT_SHOWN, false)

    fun markOverlayPromptShown() {
        prefs.edit().putBoolean(KEY_OVERLAY_PROMPT_SHOWN, true).apply()
    }

    fun hasShownAccessibilityPrompt(): Boolean = prefs.getBoolean(KEY_ACCESSIBILITY_PROMPT_SHOWN, false)

    fun markAccessibilityPromptShown() {
        prefs.edit().putBoolean(KEY_ACCESSIBILITY_PROMPT_SHOWN, true).apply()
    }

    // ---- Generic secure storage (accounts, agent keys, voiceprint) ----
    fun secureGet(key: String): String? = runCatching {
        securePrefs.getString(key, null)?.ifBlank { null }
    }.getOrElse {
        appContext.getSharedPreferences(SECURE_FALLBACK_PREFS_NAME, Context.MODE_PRIVATE)
            .getString(key, null)?.ifBlank { null }
    }

    fun securePut(key: String, value: String?) {
        runCatching {
            securePrefs.edit().apply {
                if (value.isNullOrEmpty()) remove(key) else putString(key, value)
            }.apply()
        }.onFailure {
            appContext.getSharedPreferences(SECURE_FALLBACK_PREFS_NAME, Context.MODE_PRIVATE)
                .edit().apply {
                    if (value.isNullOrEmpty()) remove(key) else putString(key, value)
                }.apply()
        }
    }

    // ---- Coding agent settings ----
    fun getAgentProvider(): String = prefs.getString("agent_provider", "gemini") ?: "gemini"

    fun setAgentProvider(provider: String) {
        prefs.edit().putString("agent_provider", provider).apply()
    }

    fun getAgentModel(provider: String): String? =
        prefs.getString("agent_model_$provider", null)?.trim()?.ifBlank { null }

    fun setAgentModel(provider: String, model: String) {
        prefs.edit().putString("agent_model_$provider", model.trim()).apply()
    }

    fun getAgentKey(provider: String): String? = secureGet("agent_key_$provider")?.trim()?.ifBlank { null }

    fun setAgentKey(provider: String, key: String) {
        securePut("agent_key_$provider", key.trim())
    }

    // ---- Keep phone control (accessibility) alive ----
    fun isAccessibilityKeepAlive(): Boolean = prefs.getBoolean("a11y_keep_alive", true)

    fun setAccessibilityKeepAlive(enabled: Boolean) {
        prefs.edit().putBoolean("a11y_keep_alive", enabled).apply()
    }

    fun wasAccessibilityEverConnected(): Boolean = prefs.getBoolean("a11y_ever_connected", false)

    fun markAccessibilityConnected() {
        prefs.edit().putBoolean("a11y_ever_connected", true).apply()
    }

    // ---- Offline Local Qwen GGUF & Hybrid Engine Mode ----
    fun getAiEngineMode(): String = prefs.getString("ai_engine_mode", "hybrid") ?: "hybrid"

    fun setAiEngineMode(mode: String) {
        val next = if (mode in setOf("hybrid", "gemini", "qwen_offline")) mode else "hybrid"
        prefs.edit().putString("ai_engine_mode", next).apply()
        _aiEngineModeFlow.value = next
    }

    fun getLocalModelPath(): String =
        prefs.getString("local_gguf_path", DEFAULT_LOCAL_MODEL_PATH)?.trim().orEmpty()
            .ifBlank { DEFAULT_LOCAL_MODEL_PATH }

    fun setLocalModelPath(path: String) {
        prefs.edit().putString("local_gguf_path", path.trim()).apply()
    }

    fun getLocalModelPort(): Int = prefs.getInt("local_gguf_port", 8080).coerceIn(1024, 65535)

    fun setLocalModelPort(port: Int) {
        prefs.edit().putInt("local_gguf_port", port.coerceIn(1024, 65535)).apply()
    }

    // ---- Audio noise filter, owner voice lock, persona, call settings ----
    fun getNoiseFilterMode(): String = prefs.getString("noise_filter_mode", "clean") ?: "clean"

    fun setNoiseFilterMode(mode: String) {
        val next = if (mode in setOf("clean", "max", "off")) mode else "clean"
        prefs.edit().putString("noise_filter_mode", next).apply()
    }

    fun getVoiceLockMode(): String = prefs.getString("voice_lock_mode", "off") ?: "off"

    fun setVoiceLockMode(mode: String) {
        val next = if (mode in setOf("off", "warn", "strict")) mode else "off"
        prefs.edit().putString("voice_lock_mode", next).apply()
    }

    fun getVoiceLockSensitivity(): String = prefs.getString("voice_lock_sens", "balanced") ?: "balanced"

    fun setVoiceLockSensitivity(sens: String) {
        val next = if (sens in setOf("balanced", "strict", "relaxed")) sens else "balanced"
        prefs.edit().putString("voice_lock_sens", next).apply()
    }

    fun getPersonaMode(): String {
        val raw = prefs.getString("persona_mode", "public") ?: "public"
        return when (raw) {
            "personal", "partner" -> "personal"
            else -> "public"
        }
    }

    fun setPersonaMode(mode: String) {
        val next = when (mode.lowercase()) {
            "personal", "partner" -> "personal"
            else -> "public"
        }
        prefs.edit().putString("persona_mode", next).apply()
        _personaModeFlow.value = next
    }

    fun isAutoAnswerCallsEnabled(): Boolean = prefs.getBoolean("auto_answer_calls", false)

    fun setAutoAnswerCallsEnabled(enabled: Boolean) {
        prefs.edit().putBoolean("auto_answer_calls", enabled).apply()
    }

    fun getCallBackendToken(): String = runCatching {
        securePrefs.getString(KEY_CALL_BACKEND_TOKEN, "").orEmpty().trim()
    }.getOrDefault("")

    fun setCallBackendToken(token: String) {
        val cleaned = token.trim()
        runCatching {
            if (cleaned.isEmpty()) {
                securePrefs.edit().remove(KEY_CALL_BACKEND_TOKEN).apply()
            } else {
                securePrefs.edit().putString(KEY_CALL_BACKEND_TOKEN, cleaned).apply()
            }
        }
    }

    // ---- Live Anime Wallpapers & Self-Learning Brain ----
    fun getWallpaperId(): String =
        prefs.getString(KEY_WALLPAPER_ID, com.h4x.assistant.ui.theme.WallpaperCatalog.ID_ORIGINAL_VIDEO)
            ?.trim().orEmpty().ifBlank { com.h4x.assistant.ui.theme.WallpaperCatalog.ID_ORIGINAL_VIDEO }

    fun setWallpaperId(id: String) {
        val cleaned = id.trim().ifBlank { com.h4x.assistant.ui.theme.WallpaperCatalog.ID_ORIGINAL_VIDEO }
        prefs.edit().putString(KEY_WALLPAPER_ID, cleaned).apply()
        _wallpaperIdFlow.value = cleaned
    }

    fun isWallpaperMotionEnabled(): Boolean = prefs.getBoolean(KEY_WALLPAPER_MOTION, true)

    fun setWallpaperMotionEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_WALLPAPER_MOTION, enabled).apply()
        _wallpaperMotionFlow.value = enabled
    }

    fun getCustomWallpaperUri(): String? =
        prefs.getString(KEY_CUSTOM_WALLPAPER_URI, null)?.trim()?.ifBlank { null }

    fun setCustomWallpaperUri(uri: String?) {
        val cleaned = uri?.trim()?.ifBlank { null }
        prefs.edit().apply {
            if (cleaned == null) remove(KEY_CUSTOM_WALLPAPER_URI) else putString(KEY_CUSTOM_WALLPAPER_URI, cleaned)
        }.apply()
        _customWallpaperUriFlow.value = cleaned
    }

    fun isAutoLearnEnabled(): Boolean = prefs.getBoolean(KEY_AUTO_LEARN, true)

    fun setAutoLearnEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_AUTO_LEARN, enabled).apply()
        _autoLearnEnabledFlow.value = enabled
    }

    fun isCursiveFontEnabled(): Boolean = prefs.getBoolean(KEY_CURSIVE_FONT, false)

    fun setCursiveFontEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_CURSIVE_FONT, enabled).apply()
        _useCursiveFontFlow.value = enabled
    }

    private fun refreshKeyFlows() {
        _maskedApiKey1Flow.value = maskKey(getApiKey1())
        _maskedApiKey2Flow.value = maskKey(getApiKey2())
        _apiKey1EnabledFlow.value = isApiKey1Enabled()
        _apiKey2EnabledFlow.value = isApiKey2Enabled()
        _maskedApiKeyFlow.value = computeMaskedKeySummary()
        _hasApiKeyFlow.value = getActiveApiKeys().isNotEmpty()
    }

    private fun maskKey(key: String?): String {
        if (key.isNullOrBlank()) return "not set"
        return if (key.length <= 4) "••••" else "••••" + key.takeLast(4)
    }

    private fun computeMaskedKeySummary(): String {
        val k1 = getApiKey1()
        val k2 = getApiKey2()
        val e1 = isApiKey1Enabled() && !k1.isNullOrBlank()
        val e2 = isApiKey2Enabled() && !k2.isNullOrBlank()
        return when {
            e1 && e2 -> "K1 + K2 ON"
            e1 -> "K1 " + maskKey(k1)
            e2 -> "K2 " + maskKey(k2)
            !k1.isNullOrBlank() || !k2.isNullOrBlank() -> "all OFF"
            else -> "not set"
        }
    }

    companion object {
        private const val SECURE_PREFS_NAME = "h4x_secure_prefs"
        private const val SECURE_FALLBACK_PREFS_NAME = "h4x_secure_fallback"
        private const val SETTINGS_PREFS_NAME = "h4x_settings"
        private const val KEY_API_KEY = "gemini_api_key"
        private const val KEY_API_KEY_2 = "gemini_api_key_2"
        private const val KEY_API_KEY_1_ENABLED = "gemini_api_key_1_enabled"
        private const val KEY_API_KEY_2_ENABLED = "gemini_api_key_2_enabled"
        private const val KEY_CALL_BACKEND_TOKEN = "call_backend_token"
        private const val KEY_VOICE = "selected_voice"
        private const val KEY_LAST_FEMALE_VOICE = "last_female_voice"
        private const val KEY_LAST_MALE_VOICE = "last_male_voice"
        private const val KEY_WAKE_WORD = "wake_word_enabled"
        private const val KEY_DARK_THEME = "dark_theme"
        private const val KEY_ECHO_GUARD = "echo_guard_v3"
        private const val KEY_VISION_ENABLED = "screen_vision_enabled"
        private const val KEY_USER_NAME = "user_name"
        const val DEFAULT_OWNER_NAME = "Samuel"
        private const val KEY_LANGUAGE = "language"
        private const val KEY_BATTERY_PROMPT_SHOWN = "battery_prompt_shown"
        private const val KEY_FLOATING_OVERLAY = "floating_overlay_enabled"
        private const val KEY_OVERLAY_PROMPT_SHOWN = "overlay_prompt_shown"
        private const val KEY_ACCESSIBILITY_PROMPT_SHOWN = "accessibility_prompt_shown"
        private const val KEY_WALLPAPER_ID = "live_wallpaper_id"
        private const val KEY_WALLPAPER_MOTION = "live_wallpaper_motion"
        private const val KEY_CUSTOM_WALLPAPER_URI = "custom_wallpaper_uri"
        private const val KEY_AUTO_LEARN = "auto_learn_enabled"
        private const val KEY_CURSIVE_FONT = "use_cursive_font"
        const val DEFAULT_LOCAL_MODEL_PATH = "/data/data/com.termux/files/home/models/qwen2.5-coder-1.5b-instruct-q5_0.gguf"

        @Volatile
        private var sharedCursiveFlow: MutableStateFlow<Boolean>? = null

        private fun getSharedCursiveFlow(prefs: SharedPreferences): MutableStateFlow<Boolean> {
            return sharedCursiveFlow ?: synchronized(this) {
                sharedCursiveFlow ?: MutableStateFlow(prefs.getBoolean(KEY_CURSIVE_FONT, false))
                    .also { sharedCursiveFlow = it }
            }
        }
    }
}
