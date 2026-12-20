package com.h4x.assistant.ui.settings

import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.h4x.assistant.audio.OwnerVoiceGuard
import com.h4x.assistant.data.ConversationMemoryStore
import com.h4x.assistant.data.H4XConstants
import com.h4x.assistant.data.H4XPreferences
import com.h4x.assistant.service.H4XAccessibilityService
import com.h4x.assistant.tools.TermuxBridge
import com.h4x.assistant.ui.theme.H4XTypography
import com.h4x.assistant.ui.theme.LocalH4XPalette

/**
 * Full-screen borderless monochrome settings.
 */
@Composable
fun SettingsScreen(
    maskedApiKey: String,
    userName: String,
    selectedVoice: String,
    wakeWordEnabled: Boolean,
    floatingOverlayEnabled: Boolean,
    isDarkTheme: Boolean,
    onBack: () -> Unit,
    onOpenApiKey: () -> Unit,
    onOpenNameEntry: () -> Unit,
    onOpenVoicePicker: () -> Unit,
    onSelectVoiceGender: (Boolean) -> Unit,
    onToggleWakeWord: (Boolean) -> Unit,
    onToggleFloatingOverlay: (Boolean) -> Unit,
    onToggleTheme: (Boolean) -> Unit,
    onOpenPhoneControlExplainer: () -> Unit,
    onOpenTermuxSetup: () -> Unit,
    onOpenAccounts: () -> Unit = {},
    onOpenNotes: () -> Unit = {},
    onOpenVoiceLock: () -> Unit = {},
    onOpenMemory: () -> Unit = {},
    onOpenLocalModel: () -> Unit = {},
    onPersonaModeChanged: (String) -> Unit = {},
    onRequestCallPermissions: () -> Unit = {}
) {
    val palette = LocalH4XPalette.current
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val termuxBridge = remember { TermuxBridge(context.applicationContext) }

    var accessibilityBound by remember {
        mutableStateOf(H4XAccessibilityService.instance != null)
    }
    var accessibilityListed by remember {
        mutableStateOf(H4XAccessibilityService.isEnabled(context))
    }
    var termuxStatus by remember {
        mutableStateOf(termuxBridge.diagnoseStatus())
    }
    val keepPrefs = remember { H4XPreferences(context.applicationContext) }
    var keepAlive by remember { mutableStateOf(keepPrefs.isAccessibilityKeepAlive()) }
    var noiseMode by remember { mutableStateOf(keepPrefs.getNoiseFilterMode()) }
    var personaMode by remember { mutableStateOf(keepPrefs.getPersonaMode()) }
    var autoAnswerCalls by remember { mutableStateOf(keepPrefs.isAutoAnswerCallsEnabled()) }
    val memoryStore = remember { ConversationMemoryStore.get(context.applicationContext) }
    val facts by memoryStore.facts.collectAsState()
    val factsCount = facts.size
    val voiceLockMode = keepPrefs.getVoiceLockMode()
    val voiceEnrolled = OwnerVoiceGuard.isEnrolled(context)
    var overlayGranted by remember {
        mutableStateOf(android.provider.Settings.canDrawOverlays(context))
    }

    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                accessibilityBound = H4XAccessibilityService.instance != null
                accessibilityListed = H4XAccessibilityService.isEnabled(context)
                termuxStatus = termuxBridge.diagnoseStatus()
                overlayGranted = android.provider.Settings.canDrawOverlays(context)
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
        SettingsTopBar(title = "settings", backLabel = "done", onBack = onBack)

        Spacer(modifier = Modifier.height(12.dp))

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            SettingsActionRow(
                label = "api key",
                value = maskedApiKey,
                onClick = onOpenApiKey
            )

            SettingsActionRow(
                label = "your name",
                value = userName.lowercase(),
                onClick = onOpenNameEntry
            )

            val isFemale = H4XConstants.isFemaleVoice(selectedVoice)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(palette.secondary.copy(alpha = 0.09f))
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "voice gender",
                    style = H4XTypography.bodyLight,
                    color = palette.primary
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(true to "female", false to "male").forEach { (femaleOption, label) ->
                        val active = isFemale == femaleOption
                        Text(
                            text = label,
                            style = H4XTypography.statusMono,
                            color = if (active) palette.primary else palette.secondary,
                            modifier = Modifier
                                .clip(RoundedCornerShape(99.dp))
                                .background(
                                    palette.secondary.copy(alpha = if (active) 0.22f else 0.08f)
                                )
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null
                                ) { onSelectVoiceGender(femaleOption) }
                                .padding(horizontal = 12.dp, vertical = 6.dp)
                        )
                    }
                }
            }

            SettingsActionRow(
                label = "voice",
                value = "${selectedVoice.lowercase()} · ${H4XConstants.voiceGenderLabel(selectedVoice)}",
                onClick = onOpenVoicePicker
            )

            SettingsActionRow(
                label = "talk mode",
                value = if (personaMode == "personal") "personal (gf / bf)" else "public (buddy)",
                onClick = {
                    val next = if (personaMode == "personal") "public" else "personal"
                    personaMode = next
                    onPersonaModeChanged(next)
                }
            )

            SettingsActionRow(
                label = "voice lock",
                value = when {
                    !voiceEnrolled -> "set up"
                    voiceLockMode == "strict" -> "owner only"
                    voiceLockMode == "warn" -> "protect & tease"
                    else -> "off"
                },
                onClick = onOpenVoiceLock
            )

            SettingsActionRow(
                label = "noise filter",
                value = noiseMode,
                onClick = {
                    val next = when (noiseMode) {
                        "clean" -> "max"
                        "max" -> "off"
                        else -> "clean"
                    }
                    noiseMode = next
                    keepPrefs.setNoiseFilterMode(next)
                }
            )

            SettingsActionRow(
                label = "memory",
                value = "$factsCount saved",
                onClick = onOpenMemory
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(palette.secondary.copy(alpha = 0.09f))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) { onToggleWakeWord(!wakeWordEnabled) }
                    .padding(horizontal = 16.dp, vertical = 18.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "wake word",
                    style = H4XTypography.bodyLight,
                    color = palette.primary
                )
                MonochromeSwitch(
                    checked = wakeWordEnabled,
                    onCheckedChange = onToggleWakeWord
                )
            }

            SettingsActionRow(
                label = "floating button",
                value = when {
                    !overlayGranted -> "allow"
                    floatingOverlayEnabled -> "on"
                    else -> "off"
                },
                onClick = { onToggleFloatingOverlay(!floatingOverlayEnabled || !overlayGranted) }
            )

            SettingsActionRow(
                label = "theme",
                value = if (isDarkTheme) "black" else "white",
                onClick = { onToggleTheme(!isDarkTheme) }
            )

            SettingsActionRow(
                label = "phone control",
                value = when {
                    accessibilityBound -> "on"
                    accessibilityListed -> "re-toggle"
                    else -> "off"
                },
                onClick = onOpenPhoneControlExplainer
            )

            SettingsActionRow(
                label = "keep phone control on",
                value = if (keepAlive) "on" else "off",
                onClick = {
                    keepAlive = !keepAlive
                    keepPrefs.setAccessibilityKeepAlive(keepAlive)
                }
            )

            SettingsActionRow(
                label = "auto answer calls",
                value = if (autoAnswerCalls) "on (speaker)" else "off",
                onClick = {
                    val next = !autoAnswerCalls
                    autoAnswerCalls = next
                    keepPrefs.setAutoAnswerCallsEnabled(next)
                    if (next) onRequestCallPermissions()
                }
            )

            val engineLabel = when (keepPrefs.getAiEngineMode()) {
                "qwen_offline" -> "qwen offline"
                "gemini" -> "gemini only"
                else -> "hybrid"
            }
            SettingsActionRow(
                label = "offline qwen model",
                value = engineLabel,
                onClick = onOpenLocalModel
            )

            SettingsActionRow(
                label = "accounts & agents",
                value = "open",
                onClick = onOpenAccounts
            )

            SettingsActionRow(
                label = "notes",
                value = "open",
                onClick = onOpenNotes
            )

            val termuxSummary = when {
                !termuxStatus.installed -> "not found"
                !termuxStatus.bootstrapReady -> "setup"
                termuxStatus.runCommandPermissionGranted -> "ready"
                termuxStatus.accessibilityEnabled -> "fallback"
                else -> "setup"
            }
            SettingsActionRow(
                label = "termux",
                value = termuxSummary,
                onClick = onOpenTermuxSetup
            )
        }
    }
}

@Composable
private fun SettingsActionRow(
    label: String,
    value: String,
    onClick: () -> Unit
) {
    val palette = LocalH4XPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(palette.secondary.copy(alpha = 0.09f))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick
            )
            .padding(horizontal = 16.dp, vertical = 18.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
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
