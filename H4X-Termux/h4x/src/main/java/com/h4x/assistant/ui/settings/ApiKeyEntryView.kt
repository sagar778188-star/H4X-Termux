package com.h4x.assistant.ui.settings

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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.h4x.assistant.live.GeminiLiveClient
import com.h4x.assistant.ui.theme.H4XTypography
import com.h4x.assistant.ui.theme.LocalH4XPalette
import kotlinx.coroutines.launch

/**
 * Dual Gemini API key manager with independent ON/OFF switches.
 * Borderless translucent liquid-glass layout directly over the live wallpaper.
 * - First enabled non-blank key is Primary (Active).
 * - Second enabled non-blank key acts as automatic Standby / Fallback on quota/auth errors.
 */
@Composable
fun ApiKeyEntryView(
    initialKey1: String,
    initialKey2: String = "",
    initialEnabled1: Boolean = true,
    initialEnabled2: Boolean = true,
    onSave: (key1: String, enabled1: Boolean, key2: String, enabled2: Boolean) -> Unit,
    onClear1: () -> Unit,
    onClear2: () -> Unit = {},
    onCancel: () -> Unit
) {
    val palette = LocalH4XPalette.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()

    var draft1 by remember { mutableStateOf(initialKey1) }
    var draft2 by remember { mutableStateOf(initialKey2) }
    var enabled1 by remember { mutableStateOf(initialEnabled1) }
    var enabled2 by remember { mutableStateOf(initialEnabled2) }

    var testStatus1 by remember { mutableStateOf<String?>(null) }
    var testStatus2 by remember { mutableStateOf<String?>(null) }
    var testing1 by remember { mutableStateOf(false) }
    var testing2 by remember { mutableStateOf(false) }

    val k1Active = enabled1 && draft1.isNotBlank()
    val k2Active = enabled2 && draft2.isNotBlank()

    val roleLabel1 = when {
        k1Active -> "ACTIVE"
        draft1.isBlank() -> "EMPTY"
        else -> "OFF"
    }
    val roleLabel2 = when {
        k2Active && !k1Active -> "ACTIVE"
        k2Active && k1Active -> "FALLBACK"
        draft2.isBlank() -> "EMPTY"
        else -> "OFF"
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .padding(horizontal = 22.dp, vertical = 12.dp)
    ) {
        SettingsTopBar(title = "API Keys", backLabel = "Cancel", onBack = onCancel)

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            Text(
                text = "Add up to 2 Gemini API keys. Toggle each key ON/OFF to pick which key runs right now — if both are ON, Key 2 backs up Key 1 automatically.",
                style = H4XTypography.captionMono,
                color = palette.secondary.copy(alpha = 0.9f)
            )

            // === API KEY 1 ===
            ApiKeySlotSection(
                title = "API Key 1 (Primary)",
                badge = roleLabel1,
                badgeColor = when (roleLabel1) {
                    "ACTIVE" -> palette.success
                    "OFF" -> palette.warning
                    else -> palette.secondary.copy(alpha = 0.7f)
                },
                draft = draft1,
                enabled = enabled1,
                testStatus = testStatus1,
                testing = testing1,
                placeholder = "Paste primary Gemini API key",
                onDraftChange = {
                    draft1 = it.trim()
                    testStatus1 = null
                },
                onToggleEnabled = { enabled1 = it },
                onPaste = {
                    val clipText = clipboard.getText()?.text?.trim()
                    if (!clipText.isNullOrEmpty()) {
                        draft1 = clipText
                        testStatus1 = null
                    }
                },
                onClear = {
                    draft1 = ""
                    testStatus1 = null
                    onClear1()
                },
                onTest = {
                    if (testing1 || draft1.isBlank()) {
                        if (draft1.isBlank()) testStatus1 = "empty"
                        return@ApiKeySlotSection
                    }
                    testing1 = true
                    testStatus1 = null
                    scope.launch {
                        val (ok, detail) = GeminiLiveClient.testConnectionDetailed(draft1)
                        testStatus1 = if (ok) "OK" else "Failed: $detail"
                        testing1 = false
                    }
                }
            )

            // === API KEY 2 (right underneath Key 1) ===
            ApiKeySlotSection(
                title = "API Key 2 (Backup)",
                badge = roleLabel2,
                badgeColor = when (roleLabel2) {
                    "ACTIVE" -> palette.success
                    "FALLBACK" -> palette.accentCyan
                    "OFF" -> palette.warning
                    else -> palette.secondary.copy(alpha = 0.7f)
                },
                draft = draft2,
                enabled = enabled2,
                testStatus = testStatus2,
                testing = testing2,
                placeholder = "Paste second Gemini API key",
                onDraftChange = {
                    draft2 = it.trim()
                    testStatus2 = null
                },
                onToggleEnabled = { enabled2 = it },
                onPaste = {
                    val clipText = clipboard.getText()?.text?.trim()
                    if (!clipText.isNullOrEmpty()) {
                        draft2 = clipText
                        testStatus2 = null
                    }
                },
                onClear = {
                    draft2 = ""
                    testStatus2 = null
                    onClear2()
                },
                onTest = {
                    if (testing2 || draft2.isBlank()) {
                        if (draft2.isBlank()) testStatus2 = "empty"
                        return@ApiKeySlotSection
                    }
                    testing2 = true
                    testStatus2 = null
                    scope.launch {
                        val (ok, detail) = GeminiLiveClient.testConnectionDetailed(draft2)
                        testStatus2 = if (ok) "OK" else "Failed: $detail"
                        testing2 = false
                    }
                }
            )

            Text(
                text = "Both keys are stored locally with hardware-backed AES-256 encryption.",
                style = H4XTypography.captionMono,
                color = palette.secondary.copy(alpha = 0.72f)
            )
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 14.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            MonoTextAction("Cancel", color = palette.secondary, onClick = onCancel)
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(99.dp))
                    .background(palette.accentCyan.copy(alpha = 0.22f))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) { onSave(draft1, enabled1, draft2, enabled2) }
                    .padding(horizontal = 24.dp, vertical = 10.dp)
            ) {
                Text(
                    text = "Save Keys",
                    style = H4XTypography.statusMono.copy(fontWeight = FontWeight.Bold),
                    color = palette.primary
                )
            }
        }
    }
}

