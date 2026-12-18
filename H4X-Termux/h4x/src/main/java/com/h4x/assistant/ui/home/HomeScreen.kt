package com.h4x.assistant.ui.home

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.h4x.assistant.service.H4XController
import com.h4x.assistant.tools.TermuxBridge
import com.h4x.assistant.ui.orb.H4XOrb
import com.h4x.assistant.ui.orb.OrbState
import com.h4x.assistant.ui.theme.H4XTypography
import com.h4x.assistant.ui.theme.LocalH4XPalette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class GlassLogKind { COMMAND, STDOUT, STDERR, INFO }

@Immutable
private data class GlassLogEntry(
    val id: Long,
    val kind: GlassLogKind,
    val text: String
)

/**
 * Borderless live voice & text screen with centered 3D orb, transcript,
 * and a swipeable/tappable Liquid Glass Terminal overlay backed by TermuxBridge.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun HomeScreen(
    orbState: OrbState,
    audioLevel: Float,
    hasApiKey: Boolean,
    inSession: Boolean,
    micMuted: Boolean,
    echoGuardEnabled: Boolean,
    visionEnabled: Boolean,
    chatEntries: List<H4XController.ChatEntry>,
    transientError: String?,
    onOrbTap: () -> Unit,
    onEndSession: () -> Unit,
    onToggleMute: () -> Unit,
    onToggleEchoGuard: () -> Unit,
    onToggleVision: () -> Unit,
    onSendTextOrLink: (String) -> Unit,
    onClearChat: () -> Unit,
    onOpenSettings: () -> Unit
) {
    val palette = LocalH4XPalette.current
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val termuxBridge = remember { TermuxBridge(context.applicationContext) }

    var debugVisible by remember { mutableStateOf(false) }
    var debugState by remember { mutableStateOf<OrbState?>(null) }
    var debugAudio by remember { mutableFloatStateOf(0.4f) }
    var pulseEnabled by remember { mutableStateOf(true) }
    var transcriptExpanded by remember { mutableStateOf(false) }
    var glassTerminalOpen by remember { mutableStateOf(false) }
    var inputDraft by remember { mutableStateOf("") }

    var glassCmdDraft by remember { mutableStateOf("") }
    var glassBusy by remember { mutableStateOf(false) }
    var nextGlassId by remember { mutableStateOf(3L) }
    val glassLogs = remember {
        mutableStateListOf(
            GlassLogEntry(1L, GlassLogKind.INFO, "Termux · liquid glass bridge ready"),
            GlassLogEntry(2L, GlassLogKind.INFO, "Type a shell command, 'ai <prompt>', or 'clear'")
        )
    }

    val effectiveState = debugState ?: orbState
    val effectiveAudio = if (debugState != null) debugAudio else audioLevel

    val statusText = when {
        !transientError.isNullOrBlank() -> transientError
        debugState != null -> effectiveState.statusLabel()
        !hasApiKey -> "add your api key in settings"
        inSession && micMuted && effectiveState == OrbState.LISTENING -> "muted"
        else -> effectiveState.statusLabel()
    }

    val listState = rememberLazyListState()
    LaunchedEffect(chatEntries.size, chatEntries.lastOrNull()?.text, transcriptExpanded) {
        if (transcriptExpanded && chatEntries.isNotEmpty()) {
            listState.animateScrollToItem(chatEntries.lastIndex)
        }
    }

    val glassListState = rememberLazyListState()
    LaunchedEffect(glassLogs.size, glassTerminalOpen) {
        if (glassTerminalOpen && glassLogs.isNotEmpty()) {
            glassListState.animateScrollToItem(glassLogs.lastIndex)
        }
    }

    fun appendGlassLog(kind: GlassLogKind, text: String) {
        val clean = text.trimEnd()
        if (clean.isEmpty()) return
        glassLogs.add(GlassLogEntry(nextGlassId++, kind, clean))
        while (glassLogs.size > 120) {
            glassLogs.removeAt(0)
        }
    }

    fun executeGlassCommand(raw: String) {
        val cmd = raw.trim()
        if (cmd.isEmpty() || glassBusy) return
        if (cmd.equals("clear", ignoreCase = true)) {
            glassLogs.clear()
            return
        }
        if (cmd.startsWith("ai ", ignoreCase = true)) {
            val prompt = cmd.substring(3).trim()
            if (prompt.isNotEmpty()) {
                appendGlassLog(GlassLogKind.INFO, "[ai] $prompt")
                onSendTextOrLink(prompt)
            }
            return
        }

        appendGlassLog(GlassLogKind.COMMAND, "$ $cmd")
        glassBusy = true
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                termuxBridge.runCommand(cmd)
            }
            val ok = res.get("ok")?.asBoolean == true
            val stdout = res.get("stdout")?.asString.orEmpty()
            val stderr = res.get("stderr")?.asString.orEmpty()
            val hint = res.get("hint")?.asString.orEmpty()
            val err = res.get("error")?.asString.orEmpty()
            if (stdout.isNotBlank()) appendGlassLog(GlassLogKind.STDOUT, stdout)
            if (stderr.isNotBlank()) appendGlassLog(GlassLogKind.STDERR, stderr)
            if (!ok) {
                val msg = hint.ifBlank { err.ifBlank { "command failed" } }
                appendGlassLog(GlassLogKind.STDERR, msg)
            } else if (stdout.isBlank() && stderr.isBlank()) {
                appendGlassLog(GlassLogKind.INFO, "ok (exit 0)")
            }
            glassBusy = false
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.background)
    ) {
        // Subtle ambient glow when Liquid Glass Terminal is active
        if (glassTerminalOpen) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.radialGradient(
                            colors = listOf(
                                Color(0x1C22C3E6),
                                Color(0x102FBF71),
                                Color.Transparent
                            )
                        )
                    )
            )
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .padding(horizontal = 24.dp, vertical = 14.dp)
        ) {
            // Top bar
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (!glassTerminalOpen && (inSession || chatEntries.isNotEmpty())) {
                        MonoTapLabel(
                            label = if (transcriptExpanded) "orb" else "transcript",
                            color = palette.secondary,
                            onClick = { transcriptExpanded = !transcriptExpanded }
                        )
                    }
                    if (!glassTerminalOpen && !inSession && chatEntries.isNotEmpty()) {
                        MonoTapLabel(
                            label = "clear",
                            color = palette.secondary,
                            onClick = {
                                onClearChat()
                                transcriptExpanded = false
                            }
                        )
                    }
                }

                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val triggerBg = when {
                        glassTerminalOpen && palette.isDark -> Color(0x3822C3E6)
                        glassTerminalOpen -> Color(0x280E7490)
                        palette.isDark -> Color(0x14FFFFFF)
                        else -> Color(0x12000000)
                    }
                    val triggerColor = when {
                        glassTerminalOpen && palette.isDark -> Color(0xFF7EE7FF)
                        glassTerminalOpen -> Color(0xFF0E7490)
                        else -> palette.primary
                    }

                    Text(
                        text = if (glassTerminalOpen) ">_ voice" else ">_ term",
                        style = H4XTypography.statusMono,
                        color = triggerColor,
                        modifier = Modifier
                            .clip(RoundedCornerShape(99.dp))
                            .background(triggerBg)
                            .pointerInput(glassTerminalOpen) {
                                var dragTotal = 0f
                                detectVerticalDragGestures(
                                    onDragStart = { dragTotal = 0f },
                                    onVerticalDrag = { _, dragAmount -> dragTotal += dragAmount },
                                    onDragEnd = {
                                        if (dragTotal < -28f && !glassTerminalOpen) {
                                            glassTerminalOpen = true
                                            transcriptExpanded = false
                                        } else if (dragTotal > 28f && glassTerminalOpen) {
                                            glassTerminalOpen = false
                                        }
                                    }
                                )
                            }
                            .pointerInput(glassTerminalOpen) {
                                var hTotal = 0f
                                detectHorizontalDragGestures(
                                    onDragStart = { hTotal = 0f },
                                    onHorizontalDrag = { _, dragAmount -> hTotal += dragAmount },
                                    onDragEnd = {
                                        if (kotlin.math.abs(hTotal) > 30f) {
                                            glassTerminalOpen = !glassTerminalOpen
                                            if (glassTerminalOpen) transcriptExpanded = false
                                        }
                                    }
                                )
                            }
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null
                            ) {
                                glassTerminalOpen = !glassTerminalOpen
                                if (glassTerminalOpen) transcriptExpanded = false
                            }
                            .padding(horizontal = 12.dp, vertical = 6.dp)
                    )

                    MonoTapLabel(
                        label = "settings",
                        color = palette.secondary,
                        onClick = onOpenSettings
                    )
                }
            }

            // Main content area: transcript OR Voice Mode (centered orb) OR Docked Orb + Liquid Glass Terminal
            if (transcriptExpanded && !glassTerminalOpen) {
                Spacer(modifier = Modifier.height(10.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    H4XOrb(
                        state = effectiveState,
                        audioLevel = effectiveAudio,
                        pulseEnabled = pulseEnabled,
                        size = 54.dp,
                        onClick = onOrbTap
                    )
                    Text(
                        text = statusText,
                        style = H4XTypography.statusMono,
                        color = if (!transientError.isNullOrBlank()) palette.primary else palette.secondary
                    )
                }

                Spacer(modifier = Modifier.height(8.dp))

                LazyColumn(
                    state = listState,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(vertical = 6.dp)
                ) {
                    items(chatEntries, key = { it.id }) { entry ->
                        val roleLabel = when (entry.role) {
                            H4XController.ChatRole.USER -> "you"
                            H4XController.ChatRole.ASSISTANT -> "h4x"
                            H4XController.ChatRole.TOOL -> "tool"
                        }
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(palette.secondary.copy(alpha = 0.08f))
                                .padding(horizontal = 14.dp, vertical = 12.dp)
                        ) {
                            Text(
                                text = roleLabel,
                                style = H4XTypography.statusMono,
                                color = palette.secondary
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = entry.text,
                                style = H4XTypography.bodyLight,
                                color = if (entry.role == H4XController.ChatRole.TOOL) {
                                    palette.secondary
                                } else {
                                    palette.primary
                                }
                            )
                        }
                    }
                }
            } else if (glassTerminalOpen) {
                // Docked compact AI Orb + Status/Caption
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    H4XOrb(
                        state = effectiveState,
                        audioLevel = effectiveAudio,
                        pulseEnabled = pulseEnabled,
                        size = 62.dp,
                        onClick = onOrbTap
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = statusText,
                            style = H4XTypography.statusMono,
                            color = if (!transientError.isNullOrBlank() || !hasApiKey) {
                                palette.primary
                            } else {
                                palette.secondary
                            },
                            modifier = Modifier.combinedClickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = {},
                                onLongClick = {
                                    debugVisible = !debugVisible
                                    if (!debugVisible) debugState = null
                                }
                            )
                        )
                        val latestCaption = chatEntries.lastOrNull()
                        if (latestCaption != null) {
                            Spacer(modifier = Modifier.height(3.dp))
                            Text(
                                text = latestCaption.text,
                                style = H4XTypography.bodyLight.copy(fontSize = 13.sp, lineHeight = 18.sp),
                                color = palette.secondary,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                // Liquid Glass Terminal Overlay (borderless frosted sheet)
                AnimatedVisibility(
                    visible = glassTerminalOpen,
                    enter = fadeIn(tween(200)) + slideInVertically(tween(240)) { it / 6 },
                    exit = fadeOut(tween(160)) + slideOutVertically(tween(180)) { it / 6 },
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(bottom = 10.dp)
                ) {
                    LiquidGlassTerminalSheet(
                        isDark = palette.isDark,
                        primaryColor = palette.primary,
                        secondaryColor = palette.secondary,
                        logs = glassLogs,
                        listState = glassListState,
                        cmdDraft = glassCmdDraft,
                        busy = glassBusy,
                        onCmdDraftChange = { glassCmdDraft = it },
                        onRunCommand = { cmd ->
                            glassCmdDraft = ""
                            executeGlassCommand(cmd)
                        },
                        onClose = { glassTerminalOpen = false }
                    )
                }
            } else {
                // Centered Voice Mode Orb
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                        modifier = Modifier.align(Alignment.Center)
                    ) {
                        H4XOrb(
                            state = effectiveState,
                            audioLevel = effectiveAudio,
                            pulseEnabled = pulseEnabled,
                            size = if (inSession) 216.dp else 250.dp,
                            onClick = onOrbTap
                        )

                        Spacer(modifier = Modifier.height(22.dp))

                        Text(
                            text = statusText,
                            style = H4XTypography.statusMono,
                            color = if (!transientError.isNullOrBlank() || !hasApiKey) {
                                palette.primary
                            } else {
                                palette.secondary
                            },
                            textAlign = TextAlign.Center,
                            modifier = Modifier
                                .combinedClickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null,
                                    onClick = {},
                                    onLongClick = {
                                        debugVisible = !debugVisible
                                        if (!debugVisible) {
                                            debugState = null
                                        }
                                    }
                                )
                                .padding(horizontal = 12.dp, vertical = 6.dp)
                        )

                        val latestCaption = chatEntries.lastOrNull()
                        if (latestCaption != null) {
                            Spacer(modifier = Modifier.height(10.dp))
                            Text(
                                text = latestCaption.text,
                                style = H4XTypography.bodyLight,
                                color = palette.secondary,
                                textAlign = TextAlign.Center,
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable(
                                        interactionSource = remember { MutableInteractionSource() },
                                        indication = null
                                    ) { transcriptExpanded = true }
                                    .padding(horizontal = 10.dp, vertical = 4.dp)
                            )
                        }
                    }

                    // Swipe-up / tap hint pill to reveal Liquid Glass Terminal
                    val pillBg = if (palette.isDark) Color(0x14FFFFFF) else Color(0x10000000)
                    Row(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(bottom = 10.dp)
                            .clip(RoundedCornerShape(99.dp))
                            .background(pillBg)
                            .pointerInput(Unit) {
                                var totalDrag = 0f
                                detectVerticalDragGestures(
                                    onDragStart = { totalDrag = 0f },
                                    onVerticalDrag = { _, dragAmount -> totalDrag += dragAmount },
                                    onDragEnd = {
                                        if (totalDrag < -30f) {
                                            glassTerminalOpen = true
                                            transcriptExpanded = false
                                        }
                                    }
                                )
                            }
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null
                            ) {
                                glassTerminalOpen = true
                                transcriptExpanded = false
                            }
                            .padding(horizontal = 14.dp, vertical = 7.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "^  >_ swipe for liquid glass",
                            style = H4XTypography.statusMono.copy(letterSpacing = 1.4.sp),
                            color = palette.secondary
                        )
                    }
                }
            }

            if (debugVisible) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(palette.secondary.copy(alpha = 0.10f))
                        .padding(horizontal = 12.dp, vertical = 8.dp)
                        .padding(bottom = 2.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.horizontalScroll(rememberScrollState())
                    ) {
                        OrbState.entries.forEach { stateOption ->
                            val selected = effectiveState == stateOption
                            Text(
                                text = stateOption.statusLabel(),
                                style = H4XTypography.statusMono,
                                color = if (selected) palette.primary else palette.secondary,
                                modifier = Modifier
                                    .clickable(
                                        interactionSource = remember { MutableInteractionSource() },
                                        indication = null
                                    ) {
                                        debugState = if (debugState == stateOption) null else stateOption
                                    }
                                    .padding(vertical = 4.dp)
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(4.dp))

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Slider(
                            value = debugAudio,
                            onValueChange = { debugAudio = it },
                            colors = SliderDefaults.colors(
                                thumbColor = palette.primary,
                                activeTrackColor = palette.primary,
                                inactiveTrackColor = palette.divider
                            ),
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            text = if (pulseEnabled) "pulse:on" else "pulse:off",
                            style = H4XTypography.statusMono,
                            color = palette.primary,
                            modifier = Modifier
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null
                                ) {
                                    pulseEnabled = !pulseEnabled
                                }
                                .padding(start = 12.dp, top = 4.dp, bottom = 4.dp)
                        )
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))
            }

            // Bottom live call controls + borderless frosted text/YouTube link bar
            if (inSession) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    MonoTapLabel(
                        label = if (micMuted) "mic:muted" else "mic:on",
                        color = if (micMuted) palette.secondary else palette.primary,
                        onClick = onToggleMute
                    )
                    MonoTapLabel(
                        label = if (visionEnabled) "vision:on" else "vision:off",
                        color = if (visionEnabled) palette.primary else palette.secondary,
                        onClick = onToggleVision
                    )
                    MonoTapLabel(
                        label = if (echoGuardEnabled) "echo:guard" else "duplex",
                        color = if (echoGuardEnabled) palette.primary else palette.secondary,
                        onClick = onToggleEchoGuard
                    )
                    MonoTapLabel(
                        label = "end",
                        color = palette.primary,
                        onClick = onEndSession
                    )
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(palette.secondary.copy(alpha = 0.14f))
                    .padding(horizontal = 14.dp, vertical = 11.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(modifier = Modifier.weight(1f)) {
                    if (inputDraft.isEmpty()) {
                        Text(
                            text = "ask or paste youtube link...",
                            style = H4XTypography.bodyLight,
                            color = palette.secondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    BasicTextField(
                        value = inputDraft,
                        onValueChange = { inputDraft = it },
                        singleLine = true,
                        textStyle = H4XTypography.bodyLight.copy(color = palette.primary),
                        cursorBrush = SolidColor(palette.primary),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                        keyboardActions = KeyboardActions(
                            onSend = {
                                val trimmed = inputDraft.trim()
                                if (trimmed.isNotEmpty()) {
                                    inputDraft = ""
                                    onSendTextOrLink(trimmed)
                                }
                            }
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                if (inputDraft.isBlank()) {
                    MonoTapLabel(
                        label = "paste",
                        color = palette.secondary,
                        onClick = {
                            val clip = clipboard.getText()?.text?.trim().orEmpty()
                            if (clip.isNotEmpty()) {
                                inputDraft = clip
                            }
                        }
                    )
                } else {
                    MonoTapLabel(
                        label = "send",
                        color = palette.primary,
                        onClick = {
                            val trimmed = inputDraft.trim()
                            if (trimmed.isNotEmpty()) {
                                inputDraft = ""
                                onSendTextOrLink(trimmed)
                            }
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun LiquidGlassTerminalSheet(
    isDark: Boolean,
    primaryColor: Color,
    secondaryColor: Color,
    logs: List<GlassLogEntry>,
    listState: androidx.compose.foundation.lazy.LazyListState,
    cmdDraft: String,
    busy: Boolean,
    onCmdDraftChange: (String) -> Unit,
    onRunCommand: (String) -> Unit,
    onClose: () -> Unit
) {
    val sheetBrush = if (isDark) {
        Brush.verticalGradient(
            colors = listOf(Color(0xA614202E), Color(0x940C131C))
        )
    } else {
        Brush.verticalGradient(
            colors = listOf(Color(0xC2FFFFFF), Color(0xB0EEF3F8))
        )
    }
    val headColor = if (isDark) Color(0xFF9EC0D4) else Color(0xFF3D5266)
    val chipBg = if (isDark) Color(0x18FFFFFF) else Color(0x12000000)
    val chipFg = if (isDark) Color(0xFFD6EDF8) else Color(0xFF1C2D3D)
    val cmdRowBg = if (isDark) Color(0x48000000) else Color(0x14000000)
    val handleColor = if (isDark) Color(0x48FFFFFF) else Color(0x33000000)
    val monoStyle = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontSize = 12.sp,
        lineHeight = 18.sp
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .clip(RoundedCornerShape(24.dp))
            .background(sheetBrush)
            .padding(horizontal = 14.dp, vertical = 10.dp)
    ) {
        // Drag handle + header (swipe down to hide)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .pointerInput(Unit) {
                    var dragY = 0f
                    detectVerticalDragGestures(
                        onDragStart = { dragY = 0f },
                        onVerticalDrag = { _, dragAmount -> dragY += dragAmount },
                        onDragEnd = {
                            if (dragY > 36f) onClose()
                        }
                    )
                }
                .padding(bottom = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(
                modifier = Modifier
                    .width(38.dp)
                    .height(4.dp)
                    .clip(RoundedCornerShape(99.dp))
                    .background(handleColor)
            )
            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (busy) ">_ liquid glass · running..." else ">_ liquid glass · termux + ai",
                    style = H4XTypography.statusMono.copy(fontSize = 11.sp, letterSpacing = 1.1.sp),
                    color = headColor
                )
                Text(
                    text = "hide",
                    style = H4XTypography.statusMono.copy(fontSize = 10.sp, letterSpacing = 1.1.sp),
                    color = primaryColor,
                    modifier = Modifier
                        .clip(RoundedCornerShape(99.dp))
                        .background(chipBg)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = onClose
                        )
                        .padding(horizontal = 10.dp, vertical = 4.dp)
                )
            }
        }

        // Output scroll area
        LazyColumn(
            state = listState,
            verticalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(vertical = 4.dp)
        ) {
            items(logs, key = { it.id }) { entry ->
                val color = when (entry.kind) {
                    GlassLogKind.COMMAND -> primaryColor
                    GlassLogKind.STDOUT -> if (isDark) Color(0xFFD7E3EE) else Color(0xFF141B22)
                    GlassLogKind.STDERR -> Color(0xFFFF7C80)
                    GlassLogKind.INFO -> if (isDark) Color(0xFF53D9F5) else Color(0xFF0E7490)
                }
                Text(
                    text = entry.text,
                    style = monoStyle,
                    color = color
                )
            }
        }

        // Quick command chips
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            listOf("ls", "whoami", "pwd", "uname -a", "pkg list-installed", "clear").forEach { chip ->
                Text(
                    text = chip,
                    style = monoStyle.copy(fontSize = 11.sp),
                    color = chipFg,
                    modifier = Modifier
                        .clip(RoundedCornerShape(99.dp))
                        .background(chipBg)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) { onRunCommand(chip) }
                        .padding(horizontal = 10.dp, vertical = 5.dp)
                )
            }
        }

        // Shell command input bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(cmdRowBg)
                .padding(horizontal = 10.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = "$",
                style = monoStyle,
                color = Color(0xFF4ADE80)
            )
            Box(modifier = Modifier.weight(1f)) {
                if (cmdDraft.isEmpty()) {
                    Text(
                        text = "run command or 'ai ...'",
                        style = monoStyle,
                        color = secondaryColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                BasicTextField(
                    value = cmdDraft,
                    onValueChange = onCmdDraftChange,
                    singleLine = true,
                    textStyle = monoStyle.copy(color = primaryColor),
                    cursorBrush = SolidColor(primaryColor),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(
                        onSend = {
                            if (cmdDraft.isNotBlank()) onRunCommand(cmdDraft)
                        }
                    ),
                    modifier = Modifier.fillMaxWidth()
                )
            }
            Text(
                text = if (busy) "..." else "run",
                style = H4XTypography.statusMono.copy(fontSize = 11.sp, letterSpacing = 1.2.sp),
                color = primaryColor,
                modifier = Modifier
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) {
                        if (cmdDraft.isNotBlank()) onRunCommand(cmdDraft)
                    }
                    .padding(horizontal = 4.dp, vertical = 2.dp)
            )
        }
    }
}

@Composable
private fun MonoTapLabel(
    label: String,
    color: Color,
    onClick: () -> Unit
) {
    Text(
        text = label,
        style = H4XTypography.statusMono,
        color = color,
        modifier = Modifier
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick
            )
            .padding(horizontal = 4.dp, vertical = 4.dp)
    )
}
