package com.h4x.assistant.ui.settings

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.h4x.assistant.service.AccessibilityGuardian
import com.h4x.assistant.service.H4XAccessibilityService
import com.h4x.assistant.ui.theme.H4XTypography
import com.h4x.assistant.ui.theme.LocalH4XPalette
import com.h4x.assistant.ui.theme.TextDropShadow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Diagnostics, OEM anti-kill guide, and optional WRITE_SECURE_SETTINGS auto-restore
 * setup so H4XAccessibilityService stops getting silently switched off.
 */
@SuppressLint("BatteryLife")
@Composable
fun AccessibilityExplainerView(
    onBack: () -> Unit
) {
    val palette = LocalH4XPalette.current
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()

    var diag by remember { mutableStateOf(H4XAccessibilityService.diagnose(context)) }
    var secureGranted by remember { mutableStateOf(AccessibilityGuardian.hasSecurePermission(context)) }
    var batteryOk by remember {
        val pm = context.getSystemService(PowerManager::class.java)
        mutableStateOf(pm?.isIgnoringBatteryOptimizations(context.packageName) == true)
    }
    var statusMsg by remember { mutableStateOf<String?>(null) }

    fun refreshStatus() {
        diag = H4XAccessibilityService.diagnose(context)
        secureGranted = AccessibilityGuardian.hasSecurePermission(context)
        val pm = context.getSystemService(PowerManager::class.java)
        batteryOk = pm?.isIgnoringBatteryOptimizations(context.packageName) == true
    }

    DisposableEffect(lifecycleOwner) {
        val obs = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) refreshStatus()
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }

    val bound = diag.isBound
    val listed = diag.isListedInSettings || diag.isReportedBySystem
    val adbCmd = remember { AccessibilityGuardian.adbCombinedCommand(context) }
    val adbRestrictedCmd = remember { AccessibilityGuardian.adbAllowRestrictedCommand(context) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .padding(horizontal = 24.dp, vertical = 12.dp)
    ) {
        SettingsTopBar(title = "phone control", backLabel = "back", onBack = onBack)

        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Spacer(modifier = Modifier.height(6.dp))

            SettingsSectionHeader(title = "Live Diagnostics", accent = palette.success)

            StatusLine(
                label = "Accessibility Service",
                value = when {
                    bound -> "Active"
                    listed -> "Suspended (re-toggle)"
                    else -> "Off"
                },
                valueColor = when {
                    bound -> palette.success
                    listed -> palette.warning
                    else -> palette.danger
                }
            )
            StatusLine(
                label = "Master Accessibility Switch",
                value = if (diag.isMasterEnabled) "ON" else "OFF",
                valueColor = if (diag.isMasterEnabled) palette.success else palette.danger
            )
            StatusLine(
                label = "System Service List",
                value = if (diag.isReportedBySystem) "Bound by Android" else if (listed) "Listed / Unbound" else "Not enabled",
                valueColor = if (diag.isReportedBySystem) palette.success else if (listed) palette.warning else palette.danger
            )
            StatusLine(
                label = "Auto-Restore Permission",
                value = if (secureGranted) "Granted (auto-heals)" else "Not granted",
                valueColor = if (secureGranted) palette.success else palette.warning
            )
            StatusLine(
                label = "Battery Exemption",
                value = if (batteryOk) "Unrestricted" else "Restricted (kills service)",
                valueColor = if (batteryOk) palette.success else palette.warning
            )

            if (!statusMsg.isNullOrBlank()) {
                Text(
                    text = statusMsg!!,
                    style = H4XTypography.captionMono,
                    color = palette.accentCyan
                )
            }

            if (secureGranted && !bound) {
                ActionLine(
                    label = "Try Auto-Restore Now",
                    action = "run",
                    accent = palette.success
                ) {
                    statusMsg = "Trying to rebind service…"
                    scope.launch {
                        val ok = withContext(Dispatchers.IO) {
                            AccessibilityGuardian.ensureEnabled(context)
                        }
                        refreshStatus()
                        statusMsg = if (ok) "Restored & active!" else "Could not rebind — toggle in Accessibility."
                    }
                }
            }

            ActionLine(
                label = "1. Battery → Unrestricted",
                action = if (batteryOk) "done" else "fix",
                accent = if (batteryOk) palette.success else palette.warning
            ) {
                val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                    data = Uri.parse("package:${context.packageName}")
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                runCatching { context.startActivity(intent) }.onFailure {
                    runCatching { context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
                }
            }

            ActionLine(
                label = "2. App Info (Allow restricted / Lock / Auto-launch)",
                action = "open",
                accent = palette.primary
            ) {
                val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                    data = Uri.fromParts("package", context.packageName, null)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                runCatching { context.startActivity(intent) }
            }

            ActionLine(
                label = "3. Open Accessibility Settings",
                action = "open",
                accent = palette.accentCyan
            ) {
                runCatching {
                    context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
            }

            SettingsSectionHeader(title = "Permanent Auto-Heal (ADB One-Time)", accent = palette.accentViolet)
            Text(
                text = "Without this permission, Android blocks apps from turning Accessibility back on automatically. Run this once from PC/ADB or Shizuku so Sara auto-restores it silently whenever Realme/MIUI/Vivo kills it:",
                style = H4XTypography.captionMono,
                color = palette.secondary
            )
            Text(
                text = adbCmd,
                style = TextStyle(
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.5.sp,
                    lineHeight = 16.sp,
                    color = palette.accentCyan,
                    shadow = TextDropShadow
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) {
                        clipboard.setText(AnnotatedString(adbCmd))
                        statusMsg = "ADB command copied!"
                    }
                    .padding(vertical = 4.dp)
            )
            ActionLine(
                label = "Copy Combined ADB Fix (Unblock + Auto-Heal)",
                action = "copy",
                accent = palette.accentViolet
            ) {
                clipboard.setText(AnnotatedString(adbCmd))
                statusMsg = "Combined ADB command copied!"
            }
            ActionLine(
                label = "Copy Restricted-Settings Fix Only",
                action = "copy",
                accent = palette.accentCyan
            ) {
                clipboard.setText(AnnotatedString(adbRestrictedCmd))
                statusMsg = "Restricted settings ADB command copied!"
            }

            SettingsSectionHeader(title = "Why Phone Turns It Off (OEM Fix)", accent = palette.accentMagenta)
            Text(
                text = "• Lock Sara/Termux in Recents (swipe down / padlock).\n" +
                    "• Battery → Unrestricted / Allow background activity.\n" +
                    "• App Info → Turn OFF \"Pause app activity if unused\".\n" +
                    "• Realme / Oppo / Xiaomi / Vivo: Enable Auto-launch.\n" +
                    "• Android 13–15 APK installs: App Info → 3 dots → Allow restricted settings.\n" +
                    "• \"Can't complete action during call\": End active call/VoIP, stop Sara live mic, or toggle Airplane Mode for 10s.",
                style = H4XTypography.captionMono,
                color = palette.primary.copy(alpha = 0.92f)
            )

            Spacer(modifier = Modifier.height(20.dp))
        }
    }
}

@Composable
private fun StatusLine(
    label: String,
    value: String,
    valueColor: androidx.compose.ui.graphics.Color
) {
    val palette = LocalH4XPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(text = label, style = H4XTypography.captionMono, color = palette.secondary)
        Text(text = value, style = H4XTypography.captionMono, color = valueColor)
    }
}

@Composable
private fun ActionLine(
    label: String,
    action: String,
    accent: androidx.compose.ui.graphics.Color,
    onClick: () -> Unit
) {
    val palette = LocalH4XPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick
            )
            .padding(vertical = 10.dp),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(text = label, style = H4XTypography.bodyLight, color = palette.primary, modifier = Modifier.weight(1f))
        Text(text = action, style = H4XTypography.statusMono, color = accent)
    }
}
