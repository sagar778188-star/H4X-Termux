package com.h4x.assistant.ui.settings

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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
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
import com.h4x.assistant.ui.theme.H4XIcons
import com.h4x.assistant.ui.theme.H4XTypography
import com.h4x.assistant.ui.theme.LocalH4XPalette

/**
 * Box-free floating cursive settings directly over the live video wallpaper.
 * No card fills, no dark highlight boxes, no borders.
 */
@Composable
fun SettingsScreen(
    maskedApiKey: String,
    maskedApiKey1: String = maskedApiKey,
    maskedApiKey2: String = "not set",
    apiKey1Enabled: Boolean = true,
    apiKey2Enabled: Boolean = true,
    onToggleApiKey1: (Boolean) -> Unit = {},
    onToggleApiKey2: (Boolean) -> Unit = {},
    userName: String,
    selectedVoice: String,
    wakeWordEnabled: Boolean,
    floatingOverlayEnabled: Boolean,
    isDarkTheme: Boolean,
    useCursiveFont: Boolean = false,
    onBack: () -> Unit,
    onOpenApiKey: () -> Unit,
    onOpenNameEntry: () -> Unit,
    onOpenVoicePicker: () -> Unit,
    onSelectVoiceGender: (Boolean) -> Unit,
    onToggleWakeWord: (Boolean) -> Unit,
    onToggleFloatingOverlay: (Boolean) -> Unit,
    onToggleTheme: (Boolean) -> Unit,
    onToggleFontStyle: (Boolean) -> Unit = {},
    onOpenPhoneControlExplainer: () -> Unit,
    onOpenTermuxSetup: () -> Unit,
    onOpenAccounts: () -> Unit = {},
    onOpenNotes: () -> Unit = {},
    onOpenVoiceLock: () -> Unit = {},
    onOpenMemory: () -> Unit = {},
    onOpenLocalModel: () -> Unit = {},
    onOpenCallHandling: () -> Unit = {},
    onOpenWallpapers: () -> Unit = {},
    onOpenPlugins: () -> Unit = {},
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
    val brainStore = remember { com.h4x.assistant.data.AdaptiveLearningStore.get(context.applicationContext) }
    val brainState by brainStore.state.collectAsState()
    val brainStats = remember(brainState, factsCount) { brainStore.getBrainStats(factsCount) }
    val pluginMgr = remember { com.h4x.assistant.data.PluginManager.get(context.applicationContext) }
    val pluginList by pluginMgr.plugins.collectAsState()
    val activeWallId by keepPrefs.wallpaperIdFlow.collectAsState()
    val activeWallName = remember(activeWallId) {
        if (activeWallId == com.h4x.assistant.ui.theme.WallpaperCatalog.ID_CUSTOM_GALLERY) "Custom"
        else com.h4x.assistant.ui.theme.WallpaperCatalog.byId(activeWallId).name
    }
    val voiceLockMode = keepPrefs.getVoiceLockMode()
    val voiceEnrolled = OwnerVoiceGuard.isEnrolled(context)
    var overlayGranted by remember {
        mutableStateOf(android.provider.Settings.canDrawOverlays(context))
    }

    val appVersion = remember(context) {
        runCatching {
            "v" + context.packageManager.getPackageInfo(context.packageName, 0).versionName
        }.getOrDefault("v0.139.0")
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

    val termuxSummary = when {
        !termuxStatus.installed -> "not found"
        !termuxStatus.bootstrapReady -> "setup"
        termuxStatus.runCommandPermissionGranted -> "ready"
        termuxStatus.accessibilityEnabled -> "fallback"
        else -> "setup"
    }
    val termuxColor = if (termuxSummary == "ready") palette.success else palette.warning
    val controlColor = when {
        accessibilityBound -> palette.success
        accessibilityListed -> palette.warning
        else -> palette.secondary
    }
    val apiReady = maskedApiKey.isNotBlank() && !maskedApiKey.contains("not set", ignoreCase = true)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .padding(horizontal = 20.dp, vertical = 8.dp)
    ) {
        SettingsTopBar(title = "Settings", backLabel = "Done", onBack = onBack)

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            // Minimal floating header summary (no box/card)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp, bottom = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Sara Control",
                    style = H4XTypography.statusMono.copy(fontWeight = FontWeight.Bold),
                    color = palette.primary
                )
                SettingsBadgePill(text = appVersion, accent = palette.accentCyan)
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                QuickStatusText(
                    label = "Api",
                    value = if (apiReady) "Live" else "Set",
                    accent = if (apiReady) palette.success else palette.warning
                )
                QuickStatusText(
                    label = "Termux",
                    value = termuxSummary.replaceFirstChar { it.uppercase() },
                    accent = termuxColor
                )
                QuickStatusText(
                    label = "Phone",
                    value = if (accessibilityBound) "On" else "Off",
                    accent = controlColor
                )
            }

            // SECTION 1: CORE & AI
            SettingsSectionHeader(title = "Core & AI Engine", accent = palette.accentCyan)
            ApiKeySettingsRow(
                label = "API Key 1 (Primary)",
                masked = maskedApiKey1,
                enabled = apiKey1Enabled,
                accent = palette.accentCyan,
                onToggleEnabled = onToggleApiKey1,
                onClick = onOpenApiKey
            )
            ApiKeySettingsRow(
                label = "API Key 2 (Backup)",
                masked = maskedApiKey2,
                enabled = apiKey2Enabled,
                accent = palette.accentViolet,
                onToggleEnabled = onToggleApiKey2,
                onClick = onOpenApiKey
            )
            val engineLabel = when (keepPrefs.getAiEngineMode()) {
                "qwen_offline" -> "Qwen offline"
                "gemini" -> "Gemini only"
                else -> "Hybrid"
            }
            SettingsActionRow(
                label = "Offline Qwen Model",
                subtitle = "Local Termux llama.cpp fallback",
                value = engineLabel,
                accent = palette.accentViolet,
                icon = { H4XIcons.Cpu(palette.accentViolet, 16.dp) },
                onClick = onOpenLocalModel
            )
            SettingsActionRow(
                label = "Accounts & Agents",
                subtitle = "Google login & coding backends",
                value = "Open",
                accent = palette.accentCyan,
                icon = { H4XIcons.User(palette.accentCyan, 16.dp) },
                onClick = onOpenAccounts
            )

            // SECTION 2: VOICE & IDENTITY
            SettingsSectionHeader(title = "Voice & Identity", accent = palette.accentViolet)
            SettingsActionRow(
                label = "Your Name",
                value = userName.replaceFirstChar { it.uppercase() },
                accent = palette.accentViolet,
                icon = { H4XIcons.User(palette.accentViolet, 16.dp) },
                onClick = onOpenNameEntry
            )

            val isFemale = H4XConstants.isFemaleVoice(selectedVoice)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 11.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    H4XIcons.Mic(palette.accentMagenta, 16.dp)
                    Text(
                        text = "Voice Gender",
                        style = H4XTypography.bodyMedium,
                        color = palette.primary
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    listOf(true to "Female", false to "Male").forEach { (femaleOption, label) ->
                        val active = isFemale == femaleOption
                        Text(
                            text = label,
                            style = H4XTypography.statusMono.copy(
                                fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                                textDecoration = if (active) TextDecoration.Underline else TextDecoration.None
                            ),
                            color = if (active) palette.accentCyan else palette.primary.copy(alpha = 0.65f),
                            modifier = Modifier
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null
                                ) { onSelectVoiceGender(femaleOption) }
                                .padding(vertical = 4.dp)
                        )
                    }
                }
            }

            SettingsActionRow(
                label = "Voice Persona",
                value = "${selectedVoice.replaceFirstChar { it.uppercase() }} · ${H4XConstants.voiceGenderLabel(selectedVoice)}",
                accent = palette.accentCyan,
                icon = { H4XIcons.Spark(palette.accentCyan, 16.dp) },
                onClick = onOpenVoicePicker
            )

            SettingsActionRow(
                label = "Talk Mode",
                value = if (personaMode == "personal") "Personal" else "Public",
                accent = palette.accentMagenta,
                icon = { H4XIcons.Chat(palette.accentMagenta, 16.dp) },
                onClick = {
                    val next = if (personaMode == "personal") "public" else "personal"
                    personaMode = next
                    onPersonaModeChanged(next)
                }
            )

            SettingsActionRow(
                label = "Voice Lock",
                value = when {
                    !voiceEnrolled -> "Set up"
                    voiceLockMode == "strict" -> "Owner only"
                    voiceLockMode == "warn" -> "Protect"
                    else -> "Off"
                },
                accent = palette.success,
                icon = { H4XIcons.Shield(palette.success, 16.dp) },
                onClick = onOpenVoiceLock
            )

            SettingsActionRow(
                label = "Noise Filter",
                value = noiseMode.replaceFirstChar { it.uppercase() },
                accent = palette.accentCyan,
                icon = { H4XIcons.Mic(palette.accentCyan, 16.dp) },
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

            VoiceFileSettings()

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) { onToggleWakeWord(!wakeWordEnabled) }
                    .padding(vertical = 11.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    H4XIcons.Spark(palette.accentCyan, 16.dp)
                    Column {
                        Text(
                            text = "Wake Word",
                            style = H4XTypography.bodyMedium,
                            color = palette.primary
                        )
                        Text(
                            text = "Hands-free \"Hey Sara\"",
                            style = H4XTypography.captionMono,
                            color = palette.secondary.copy(alpha = 0.85f)
                        )
                    }
                }
                MonochromeSwitch(
                    checked = wakeWordEnabled,
                    onCheckedChange = onToggleWakeWord
                )
            }

            // SECTION 3: SYSTEM & CONTROL
            SettingsSectionHeader(title = "System & Control", accent = palette.success)
            SettingsActionRow(
                label = "Phone Control",
                subtitle = "Accessibility automation service",
                value = when {
                    accessibilityBound -> "On"
                    accessibilityListed -> "Re-toggle"
                    else -> "Off"
                },
                valueColor = controlColor,
                accent = palette.success,
                icon = { H4XIcons.Shield(palette.success, 16.dp) },
                onClick = onOpenPhoneControlExplainer
            )

            SettingsActionRow(
                label = "Keep Control On",
                value = if (keepAlive) "On" else "Off",
                valueColor = if (keepAlive) palette.success else palette.secondary,
                accent = palette.success,
                icon = { H4XIcons.Cpu(palette.success, 16.dp) },
                onClick = {
                    keepAlive = !keepAlive
                    keepPrefs.setAccessibilityKeepAlive(keepAlive)
                }
            )

            SettingsActionRow(
                label = "Auto Answer Calls",
                value = if (autoAnswerCalls) "Speaker" else "Off",
                valueColor = if (autoAnswerCalls) palette.accentCyan else palette.secondary,
                accent = palette.accentCyan,
                icon = { H4XIcons.PhoneEnd(palette.accentCyan, 16.dp) },
                onClick = {
                    val next = !autoAnswerCalls
                    autoAnswerCalls = next
                    keepPrefs.setAutoAnswerCallsEnabled(next)
                    if (next) onRequestCallPermissions()
                }
            )

            val callMode = com.h4x.assistant.calls.CallHandlingPrefs.getMode(context)
            val screeningHeld = com.h4x.assistant.calls.CallHandlingPrefs.isCallScreeningRoleHeld(context)
            SettingsActionRow(
                label = "AI Call Handling",
                subtitle = "Screen incoming calls + cloud AI summary",
                value = if (screeningHeld) com.h4x.assistant.calls.CallHandlingPrefs.modeLabel(callMode) else "Set up",
                valueColor = if (screeningHeld && callMode != com.h4x.assistant.calls.CallHandlingPrefs.MODE_OFF) {
                    palette.success
                } else {
                    palette.accentCyan
                },
                accent = palette.success,
                icon = { H4XIcons.PhoneAnswer(palette.success, 16.dp) },
                onClick = onOpenCallHandling
            )

            SettingsActionRow(
                label = "Floating Button",
                value = when {
                    !overlayGranted -> "Allow"
                    floatingOverlayEnabled -> "On"
                    else -> "Off"
                },
                valueColor = if (overlayGranted && floatingOverlayEnabled) palette.accentCyan else palette.warning,
                accent = palette.accentViolet,
                icon = { H4XIcons.Eye(palette.accentViolet, 16.dp) },
                onClick = { onToggleFloatingOverlay(!floatingOverlayEnabled || !overlayGranted) }
            )

            SettingsActionRow(
                label = "Termux Shell",
                subtitle = "Built-in Linux & packages",
                value = termuxSummary.replaceFirstChar { it.uppercase() },
                valueColor = termuxColor,
                accent = palette.success,
                icon = { H4XIcons.Terminal(palette.success, 16.dp) },
                onClick = onOpenTermuxSetup
            )

            // SECTION 4: WORKSPACE & DISPLAY
            SettingsSectionHeader(title = "Workspace & Display", accent = palette.accentMagenta)
            SettingsActionRow(
                label = "Brain & Memory",
                subtitle = "Self-learning rules, skills & backup",
                value = "LVL ${brainStats.level} · ${brainStats.totalLearnedCount}",
                accent = palette.accentViolet,
                icon = { H4XIcons.Spark(palette.accentViolet, 16.dp) },
                onClick = onOpenMemory
            )

            SettingsActionRow(
                label = "Plugins & Video Packs",
                subtitle = "Upload ZIP/skills, FFmpeg Reel editor",
                value = "${pluginList.count { it.enabled }} ON",
                accent = palette.success,
                icon = { H4XIcons.Cpu(palette.success, 16.dp) },
                onClick = onOpenPlugins
            )

            SettingsActionRow(
                label = "Live Wallpapers",
                subtitle = "MP4 video, 3 Blinking & 7 FX walls",
                value = activeWallName,
                accent = palette.accentCyan,
                icon = { H4XIcons.Palette(palette.accentCyan, 16.dp) },
                onClick = onOpenWallpapers
            )

            SettingsActionRow(
                label = "Notes & Code Copy",
                value = "Open",
                accent = palette.accentCyan,
                icon = { H4XIcons.Note(palette.accentCyan, 16.dp) },
                onClick = onOpenNotes
            )

            SettingsActionRow(
                label = "Theme",
                value = if (isDarkTheme) "Dark" else "Light",
                accent = palette.accentMagenta,
                icon = { H4XIcons.Palette(palette.accentMagenta, 16.dp) },
                onClick = { onToggleTheme(!isDarkTheme) }
            )

            SettingsActionRow(
                label = "Font Style",
                subtitle = "Normal clean text or stylish Cursive",
                value = if (useCursiveFont) "Cursive" else "Normal",
                accent = palette.accentCyan,
                icon = { H4XIcons.Note(palette.accentCyan, 16.dp) },
                onClick = { onToggleFontStyle(!useCursiveFont) }
            )

            val licenseState by com.h4x.assistant.license.LicenseManager.state.collectAsState()
            val licenseLabel = remember(licenseState) {
                com.h4x.assistant.license.LicenseManager.statusSummary()
            }
            val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
            SettingsActionRow(
                label = "Admin Control (Aanya)",
                subtitle = if (com.h4x.assistant.license.LicenseManager.deviceId.isNotEmpty()) {
                    "ID: ${com.h4x.assistant.license.LicenseManager.deviceId} (tap to copy & sync)"
                } else {
                    "Connected to Aanya Admin RTDB"
                },
                value = licenseLabel,
                accent = palette.success,
                icon = { H4XIcons.Shield(palette.success, 16.dp) },
                onClick = {
                    val id = com.h4x.assistant.license.LicenseManager.deviceId
                    if (id.isNotEmpty()) {
                        clipboard.setText(androidx.compose.ui.text.AnnotatedString(id))
                        android.widget.Toast.makeText(context, "Device ID copied", android.widget.Toast.LENGTH_SHORT).show()
                    }
                    com.h4x.assistant.license.LicenseManager.retry()
                }
            )

            Spacer(modifier = Modifier.height(22.dp))
        }
    }
}

