package com.h4x.assistant.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.database.ContentObserver
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.provider.Settings
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import com.h4x.assistant.MainActivity
import com.h4x.assistant.R

/**
 * Microphone foreground service holding a PARTIAL_WAKE_LOCK for screen-off wake-word detection.
 */
class H4XForegroundService : Service() {

    private var wakeLock: PowerManager.WakeLock? = null
    private var watchdogThread: HandlerThread? = null
    private var watchdogHandler: Handler? = null
    private var a11yObserver: ContentObserver? = null
    private var unlockReceiver: android.content.BroadcastReceiver? = null
    private var callMonitor: CallStateMonitor? = null

    private val watchdogTick = object : Runnable {
        override fun run() {
            // Every 30 s: make sure the wake word is listening again and phone control is still on.
            runCatching { H4XController.getInstance(applicationContext).ensureWakeListeningIfStandby() }
            runCatching { AccessibilityGuardian.ensureEnabled(applicationContext) }
            runCatching {
                if (com.h4x.assistant.calls.CallHandlingPrefs.getBackendUrl(applicationContext).isNotBlank()) {
                    com.h4x.assistant.calls.CallSummaryStore.syncFromBackend(applicationContext, notifyNew = true)
                }
            }
            watchdogHandler?.postDelayed(this, WATCHDOG_MS)
        }
    }

