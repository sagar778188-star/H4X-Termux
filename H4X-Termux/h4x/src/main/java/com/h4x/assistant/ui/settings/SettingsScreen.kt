package com.h4x.assistant.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
 * Cyberpunk / Jarvis Neon grouped settings screen with glass cards,
 * tinted icon badges, status chips, and animated neon toggles.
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

    val appVersion = remember(context) {
        runCatching {
            "v" + context.packageManager.getPackageInfo(context.packageName, 0).versionName
        }.getOrDefault("v0.138.0")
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

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.background)
    ) {
        if (palette.isDark) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.radialGradient(
                            colors = listOf(
                                palette.accentCyan.copy(alpha = 0.08f),
                                palette.accentViolet.copy(alpha = 0.04f),
                                Color.Transparent
                            ),
                            radius = 900f
                        )
                    )
            )
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .padding(horizontal = 18.dp, vertical = 8.dp)
        ) {
            SettingsTopBar(title = "settings", backLabel = "done", onBack = onBack)

            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                // Hero Status Card
                NeonGlassCard(
                    borderAccent = palette.accentCyan.copy(alpha = 0.55f),
                    modifier = Modifier.padding(top = 4.dp, bottom = 6.dp)
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(38.dp)
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(
                                            Brush.linearGradient(
                                                listOf(palette.accentCyan, palette.accentViolet)
                                            )
                                        ),
                                    contentAlignment = Alignment.Center
                                ) {
                                    H4XIcons.Spark(color = Color(0xFF030710), size = 19.dp)
                                }
                                Column {
                                    Text(
                                        text = "H4X CONTROL",
                                        style = H4XTypography.statusMono.copy(
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.Bold
                                        ),
                                        color = palette.primary
                                    )
                                    Text(
                                        text = "jarvis neon interface",
                                        style = H4XTypography.captionMono,
                                        color = palette.secondary
                                    )
                                }
                            }
                            SettingsBadgePill(text = appVersion, accent = palette.accentCyan)
                        }

                        Spacer(modifier = Modifier.height(12.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            QuickStatusChip(
                                label = "API",
                                value = if (apiReady) "LIVE" else "SET",
                                accent = if (apiReady) palette.success else palette.warning,
                                modifier = Modifier.weight(1f)
                            )
                            QuickStatusChip(
                                label = "TERMUX",
                                value = termuxSummary.uppercase(),
                                accent = termuxColor,
                                modifier = Modifier.weight(1f)
                            )
                            QuickStatusChip(
                                label = "PHONE",
                                value = if (accessibilityBound) "ON" else "OFF",
                                accent = controlColor,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }

                // SECTION 1: CORE & AI
                SettingsSectionHeader(title = "core & ai engine", accent = palette.accentCyan)
                NeonGlassCard(borderAccent = palette.accentCyan.copy(alpha = 0.35f)) {
                    SettingsActionRow(
                        label = "API Key",
                        subtitle = "Gemini Live & image generation",
                        value = maskedApiKey,
                        accent = palette.accentCyan,
                        icon = { H4XIcons.Key(palette.accentCyan, 16.dp) },
                        onClick = onOpenApiKey
                    )
                    HairlineDivider(Modifier.padding(horizontal = 16.dp))
                    val engineLabel = when (keepPrefs.getAiEngineMode()) {
                        "qwen_offline" -> "qwen offline"
                        "gemini" -> "gemini only"
                        else -> "hybrid"
                    }
                    SettingsActionRow(
                        label = "Offline Qwen Model",
                        subtitle = "Local Termux llama.cpp fallback",
                        value = engineLabel,
                        accent = palette.accentViolet,
                        icon = { H4XIcons.Cpu(palette.accentViolet, 16.dp) },
                        onClick = onOpenLocalModel
                    )
                    HairlineDivider(Modifier.padding(horizontal = 16.dp))
                    SettingsActionRow(
                        label = "Accounts & Agents",
                        subtitle = "Google login & coding backends",
                        value = "open",
                        accent = palette.accentCyan,
                        icon = { H4XIcons.User(palette.accentCyan, 16.dp) },
                        onClick = onOpenAccounts
                    )
                }

                // SECTION 2: VOICE & IDENTITY
                SettingsSectionHeader(title = "voice & identity", accent = palette.accentViolet)
                NeonGlassCard(borderAccent = palette.accentViolet.copy(alpha = 0.35f)) {
                    SettingsActionRow(
                        label = "Your Name",
                        value = userName.lowercase(),
                        accent = palette.accentViolet,
                        icon = { H4XIcons.User(palette.accentViolet, 16.dp) },
                        onClick = onOpenNameEntry
                    )
                    HairlineDivider(Modifier.padding(horizontal = 16.dp))

                    // Voice Gender segmented neon toggle
                    val isFemale = H4XConstants.isFemaleVoice(selectedVoice)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            IconBadge(color = palette.accentMagenta) {
                                H4XIcons.Mic(palette.accentMagenta, 16.dp)
                            }
                            Text(
                                text = "Voice Gender",
                                style = H4XTypography.bodyMedium,
                                color = palette.primary
                            )
                        }
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(99.dp))
                                .background(palette.background.copy(alpha = 0.6f))
                                .border(1.dp, palette.cardBorder, RoundedCornerShape(99.dp))
                                .padding(3.dp),
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            listOf(true to "FEMALE", false to "MALE").forEach { (femaleOption, label) ->
                                val active = isFemale == femaleOption
                                Text(
                                    text = label,
                                    style = H4XTypography.captionMono.copy(fontWeight = FontWeight.SemiBold),
                                    color = if (active) Color(0xFF030710) else palette.secondary,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(99.dp))
                                        .background(
                                            if (active) palette.accentCyan else Color.Transparent
                                        )
                                        .clickable(
                                            interactionSource = remember { MutableInteractionSource() },
                                            indication = null
                                        ) { onSelectVoiceGender(femaleOption) }
                                        .padding(horizontal = 10.dp, vertical = 6.dp)
                                )
                            }
                        }
                    }
                    HairlineDivider(Modifier.padding(horizontal = 16.dp))

                    SettingsActionRow(
                        label = "Voice Persona",
                        value = "${selectedVoice.lowercase()} · ${H4XConstants.voiceGenderLabel(selectedVoice)}",
                        accent = palette.accentCyan,
                        icon = { H4XIcons.Spark(palette.accentCyan, 16.dp) },
                        onClick = onOpenVoicePicker
                    )
                    HairlineDivider(Modifier.padding(horizontal = 16.dp))

                    SettingsActionRow(
                        label = "Talk Mode",
                        value = if (personaMode == "personal") "personal (gf/bf)" else "public (buddy)",
                        accent = palette.accentMagenta,
                        icon = { H4XIcons.Chat(palette.accentMagenta, 16.dp) },
                        onClick = {
                            val next = if (personaMode == "personal") "public" else "personal"
                            personaMode = next
                            onPersonaModeChanged(next)
                        }
                    )
                    HairlineDivider(Modifier.padding(horizontal = 16.dp))

                    SettingsActionRow(
                        label = "Voice Lock",
                        value = when {
                            !voiceEnrolled -> "set up"
                            voiceLockMode == "strict" -> "owner only"
                            voiceLockMode == "warn" -> "protect"
                            else -> "off"
                        },
                        accent = palette.success,
                        icon = { H4XIcons.Shield(palette.success, 16.dp) },
                        onClick = onOpenVoiceLock
                    )
                    HairlineDivider(Modifier.padding(horizontal = 16.dp))

                    SettingsActionRow(
                        label = "Noise Filter",
                        value = noiseMode,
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
                    HairlineDivider(Modifier.padding(horizontal = 16.dp))

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null
                            ) { onToggleWakeWord(!wakeWordEnabled) }
                            .padding(horizontal = 14.dp, vertical = 13.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            IconBadge(color = palette.accentCyan) {
                                H4XIcons.Spark(palette.accentCyan, 16.dp)
                            }
                            Column {
                                Text(
                                    text = "Wake Word",
                                    style = H4XTypography.bodyMedium,
                                    color = palette.primary
                                )
                                Text(
                                    text = "Hands-free \"Hey H4X\" detection",
                                    style = H4XTypography.captionMono.copy(letterSpacing = 0.4.sp),
                                    color = palette.secondary
                                )
                            }
                        }
                        MonochromeSwitch(
                            checked = wakeWordEnabled,
                            onCheckedChange = onToggleWakeWord
                        )
                    }
                }

                // SECTION 3: SYSTEM & CONTROL
                SettingsSectionHeader(title = "system & control", accent = palette.success)
                NeonGlassCard(borderAccent = palette.success.copy(alpha = 0.32f)) {
                    SettingsActionRow(
                        label = "Phone Control",
                        subtitle = "Accessibility automation service",
                        value = when {
                            accessibilityBound -> "on"
                            accessibilityListed -> "re-toggle"
                            else -> "off"
                        },
                        valueColor = controlColor,
                        accent = palette.success,
                        icon = { H4XIcons.Shield(palette.success, 16.dp) },
                        onClick = onOpenPhoneControlExplainer
                    )
                    HairlineDivider(Modifier.padding(horizontal = 16.dp))

                    SettingsActionRow(
                        label = "Keep Control On",
                        value = if (keepAlive) "on" else "off",
                        valueColor = if (keepAlive) palette.success else palette.secondary,
                        accent = palette.success,
                        icon = { H4XIcons.Cpu(palette.success, 16.dp) },
                        onClick = {
                            keepAlive = !keepAlive
                            keepPrefs.setAccessibilityKeepAlive(keepAlive)
                        }
                    )
                    HairlineDivider(Modifier.padding(horizontal = 16.dp))

                    SettingsActionRow(
                        label = "Auto Answer Calls",
                        value = if (autoAnswerCalls) "speaker" else "off",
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
                    HairlineDivider(Modifier.padding(horizontal = 16.dp))

                    SettingsActionRow(
                        label = "Floating Button",
                        value = when {
                            !overlayGranted -> "allow"
                            floatingOverlayEnabled -> "on"
                            else -> "off"
                        },
                        valueColor = if (overlayGranted && floatingOverlayEnabled) palette.accentCyan else palette.warning,
                        accent = palette.accentViolet,
                        icon = { H4XIcons.Eye(palette.accentViolet, 16.dp) },
                        onClick = { onToggleFloatingOverlay(!floatingOverlayEnabled || !overlayGranted) }
                    )
                    HairlineDivider(Modifier.padding(horizontal = 16.dp))

                    SettingsActionRow(
                        label = "Termux Shell",
                        subtitle = "Built-in Linux & packages",
                        value = termuxSummary,
                        valueColor = termuxColor,
                        accent = palette.success,
                        icon = { H4XIcons.Terminal(palette.success, 16.dp) },
                        onClick = onOpenTermuxSetup
                    )
                }

                // SECTION 4: WORKSPACE & THEME
                SettingsSectionHeader(title = "workspace & display", accent = palette.accentMagenta)
                NeonGlassCard(borderAccent = palette.accentMagenta.copy(alpha = 0.32f)) {
                    SettingsActionRow(
                        label = "Memory",
                        value = "$factsCount saved",
                        accent = palette.accentViolet,
                        icon = { H4XIcons.Spark(palette.accentViolet, 16.dp) },
                        onClick = onOpenMemory
                    )
                    HairlineDivider(Modifier.padding(horizontal = 16.dp))

                    SettingsActionRow(
                        label = "Notes & Code Copy",
                        value = "open",
                        accent = palette.accentCyan,
                        icon = { H4XIcons.Note(palette.accentCyan, 16.dp) },
                        onClick = onOpenNotes
                    )
                    HairlineDivider(Modifier.padding(horizontal = 16.dp))

                    SettingsActionRow(
                        label = "Theme",
                        value = if (isDarkTheme) "cyber dark" else "arctic light",
                        accent = palette.accentMagenta,
                        icon = { H4XIcons.Palette(palette.accentMagenta, 16.dp) },
                        onClick = { onToggleTheme(!isDarkTheme) }
                    )
                }

                Spacer(modifier = Modifier.height(20.dp))
            }
        }
    }
}

