package com.h4x.admin

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions

data class AdminFirebaseConfig(
    val projectId: String,
    val apiKey: String,
    val appId: String,
    val databaseUrl: String,
    val adminEmail: String
) {
    val isValid: Boolean
        get() = projectId.isNotBlank() && apiKey.isNotBlank() && appId.isNotBlank()
}

/**
 * Stores optional Firebase override config inside EncryptedSharedPreferences.
 * When admin-app/google-services.json is injected at build time, Firebase initializes
 * automatically and Sara Admin opens straight to the Admin Login screen!
 */
object AdminConfigStore {
    private const val SECURE_PREFS = "sara_admin_secure"
    private const val FALLBACK_PREFS = "sara_admin_fallback"
    private const val K_PROJECT = "project_id"
    private const val K_API_KEY = "api_key"
    private const val K_APP_ID = "app_id"
    private const val K_DB_URL = "database_url"
    private const val K_EMAIL = "admin_email"
    const val DEFAULT_ADMIN_EMAIL = "sagar76673268@gmail.com"
    const val DEFAULT_PROJECT_ID = "gen-lang-client-0598976757"
    const val DEFAULT_DB_URL = "https://gen-lang-client-0598976757-default-rtdb.firebaseio.com"

    private fun prefs(ctx: Context): SharedPreferences {
        val app = ctx.applicationContext
        return runCatching {
            val masterKey = MasterKey.Builder(app)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()
            EncryptedSharedPreferences.create(
                app,
                SECURE_PREFS,
                masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
            )
        }.getOrElse {
            app.getSharedPreferences(FALLBACK_PREFS, Context.MODE_PRIVATE)
        }
    }

    fun load(ctx: Context): AdminFirebaseConfig {
        val p = prefs(ctx)
        return AdminFirebaseConfig(
            projectId = p.getString(K_PROJECT, DEFAULT_PROJECT_ID).orEmpty().trim().ifBlank { DEFAULT_PROJECT_ID },
            apiKey = p.getString(K_API_KEY, "").orEmpty().trim(),
            appId = p.getString(K_APP_ID, "").orEmpty().trim(),
            databaseUrl = p.getString(K_DB_URL, DEFAULT_DB_URL).orEmpty().trim().ifBlank { DEFAULT_DB_URL },
            adminEmail = p.getString(K_EMAIL, DEFAULT_ADMIN_EMAIL).orEmpty().trim().lowercase().ifBlank { DEFAULT_ADMIN_EMAIL }
        )
    }

    fun save(ctx: Context, cfg: AdminFirebaseConfig) {
        prefs(ctx).edit()
            .putString(K_PROJECT, cfg.projectId.trim())
            .putString(K_API_KEY, cfg.apiKey.trim())
            .putString(K_APP_ID, cfg.appId.trim())
            .putString(K_DB_URL, cfg.databaseUrl.trim())
            .putString(K_EMAIL, cfg.adminEmail.trim().lowercase())
            .apply()
    }

    fun ensureFirebaseInitialized(ctx: Context): Result<Unit> {
        val app = ctx.applicationContext
        if (runCatching { FirebaseApp.getApps(app).isNotEmpty() }.getOrDefault(false)) {
            return Result.success(Unit)
        }
        val cfg = load(app)
        if (!cfg.isValid) {
            return Result.failure(IllegalStateException("Enter Project ID, API Key, and App ID first."))
        }
        return runCatching {
            val builder = FirebaseOptions.Builder()
                .setProjectId(cfg.projectId)
                .setApiKey(cfg.apiKey)
                .setApplicationId(cfg.appId)
            if (cfg.databaseUrl.isNotBlank()) builder.setDatabaseUrl(cfg.databaseUrl)
            FirebaseApp.initializeApp(app, builder.build())
                ?: throw IllegalStateException("Firebase initialization returned null.")
            Unit
        }
    }

    fun reinitializeFirebase(ctx: Context, cfg: AdminFirebaseConfig): Result<Unit> {
        save(ctx, cfg)
        val app = ctx.applicationContext
        return runCatching {
            runCatching { FirebaseApp.getApps(app).forEach { it.delete() } }
            val builder = FirebaseOptions.Builder()
                .setProjectId(cfg.projectId.trim())
                .setApiKey(cfg.apiKey.trim())
                .setApplicationId(cfg.appId.trim())
            if (cfg.databaseUrl.isNotBlank()) builder.setDatabaseUrl(cfg.databaseUrl.trim())
            FirebaseApp.initializeApp(app, builder.build())
                ?: throw IllegalStateException("Firebase initialization failed.")
            Unit
        }
    }
}