@Composable
private fun ApiKeySettingsRow(
    label: String,
    masked: String,
    enabled: Boolean,
    accent: Color,
    onToggleEnabled: (Boolean) -> Unit,
    onClick: () -> Unit
) {
    val palette = LocalH4XPalette.current
    val hasKey = masked.isNotBlank() && !masked.contains("not set", ignoreCase = true)
    val subtitle = when {
        !hasKey -> "Tap to add key"
        enabled -> "$masked · Active"
        else -> "$masked · Off"
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick
            )
            .padding(vertical = 10.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            H4XIcons.Key(if (enabled && hasKey) palette.success else accent, 16.dp)
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = label,
                    style = H4XTypography.bodyMedium,
                    color = palette.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = subtitle,
                    style = H4XTypography.captionMono,
                    color = when {
                        enabled && hasKey -> palette.success.copy(alpha = 0.92f)
                        hasKey -> palette.warning.copy(alpha = 0.9f)
                        else -> palette.secondary.copy(alpha = 0.78f)
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        MonochromeSwitch(
            checked = enabled,
            onCheckedChange = onToggleEnabled
        )
    }
}

@Composable
private fun QuickStatusText(
    label: String,
    value: String,
    accent: Color
) {
    val palette = LocalH4XPalette.current
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Box(
            modifier = Modifier
                .size(6.dp)
                .clip(CircleShape)
                .then(Modifier)
        )
        Text(
            text = "$label: $value",
            style = H4XTypography.captionMono.copy(fontWeight = FontWeight.Bold),
            color = if (accent == palette.secondary) palette.primary else accent,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
internal fun SettingsActionRow(
    label: String,
    value: String,
    accent: Color,
    subtitle: String? = null,
    valueColor: Color? = null,
    icon: @Composable () -> Unit,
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
            .padding(vertical = 11.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            icon()
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = label,
                    style = H4XTypography.bodyMedium,
                    color = palette.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (!subtitle.isNullOrBlank()) {
                    Text(
                        text = subtitle,
                        style = H4XTypography.captionMono,
                        color = palette.secondary.copy(alpha = 0.85f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                text = value,
                style = H4XTypography.captionMono.copy(fontWeight = FontWeight.Bold),
                color = valueColor ?: accent,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            H4XIcons.ChevronRight(color = palette.primary.copy(alpha = 0.75f), size = 12.dp)
        }
    }
}
