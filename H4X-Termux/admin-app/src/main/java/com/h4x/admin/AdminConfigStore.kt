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
    val adminEmail: String
) {
    val isValid: Boolean
        get() = projectId.isNotBlank() && apiKey.isNotBlank() && appId.isNotBlank()
}

/**
 * Stores dynamic Firebase config inside EncryptedSharedPreferences so no secrets
 * ever need to be hardcoded inside the public repository.
 * If admin-app/google-services.json is bundled instead, Firebase auto-initializes from it.
 */
object AdminConfigStore {
    private const val SECURE_PREFS = "sara_admin_secure"
    private const val FALLBACK_PREFS = "sara_admin_fallback"
    private const val K_PROJECT = "project_id"
    private const val K_API_KEY = "api_key"
    private const val K_APP_ID = "app_id"
    private const val K_EMAIL = "admin_email"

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
            projectId = p.getString(K_PROJECT, "").orEmpty().trim(),
            apiKey = p.getString(K_API_KEY, "").orEmpty().trim(),
            appId = p.getString(K_APP_ID, "").orEmpty().trim(),
            adminEmail = p.getString(K_EMAIL, "").orEmpty().trim().lowercase()
        )
    }

    fun save(ctx: Context, cfg: AdminFirebaseConfig) {
        prefs(ctx).edit()
            .putString(K_PROJECT, cfg.projectId.trim())
            .putString(K_API_KEY, cfg.apiKey.trim())
            .putString(K_APP_ID, cfg.appId.trim())
            .putString(K_EMAIL, cfg.adminEmail.trim().lowercase())
            .apply()
    }

    fun clear(ctx: Context) {
        prefs(ctx).edit().clear().apply()
    }

    fun hasBundledOrSavedFirebase(ctx: Context): Boolean {
        if (runCatching { FirebaseApp.getApps(ctx).isNotEmpty() }.getOrDefault(false)) return true
        return load(ctx).isValid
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
            val opts = FirebaseOptions.Builder()
                .setProjectId(cfg.projectId)
                .setApiKey(cfg.apiKey)
                .setApplicationId(cfg.appId)
                .setAuthDomain("${cfg.projectId}.firebaseapp.com")
                .build()
            FirebaseApp.initializeApp(app, opts)
                ?: throw IllegalStateException("Firebase initialization returned null.")
            Unit
        }
    }

    fun reinitializeFirebase(ctx: Context, cfg: AdminFirebaseConfig): Result<Unit> {
        save(ctx, cfg)
        val app = ctx.applicationContext
        return runCatching {
            runCatching { FirebaseApp.getApps(app).forEach { it.delete() } }
            val opts = FirebaseOptions.Builder()
                .setProjectId(cfg.projectId.trim())
                .setApiKey(cfg.apiKey.trim())
                .setApplicationId(cfg.appId.trim())
                .setAuthDomain("${cfg.projectId.trim()}.firebaseapp.com")
                .build()
            FirebaseApp.initializeApp(app, opts)
                ?: throw IllegalStateException("Firebase initialization failed.")
            Unit
        }
    }
}
