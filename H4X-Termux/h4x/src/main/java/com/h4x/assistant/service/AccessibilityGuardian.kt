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
 * Keeps phone control (accessibility) switched on without spamming the user:
 *
 * 1. If WRITE_SECURE_SETTINGS was granted via adb, silently toggles & rebinds H4XAccessibilityService
 *    whenever Android / Realme switches it off or leaves it unbound after an APK update.
 * 2. Otherwise, ONLY if Accessibility was previously enabled and unexpectedly dropped, posts a
 *    single silent notification with both an Accessibility Settings tap and a "Mute alerts" button.
 */
object AccessibilityGuardian {

    private const val CHANNEL_ID = "h4x_alerts_quiet"
    private const val NOTIF_ID = 4107
    private const val NOTIFY_GAP_MS = 6L * 60L * 60L * 1000L // max once per 6h per drop

    @Volatile
    private var lastNoticeMs = 0L

    @Volatile
    private var notifiedCurrentDrop = false

    @Volatile
    private var wasEverConnected = false

    fun hasSecurePermission(context: Context): Boolean =
        context.checkSelfPermission(android.Manifest.permission.WRITE_SECURE_SETTINGS) ==
            PackageManager.PERMISSION_GRANTED

    private fun component(context: Context): String =
        ComponentName(context, H4XAccessibilityService::class.java).flattenToString()

    private fun componentShort(context: Context): String =
        ComponentName(context, H4XAccessibilityService::class.java).flattenToShortString()

    private fun matchesComponent(entry: String, context: Context): Boolean =
        entry.equals(component(context), ignoreCase = true) ||
            entry.equals(componentShort(context), ignoreCase = true)

    private fun enabledList(context: Context): List<String> =
        (Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
            ?: "").split(':').filter { it.isNotBlank() }

    fun adbGrantCommand(context: Context): String =
        "adb shell pm grant ${context.packageName} android.permission.WRITE_SECURE_SETTINGS"

    fun adbAllowRestrictedCommand(context: Context): String =
        "adb shell appops set ${context.packageName} ACCESS_RESTRICTED_SETTINGS allow"

    fun adbCombinedCommand(context: Context): String =
        "${adbAllowRestrictedCommand(context)} && ${adbGrantCommand(context)}"

    @Volatile
    private var lastAutoHealAttemptMs = 0L

    /**
     * Fast, throttled recovery attempt used by ScreenInspector / tools right before surfacing
     * an accessibility_disabled error. Safe to call from any background thread.
     */
    fun tryQuickRecover(context: Context): Boolean {
        if (H4XAccessibilityService.instance != null) return true
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - lastAutoHealAttemptMs < 3500L) return false
        lastAutoHealAttemptMs = now
        val app = context.applicationContext
        if (!hasSecurePermission(app)) return false
        return ensureEnabled(app)
    }

    fun onConnected(context: Context) {
        wasEverConnected = true
        notifiedCurrentDrop = false
        H4XPreferences(context.applicationContext).markAccessibilityConnected()
        clearNotice(context)
    }

    fun onDisconnected(context: Context) {
        Thread {
            runCatching { Thread.sleep(1500L) }
            ensureEnabled(context)
        }.start()
    }

    /** Safe to call from any background thread. */
    @Synchronized
    fun ensureEnabled(context: Context): Boolean {
        val app = context.applicationContext
        if (H4XAccessibilityService.instance != null) {
            notifiedCurrentDrop = false
            clearNotice(app)
            return true
        }
        val prefs = H4XPreferences(app)
        val listedInSettings = enabledList(app).any { matchesComponent(it, app) }

        // Only guard/alert if keep-alive is ON and the user actually turned Accessibility on before.
        val wanted = prefs.isAccessibilityKeepAlive() &&
            (wasEverConnected || prefs.wasAccessibilityEverConnected() || listedInSettings)
        if (!wanted) {
            clearNotice(app)
            return false
        }

        if (hasSecurePermission(app)) {
            repeat(3) { attempt ->
                val rebound = runCatching {
                    val comp = component(app)
                    val cr = app.contentResolver
                    val current = enabledList(app)
                    // First ensure global accessibility master flag is ON.
                    Settings.Secure.putInt(cr, Settings.Secure.ACCESSIBILITY_ENABLED, 1)
                    if (current.any { matchesComponent(it, app) }) {
                        val without = current.filterNot { matchesComponent(it, app) }
                        Settings.Secure.putString(
                            cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, without.joinToString(":")
                        )
                        Thread.sleep(450L + attempt * 300L)
                    }
                    val now = enabledList(app).filterNot { matchesComponent(it, app) } + comp
                    Settings.Secure.putString(
                        cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, now.joinToString(":")
                    )
                    Settings.Secure.putInt(cr, Settings.Secure.ACCESSIBILITY_ENABLED, 1)
                    // Wait long enough for slow OEM AccessibilityManagerService rebind (ColorOS/MIUI/Vivo).
                    Thread.sleep(800L + attempt * 400L)
                    H4XAccessibilityService.instance != null
                }.getOrDefault(false)
                if (rebound) {
                    notifiedCurrentDrop = false
                    clearNotice(app)
                    return true
                }
            }
        }

        postNotice(app, listedButUnbound = listedInSettings)
        return false
    }

    fun clearNotice(context: Context) {
        runCatching {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.cancel(NOTIF_ID)
        }
    }

    private fun postNotice(context: Context, listedButUnbound: Boolean) {
        val now = System.currentTimeMillis()
        if (notifiedCurrentDrop && (now - lastNoticeMs) < NOTIFY_GAP_MS) return
        notifiedCurrentDrop = true
        lastNoticeMs = now

        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && nm.getNotificationChannel(CHANNEL_ID) == null) {
            val ch = NotificationChannel(CHANNEL_ID, "Sara Phone Control Alerts", NotificationManager.IMPORTANCE_LOW).apply {
                setSound(null, null)
                setShowBadge(false)
            }
            nm.createNotificationChannel(ch)
        }
        val open = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val pending = PendingIntent.getActivity(
            context, 41, open, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val muteIntent = Intent(context, H4XForegroundService::class.java).apply {
            action = H4XForegroundService.ACTION_MUTE_A11Y_ALERTS
        }
        val mutePending = PendingIntent.getService(
            context, 42, muteIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val bodyText = if (listedButUnbound) {
            "Tap to toggle Sara off and back on in Accessibility (Realme suspended it)"
        } else {
            "Tap to turn it back on, or tap Mute alerts"
        }

        val n = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_h4x_notif)
            .setContentTitle("Sara phone control is off")
            .setContentText(bodyText)
            .setContentIntent(pending)
            .addAction(0, "Mute alerts", mutePending)
            .setAutoCancel(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
        runCatching { nm.notify(NOTIF_ID, n) }
    }
}
