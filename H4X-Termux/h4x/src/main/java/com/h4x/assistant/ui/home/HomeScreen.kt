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
import androidx.compose.foundation.lazy.LazyListState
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
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import android.content.Intent
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import com.h4x.assistant.tools.ImageGenerator
import com.h4x.assistant.audio.OwnerVoiceGuard
import com.h4x.assistant.service.H4XController
import com.h4x.assistant.tools.TermuxBridge
import com.h4x.assistant.tools.TermuxLiveBridge
import com.h4x.assistant.tools.TermuxLiveBridge.LiveLineKind
import com.h4x.assistant.tools.TermuxLiveBridge.LiveTerminalLine
import com.h4x.assistant.ui.orb.H4XOrb
import com.h4x.assistant.ui.orb.OrbState
import com.h4x.assistant.ui.theme.H4XTypography
import com.h4x.assistant.ui.theme.LocalH4XPalette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private fun formatTermuxDir(path: String): String = TermuxLiveBridge.formatDir(path)

/**
 * Borderless live voice & text screen with centered 3D orb, transcript,
 * and a Termux-style swipeable/tappable Liquid Glass Terminal overlay backed by TermuxBridge.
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
    voiceGenderLabel: String,
    talkMode: String = "public",
    chatEntries: List<H4XController.ChatEntry>,
    transientError: String?,
    speakerVerdict: OwnerVoiceGuard.SpeakerVerdict = OwnerVoiceGuard.SpeakerVerdict.UNENROLLED,
    onOrbTap: () -> Unit,
    onEndSession: () -> Unit,
    onToggleMute: () -> Unit,
    onToggleEchoGuard: () -> Unit,
    onToggleVision: () -> Unit,
    onToggleVoiceGender: () -> Unit,
    onToggleTalkMode: () -> Unit = {},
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

    var glassField by remember { mutableStateOf(TextFieldValue("")) }
    var activeCmdJob by remember { mutableStateOf<Job?>(null) }
    var bootstrapReady by remember { mutableStateOf(termuxBridge.diagnoseStatus().bootstrapReady) }
    var ctrlActive by remember { mutableStateOf(false) }
    var altActive by remember { mutableStateOf(false) }

    val glassLogs by TermuxLiveBridge.lines.collectAsState()
    val liveTypingDraft by TermuxLiveBridge.typingDraft.collectAsState()
    val glassBusy by TermuxLiveBridge.busy.collectAsState()
    val activeCommand by TermuxLiveBridge.activeCommand.collectAsState()
    val currentWorkdir by TermuxLiveBridge.currentWorkdir.collectAsState()
    val openSeq by TermuxLiveBridge.openTerminalSeq.collectAsState()
    var seenOpenSeq by remember { mutableIntStateOf(openSeq) }
    val latestGenImage by ImageGenerator.latestImage.collectAsState()

    val cmdHistory = remember { mutableStateListOf<String>() }
    var historyCursor by remember { mutableIntStateOf(-1) }

    LaunchedEffect(openSeq) {
        if (openSeq > seenOpenSeq) {
            seenOpenSeq = openSeq
            glassTerminalOpen = true
            transcriptExpanded = false
        }
    }

    LaunchedEffect(glassTerminalOpen) {
        if (glassTerminalOpen) {
            bootstrapReady = termuxBridge.diagnoseStatus().bootstrapReady
        }
    }

    val effectiveState = debugState ?: orbState
    val effectiveAudio = if (debugState != null) debugAudio else audioLevel

    val statusText = when {
        !transientError.isNullOrBlank() -> transientError
        debugState != null -> effectiveState.statusLabel()
        !hasApiKey -> "add your api key in settings"
        inSession && micMuted && effectiveState == OrbState.LISTENING -> "muted"
        inSession && speakerVerdict == OwnerVoiceGuard.SpeakerVerdict.GUEST -> "guest voice locked"
        inSession && speakerVerdict == OwnerVoiceGuard.SpeakerVerdict.OWNER && effectiveState == OrbState.LISTENING -> "listening · owner"
        else -> effectiveState.statusLabel()
    }

    val listState = rememberLazyListState()
    LaunchedEffect(chatEntries.size, chatEntries.lastOrNull()?.text, transcriptExpanded) {
        if (transcriptExpanded && chatEntries.isNotEmpty()) {
            listState.animateScrollToItem(chatEntries.lastIndex)
        }
    }

    val glassListState = rememberLazyListState()
    LaunchedEffect(glassLogs.size, glassLogs.lastOrNull()?.text, liveTypingDraft, glassTerminalOpen) {
        if (glassTerminalOpen && glassLogs.isNotEmpty()) {
            glassListState.animateScrollToItem(glassLogs.lastIndex)
        }
    }

    fun appendGlassLog(kind: LiveLineKind, text: String, promptDir: String = formatTermuxDir(currentWorkdir)) {
        TermuxLiveBridge.appendLine(kind, text, promptDir)
    }

    fun cancelRunningCommand() {
        TermuxLiveBridge.sendCtrlC()
        activeCmdJob?.cancel()
        activeCmdJob = null
        if (glassBusy) {
            TermuxLiveBridge.setBusy(false, null)
            appendGlassLog(LiveLineKind.STDERR, "^C")
        } else {
            appendGlassLog(LiveLineKind.INFO, "^C")
            glassField = TextFieldValue("")
        }
        ctrlActive = false
    }

    fun insertAtCursor(snippet: String) {
        val text = glassField.text
        val sel = glassField.selection
        val start = sel.min.coerceIn(0, text.length)
        val end = sel.max.coerceIn(0, text.length)
        val updated = text.substring(0, start) + snippet + text.substring(end)
        val nextCursor = start + snippet.length
        glassField = TextFieldValue(updated, TextRange(nextCursor))
    }

    fun handleCtrlShortcut(ch: Char): Boolean {
        return when (ch.lowercaseChar()) {
            'c' -> {
                cancelRunningCommand()
                true
            }
            'l' -> {
                TermuxLiveBridge.clearLines()
                ctrlActive = false
                true
            }
            'd' -> {
                ctrlActive = false
                glassTerminalOpen = false
                true
            }
            'u' -> {
                glassField = TextFieldValue("")
                ctrlActive = false
                true
            }
            'a' -> {
                glassField = glassField.copy(selection = TextRange(0))
                ctrlActive = false
                true
            }
            'e' -> {
                glassField = glassField.copy(selection = TextRange(glassField.text.length))
                ctrlActive = false
                true
            }
            else -> {
                ctrlActive = false
                false
            }
        }
    }

    fun autocompleteTab() {
        val text = glassField.text
        val token = text.substringAfterLast(' ')
        if (glassBusy) return
        scope.launch {
            val matches = withContext(Dispatchers.IO) {
                val safeTok = token.replace("'", "'\\''")
                val bashCmd = if (text.contains(' ')) {
                    "compgen -f -- '$safeTok' | head -n 12"
                } else {
                    "compgen -c -- '$safeTok' | head -n 12"
                }
                val res = termuxBridge.runCommand(bashCmd, workdir = currentWorkdir, silent = true)
                if (res.get("ok")?.asBoolean == true) {
                    res.get("stdout")?.asString.orEmpty()
                        .lines()
                        .map { it.trim() }
                        .filter { it.isNotEmpty() }
                } else {
                    emptyList()
                }
            }
            if (matches.size == 1) {
                val prefix = if (text.contains(' ')) text.substringBeforeLast(' ') + " " else ""
                val completed = prefix + matches.first()
                glassField = TextFieldValue(completed, TextRange(completed.length))
            } else if (matches.size > 1) {
                appendGlassLog(LiveLineKind.INFO, matches.joinToString("  "))
            }
        }
    }

    fun executeGlassCommand(raw: String) {
        val cmd = raw.trim()
        if (cmd.isEmpty() || glassBusy) return
        historyCursor = -1
        if (cmdHistory.lastOrNull() != cmd) {
            cmdHistory.add(cmd)
            if (cmdHistory.size > 60) cmdHistory.removeAt(0)
        }

        if (cmd.equals("clear", ignoreCase = true)) {
            TermuxLiveBridge.clearLines()
            return
        }
        if (cmd.equals("exit", ignoreCase = true)) {
            glassTerminalOpen = false
            return
        }
        if (cmd.startsWith("ai ", ignoreCase = true)) {
            val prompt = cmd.substring(3).trim()
            if (prompt.isNotEmpty()) {
                appendGlassLog(LiveLineKind.COMMAND, "ai $prompt")
                onSendTextOrLink(prompt)
            }
            return
        }

        activeCmdJob = scope.launch {
            val res = withContext(Dispatchers.IO) {
                termuxBridge.runCommand(cmd, background = true, workdir = currentWorkdir)
            }
            bootstrapReady = termuxBridge.diagnoseStatus().bootstrapReady

            val ok = res.get("ok")?.asBoolean == true
            val hint = res.get("hint")?.asString.orEmpty()
            val err = res.get("error")?.asString.orEmpty()
            if (!ok) {
                val msg = hint.ifBlank { err.ifBlank { "command failed" } }
                appendGlassLog(LiveLineKind.STDERR, msg)
            }
            activeCmdJob = null
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.background)
    ) {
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
                .padding(horizontal = 20.dp, vertical = 12.dp)
        ) {
            // Top bar
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (!glassTerminalOpen && (inSession || chatEntries.isNotEmpty())) {
                        MonoTapLabel(
                            label = if (transcriptExpanded) "orb" else "chat",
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
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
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
                        text = if (talkMode == "personal") "personal" else "public",
                        style = H4XTypography.statusMono,
                        color = if (talkMode == "personal") palette.primary else palette.secondary,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier
                            .clip(RoundedCornerShape(99.dp))
                            .background(
                                if (talkMode == "personal") {
                                    palette.secondary.copy(alpha = 0.24f)
                                } else if (palette.isDark) {
                                    Color(0x14FFFFFF)
                                } else {
                                    Color(0x10000000)
                                }
                            )
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = onToggleTalkMode
                            )
                            .padding(horizontal = 9.dp, vertical = 6.dp)
                    )

                    Text(
                        text = voiceGenderLabel,
                        style = H4XTypography.statusMono,
                        color = palette.secondary,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier
                            .clip(RoundedCornerShape(99.dp))
                            .background(if (palette.isDark) Color(0x14FFFFFF) else Color(0x10000000))
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = onToggleVoiceGender
                            )
                            .padding(horizontal = 9.dp, vertical = 6.dp)
                    )

                    Text(
                        text = if (glassTerminalOpen) ">_ voice" else ">_ term",
                        style = H4XTypography.statusMono,
                        color = triggerColor,
                        maxLines = 1,
                        softWrap = false,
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
                        .padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    H4XOrb(
                        state = effectiveState,
                        audioLevel = effectiveAudio,
                        pulseEnabled = pulseEnabled,
                        size = 56.dp,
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
                                style = H4XTypography.bodyLight.copy(fontSize = 12.5.sp, lineHeight = 17.sp),
                                color = palette.secondary,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                // Termux-Style Liquid Glass Terminal Overlay
                AnimatedVisibility(
                    visible = glassTerminalOpen,
                    enter = fadeIn(tween(200)) + slideInVertically(tween(240)) { it / 6 },
                    exit = fadeOut(tween(160)) + slideOutVertically(tween(180)) { it / 6 },
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(bottom = 8.dp)
                ) {
                    TermuxLiquidGlassSheet(
                        isDark = palette.isDark,
                        primaryColor = palette.primary,
                        secondaryColor = palette.secondary,
                        displayDir = formatTermuxDir(currentWorkdir),
                        bootstrapReady = bootstrapReady,
                        logs = glassLogs,
                        liveTypingDraft = liveTypingDraft,
                        listState = glassListState,
                        cmdField = glassField,
                        busy = glassBusy,
                        ctrlActive = ctrlActive,
                        altActive = altActive,
                        onCmdFieldChange = { newVal ->
                            if (ctrlActive && newVal.text.length > glassField.text.length) {
                                val added = newVal.text.lastOrNull()
                                if (added != null && handleCtrlShortcut(added)) {
                                    return@TermuxLiquidGlassSheet
                                }
                            }
                            altActive = false
                            glassField = newVal
                        },
                        onRunCommand = { cmd ->
                            glassField = TextFieldValue("")
                            executeGlassCommand(cmd)
                        },
                        onExtraKey = { key ->
                            when (key) {
                                "ESC" -> {
                                    ctrlActive = false
                                    altActive = false
                                    glassField = TextFieldValue("")
                                }
                                "TAB" -> autocompleteTab()
                                "CTRL" -> ctrlActive = !ctrlActive
                                "ALT" -> altActive = !altActive
                                "^C" -> cancelRunningCommand()
                                "^L" -> {
                                    TermuxLiveBridge.clearLines()
                                    ctrlActive = false
                                }
                                "^D" -> {
                                    ctrlActive = false
                                    glassTerminalOpen = false
                                }
                                "HOME" -> glassField = glassField.copy(selection = TextRange(0))
                                "END" -> glassField = glassField.copy(selection = TextRange(glassField.text.length))
                                "LEFT" -> {
                                    val pos = (glassField.selection.start - 1).coerceAtLeast(0)
                                    glassField = glassField.copy(selection = TextRange(pos))
                                }
                                "RIGHT" -> {
                                    val pos = (glassField.selection.start + 1).coerceAtMost(glassField.text.length)
                                    glassField = glassField.copy(selection = TextRange(pos))
                                }
                                "UP" -> {
                                    if (cmdHistory.isNotEmpty()) {
                                        val nextIdx = if (historyCursor == -1) cmdHistory.lastIndex else (historyCursor - 1).coerceAtLeast(0)
                                        historyCursor = nextIdx
                                        val hist = cmdHistory[nextIdx]
                                        glassField = TextFieldValue(hist, TextRange(hist.length))
                                    }
                                }
                                "DOWN" -> {
                                    if (cmdHistory.isNotEmpty() && historyCursor != -1) {
                                        if (historyCursor >= cmdHistory.lastIndex) {
                                            historyCursor = -1
                                            glassField = TextFieldValue("")
                                        } else {
                                            historyCursor++
                                            val hist = cmdHistory[historyCursor]
                                            glassField = TextFieldValue(hist, TextRange(hist.length))
                                        }
                                    }
                                }
                                "/", "-", "~", "|" -> insertAtCursor(key)
                            }
                        },
                        onPasteToTerminal = {
                            val clip = clipboard.getText()?.text.orEmpty()
                            if (clip.isNotEmpty()) insertAtCursor(clip)
                        },
                        onOpenFullTermux = { termuxBridge.openTermuxActivity() },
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
                            text = if (!activeCommand.isNullOrBlank()) {
                                "$ ${activeCommand!!.take(26)} · live"
                            } else {
                                "^  >_ swipe for termux"
                            },
                            style = H4XTypography.statusMono.copy(letterSpacing = 1.4.sp),
                            color = if (!activeCommand.isNullOrBlank()) Color(0xFF4ADE80) else palette.secondary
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
                        .padding(horizontal = 12.dp, vertical = 8.dp),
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

            if (inSession) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 8.dp),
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

            // Bottom AI ask/link bar
            if (latestGenImage != null && !glassTerminalOpen) {
                val item = latestGenImage!!
                val bmp = remember(item.id) {
                    runCatching { BitmapFactory.decodeByteArray(item.bytes, 0, item.bytes.size)?.asImageBitmap() }.getOrNull()
                }
                if (bmp != null) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 10.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .background(palette.secondary.copy(alpha = 0.12f))
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "image · ${item.prompt.take(28)}",
                                style = H4XTypography.statusMono,
                                color = palette.primary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                if (item.shareUri != null) {
                                    MonoTapLabel(
                                        label = "share",
                                        color = palette.primary,
                                        onClick = {
                                            val send = Intent(Intent.ACTION_SEND).apply {
                                                type = item.mimeType
                                                putExtra(Intent.EXTRA_STREAM, item.shareUri)
                                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                            }
                                            runCatching {
                                                context.startActivity(Intent.createChooser(send, "Share image").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                                            }
                                        }
                                    )
                                }
                                MonoTapLabel(
                                    label = "close",
                                    color = palette.secondary,
                                    onClick = { ImageGenerator.dismissLatest() }
                                )
                            }
                        }
                        Image(
                            bitmap = bmp,
                            contentDescription = item.prompt,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(220.dp)
                                .clip(RoundedCornerShape(12.dp))
                        )
                        Text(
                            text = "saved: ${item.savedLabel}",
                            style = H4XTypography.statusMono,
                            color = palette.secondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(palette.secondary.copy(alpha = 0.14f))
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(modifier = Modifier.weight(1f)) {
                    if (inputDraft.isEmpty()) {
                        Text(
                            text = "ask, /img, /qwen, or link...",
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
                        label = "qwen",
                        color = palette.secondary,
                        onClick = { inputDraft = "/qwen " }
                    )
                    MonoTapLabel(
                        label = "img",
                        color = palette.secondary,
                        onClick = { inputDraft = "/img " }
                    )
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
private fun TermuxLiquidGlassSheet(
    isDark: Boolean,
    primaryColor: Color,
    secondaryColor: Color,
    displayDir: String,
    bootstrapReady: Boolean,
    logs: List<LiveTerminalLine>,
    liveTypingDraft: String,
    listState: LazyListState,
    cmdField: TextFieldValue,
    busy: Boolean,
    ctrlActive: Boolean,
    altActive: Boolean,
    onCmdFieldChange: (TextFieldValue) -> Unit,
    onRunCommand: (String) -> Unit,
    onExtraKey: (String) -> Unit,
    onPasteToTerminal: () -> Unit,
    onOpenFullTermux: () -> Unit,
    onClose: () -> Unit
) {
    val sheetBrush = if (isDark) {
        Brush.verticalGradient(
            colors = listOf(Color(0xE0070B10), Color(0xEC030508))
        )
    } else {
        Brush.verticalGradient(
            colors = listOf(Color(0xDEFFFFFF), Color(0xD4EDF2F7))
        )
    }

    val dirColor = if (isDark) Color(0xFF38BDF8) else Color(0xFF0284C7)
    val dollarColor = if (isDark) Color(0xFF4ADE80) else Color(0xFF15803D)
    val termTextColor = if (isDark) Color(0xFFE5EDF5) else Color(0xFF0F172A)
    val errColor = Color(0xFFF87171)
    val infoColor = if (isDark) Color(0xFF67E8F9) else Color(0xFF0E7490)
    val chipBg = if (isDark) Color(0x1CFFFFFF) else Color(0x14000000)
    val keyBg = if (isDark) Color(0xFF131922) else Color(0xFFE2E8F0)
    val keyActiveBg = if (isDark) Color(0xFF164E63) else Color(0xFF0891B2)
    val keyActiveFg = if (isDark) Color(0xFF67E8F9) else Color.White
    val handleColor = if (isDark) Color(0x48FFFFFF) else Color(0x33000000)

    val monoStyle = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontSize = 12.5.sp,
        lineHeight = 18.sp
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .clip(RoundedCornerShape(22.dp))
            .background(sheetBrush)
            .padding(horizontal = 12.dp, vertical = 8.dp)
    ) {
        // Drag handle + Termux header with current home/dir + Full Termux + Hide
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
            Spacer(modifier = Modifier.height(7.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        text = if (busy) "termux · running" else "termux",
                        style = monoStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.SemiBold),
                        color = dollarColor
                    )
                    Text(
                        text = displayDir,
                        style = monoStyle.copy(fontSize = 11.sp),
                        color = dirColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(chipBg)
                            .padding(horizontal = 7.dp, vertical = 2.dp)
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "full",
                        style = monoStyle.copy(fontSize = 10.5.sp),
                        color = dirColor,
                        modifier = Modifier
                            .clip(RoundedCornerShape(99.dp))
                            .background(chipBg)
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = onOpenFullTermux
                            )
                            .padding(horizontal = 9.dp, vertical = 3.dp)
                    )
                    Text(
                        text = "hide",
                        style = monoStyle.copy(fontSize = 10.5.sp),
                        color = primaryColor,
                        modifier = Modifier
                            .clip(RoundedCornerShape(99.dp))
                            .background(chipBg)
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = onClose
                            )
                            .padding(horizontal = 9.dp, vertical = 3.dp)
                    )
                }
            }
        }

        if (!bootstrapReady) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 6.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color(0x2EF5A524))
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Termux packages not initialized yet.",
                    style = monoStyle.copy(fontSize = 11.sp),
                    color = Color(0xFFFCD34D),
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = "setup now",
                    style = monoStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
                    color = Color(0xFF0B0F14),
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color(0xFFFBBF24))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = onOpenFullTermux
                        )
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                )
            }
        }

        // Terminal Scrollback Output
        LazyColumn(
            state = listState,
            verticalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(vertical = 4.dp)
        ) {
            items(logs, key = { it.id }) { entry ->
                when (entry.kind) {
                    LiveLineKind.COMMAND -> {
                        Text(
                            text = buildAnnotatedString {
                                withStyle(SpanStyle(color = dirColor, fontWeight = FontWeight.Medium)) {
                                    append(entry.promptDir)
                                }
                                withStyle(SpanStyle(color = dollarColor, fontWeight = FontWeight.Bold)) {
                                    append(" $ ")
                                }
                                withStyle(SpanStyle(color = primaryColor)) {
                                    append(entry.text)
                                }
                            },
                            style = monoStyle
                        )
                    }
                    LiveLineKind.STDOUT -> Text(text = entry.text, style = monoStyle, color = termTextColor)
                    LiveLineKind.STDERR -> Text(text = entry.text, style = monoStyle, color = errColor)
                    LiveLineKind.INFO -> Text(text = entry.text, style = monoStyle, color = infoColor)
                }
            }
            if (liveTypingDraft.isNotEmpty()) {
                item(key = "live_typing_draft") {
                    Text(
                        text = buildAnnotatedString {
                            withStyle(SpanStyle(color = dirColor, fontWeight = FontWeight.Medium)) {
                                append(displayDir)
                            }
                            withStyle(SpanStyle(color = dollarColor, fontWeight = FontWeight.Bold)) {
                                append(" $ ")
                            }
                            withStyle(SpanStyle(color = primaryColor, fontWeight = FontWeight.Medium)) {
                                append(liveTypingDraft)
                            }
                            withStyle(SpanStyle(color = dollarColor, fontWeight = FontWeight.Bold)) {
                                append("▌")
                            }
                        },
                        style = monoStyle
                    )
                }
            }
        }

        // Live Termux Prompt Row (~ $ command)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(if (isDark) Color(0xAA0E141D) else Color(0x14000000))
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                text = buildAnnotatedString {
                    withStyle(SpanStyle(color = dirColor, fontWeight = FontWeight.Medium)) {
                        append(displayDir)
                    }
                    withStyle(SpanStyle(color = dollarColor, fontWeight = FontWeight.Bold)) {
                        append(" $")
                    }
                },
                style = monoStyle,
                maxLines = 1
            )
            Box(modifier = Modifier.weight(1f)) {
                if (cmdField.text.isEmpty()) {
                    Text(
                        text = if (ctrlActive) "CTRL+ (c/l/d/u/a/e)" else "command or 'ai ...'",
                        style = monoStyle,
                        color = if (ctrlActive) keyActiveFg else secondaryColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                BasicTextField(
                    value = cmdField,
                    onValueChange = onCmdFieldChange,
                    singleLine = true,
                    textStyle = monoStyle.copy(color = primaryColor),
                    cursorBrush = SolidColor(dollarColor),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(
                        onSend = {
                            if (cmdField.text.isNotBlank()) onRunCommand(cmdField.text)
                        }
                    ),
                    modifier = Modifier.fillMaxWidth()
                )
            }
            Text(
                text = "paste",
                style = monoStyle.copy(fontSize = 10.5.sp),
                color = secondaryColor,
                modifier = Modifier
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onPasteToTerminal
                    )
                    .padding(horizontal = 4.dp, vertical = 2.dp)
            )
            Text(
                text = if (busy) "..." else "↵",
                style = monoStyle.copy(fontSize = 13.sp, fontWeight = FontWeight.Bold),
                color = dollarColor,
                modifier = Modifier
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) {
                        if (cmdField.text.isNotBlank()) onRunCommand(cmdField.text)
                    }
                    .padding(horizontal = 4.dp, vertical = 2.dp)
            )
        }

        Spacer(modifier = Modifier.height(6.dp))

        // Quick Ctrl & utility strip when needed or always accessible
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(bottom = 5.dp),
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            listOf("^C", "^L", "^D", "ls -la", "pwd", "cd ~", "whoami", "clear").forEach { quick ->
                val isCtrlBtn = quick.startsWith("^")
                Text(
                    text = quick,
                    style = monoStyle.copy(fontSize = 10.5.sp),
                    color = if (isCtrlBtn) keyActiveFg else termTextColor,
                    modifier = Modifier
                        .clip(RoundedCornerShape(7.dp))
                        .background(if (isCtrlBtn) keyActiveBg else chipBg)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) {
                            if (isCtrlBtn) onExtraKey(quick) else onRunCommand(quick)
                        }
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                )
            }
        }

        // Authentic Termux 2-Row Extra Keys Grid
        val row1 = listOf("ESC", "/", "-", "~", "HOME", "UP", "END")
        val row2 = listOf("TAB", "CTRL", "ALT", "|", "LEFT", "DOWN", "RIGHT")
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            listOf(row1, row2).forEach { keysRow ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    keysRow.forEach { key ->
                        val active = (key == "CTRL" && ctrlActive) || (key == "ALT" && altActive)
                        val display = when (key) {
                            "UP" -> "↑"
                            "DOWN" -> "↓"
                            "LEFT" -> "←"
                            "RIGHT" -> "→"
                            else -> key
                        }
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(6.dp))
                                .background(if (active) keyActiveBg else keyBg)
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null
                                ) { onExtraKey(key) }
                                .padding(vertical = 8.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = display,
                                style = monoStyle.copy(
                                    fontSize = 10.5.sp,
                                    fontWeight = if (active) FontWeight.Bold else FontWeight.Medium
                                ),
                                color = if (active) keyActiveFg else termTextColor,
                                maxLines = 1
                            )
                        }
                    }
                }
            }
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
