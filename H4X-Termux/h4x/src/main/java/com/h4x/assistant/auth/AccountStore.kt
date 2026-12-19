package com.h4x.assistant.auth

import android.content.Context
import com.google.gson.Gson
import com.h4x.assistant.data.H4XPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class GoogleAccount(
    val email: String,
    val name: String,
    val refreshToken: String,
    val accessToken: String,
    val expiresAtMs: Long
)

/**
 * Saved Google accounts (several can be kept, one is active). Tokens live in the
 * same encrypted preferences as the API key.
 */
class AccountStore private constructor(context: Context) {

    private val prefs = H4XPreferences(context.applicationContext)
    private val gson = Gson()

    private val _accounts = MutableStateFlow(load())
    val accounts: StateFlow<List<GoogleAccount>> = _accounts.asStateFlow()

    private val _activeEmail = MutableStateFlow(prefs.secureGet(KEY_ACTIVE).orEmpty())
    val activeEmail: StateFlow<String> = _activeEmail.asStateFlow()

    private fun load(): List<GoogleAccount> = runCatching {
        val raw = prefs.secureGet(KEY_ACCOUNTS) ?: return@runCatching emptyList()
        gson.fromJson(raw, Array<GoogleAccount>::class.java)?.toList().orEmpty()
    }.getOrDefault(emptyList())

    @Synchronized
    private fun save(list: List<GoogleAccount>) {
        prefs.securePut(KEY_ACCOUNTS, gson.toJson(list))
        _accounts.value = list
    }

    @Synchronized
    fun upsert(account: GoogleAccount, makeActive: Boolean = true) {
        val existing = _accounts.value.firstOrNull { it.email.equals(account.email, true) }
        val merged = if (existing != null && account.refreshToken.isBlank()) {
            account.copy(refreshToken = existing.refreshToken)
        } else {
            account
        }
        val next = _accounts.value.filterNot { it.email.equals(account.email, true) } + merged
        save(next)
        if (makeActive) setActive(account.email)
    }

    @Synchronized
    fun remove(email: String) {
        val next = _accounts.value.filterNot { it.email.equals(email, true) }
        save(next)
        if (_activeEmail.value.equals(email, true)) {
            setActive(next.firstOrNull()?.email.orEmpty())
        }
    }

    @Synchronized
    fun setActive(email: String) {
        prefs.securePut(KEY_ACTIVE, email)
        _activeEmail.value = email
    }

    fun active(): GoogleAccount? {
        val email = _activeEmail.value
        return _accounts.value.firstOrNull { it.email.equals(email, true) }
    }

    // OAuth client created by the user in Google Cloud Console (type: Desktop app).
    fun clientId(): String = prefs.secureGet(KEY_CLIENT_ID).orEmpty()
    fun clientSecret(): String = prefs.secureGet(KEY_CLIENT_SECRET).orEmpty()

    fun saveClient(id: String, secret: String) {
        prefs.securePut(KEY_CLIENT_ID, id.trim())
        prefs.securePut(KEY_CLIENT_SECRET, secret.trim())
    }

    companion object {
        private const val KEY_ACCOUNTS = "g_accounts"
        private const val KEY_ACTIVE = "g_active"
        private const val KEY_CLIENT_ID = "g_client_id"
        private const val KEY_CLIENT_SECRET = "g_client_secret"

        @Volatile
        private var instance: AccountStore? = null

        fun get(context: Context): AccountStore {
            return instance ?: synchronized(this) {
                instance ?: AccountStore(context.applicationContext).also { instance = it }
            }
        }
    }
}