@Composable
private fun QuickStatusChip(
    label: String,
    value: String,
    accent: Color,
    modifier: Modifier = Modifier
) {
    val palette = LocalH4XPalette.current
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(palette.background.copy(alpha = if (palette.isDark) 0.55f else 0.72f))
            .border(1.dp, accent.copy(alpha = 0.28f), RoundedCornerShape(12.dp))
            .padding(horizontal = 10.dp, vertical = 8.dp)
    ) {
        Text(
            text = label,
            style = H4XTypography.captionMono.copy(fontSize = 9.sp),
            color = palette.secondary
        )
        Spacer(modifier = Modifier.height(2.dp))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(5.dp)
                    .clip(CircleShape)
                    .background(accent)
            )
            Text(
                text = value,
                style = H4XTypography.captionMono.copy(
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 0.8.sp
                ),
                color = palette.primary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun IconBadge(
    color: Color,
    content: @Composable () -> Unit
) {
    Box(
        modifier = Modifier
            .size(34.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(color.copy(alpha = 0.13f))
            .border(1.dp, color.copy(alpha = 0.28f), RoundedCornerShape(10.dp)),
        contentAlignment = Alignment.Center
    ) {
        content()
    }
}

@Composable
private fun SettingsActionRow(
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
            .padding(horizontal = 14.dp, vertical = 13.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            IconBadge(color = accent) { icon() }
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
                        style = H4XTypography.captionMono.copy(letterSpacing = 0.4.sp),
                        color = palette.secondary,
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
                style = H4XTypography.captionMono.copy(fontWeight = FontWeight.SemiBold),
                color = valueColor ?: palette.secondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            H4XIcons.ChevronRight(color = palette.secondary.copy(alpha = 0.6f), size = 12.dp)
        }
    }
}
