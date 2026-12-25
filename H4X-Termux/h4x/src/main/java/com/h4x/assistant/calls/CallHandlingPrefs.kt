package com.h4x.assistant.calls

import android.app.role.RoleManager
import android.content.Context
import android.os.Build
import com.h4x.assistant.data.H4XPreferences

/**
 * Preferences for Equal AI-style incoming call screening, carrier conditional
 * forwarding, and self-hosted AI call summary backend sync.
 */
object CallHandlingPrefs {

    const val MODE_OFF = "off"
    const val MODE_NOTIFY = "notify_only"
    const val MODE_UNKNOWN = "unknown"
    const val MODE_ALL = "all"

    private const val PREFS_NAME = "h4x_call_handling"
    private const val KEY_MODE = "mode"
    private const val KEY_FORWARD_NUMBER = "forwarding_number"
    private const val KEY_BACKEND_URL = "backend_url"
    private const val KEY_LAST_SYNC_MS = "last_sync_ms"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun getMode(context: Context): String =
        prefs(context).getString(KEY_MODE, MODE_OFF) ?: MODE_OFF

    fun setMode(context: Context, mode: String) {
        val valid = when (mode) {
            MODE_NOTIFY, MODE_UNKNOWN, MODE_ALL -> mode
            else -> MODE_OFF
        }
        prefs(context).edit().putString(KEY_MODE, valid).apply()
    }

    fun getForwardingNumber(context: Context): String =
        prefs(context).getString(KEY_FORWARD_NUMBER, "").orEmpty().trim()

    fun setForwardingNumber(context: Context, number: String) {
        val cleaned = number.replace(Regex("[^+0-9]"), "")
        prefs(context).edit().putString(KEY_FORWARD_NUMBER, cleaned).apply()
    }

    fun getBackendUrl(context: Context): String =
        prefs(context).getString(KEY_BACKEND_URL, "").orEmpty().trim().trimEnd('/')

    fun setBackendUrl(context: Context, url: String) {
        prefs(context).edit().putString(KEY_BACKEND_URL, url.trim().trimEnd('/')).apply()
    }

    fun getBackendToken(context: Context): String =
        H4XPreferences(context.applicationContext).getCallBackendToken()

    fun setBackendToken(context: Context, token: String) {
        H4XPreferences(context.applicationContext).setCallBackendToken(token)
    }

    fun getLastSyncMs(context: Context): Long =
        prefs(context).getLong(KEY_LAST_SYNC_MS, 0L)

    fun setLastSyncMs(context: Context, ts: Long) {
        prefs(context).edit().putLong(KEY_LAST_SYNC_MS, ts).apply()
    }

    fun isCallScreeningRoleHeld(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val rm = context.getSystemService(RoleManager::class.java)
            rm?.isRoleHeld(RoleManager.ROLE_CALL_SCREENING) == true
        } else {
            false
        }
    }

    fun modeLabel(mode: String): String = when (mode) {
        MODE_NOTIFY -> "Notify"
        MODE_UNKNOWN -> "Unknown → AI"
        MODE_ALL -> "All → AI"
        else -> "Off"
    }
}
