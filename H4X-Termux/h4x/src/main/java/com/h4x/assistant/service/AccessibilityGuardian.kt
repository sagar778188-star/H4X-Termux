package com.h4x.assistant.service

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.core.app.NotificationCompat
import com.h4x.assistant.R
import com.h4x.assistant.data.H4XPreferences

/**
 * Keeps phone control (accessibility) switched on.
 *
 * 1. If WRITE_SECURE_SETTINGS was granted once through adb, the app turns its own service
 *    back on silently whenever Android or the phone's battery manager switches it off.
 *      adb shell pm grant <package> android.permission.WRITE_SECURE_SETTINGS
 * 2. Without that permission it posts a one-tap notification that opens the Accessibility page.
 */
object AccessibilityGuardian {

    private const val CHANNEL_ID = "h4x_alerts"
    private const val NOTIF_ID = 4107
    private const val NOTIFY_GAP_MS = 10 * 60 * 1000L

    @Volatile
    private var lastNoticeMs = 0L

    @Volatile
    private var wasEverConnected = false

    fun hasSecurePermission(context: Context): Boolean =
        context.checkSelfPermission(android.Manifest.permission.WRITE_SECURE_SETTINGS) ==
            PackageManager.PERMISSION_GRANTED

    private fun component(context: Context): String =
        ComponentName(context, H4XAccessibilityService::class.java).flattenToString()

    private fun enabledList(context: Context): List<String> =
        (Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
            ?: "").split(':').filter { it.isNotBlank() }

    fun onConnected(context: Context) {
        wasEverConnected = true
        clearNotice(context)
    }

    fun onDisconnected(context: Context) {
        // Give Android a moment (e.g. app update) before reacting.
        Thread {
            runCatching { Thread.sleep(1500L) }
            ensureEnabled(context)
        }.start()
    }

    /** Safe to call from any background thread, as often as you like. */
    @Synchronized
    fun ensureEnabled(context: Context): Boolean {
        val app = context.applicationContext
        if (H4XAccessibilityService.instance != null) {
            clearNotice(app)
            return true
        }
        val prefs = H4XPreferences(app)
        // Only fight to keep it on if the user ever turned it on and wants it kept on.
        val wanted = prefs.isAccessibilityKeepAlive() &&
            (wasEverConnected || prefs.hasShownAccessibilityPrompt() || enabledList(app).any {
                it.equals(component(app), true)
            })
        if (!wanted) return false

        if (hasSecurePermission(app)) {
            return runCatching {
                val comp = component(app)
                val cr = app.contentResolver
                val current = enabledList(app)
                val listed = current.any { it.equals(comp, true) }
                if (listed) {
                    // Listed but not bound: toggle it off and on so Android rebinds it.
                    val without = current.filterNot { it.equals(comp, true) }
                    Settings.Secure.putString(
                        cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, without.joinToString(":")
                    )
                    Thread.sleep(350L)
                }
                val now = enabledList(app).filterNot { it.equals(comp, true) } + comp
                Settings.Secure.putString(
                    cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, now.joinToString(":")
                )
                Settings.Secure.putInt(cr, Settings.Secure.ACCESSIBILITY_ENABLED, 1)
                true
            }.getOrDefault(false)
        }

        postNotice(app)
        return false
    }

    private fun postNotice(context: Context) {
        val now = System.currentTimeMillis()
        if (now - lastNoticeMs < NOTIFY_GAP_MS) return
        lastNoticeMs = now
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && nm.getNotificationChannel(CHANNEL_ID) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "H4X alerts", NotificationManager.IMPORTANCE_HIGH)
            )
        }
        val open = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val pending = PendingIntent.getActivity(
            context, 41, open, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val n = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_h4x_notif)
            .setContentTitle("H4X phone control is off")
            .setContentText("Tap to turn it back on")
            .setContentIntent(pending)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .build()
        runCatching { nm.notify(NOTIF_ID, n) }
    }

    private fun clearNotice(context: Context) {
        runCatching {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.cancel(NOTIF_ID)
        }
    }
}
