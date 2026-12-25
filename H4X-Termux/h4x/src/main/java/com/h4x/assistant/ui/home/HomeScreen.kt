package com.h4x.assistant.ui.home

import android.content.Intent
import android.graphics.BitmapFactory
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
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
import com.h4x.assistant.audio.OwnerVoiceGuard
import com.h4x.assistant.service.H4XController
import com.h4x.assistant.tools.ImageGenerator
import com.h4x.assistant.tools.TermuxBridge
import com.h4x.assistant.tools.TermuxLiveBridge
import com.h4x.assistant.tools.TermuxLiveBridge.LiveLineKind
import com.h4x.assistant.tools.TermuxLiveBridge.LiveTerminalLine
import com.h4x.assistant.ui.orb.H4XOrb
import com.h4x.assistant.ui.orb.OrbState
import com.h4x.assistant.ui.theme.H4XIcons
import com.h4x.assistant.ui.theme.H4XTypography
import com.h4x.assistant.ui.theme.LocalH4XPalette
import com.h4x.assistant.ui.theme.TextDropShadow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.sin

private fun formatTermuxDir(path: String): String = TermuxLiveBridge.formatDir(path)

/**
 * Clean, box-free floating cursive voice interface directly over the live video wallpaper.
 * No dark boxes, no pill backgrounds, no highlight fills behind any words.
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
    phoneTaskRunning: Boolean = false,
    gamingModeRunning: Boolean = false,
    actionLog: List<com.h4x.assistant.tools.ToolDispatcher.AuditEntry> = emptyList(),
    onStopTask: () -> Unit = {},
    onToggleGamingMode: () -> Unit = {},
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
    var actionLogOpen by remember { mutableStateOf(false) }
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

    val stateAccent = when {
        !transientError.isNullOrBlank() -> palette.danger
        effectiveState == OrbState.CONNECTING -> palette.warning
        effectiveState == OrbState.LISTENING && micMuted -> palette.primary
        effectiveState == OrbState.LISTENING -> palette.success
        effectiveState == OrbState.THINKING -> palette.accentViolet
        effectiveState == OrbState.SPEAKING -> palette.accentMagenta
        !hasApiKey -> palette.warning
        else -> palette.accentCyan
    }

    val statusText = when {
        !transientError.isNullOrBlank() -> transientError
        debugState != null -> effectiveState.statusLabel()
        !hasApiKey -> "Add api key in settings"
        inSession && micMuted && effectiveState == OrbState.LISTENING -> "Mic muted"
        inSession && speakerVerdict == OwnerVoiceGuard.SpeakerVerdict.GUEST -> "Guest locked"
        inSession && speakerVerdict == OwnerVoiceGuard.SpeakerVerdict.OWNER && effectiveState == OrbState.LISTENING -> "Listening · owner"
        else -> effectiveState.statusLabel()
    }.replaceFirstChar { it.uppercase() }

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

    // Pure transparent root — full live wallpaper visible with zero boxes or dark overlays.
    Box(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .padding(horizontal = 18.dp, vertical = 10.dp)
        ) {
            // === TOP BAR (floating text & icons, NO boxes or highlights) ===
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        modifier = Modifier
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null
                            ) {
                                if (glassTerminalOpen) {
                                    glassTerminalOpen = false
                                } else if (transcriptExpanded) {
                                    transcriptExpanded = false
                                }
                            }
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(stateAccent)
                        )
                        Text(
                            text = "Sara",
                            style = H4XTypography.titleLight.copy(fontSize = 23.sp),
                            color = palette.primary,
                            maxLines = 1,
                            softWrap = false
                        )
                    }

                    if (!glassTerminalOpen && (inSession || chatEntries.isNotEmpty())) {
                        Box(
                            modifier = Modifier
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null
                                ) { transcriptExpanded = !transcriptExpanded }
                                .padding(4.dp)
                        ) {
                            H4XIcons.Chat(
                                color = if (transcriptExpanded) palette.accentCyan else palette.primary,
                                size = 18.dp
                            )
                        }
                    }

                    if (phoneTaskRunning) {
                        FloatingTextButton(
                            label = "Stop",
                            color = palette.danger,
                            onClick = onStopTask
                        )
                    }

                    if (!glassTerminalOpen && actionLog.isNotEmpty()) {
                        FloatingTextButton(
                            label = if (actionLogOpen) "Close" else "Log",
                            color = if (actionLogOpen) palette.accentCyan else palette.primary,
                            onClick = { actionLogOpen = !actionLogOpen }
                        )
                    }

                    if (!glassTerminalOpen && !inSession && chatEntries.isNotEmpty()) {
                        Box(
                            modifier = Modifier
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null
                                ) {
                                    onClearChat()
                                    transcriptExpanded = false
                                }
                                .padding(4.dp)
                        ) {
                            H4XIcons.Trash(color = palette.primary, size = 17.dp)
                        }
                    }
                }

                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(13.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    FloatingTextButton(
                        label = if (gamingModeRunning) "Coach ON" else "Coach",
                        color = if (gamingModeRunning) palette.success else palette.accentCyan,
                        onClick = onToggleGamingMode
                    )

                    val isPersonal = talkMode == "personal"
                    FloatingTextButton(
                        label = if (isPersonal) "Personal" else "Public",
                        color = if (isPersonal) palette.accentMagenta else palette.primary,
                        onClick = onToggleTalkMode
                    )

                    FloatingTextButton(
                        label = voiceGenderLabel.replaceFirstChar { it.uppercase() },
                        color = palette.accentViolet,
                        onClick = onToggleVoiceGender
                    )

                    Row(
                        modifier = Modifier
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
                                        if (abs(hTotal) > 30f) {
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
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        H4XIcons.Terminal(
                            color = if (glassTerminalOpen) palette.accentCyan else palette.success,
                            size = 15.dp
                        )
                        Text(
                            text = if (glassTerminalOpen) "Orb" else "Termux",
                            style = H4XTypography.statusMono,
                            color = if (glassTerminalOpen) palette.accentCyan else palette.primary,
                            maxLines = 1,
                            softWrap = false
                        )
                    }

                    Box(
                        modifier = Modifier
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = onOpenSettings
                            )
                            .padding(4.dp)
                    ) {
                        H4XIcons.Settings(color = palette.primary, size = 18.dp)
                    }
                }
            }

            // === MAIN STAGE ===
            if (transcriptExpanded && !glassTerminalOpen) {
                Spacer(modifier = Modifier.height(10.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    H4XOrb(
                        state = effectiveState,
                        audioLevel = effectiveAudio,
                        pulseEnabled = pulseEnabled,
                        size = 54.dp,
                        onClick = onOrbTap
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = statusText,
                            style = H4XTypography.statusMono.copy(fontWeight = FontWeight.Bold),
                            color = stateAccent,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "${chatEntries.size} messages · tap orb to talk",
                            style = H4XTypography.captionMono,
                            color = palette.primary.copy(alpha = 0.9f)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))

                // Box-free floating cursive transcript messages
                LazyColumn(
                    state = listState,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                ) {
                    items(chatEntries, key = { it.id }) { entry ->
                        val isUser = entry.role == H4XController.ChatRole.USER
                        val isTool = entry.role == H4XController.ChatRole.TOOL
                        val roleAccent = when {
                            isUser -> palette.accentViolet
                            isTool -> palette.success
                            else -> palette.accentCyan
                        }
                        val roleLabel = when {
                            isUser -> "You"
                            isTool -> "Tool"
                            else -> "Sara"
                        }
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalAlignment = if (isUser) Alignment.End else Alignment.Start
                        ) {
                            Text(
                                text = roleLabel,
                                style = H4XTypography.captionMono.copy(fontWeight = FontWeight.Bold),
                                color = roleAccent
                            )
                            if (!isUser && entry.text.contains("```")) {
                                com.h4x.assistant.ui.components.RichCodeText(
                                    text = entry.text,
                                    textStyle = H4XTypography.bodyLight,
                                    textColor = palette.primary,
                                    textAlign = TextAlign.Start,
                                    previewTitle = "Sara Preview",
                                    modifier = Modifier.fillMaxWidth(0.96f)
                                )
                            } else {
                                Text(
                                    text = entry.text,
                                    style = H4XTypography.bodyLight,
                                    color = palette.primary,
                                    textAlign = if (isUser) TextAlign.End else TextAlign.Start,
                                    modifier = Modifier.fillMaxWidth(0.92f)
                                )
                            }
                        }
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))
            } else if (glassTerminalOpen) {
                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    H4XOrb(
                        state = effectiveState,
                        audioLevel = effectiveAudio,
                        pulseEnabled = pulseEnabled,
                        size = 46.dp,
                        onClick = onOrbTap
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = statusText,
                            style = H4XTypography.statusMono.copy(fontWeight = FontWeight.Bold),
                            color = stateAccent,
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
                            Text(
                                text = latestCaption.text,
                                style = H4XTypography.captionMono,
                                color = palette.primary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(6.dp))

                AnimatedVisibility(
                    visible = glassTerminalOpen,
                    enter = fadeIn(tween(200)) + slideInVertically(tween(240)) { it / 6 },
                    exit = fadeOut(tween(160)) + slideOutVertically(tween(180)) { it / 6 },
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(bottom = 8.dp)
                ) {
                    TermuxFloatingSheet(
                        primaryColor = palette.primary,
                        secondaryColor = palette.secondary,
                        accentCyan = palette.accentCyan,
                        accentGreen = palette.success,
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
                                    return@TermuxFloatingSheet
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
                // === HERO VOICE STAGE (orb & waveform removed so face stays 100% clear) ===
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = onOrbTap
                        )
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier
                            .fillMaxWidth()
                            .align(Alignment.BottomCenter)
                            .padding(bottom = 44.dp)
                    ) {
                        Text(
                            text = statusText,
                            style = H4XTypography.titleLight.copy(fontSize = 24.sp),
                            color = if (!transientError.isNullOrBlank() || !hasApiKey) stateAccent else palette.primary,
                            textAlign = TextAlign.Center,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .combinedClickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null,
                                    onClick = onOrbTap,
                                    onLongClick = {
                                        debugVisible = !debugVisible
                                        if (!debugVisible) debugState = null
                                    }
                                )
                                .padding(horizontal = 12.dp, vertical = 4.dp)
                        )

                        val latestCaption = chatEntries.lastOrNull()
                        if (latestCaption != null) {
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = latestCaption.text,
                                style = H4XTypography.bodyLight,
                                color = palette.primary,
                                textAlign = TextAlign.Center,
                                maxLines = 4,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier
                                    .fillMaxWidth(0.92f)
                                    .clickable(
                                        interactionSource = remember { MutableInteractionSource() },
                                        indication = null
                                    ) { transcriptExpanded = true }
                                    .padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        } else if (!inSession) {
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = "Tap screen or say \"Hey Sara\"",
                                style = H4XTypography.captionMono,
                                color = palette.primary.copy(alpha = 0.90f),
                                textAlign = TextAlign.Center
                            )
                        }
                    }

                    // Bottom swipe-up Termux trigger (floating cursive text, NO pill/box)
                    val isCmdLive = !activeCommand.isNullOrBlank()
                    val dockAccent = if (isCmdLive) palette.success else palette.primary
                    Row(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(bottom = 12.dp)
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
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        H4XIcons.ChevronUp(color = dockAccent, size = 12.dp)
                        Text(
                            text = if (isCmdLive) "$ ${activeCommand!!.take(22)}" else "Swipe up for Termux",
                            style = H4XTypography.statusMono,
                            color = dockAccent
                        )
                    }
                }
            }

            // === DEBUG PANEL (transparent floating controls) ===
            if (debugVisible) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 8.dp),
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
                                text = stateOption.statusLabel().replaceFirstChar { it.uppercase() },
                                style = H4XTypography.statusMono.copy(
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal
                                ),
                                color = if (selected) palette.accentCyan else palette.primary.copy(alpha = 0.72f),
                                modifier = Modifier
                                    .clickable(
                                        interactionSource = remember { MutableInteractionSource() },
                                        indication = null
                                    ) {
                                        debugState = if (debugState == stateOption) null else stateOption
                                    }
                                    .padding(horizontal = 4.dp, vertical = 4.dp)
                            )
                        }
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Slider(
                            value = debugAudio,
                            onValueChange = { debugAudio = it },
                            colors = SliderDefaults.colors(
                                thumbColor = palette.accentCyan,
                                activeTrackColor = palette.accentCyan,
                                inactiveTrackColor = palette.divider
                            ),
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            text = if (pulseEnabled) "Pulse on" else "Pulse off",
                            style = H4XTypography.captionMono.copy(fontWeight = FontWeight.Bold),
                            color = palette.accentCyan,
                            modifier = Modifier
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null
                                ) { pulseEnabled = !pulseEnabled }
                                .padding(start = 10.dp, top = 4.dp, bottom = 4.dp)
                        )
                    }
                }
            }

            // === ACTION LOG (box-free floating list of recent actions, no secrets) ===
            if (actionLogOpen && !glassTerminalOpen) {
                val timeFmt = remember { java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.getDefault()) }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(140.dp)
                        .padding(vertical = 4.dp)
                ) {
                    Text(
                        text = "Action Log",
                        style = H4XTypography.captionMono.copy(fontWeight = FontWeight.Bold),
                        color = palette.accentCyan
                    )
                    LazyColumn(
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                    ) {
                        items(actionLog.reversed()) { entry ->
                            val ts = timeFmt.format(java.util.Date(entry.timestampMs))
                            Text(
                                text = "$ts · ${entry.tool} · ${entry.detail.ifBlank { if (entry.ok) "ok" else "failed" }}",
                                style = TextStyle(
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 11.sp,
                                    lineHeight = 15.sp,
                                    shadow = TextDropShadow
                                ),
                                color = if (entry.ok) palette.success else palette.danger,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }

            // === LIVE SESSION CONTROLS (floating icons + labels, NO dark dock box) ===
            if (inSession) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 12.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    FloatingCallControl(
                        label = if (micMuted) "Muted" else "Mic",
                        color = if (micMuted) palette.danger else palette.accentCyan,
                        onClick = onToggleMute
                    ) {
                        if (micMuted) {
                            H4XIcons.MicOff(color = palette.danger, size = 20.dp)
                        } else {
                            H4XIcons.Mic(color = palette.accentCyan, size = 20.dp)
                        }
                    }

                    FloatingCallControl(
                        label = if (visionEnabled) "Vision" else "No vis",
                        color = if (visionEnabled) palette.accentViolet else palette.primary,
                        onClick = onToggleVision
                    ) {
                        H4XIcons.Eye(
                            color = if (visionEnabled) palette.accentViolet else palette.primary.copy(alpha = 0.72f),
                            size = 20.dp
                        )
                    }

                    FloatingCallControl(
                        label = if (echoGuardEnabled) "Guard" else "Duplex",
                        color = if (echoGuardEnabled) palette.success else palette.primary,
                        onClick = onToggleEchoGuard
                    ) {
                        H4XIcons.Shield(
                            color = if (echoGuardEnabled) palette.success else palette.primary.copy(alpha = 0.72f),
                            size = 20.dp
                        )
                    }

                    FloatingCallControl(
                        label = "End",
                        color = palette.danger,
                        onClick = onEndSession
                    ) {
                        H4XIcons.PhoneEnd(color = palette.danger, size = 21.dp)
                    }
                }
            }

            // === GENERATED IMAGE PREVIEW (minimal, no heavy box) ===
            if (latestGenImage != null && !glassTerminalOpen) {
                val item = latestGenImage!!
                val bmp = remember(item.id) {
                    runCatching { BitmapFactory.decodeByteArray(item.bytes, 0, item.bytes.size)?.asImageBitmap() }.getOrNull()
                }
                if (bmp != null) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = item.prompt.take(30),
                                style = H4XTypography.statusMono,
                                color = palette.accentCyan,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                if (item.shareUri != null) {
                                    FloatingTextButton(
                                        label = "Share",
                                        color = palette.accentCyan,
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
                                FloatingTextButton(
                                    label = "Close",
                                    color = palette.danger,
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
                                .height(200.dp)
                                .clip(RoundedCornerShape(14.dp))
                        )
                        Text(
                            text = "Saved: ${item.savedLabel}",
                            style = H4XTypography.captionMono,
                            color = palette.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            // === CLEAN BOTTOM INPUT LINE (NO filled box, just floating cursive + subtle underline) ===
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Box(modifier = Modifier.weight(1f)) {
                        if (inputDraft.isEmpty()) {
                            Text(
                                text = "Ask Sara, /img, /qwen or link…",
                                style = H4XTypography.bodyLight,
                                color = palette.primary.copy(alpha = 0.85f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        BasicTextField(
                            value = inputDraft,
                            onValueChange = { inputDraft = it },
                            singleLine = true,
                            textStyle = H4XTypography.bodyLight.copy(color = palette.primary),
                            cursorBrush = SolidColor(palette.accentCyan),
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
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 6.dp)
                        )
                    }

                    if (inputDraft.isBlank()) {
                        FloatingTextButton(
                            label = "Qwen",
                            color = palette.accentViolet,
                            onClick = { inputDraft = "/qwen " }
                        )
                        FloatingTextButton(
                            label = "Img",
                            color = palette.accentMagenta,
                            onClick = { inputDraft = "/img " }
                        )
                        FloatingTextButton(
                            label = "Paste",
                            color = palette.accentCyan,
                            onClick = {
                                val clip = clipboard.getText()?.text?.trim().orEmpty()
                                if (clip.isNotEmpty()) inputDraft = clip
                            }
                        )
                    } else {
                        Box(
                            modifier = Modifier
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null
                                ) {
                                    val trimmed = inputDraft.trim()
                                    if (trimmed.isNotEmpty()) {
                                        inputDraft = ""
                                        onSendTextOrLink(trimmed)
                                    }
                                }
                                .padding(6.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            H4XIcons.Send(color = palette.accentCyan, size = 20.dp)
                        }
                    }
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(1.dp)
                        .background(
                            Brush.horizontalGradient(
                                listOf(
                                    Color.Transparent,
                                    palette.accentCyan.copy(alpha = 0.65f),
                                    palette.accentViolet.copy(alpha = 0.55f),
                                    Color.Transparent
                                )
                            )
                        )
                )
            }
        }
    }
}

@Composable
private fun FloatingTextButton(
    label: String,
    color: Color,
    onClick: () -> Unit
) {
    Text(
        text = label,
        style = H4XTypography.statusMono,
        color = color,
        maxLines = 1,
        softWrap = false,
        modifier = Modifier
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick
            )
            .padding(vertical = 4.dp)
    )
}

@Composable
private fun FloatingCallControl(
    label: String,
    color: Color,
    onClick: () -> Unit,
    icon: @Composable () -> Unit
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(3.dp),
        modifier = Modifier
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick
            )
            .padding(horizontal = 8.dp, vertical = 4.dp)
    ) {
        icon()
        Text(
            text = label,
            style = H4XTypography.captionMono,
            color = color
        )
    }
}

@Composable
private fun NeonVoiceWaveform(
    state: OrbState,
    audioLevel: Float,
    accentPrimary: Color,
    accentSecondary: Color,
    modifier: Modifier = Modifier
) {
    val currentState by rememberUpdatedState(state)
    val currentLevel by rememberUpdatedState(audioLevel.coerceIn(0f, 1f))
    var phase by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(Unit) {
        var last = 0L
        while (true) {
            withFrameNanos { ns ->
                if (last == 0L) {
                    last = ns
                    return@withFrameNanos
                }
                val dt = ((ns - last) / 1_000_000_000f).coerceIn(0f, 0.05f)
                last = ns
                val speed = when (currentState) {
                    OrbState.SPEAKING -> 7.2f
                    OrbState.LISTENING -> 5.0f
                    OrbState.THINKING -> 6.4f
                    OrbState.CONNECTING -> 4.2f
                    OrbState.STANDBY -> 1.9f
                }
                phase += dt * speed
            }
        }
    }

    Canvas(modifier = modifier) {
        val barCount = 17
        val mid = (barCount - 1) / 2f
        val gap = size.width / barCount
        val barWidth = (gap * 0.42f).coerceAtLeast(3f)
        val centerY = size.height / 2f

        for (i in 0 until barCount) {
            val distNorm = 1f - (abs(i - mid) / (mid + 0.5f))
            val wave = (sin(phase + i * 0.55f) * 0.5f + 0.5f)
            val activity = when (currentState) {
                OrbState.STANDBY -> 0.16f + wave * 0.14f
                OrbState.CONNECTING -> 0.25f + wave * 0.35f
                OrbState.THINKING -> 0.22f + wave * 0.58f
                OrbState.LISTENING -> 0.18f + (0.28f + currentLevel * 0.72f) * wave
                OrbState.SPEAKING -> 0.22f + (0.45f + currentLevel * 0.55f) * wave
            }
            val barH = (size.height * activity * (0.42f + 0.58f * distNorm)).coerceAtLeast(barWidth)
            val x = i * gap + (gap - barWidth) / 2f
            val blendColor = if (i % 2 == 0) accentPrimary else accentSecondary
            drawRoundRect(
                color = blendColor.copy(alpha = (0.48f + 0.52f * distNorm).coerceIn(0f, 1f)),
                topLeft = Offset(x, centerY - barH / 2f),
                size = Size(barWidth, barH),
                cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f)
            )
        }
    }
}

@Composable
private fun TermuxFloatingSheet(
    primaryColor: Color,
    secondaryColor: Color,
    accentCyan: Color,
    accentGreen: Color,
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
    val errColor = Color(0xFFFF6B81)
    val infoColor = accentCyan

    val monoStyle = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontSize = 12.5.sp,
        lineHeight = 18.sp,
        shadow = TextDropShadow
    )

    // Clean transparent Termux overlay — no heavy black slab blocking wallpaper.
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 4.dp, vertical = 4.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .pointerInput(Unit) {
                    var dragY = 0f
                    detectVerticalDragGestures(
                        onDragStart = { dragY = 0f },
                        onVerticalDrag = { _, dragAmount -> dragY += dragAmount },
                        onDragEnd = { if (dragY > 36f) onClose() }
                    )
                }
                .padding(bottom = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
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
                        text = if (busy) "Termux · running" else "Termux",
                        style = H4XTypography.statusMono.copy(fontWeight = FontWeight.Bold),
                        color = accentGreen
                    )
                    Text(
                        text = displayDir,
                        style = monoStyle.copy(fontSize = 11.sp),
                        color = accentCyan,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    FloatingTextButton(label = "Full", color = accentCyan, onClick = onOpenFullTermux)
                    FloatingTextButton(label = "Hide", color = primaryColor, onClick = onClose)
                }
            }
        }

        if (!bootstrapReady) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Termux packages not initialized yet.",
                    style = H4XTypography.captionMono,
                    color = Color(0xFFFFD166),
                    modifier = Modifier.weight(1f)
                )
                FloatingTextButton(label = "Setup", color = Color(0xFFFFD166), onClick = onOpenFullTermux)
            }
        }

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
                                withStyle(SpanStyle(color = accentCyan, fontWeight = FontWeight.Medium)) {
                                    append(entry.promptDir)
                                }
                                withStyle(SpanStyle(color = accentGreen, fontWeight = FontWeight.Bold)) {
                                    append(" $ ")
                                }
                                withStyle(SpanStyle(color = primaryColor)) {
                                    append(entry.text)
                                }
                            },
                            style = monoStyle
                        )
                    }
                    LiveLineKind.STDOUT -> Text(text = entry.text, style = monoStyle, color = primaryColor)
                    LiveLineKind.STDERR -> Text(text = entry.text, style = monoStyle, color = errColor)
                    LiveLineKind.INFO -> Text(text = entry.text, style = monoStyle, color = infoColor)
                }
            }
            if (liveTypingDraft.isNotEmpty()) {
                item(key = "live_typing_draft") {
                    Text(
                        text = buildAnnotatedString {
                            withStyle(SpanStyle(color = accentCyan, fontWeight = FontWeight.Medium)) {
                                append(displayDir)
                            }
                            withStyle(SpanStyle(color = accentGreen, fontWeight = FontWeight.Bold)) {
                                append(" $ ")
                            }
                            withStyle(SpanStyle(color = primaryColor, fontWeight = FontWeight.Medium)) {
                                append(liveTypingDraft)
                            }
                            withStyle(SpanStyle(color = accentGreen, fontWeight = FontWeight.Bold)) {
                                append("▌")
                            }
                        },
                        style = monoStyle
                    )
                }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                text = buildAnnotatedString {
                    withStyle(SpanStyle(color = accentCyan, fontWeight = FontWeight.Medium)) {
                        append(displayDir)
                    }
                    withStyle(SpanStyle(color = accentGreen, fontWeight = FontWeight.Bold)) {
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
                        color = if (ctrlActive) accentCyan else secondaryColor.copy(alpha = 0.85f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                BasicTextField(
                    value = cmdField,
                    onValueChange = onCmdFieldChange,
                    singleLine = true,
                    textStyle = monoStyle.copy(color = primaryColor),
                    cursorBrush = SolidColor(accentGreen),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(
                        onSend = { if (cmdField.text.isNotBlank()) onRunCommand(cmdField.text) }
                    ),
                    modifier = Modifier.fillMaxWidth()
                )
            }
            FloatingTextButton(label = "Paste", color = accentCyan, onClick = onPasteToTerminal)
            Text(
                text = if (busy) "..." else "↵",
                style = monoStyle.copy(fontSize = 15.sp, fontWeight = FontWeight.Bold),
                color = accentGreen,
                modifier = Modifier
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) { if (cmdField.text.isNotBlank()) onRunCommand(cmdField.text) }
                    .padding(horizontal = 4.dp, vertical = 2.dp)
            )
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(bottom = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            listOf("^C", "^L", "^D", "ls -la", "pwd", "cd ~", "whoami", "clear").forEach { quick ->
                val isCtrlBtn = quick.startsWith("^")
                Text(
                    text = quick,
                    style = monoStyle.copy(
                        fontSize = 11.5.sp,
                        fontWeight = if (isCtrlBtn) FontWeight.Bold else FontWeight.Medium
                    ),
                    color = if (isCtrlBtn) accentCyan else primaryColor,
                    modifier = Modifier
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) { if (isCtrlBtn) onExtraKey(quick) else onRunCommand(quick) }
                        .padding(vertical = 4.dp)
                )
            }
        }

        val row1 = listOf("ESC", "/", "-", "~", "HOME", "UP", "END")
        val row2 = listOf("TAB", "CTRL", "ALT", "|", "LEFT", "DOWN", "RIGHT")
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            listOf(row1, row2).forEach { keysRow ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(2.dp)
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
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null
                                ) { onExtraKey(key) }
                                .padding(vertical = 7.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = display,
                                style = monoStyle.copy(
                                    fontSize = 11.sp,
                                    fontWeight = if (active) FontWeight.Bold else FontWeight.Medium
                                ),
                                color = if (active) accentCyan else primaryColor,
                                maxLines = 1
                            )
                        }
                    }
                }
            }
        }
    }
}