    private fun startWatchdog() {
        if (watchdogThread != null) return
        val t = HandlerThread("H4XWatchdog").apply { start() }
        watchdogThread = t
        val h = Handler(t.looper)
        watchdogHandler = h
        h.postDelayed(watchdogTick, WATCHDOG_MS)

        val observer = object : ContentObserver(h) {
            override fun onChange(selfChange: Boolean) {
                // Accessibility list changed: re-check shortly (lets Android finish its own change first).
                h.postDelayed({
                    runCatching { AccessibilityGuardian.ensureEnabled(applicationContext) }
                }, 800L)
            }
        }
        a11yObserver = observer
        runCatching {
            contentResolver.registerContentObserver(
                Settings.Secure.getUriFor(Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES),
                false,
                observer
            )
        }

        // Re-check immediately when screen turns on / unlocks (OEMs often suspend Accessibility while idle).
        val receiver = object : android.content.BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                h.postDelayed({
                    runCatching { AccessibilityGuardian.ensureEnabled(applicationContext) }
                }, 600L)
            }
        }
        unlockReceiver = receiver
        val filter = android.content.IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
        }
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                registerReceiver(receiver, filter)
            }
        }
    }

    private fun stopWatchdog() {
        unlockReceiver?.let { r -> runCatching { unregisterReceiver(r) } }
        unlockReceiver = null
        a11yObserver?.let { o -> runCatching { contentResolver.unregisterContentObserver(o) } }
        a11yObserver = null
        watchdogHandler?.removeCallbacksAndMessages(null)
        watchdogHandler = null
        watchdogThread?.quitSafely()
        watchdogThread = null
    }

    override fun onCreate() {
        super.onCreate()
        ensureChannel()
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "H4X::WakeWordLock").apply {
            setReferenceCounted(false)
            acquire()
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP_TASK -> {
                H4XController.getInstance(this).cancelActiveTask()
                updateNotification(taskRunning = false)
                return START_STICKY
            }
            ACTION_UPDATE_TASK -> {
                val running = intent.getBooleanExtra(EXTRA_TASK_RUNNING, false)
                updateNotification(taskRunning = running)
                return START_STICKY
            }
            ACTION_SHOW_INCOMING_CALL -> {
                postIncomingCallNotification()
                return START_STICKY
            }
            ACTION_DISMISS_INCOMING_CALL -> {
                cancelIncomingCallNotification()
                return START_STICKY
            }
            ACTION_DECLINE_CALL -> {
                cancelIncomingCallNotification()
                H4XController.getInstance(applicationContext).declineIncomingCall()
                return START_STICKY
            }
            ACTION_MUTE_A11Y_ALERTS -> {
                com.h4x.assistant.data.H4XPreferences(applicationContext).setAccessibilityKeepAlive(false)
                AccessibilityGuardian.clearNotice(applicationContext)
                return START_STICKY
            }
        }

        val notification = buildNotification(taskRunning = false)
        val startedFg = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
            true
        }.getOrElse {
            runCatching {
                startForeground(NOTIFICATION_ID, notification)
                true
            }.getOrDefault(false)
        }
        if (!startedFg) {
            stopSelf()
            return START_NOT_STICKY
        }

        startWatchdog()
        if (callMonitor == null) {
            callMonitor = CallStateMonitor(applicationContext).also { it.start() }
        }
        val controller = H4XController.getInstance(this)
        controller.ensureWakeListeningIfStandby()
        H4XFloatingOverlayService.sync(this, controller.prefs.isFloatingOverlayEnabled())
        return START_STICKY
    }

    override fun onDestroy() {
        super.onDestroy()
        callMonitor?.stop()
        callMonitor = null
        stopWatchdog()
        runCatching {
            if (wakeLock?.isHeld == true) {
                wakeLock?.release()
            }
        }
        wakeLock = null
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun updateNotification(taskRunning: Boolean) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIFICATION_ID, buildNotification(taskRunning))
    }

    private fun buildNotification(taskRunning: Boolean): Notification {
        val openAppIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val contentPending = PendingIntent.getActivity(
            this,
            1,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val subtitle = if (taskRunning) "running phone task" else "listening for hey sara"
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_h4x_notif)
            .setContentTitle(getString(R.string.h4x_app_name))
            .setContentText(subtitle)
            .setContentIntent(contentPending)
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)

        if (taskRunning) {
            val stopIntent = Intent(this, H4XForegroundService::class.java).apply {
                action = ACTION_STOP_TASK
            }
            val stopPending = PendingIntent.getService(
                this,
                2,
                stopIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            builder.addAction(0, "Stop", stopPending)
        }

        return builder.build()
    }

    private fun ensureChannel() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.h4x_app_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                setShowBadge(false)
                setSound(null, null)
            }
            nm.createNotificationChannel(channel)
        }
        if (nm.getNotificationChannel(CALL_CHANNEL_ID) == null) {
            val callChannel = NotificationChannel(
                CALL_CHANNEL_ID,
                "H4X Calls",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Full-screen incoming voice call alerts for H4X"
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                setShowBadge(false)
                setSound(null, null)
                enableVibration(true)
            }
            nm.createNotificationChannel(callChannel)
        }
    }

    private fun postIncomingCallNotification() {
        ensureChannel()
        val fullScreenIntent = com.h4x.assistant.ui.call.CallActivity.createIntent(this, autoAnswer = false)
        val fullScreenPending = PendingIntent.getActivity(
            this,
            10,
            fullScreenIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val answerIntent = com.h4x.assistant.ui.call.CallActivity.createIntent(this, autoAnswer = true)
        val answerPending = PendingIntent.getActivity(
            this,
            11,
            answerIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val declineIntent = Intent(this, H4XForegroundService::class.java).apply {
            action = ACTION_DECLINE_CALL
        }
        val declinePending = PendingIntent.getService(
            this,
            12,
            declineIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(this, CALL_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_h4x_notif)
            .setContentTitle("H4X")
            .setContentText("Incoming voice call")
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setAutoCancel(false)
            .setContentIntent(fullScreenPending)
            .setFullScreenIntent(fullScreenPending, true)
            .addAction(0, "Decline", declinePending)
            .addAction(0, "Answer", answerPending)
            .build()

        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(CALL_NOTIFICATION_ID, notification)
    }

    private fun cancelIncomingCallNotification() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.cancel(CALL_NOTIFICATION_ID)
    }

    companion object {
        private const val CHANNEL_ID = "h4x_wake_channel"
        private const val CALL_CHANNEL_ID = "h4x_call_channel"
        private const val NOTIFICATION_ID = 1001
        private const val CALL_NOTIFICATION_ID = 1002
        private const val ACTION_STOP_TASK = "com.h4x.assistant.ACTION_STOP_TASK"
        private const val ACTION_UPDATE_TASK = "com.h4x.assistant.ACTION_UPDATE_TASK"
        private const val ACTION_SHOW_INCOMING_CALL = "com.h4x.assistant.ACTION_SHOW_INCOMING_CALL"
        private const val ACTION_DISMISS_INCOMING_CALL = "com.h4x.assistant.ACTION_DISMISS_INCOMING_CALL"
        private const val ACTION_DECLINE_CALL = "com.h4x.assistant.ACTION_DECLINE_CALL"
        const val ACTION_MUTE_A11Y_ALERTS = "com.h4x.assistant.ACTION_MUTE_A11Y_ALERTS"
        private const val EXTRA_TASK_RUNNING = "task_running"
        private const val WATCHDOG_MS = 30_000L

        fun updateNotificationState(context: Context, taskRunning: Boolean) {
            val intent = Intent(context, H4XForegroundService::class.java).apply {
                action = ACTION_UPDATE_TASK
                putExtra(EXTRA_TASK_RUNNING, taskRunning)
            }
            runCatching { context.startService(intent) }
        }

        fun showIncomingCallNotification(context: Context) {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (nm.getNotificationChannel(CALL_CHANNEL_ID) == null) {
                val callChannel = NotificationChannel(
                    CALL_CHANNEL_ID,
                    "H4X Calls",
                    NotificationManager.IMPORTANCE_HIGH
                ).apply {
                    description = "Full-screen incoming voice call alerts for H4X"
                    lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                    setShowBadge(false)
                    setSound(null, null)
                    enableVibration(true)
                }
                nm.createNotificationChannel(callChannel)
            }
            val fullScreenIntent = com.h4x.assistant.ui.call.CallActivity.createIntent(context, autoAnswer = false)
            val fullScreenPending = PendingIntent.getActivity(
                context,
                10,
                fullScreenIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val answerIntent = com.h4x.assistant.ui.call.CallActivity.createIntent(context, autoAnswer = true)
            val answerPending = PendingIntent.getActivity(
                context,
                11,
                answerIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val declineIntent = Intent(context, H4XForegroundService::class.java).apply {
                action = ACTION_DECLINE_CALL
            }
            val declinePending = PendingIntent.getService(
                context,
                12,
                declineIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val notification = NotificationCompat.Builder(context, CALL_CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_h4x_notif)
                .setContentTitle("H4X")
                .setContentText("Incoming voice call")
                .setCategory(NotificationCompat.CATEGORY_CALL)
                .setPriority(NotificationCompat.PRIORITY_MAX)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setOngoing(true)
                .setAutoCancel(false)
                .setContentIntent(fullScreenPending)
                .setFullScreenIntent(fullScreenPending, true)
                .addAction(0, "Decline", declinePending)
                .addAction(0, "Answer", answerPending)
                .build()
            runCatching { nm.notify(CALL_NOTIFICATION_ID, notification) }
        }

        fun dismissIncomingCallNotification(context: Context) {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            runCatching { nm.cancel(CALL_NOTIFICATION_ID) }
        }
    }
}
