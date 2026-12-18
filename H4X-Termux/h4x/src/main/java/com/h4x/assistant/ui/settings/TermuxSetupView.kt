package com.h4x.assistant.ui.settings

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.h4x.assistant.tools.TermuxBridge
import com.h4x.assistant.ui.theme.H4XTypography
import com.h4x.assistant.ui.theme.LocalH4XPalette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Monochrome F-Droid Termux connection diagnostics, permission grant, setup command copy, and live test.
 */
@Composable
fun TermuxSetupView(
    onBack: () -> Unit
) {
    val palette = LocalH4XPalette.current
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()

    val bridge = remember { TermuxBridge(context.applicationContext) }
    var status by remember { mutableStateOf(bridge.diagnoseStatus()) }
    var copiedNote by remember { mutableStateOf(false) }
    var testing by remember { mutableStateOf(false) }
    var testResult by remember { mutableStateOf<String?>(null) }

    val permLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        status = bridge.diagnoseStatus()
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                status = bridge.diagnoseStatus()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.background)
            .safeDrawingPadding()
            .padding(horizontal = 24.dp, vertical = 12.dp)
    ) {
        SettingsTopBar(title = "termux", backLabel = "back", onBack = onBack)

        Spacer(modifier = Modifier.height(16.dp))

        TermuxStatusRow(
            label = "termux",
            value = when {
                !status.installed -> "not found"
                !status.bootstrapReady -> "open termux once"
                status.versionName.isNotBlank() -> "ready (${status.versionName})"
                else -> "ready"
            }
        )
        Spacer(modifier = Modifier.height(8.dp))

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(palette.secondary.copy(alpha = 0.09f))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null
                ) {
                    if (status.installed && !status.runCommandPermissionGranted) {
                        permLauncher.launch(TermuxBridge.PERM_RUN_COMMAND)
                    } else {
                        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                            data = Uri.fromParts("package", context.packageName, null)
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        }
                        context.startActivity(intent)
                    }
                }
                .padding(horizontal = 16.dp, vertical = 16.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "run_command permission",
                style = H4XTypography.bodyLight,
                color = palette.primary
            )
            Text(
                text = if (status.runCommandPermissionGranted) "granted" else "grant",
                style = H4XTypography.statusMono,
                color = if (status.runCommandPermissionGranted) palette.secondary else palette.primary
            )
        }
        Spacer(modifier = Modifier.height(8.dp))

        TermuxStatusRow(
            label = "screen fallback",
            value = if (status.accessibilityEnabled) "on" else "off"
        )

        Spacer(modifier = Modifier.height(20.dp))

        Text(
            text = "run once inside termux",
            style = H4XTypography.statusMono,
            color = palette.secondary
        )
        Spacer(modifier = Modifier.height(10.dp))

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(palette.secondary.copy(alpha = 0.10f))
                .padding(14.dp)
        ) {
            Text(
                text = TermuxBridge.SETUP_COMMAND,
                style = H4XTypography.bodyLight,
                color = palette.secondary
            )
        }

        Spacer(modifier = Modifier.height(14.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(24.dp)
        ) {
            Text(
                text = "open termux",
                style = H4XTypography.statusMono,
                color = palette.primary,
                modifier = Modifier
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) { bridge.openTermuxActivity() }
                    .padding(vertical = 6.dp)
            )

            Text(
                text = if (copiedNote) "copied" else "copy command",
                style = H4XTypography.statusMono,
                color = palette.primary,
                modifier = Modifier
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) {
                        clipboard.setText(AnnotatedString(TermuxBridge.SETUP_COMMAND))
                        copiedNote = true
                    }
                    .padding(vertical = 6.dp)
            )

            Text(
                text = if (testing) "testing..." else "test connection",
                style = H4XTypography.statusMono,
                color = palette.primary,
                modifier = Modifier
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) {
                        if (testing) return@clickable
                        testing = true
                        testResult = null
                        scope.launch {
                            val res = withContext(Dispatchers.IO) {
                                bridge.runCommand("echo h4x_ok")
                            }
                            status = bridge.diagnoseStatus()
                            val ok = res.get("ok")?.asBoolean == true
                            val mode = res.get("mode")?.asString.orEmpty()
                            val hint = res.get("hint")?.asString.orEmpty()
                            testResult = if (ok) {
                                "ok ($mode)"
                            } else {
                                hint.ifBlank { res.get("error")?.asString ?: "failed" }
                            }
                            testing = false
                        }
                    }
                    .padding(vertical = 6.dp)
            )
        }

        if (!testResult.isNullOrBlank()) {
            Spacer(modifier = Modifier.height(14.dp))
            Text(
                text = testResult.orEmpty(),
                style = H4XTypography.bodyLight,
                color = palette.primary
            )
        }
    }
}

@Composable
private fun TermuxStatusRow(label: String, value: String) {
    val palette = LocalH4XPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(palette.secondary.copy(alpha = 0.09f))
            .padding(horizontal = 16.dp, vertical = 16.dp),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = label,
            style = H4XTypography.bodyLight,
            color = palette.primary
        )
        Text(
            text = value,
            style = H4XTypography.statusMono,
            color = palette.secondary
        )
    }
}