@Composable
private fun ApiKeySlotSection(
    title: String,
    badge: String,
    badgeColor: Color,
    draft: String,
    enabled: Boolean,
    testStatus: String?,
    testing: Boolean,
    placeholder: String,
    onDraftChange: (String) -> Unit,
    onToggleEnabled: (Boolean) -> Unit,
    onPaste: () -> Unit,
    onClear: () -> Unit,
    onTest: () -> Unit
) {
    val palette = LocalH4XPalette.current

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .background(Color.Black.copy(alpha = 0.24f))
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = H4XTypography.bodyMedium,
                    color = palette.primary
                )
                Text(
                    text = badge,
                    style = H4XTypography.captionMono.copy(fontWeight = FontWeight.Bold),
                    color = badgeColor
                )
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = if (enabled) "ON" else "OFF",
                    style = H4XTypography.captionMono.copy(fontWeight = FontWeight.Bold),
                    color = if (enabled) palette.success else palette.secondary.copy(alpha = 0.7f)
                )
                MonochromeSwitch(checked = enabled, onCheckedChange = onToggleEnabled)
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(Color.White.copy(alpha = 0.08f))
                .padding(horizontal = 14.dp, vertical = 13.dp)
        ) {
            if (draft.isEmpty()) {
                Text(
                    text = placeholder,
                    style = H4XTypography.bodyLight,
                    color = palette.secondary.copy(alpha = 0.72f)
                )
            }
            BasicTextField(
                value = draft,
                onValueChange = onDraftChange,
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                textStyle = H4XTypography.bodyLight.copy(color = palette.primary),
                cursorBrush = SolidColor(palette.accentCyan),
                modifier = Modifier.fillMaxWidth()
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(20.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            MonoTextAction("Paste", color = palette.accentCyan, onClick = onPaste)
            MonoTextAction("Clear", color = palette.danger, onClick = onClear)
            MonoTextAction(if (testing) "Testing…" else "Test", color = palette.success, onClick = onTest)
            testStatus?.let { status ->
                Text(
                    text = status,
                    style = H4XTypography.captionMono,
                    color = if (status == "OK") palette.success else palette.warning,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@Composable
private fun MonoTextAction(
    label: String,
    color: Color = LocalH4XPalette.current.primary,
    onClick: () -> Unit
) {
    Text(
        text = label,
        style = H4XTypography.statusMono.copy(fontWeight = FontWeight.SemiBold),
        color = color,
        modifier = Modifier
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick
            )
            .padding(vertical = 4.dp)
    )
}
