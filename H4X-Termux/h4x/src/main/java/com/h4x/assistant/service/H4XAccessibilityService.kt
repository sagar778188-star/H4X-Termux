package com.h4x.assistant.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.HandlerThread
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager

/**
 * Accessibility service backing ScreenInspector and screen-control tools on a dedicated HandlerThread.
 * Kept deliberately light (few event types, no work in callbacks) so the system never kills it,
 * and guarded by [AccessibilityGuardian] which re-enables it if it still gets switched off.
 */
class H4XAccessibilityService : AccessibilityService() {

    private var handlerThread: HandlerThread? = null
    private var serviceHandler: Handler? = null

    override fun onServiceConnected() {
        super.onServiceConnected()
        // A reconnect must not leak the previous worker thread.
        handlerThread?.quitSafely()
        val thread = HandlerThread("H4XAccessibilityThread").apply { start() }
        handlerThread = thread
        serviceHandler = Handler(thread.looper)
        instance = this
        runCatching { AccessibilityGuardian.onConnected(applicationContext) }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Ultra-light signal only (no binder calls): tracks foreground app + frame change seq.
        val pkg = event?.packageName?.toString()
        if (!pkg.isNullOrEmpty() && pkg != packageName) {
            if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
                currentForegroundPackage = pkg
            }
            screenChangeSeq++
        }
    }

    override fun onInterrupt() {
        // Nothing ongoing to interrupt.
    }

    override fun onUnbind(intent: Intent?): Boolean {
        if (instance === this) {
            instance = null
        }
        runCatching { AccessibilityGuardian.onDisconnected(applicationContext) }
        // Return true so Android invokes onRebind() cleanly after temporary OEM suspension.
        return true
    }

    override fun onRebind(intent: Intent?) {
        super.onRebind(intent)
        if (handlerThread == null || handlerThread?.isAlive != true) {
            val thread = HandlerThread("H4XAccessibilityThread").apply { start() }
            handlerThread = thread
            serviceHandler = Handler(thread.looper)
        }
        instance = this
        runCatching { AccessibilityGuardian.onConnected(applicationContext) }
    }

    override fun onDestroy() {
        super.onDestroy()
        if (instance === this) {
            instance = null
        }
        handlerThread?.quitSafely()
        handlerThread = null
        serviceHandler = null
    }

    fun getInspectorHandler(): Handler? = serviceHandler

    data class Diagnostics(
        val isBound: Boolean,
        val isListedInSettings: Boolean,
        val isMasterEnabled: Boolean,
        val isReportedBySystem: Boolean
    ) {
        val isFullyActive: Boolean get() = isBound && isMasterEnabled
        val isSuspended: Boolean get() = !isBound && (isListedInSettings || isReportedBySystem)
    }

    companion object {
        @Volatile
        var instance: H4XAccessibilityService? = null
            private set

        @Volatile
        var screenChangeSeq: Long = 0L
            private set

        @Volatile
        var currentForegroundPackage: String = ""
            private set

        fun diagnose(context: Context): Diagnostics {
            val comp = ComponentName(context, H4XAccessibilityService::class.java)
            val full = comp.flattenToString()
            val short = comp.flattenToShortString()
            val bound = instance != null
            val masterOn = runCatching {
                Settings.Secure.getInt(context.contentResolver, Settings.Secure.ACCESSIBILITY_ENABLED, 0) == 1
            }.getOrDefault(false)
            val enabledServices = runCatching {
                Settings.Secure.getString(
                    context.contentResolver,
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
                )
            }.getOrNull().orEmpty()
            val listed = enabledServices.split(':').any { entry ->
                entry.equals(full, ignoreCase = true) || entry.equals(short, ignoreCase = true)
            }
            val reported = runCatching {
                val am = context.getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager
                val list = am?.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK).orEmpty()
                list.any { info ->
                    val si = info.resolveInfo?.serviceInfo ?: return@any false
                    si.packageName == context.packageName && si.name == H4XAccessibilityService::class.java.name
                }
            }.getOrDefault(false)
            return Diagnostics(
                isBound = bound,
                isListedInSettings = listed,
                isMasterEnabled = masterOn || reported || bound,
                isReportedBySystem = reported
            )
        }

        fun isEnabled(context: Context): Boolean {
            val diag = diagnose(context)
            return diag.isBound || (diag.isMasterEnabled && (diag.isListedInSettings || diag.isReportedBySystem))
        }
    }
}
