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
import androidx.compose.foundation.border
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
import androidx.compose.ui.graphics.drawscope.Stroke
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.sin

private fun formatTermuxDir(path: String): String = TermuxLiveBridge.formatDir(path)

/**
 * Cyberpunk / Jarvis Neon Dark live voice HUD with glowing Arc-Reactor Orb,
 * reactive waveform, glass transcript bubbles, floating pill call dock,
 * and a neon-bordered Termux Liquid Glass terminal sheet.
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

    val stateAccent = when {
        !transientError.isNullOrBlank() -> palette.danger
        effectiveState == OrbState.CONNECTING -> palette.warning
        effectiveState == OrbState.LISTENING && micMuted -> palette.secondary
        effectiveState == OrbState.LISTENING -> palette.success
        effectiveState == OrbState.THINKING -> palette.accentViolet
        effectiveState == OrbState.SPEAKING -> palette.accentMagenta
        !hasApiKey -> palette.warning
        else -> palette.accentCyan
    }

    val statusText = when {
        !transientError.isNullOrBlank() -> transientError
        debugState != null -> effectiveState.statusLabel()
        !hasApiKey -> "add api key in settings"
        inSession && micMuted && effectiveState == OrbState.LISTENING -> "mic muted"
        inSession && speakerVerdict == OwnerVoiceGuard.SpeakerVerdict.GUEST -> "guest locked"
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
        // Ambient Cyberpunk / Jarvis Nebula Backdrop
        if (palette.isDark) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val w = size.width
                val h = size.height

                // Top-left cyan glow
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            palette.accentCyan.copy(alpha = 0.13f),
                            Color.Transparent
                        ),
                        center = Offset(w * 0.12f, h * 0.08f),
                        radius = w * 0.78f
                    ),
                    radius = w * 0.78f,
                    center = Offset(w * 0.12f, h * 0.08f)
                )

                // Center state-reactive halo
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            stateAccent.copy(alpha = 0.09f),
                            Color.Transparent
                        ),
                        center = Offset(w * 0.50f, h * 0.44f),
                        radius = w * 0.72f
                    ),
                    radius = w * 0.72f,
                    center = Offset(w * 0.50f, h * 0.44f)
                )

                // Bottom-right violet glow
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            palette.accentViolet.copy(alpha = 0.12f),
                            Color.Transparent
                        ),
                        center = Offset(w * 0.90f, h * 0.88f),
                        radius = w * 0.72f
                    ),
                    radius = w * 0.72f,
                    center = Offset(w * 0.90f, h * 0.88f)
                )

                // Subtle HUD grid lines
                val step = 76.dp.toPx()
                val gridColor = palette.accentCyan.copy(alpha = 0.032f)
                var x = 0f
                while (x <= w) {
                    drawLine(gridColor, Offset(x, 0f), Offset(x, h), strokeWidth = 1f)
                    x += step
                }
                var y = 0f
                while (y <= h) {
                    drawLine(gridColor, Offset(0f, y), Offset(w, y), strokeWidth = 1f)
                    y += step
                }

                // Subtle corner reticles
                val m = 18.dp.toPx()
                val len = 18.dp.toPx()
                val retColor = palette.accentCyan.copy(alpha = 0.22f)
                drawLine(retColor, Offset(m, m), Offset(m + len, m), 2f)
                drawLine(retColor, Offset(m, m), Offset(m, m + len), 2f)
                drawLine(retColor, Offset(w - m, m), Offset(w - m - len, m), 2f)
                drawLine(retColor, Offset(w - m, m), Offset(w - m, m + len), 2f)
            }
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .padding(horizontal = 16.dp, vertical = 10.dp)
        ) {
            // === TOP GLASS HUD BAR ===
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Brand Pill + Chat/Clear
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(99.dp))
                            .background(palette.surface.copy(alpha = if (palette.isDark) 0.80f else 0.92f))
                            .border(1.dp, palette.accentCyan.copy(alpha = 0.35f), RoundedCornerShape(99.dp))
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
                            .padding(horizontal = 11.dp, vertical = 7.dp),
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
                            text = "H4X",
                            style = H4XTypography.statusMono.copy(
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 1.8.sp
                            ),
                            color = palette.primary,
                            maxLines = 1,
                            softWrap = false
                        )
                    }

                    if (!glassTerminalOpen && (inSession || chatEntries.isNotEmpty())) {
                        GlassIconPill(
                            active = transcriptExpanded,
                            accent = palette.accentCyan,
                            onClick = { transcriptExpanded = !transcriptExpanded }
                        ) {
                            H4XIcons.Chat(
                                color = if (transcriptExpanded) palette.accentCyan else palette.secondary,
                                size = 14.dp
                            )
                        }
                    }

                    if (!glassTerminalOpen && !inSession && chatEntries.isNotEmpty()) {
                        GlassIconPill(
                            active = false,
                            accent = palette.danger,
                            onClick = {
                                onClearChat()
                                transcriptExpanded = false
                            }
                        ) {
                            H4XIcons.Trash(color = palette.secondary, size = 14.dp)
                        }
                    }
                }

                // Right Controls (wrapped in horizontalScroll so nothing ever clips on narrow phones)
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val isPersonal = talkMode == "personal"
                    GlassChipPill(
                        label = if (isPersonal) "PRV" else "PUB",
                        active = isPersonal,
                        accent = palette.accentMagenta,
                        onClick = onToggleTalkMode
                    )

                    GlassChipPill(
                        label = voiceGenderLabel.uppercase(),
                        active = false,
                        accent = palette.accentViolet,
                        onClick = onToggleVoiceGender
                    )

                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(99.dp))
                            .background(
                                if (glassTerminalOpen) palette.accentCyan.copy(alpha = 0.22f)
                                else palette.surface.copy(alpha = if (palette.isDark) 0.80f else 0.92f)
                            )
                            .border(
                                1.dp,
                                if (glassTerminalOpen) palette.accentCyan else palette.cardBorder,
                                RoundedCornerShape(99.dp)
                            )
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
                            .padding(horizontal = 10.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        H4XIcons.Terminal(
                            color = if (glassTerminalOpen) palette.accentCyan else palette.success,
                            size = 13.dp
                        )
                        Text(
                            text = if (glassTerminalOpen) "ORB" else "SH",
                            style = H4XTypography.captionMono.copy(fontWeight = FontWeight.Bold),
                            color = if (glassTerminalOpen) palette.accentCyan else palette.primary,
                            maxLines = 1,
                            softWrap = false
                        )
                    }

                    GlassIconPill(
                        active = false,
                        accent = palette.accentCyan,
                        onClick = onOpenSettings
                    ) {
                        H4XIcons.Settings(color = palette.primary, size = 15.dp)
                    }
                }
            }

            // === MAIN STAGE ===
            if (transcriptExpanded && !glassTerminalOpen) {
                Spacer(modifier = Modifier.height(10.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .background(palette.surface.copy(alpha = 0.85f))
                        .border(1.dp, stateAccent.copy(alpha = 0.35f), RoundedCornerShape(18.dp))
                        .padding(horizontal = 12.dp, vertical = 8.dp),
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
                            text = statusText.uppercase(),
                            style = H4XTypography.statusMono.copy(fontWeight = FontWeight.Bold),
                            color = stateAccent,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = "${chatEntries.size} messages · tap orb to talk",
                            style = H4XTypography.captionMono,
                            color = palette.secondary
                        )
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                LazyColumn(
                    state = listState,
                    verticalArrangement = Arrangement.spacedBy(9.dp),
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                ) {
                    items(chatEntries, key = { it.id }) { entry ->
                        val isUser = entry.role == H4XController.ChatRole.USER
                        val isTool = entry.role == H4XController.ChatRole.TOOL
                        val bubbleAccent = when {
                            isUser -> palette.accentViolet
                            isTool -> palette.success
                            else -> palette.accentCyan
                        }
                        val roleLabel = when {
                            isUser -> "YOU"
                            isTool -> "TOOL"
                            else -> "H4X"
                        }
                        Box(
                            modifier = Modifier.fillMaxWidth(),
                            contentAlignment = if (isUser) Alignment.CenterEnd else Alignment.CenterStart
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth(if (isTool) 0.96f else 0.88f)
                                    .clip(
                                        RoundedCornerShape(
                                            topStart = 16.dp,
                                            topEnd = 16.dp,
                                            bottomStart = if (isUser) 16.dp else 4.dp,
                                            bottomEnd = if (isUser) 4.dp else 16.dp
                                        )
                                    )
                                    .background(
                                        if (isUser) palette.accentViolet.copy(alpha = if (palette.isDark) 0.18f else 0.11f)
                                        else if (isTool) palette.success.copy(alpha = 0.08f)
                                        else palette.surfaceElevated.copy(alpha = if (palette.isDark) 0.88f else 0.96f)
                                    )
                                    .border(
                                        1.dp,
                                        bubbleAccent.copy(alpha = 0.34f),
                                        RoundedCornerShape(
                                            topStart = 16.dp,
                                            topEnd = 16.dp,
                                            bottomStart = if (isUser) 16.dp else 4.dp,
                                            bottomEnd = if (isUser) 4.dp else 16.dp
                                        )
                                    )
                                    .padding(horizontal = 13.dp, vertical = 10.dp)
                            ) {
                                Text(
                                    text = roleLabel,
                                    style = H4XTypography.captionMono.copy(fontWeight = FontWeight.Bold),
                                    color = bubbleAccent
                                )
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = entry.text,
                                    style = if (isTool) {
                                        TextStyle(
                                            fontFamily = FontFamily.Monospace,
                                            fontSize = 12.sp,
                                            lineHeight = 17.sp
                                        )
                                    } else {
                                        H4XTypography.bodyLight
                                    },
                                    color = if (isTool) palette.secondary else palette.primary
                                )
                            }
                        }
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))
            } else if (glassTerminalOpen) {
                Spacer(modifier = Modifier.height(6.dp))
                // Compact docked AI header while Termux sheet is open
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(palette.surface.copy(alpha = 0.82f))
                        .border(1.dp, stateAccent.copy(alpha = 0.30f), RoundedCornerShape(16.dp))
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    H4XOrb(
                        state = effectiveState,
                        audioLevel = effectiveAudio,
                        pulseEnabled = pulseEnabled,
                        size = 48.dp,
                        onClick = onOrbTap
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = statusText.uppercase(),
                            style = H4XTypography.captionMono.copy(fontWeight = FontWeight.Bold),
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
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = latestCaption.text,
                                style = H4XTypography.bodyLight.copy(fontSize = 12.sp, lineHeight = 16.sp),
                                color = palette.secondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))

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
                // === HERO VOICE STAGE ===
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .align(Alignment.Center)
                    ) {
                        H4XOrb(
                            state = effectiveState,
                            audioLevel = effectiveAudio,
                            pulseEnabled = pulseEnabled,
                            size = if (inSession) 226.dp else 264.dp,
                            onClick = onOrbTap
                        )

                        Spacer(modifier = Modifier.height(14.dp))

                        // Glowing State Status Pill
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(99.dp))
                                .background(stateAccent.copy(alpha = if (palette.isDark) 0.14f else 0.10f))
                                .border(1.dp, stateAccent.copy(alpha = 0.45f), RoundedCornerShape(99.dp))
                                .combinedClickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null,
                                    onClick = onOrbTap,
                                    onLongClick = {
                                        debugVisible = !debugVisible
                                        if (!debugVisible) debugState = null
                                    }
                                )
                                .padding(horizontal = 14.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(7.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(stateAccent)
                            )
                            Text(
                                text = statusText.uppercase(),
                                style = H4XTypography.statusMono.copy(fontWeight = FontWeight.Bold),
                                color = if (!transientError.isNullOrBlank() || !hasApiKey) stateAccent else palette.primary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        Spacer(modifier = Modifier.height(14.dp))

                        // Live Reactive Equalizer Waveform
                        NeonVoiceWaveform(
                            state = effectiveState,
                            audioLevel = effectiveAudio,
                            accentPrimary = stateAccent,
                            accentSecondary = palette.accentViolet,
                            modifier = Modifier
                                .width(190.dp)
                                .height(26.dp)
                        )

                        val latestCaption = chatEntries.lastOrNull()
                        if (latestCaption != null) {
                            Spacer(modifier = Modifier.height(16.dp))
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth(0.94f)
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(palette.surface.copy(alpha = if (palette.isDark) 0.78f else 0.92f))
                                    .border(1.dp, palette.cardBorder.copy(alpha = 0.7f), RoundedCornerShape(16.dp))
                                    .clickable(
                                        interactionSource = remember { MutableInteractionSource() },
                                        indication = null
                                    ) { transcriptExpanded = true }
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .width(3.dp)
                                        .height(28.dp)
                                        .clip(RoundedCornerShape(99.dp))
                                        .background(stateAccent)
                                )
                                Text(
                                    text = latestCaption.text,
                                    style = H4XTypography.bodyLight.copy(fontSize = 13.5.sp, lineHeight = 18.sp),
                                    color = palette.primary.copy(alpha = 0.92f),
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                H4XIcons.ChevronRight(color = palette.secondary, size = 12.dp)
                            }
                        } else if (!inSession) {
                            Spacer(modifier = Modifier.height(10.dp))
                            Text(
                                text = "tap orb or say \"hey h4x\"",
                                style = H4XTypography.captionMono,
                                color = palette.secondary.copy(alpha = 0.78f),
                                textAlign = TextAlign.Center
                            )
                        }
                    }

                    // Bottom swipe-up Termux HUD dock pill
                    val isCmdLive = !activeCommand.isNullOrBlank()
                    val dockAccent = if (isCmdLive) palette.success else palette.accentCyan
                    Row(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(bottom = 10.dp)
                            .clip(RoundedCornerShape(99.dp))
                            .background(palette.surface.copy(alpha = if (palette.isDark) 0.85f else 0.95f))
                            .border(1.dp, dockAccent.copy(alpha = 0.38f), RoundedCornerShape(99.dp))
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
                        horizontalArrangement = Arrangement.spacedBy(7.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        H4XIcons.ChevronUp(color = dockAccent, size = 12.dp)
                        H4XIcons.Terminal(color = dockAccent, size = 13.dp)
                        Text(
                            text = if (isCmdLive) "$ ${activeCommand!!.take(22)}" else "TERMUX CONSOLE",
                            style = H4XTypography.captionMono.copy(
                                fontWeight = FontWeight.SemiBold,
                                letterSpacing = 1.4.sp
                            ),
                            color = if (isCmdLive) palette.success else palette.primary
                        )
                    }
                }
            }

            // === DEBUG PANEL ===
            if (debugVisible) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 8.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(palette.surface.copy(alpha = 0.92f))
                        .border(1.dp, palette.accentViolet.copy(alpha = 0.45f), RoundedCornerShape(16.dp))
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.horizontalScroll(rememberScrollState())
                    ) {
                        OrbState.entries.forEach { stateOption ->
                            val selected = effectiveState == stateOption
                            Text(
                                text = stateOption.statusLabel().uppercase(),
                                style = H4XTypography.captionMono.copy(fontWeight = FontWeight.Bold),
                                color = if (selected) palette.accentCyan else palette.secondary,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(99.dp))
                                    .background(if (selected) palette.accentCyan.copy(alpha = 0.16f) else Color.Transparent)
                                    .clickable(
                                        interactionSource = remember { MutableInteractionSource() },
                                        indication = null
                                    ) {
                                        debugState = if (debugState == stateOption) null else stateOption
                                    }
                                    .padding(horizontal = 8.dp, vertical = 4.dp)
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
                            text = if (pulseEnabled) "PULSE:ON" else "PULSE:OFF",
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

            // === LIVE SESSION CONTROL DOCK ===
            if (inSession) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 10.dp),
                    horizontalArrangement = Arrangement.Center
                ) {
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(99.dp))
                            .background(palette.surface.copy(alpha = 0.90f))
                            .border(1.dp, palette.cardBorder, RoundedCornerShape(99.dp))
                            .padding(horizontal = 10.dp, vertical = 7.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        CallDockButton(
                            active = !micMuted,
                            accent = if (micMuted) palette.danger else palette.accentCyan,
                            label = if (micMuted) "muted" else "mic",
                            onClick = onToggleMute
                        ) {
                            if (micMuted) {
                                H4XIcons.MicOff(color = palette.danger, size = 18.dp)
                            } else {
                                H4XIcons.Mic(color = palette.accentCyan, size = 18.dp)
                            }
                        }

                        CallDockButton(
                            active = visionEnabled,
                            accent = palette.accentViolet,
                            label = "vision",
                            onClick = onToggleVision
                        ) {
                            H4XIcons.Eye(
                                color = if (visionEnabled) palette.accentViolet else palette.secondary,
                                size = 18.dp
                            )
                        }

                        CallDockButton(
                            active = echoGuardEnabled,
                            accent = palette.success,
                            label = if (echoGuardEnabled) "guard" else "duplex",
                            onClick = onToggleEchoGuard
                        ) {
                            H4XIcons.Shield(
                                color = if (echoGuardEnabled) palette.success else palette.secondary,
                                size = 18.dp
                            )
                        }

                        // Glowing Coral End Call Button
                        Box(
                            modifier = Modifier
                                .size(44.dp)
                                .clip(CircleShape)
                                .background(palette.danger)
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null,
                                    onClick = onEndSession
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            H4XIcons.PhoneEnd(color = Color.White, size = 19.dp)
                        }
                    }
                }
            }

            // === GENERATED IMAGE PREVIEW CARD ===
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
                            .clip(RoundedCornerShape(18.dp))
                            .background(palette.surface.copy(alpha = 0.94f))
                            .border(1.dp, palette.accentViolet.copy(alpha = 0.50f), RoundedCornerShape(18.dp))
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "IMG · ${item.prompt.take(26)}",
                                style = H4XTypography.captionMono.copy(fontWeight = FontWeight.Bold),
                                color = palette.accentCyan,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (item.shareUri != null) {
                                    GlassChipPill(
                                        label = "SHARE",
                                        active = true,
                                        accent = palette.accentCyan,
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
                                GlassChipPill(
                                    label = "CLOSE",
                                    active = false,
                                    accent = palette.danger,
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
                                .height(210.dp)
                                .clip(RoundedCornerShape(12.dp))
                        )
                        Text(
                            text = "saved: ${item.savedLabel}",
                            style = H4XTypography.captionMono,
                            color = palette.secondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            // === BOTTOM NEON INPUT CAPSULE ===
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(22.dp))
                    .background(palette.surface.copy(alpha = if (palette.isDark) 0.90f else 0.96f))
                    .border(
                        1.dp,
                        Brush.horizontalGradient(
                            listOf(
                                palette.accentCyan.copy(alpha = 0.55f),
                                palette.accentViolet.copy(alpha = 0.45f)
                            )
                        ),
                        RoundedCornerShape(22.dp)
                    )
                    .padding(start = 14.dp, end = 7.dp, top = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(modifier = Modifier.weight(1f)) {
                    if (inputDraft.isEmpty()) {
                        Text(
                            text = "Ask H4X, /img, /qwen or link...",
                            style = H4XTypography.bodyLight.copy(fontSize = 14.sp),
                            color = palette.secondary.copy(alpha = 0.85f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    BasicTextField(
                        value = inputDraft,
                        onValueChange = { inputDraft = it },
                        singleLine = true,
                        textStyle = H4XTypography.bodyLight.copy(
                            color = palette.primary,
                            fontSize = 14.5.sp
                        ),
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
                            .padding(vertical = 8.dp)
                    )
                }

                if (inputDraft.isBlank()) {
                    InputQuickChip(
                        label = "QWEN",
                        accent = palette.accentViolet,
                        onClick = { inputDraft = "/qwen " }
                    )
                    InputQuickChip(
                        label = "IMG",
                        accent = palette.accentMagenta,
                        onClick = { inputDraft = "/img " }
                    )
                    InputQuickChip(
                        label = "PASTE",
                        accent = palette.accentCyan,
                        onClick = {
                            val clip = clipboard.getText()?.text?.trim().orEmpty()
                            if (clip.isNotEmpty()) inputDraft = clip
                        }
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(CircleShape)
                            .background(
                                Brush.linearGradient(
                                    listOf(palette.accentCyan, palette.accentViolet)
                                )
                            )
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null
                            ) {
                                val trimmed = inputDraft.trim()
                                if (trimmed.isNotEmpty()) {
                                    inputDraft = ""
                                    onSendTextOrLink(trimmed)
                                }
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        H4XIcons.Send(color = Color(0xFF030710), size = 16.dp)
                    }
                }
            }
        }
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
        val barWidth = (gap * 0.44f).coerceAtLeast(3f)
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
                color = blendColor.copy(alpha = (0.35f + 0.60f * distNorm).coerceIn(0f, 1f)),
                topLeft = Offset(x, centerY - barH / 2f),
                size = Size(barWidth, barH),
                cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f)
            )
        }
    }
}

@Composable
private fun GlassChipPill(
    label: String,
    active: Boolean,
    accent: Color,
    onClick: () -> Unit
) {
    val palette = LocalH4XPalette.current
    Text(
        text = label,
        style = H4XTypography.captionMono.copy(fontWeight = FontWeight.Bold),
        color = if (active) accent else palette.secondary,
        maxLines = 1,
        softWrap = false,
        modifier = Modifier
            .clip(RoundedCornerShape(99.dp))
            .background(
                if (active) accent.copy(alpha = 0.18f)
                else palette.surface.copy(alpha = if (palette.isDark) 0.80f else 0.92f)
            )
            .border(
                1.dp,
                if (active) accent.copy(alpha = 0.65f) else palette.cardBorder,
                RoundedCornerShape(99.dp)
            )
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick
            )
            .padding(horizontal = 9.dp, vertical = 7.dp)
    )
}

@Composable
private fun GlassIconPill(
    active: Boolean,
    accent: Color,
    onClick: () -> Unit,
    icon: @Composable () -> Unit
) {
    val palette = LocalH4XPalette.current
    Box(
        modifier = Modifier
            .size(32.dp)
            .clip(CircleShape)
            .background(
                if (active) accent.copy(alpha = 0.20f)
                else palette.surface.copy(alpha = if (palette.isDark) 0.80f else 0.92f)
            )
            .border(
                1.dp,
                if (active) accent.copy(alpha = 0.70f) else palette.cardBorder,
                CircleShape
            )
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        icon()
    }
}

@Composable
private fun InputQuickChip(
    label: String,
    accent: Color,
    onClick: () -> Unit
) {
    Text(
        text = label,
        style = H4XTypography.captionMono.copy(
            fontSize = 9.5.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.8.sp
        ),
        color = accent,
        maxLines = 1,
        modifier = Modifier
            .clip(RoundedCornerShape(99.dp))
            .background(accent.copy(alpha = 0.12f))
            .border(1.dp, accent.copy(alpha = 0.30f), RoundedCornerShape(99.dp))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick
            )
            .padding(horizontal = 9.dp, vertical = 7.dp)
    )
}

@Composable
private fun CallDockButton(
    active: Boolean,
    accent: Color,
    label: String,
    onClick: () -> Unit,
    icon: @Composable () -> Unit
) {
    Box(
        modifier = Modifier
            .size(44.dp)
            .clip(CircleShape)
            .background(if (active) accent.copy(alpha = 0.18f) else Color.Transparent)
            .border(1.dp, if (active) accent.copy(alpha = 0.65f) else accent.copy(alpha = 0.24f), CircleShape)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        icon()
    }
}

@Composable
private fun TermuxLiquidGlassSheet(
    isDark: Boolean,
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
    val sheetBrush = if (isDark) {
        Brush.verticalGradient(
            colors = listOf(Color(0xEE070E1A), Color(0xF5030710))
        )
    } else {
        Brush.verticalGradient(
            colors = listOf(Color(0xF0FFFFFF), Color(0xE8EAF2FB))
        )
    }

    val dirColor = accentCyan
    val dollarColor = accentGreen
    val termTextColor = if (isDark) Color(0xFFE2EEFA) else Color(0xFF0F172A)
    val errColor = Color(0xFFFF5C77)
    val infoColor = if (isDark) Color(0xFF7BE8FF) else Color(0xFF0E7490)
    val chipBg = if (isDark) Color(0xFF0F1C30) else Color(0x16000000)
    val keyBg = if (isDark) Color(0xFF101C31) else Color(0xFFE2E8F0)
    val keyActiveBg = if (isDark) Color(0xFF0E445A) else Color(0xFF0891B2)
    val keyActiveFg = if (isDark) Color(0xFF7FF3FF) else Color.White
    val handleColor = accentCyan.copy(alpha = 0.45f)

    val monoStyle = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontSize = 12.sp,
        lineHeight = 17.5.sp
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .clip(RoundedCornerShape(22.dp))
            .background(sheetBrush)
            .border(1.dp, accentCyan.copy(alpha = 0.42f), RoundedCornerShape(22.dp))
            .padding(horizontal = 12.dp, vertical = 8.dp)
    ) {
        // Drag handle + Cyberpunk Termux header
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
            Box(
                modifier = Modifier
                    .width(40.dp)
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
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Box(Modifier.size(7.dp).clip(CircleShape).background(Color(0xFFFF4D6D)))
                        Box(Modifier.size(7.dp).clip(CircleShape).background(Color(0xFFFFB020)))
                        Box(Modifier.size(7.dp).clip(CircleShape).background(accentGreen))
                    }
                    Text(
                        text = if (busy) "RUNNING" else "TERMUX",
                        style = monoStyle.copy(fontSize = 10.5.sp, fontWeight = FontWeight.Bold),
                        color = dollarColor
                    )
                    Text(
                        text = displayDir,
                        style = monoStyle.copy(fontSize = 10.5.sp),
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
                        text = "FULL",
                        style = monoStyle.copy(fontSize = 10.sp, fontWeight = FontWeight.Bold),
                        color = dirColor,
                        modifier = Modifier
                            .clip(RoundedCornerShape(99.dp))
                            .background(chipBg)
                            .border(1.dp, dirColor.copy(alpha = 0.35f), RoundedCornerShape(99.dp))
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = onOpenFullTermux
                            )
                            .padding(horizontal = 9.dp, vertical = 4.dp)
                    )
                    Text(
                        text = "HIDE",
                        style = monoStyle.copy(fontSize = 10.sp, fontWeight = FontWeight.Bold),
                        color = primaryColor,
                        modifier = Modifier
                            .clip(RoundedCornerShape(99.dp))
                            .background(chipBg)
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = onClose
                            )
                            .padding(horizontal = 9.dp, vertical = 4.dp)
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
                    .background(Color(0x28FFB020))
                    .border(1.dp, Color(0x55FFB020), RoundedCornerShape(10.dp))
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
                    text = "SETUP",
                    style = monoStyle.copy(fontSize = 10.5.sp, fontWeight = FontWeight.Bold),
                    color = Color(0xFF070B12),
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color(0xFFFFB020))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = onOpenFullTermux
                        )
                        .padding(horizontal = 9.dp, vertical = 4.dp)
                )
            }
        }

        // Scrollback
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

        // Live prompt
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(if (isDark) Color(0xFF0C1627) else Color(0x14000000))
                .border(1.dp, accentCyan.copy(alpha = 0.25f), RoundedCornerShape(12.dp))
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
                        onSend = { if (cmdField.text.isNotBlank()) onRunCommand(cmdField.text) }
                    ),
                    modifier = Modifier.fillMaxWidth()
                )
            }
            Text(
                text = "PASTE",
                style = monoStyle.copy(fontSize = 10.sp, fontWeight = FontWeight.Bold),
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
                style = monoStyle.copy(fontSize = 14.sp, fontWeight = FontWeight.Bold),
                color = dollarColor,
                modifier = Modifier
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) { if (cmdField.text.isNotBlank()) onRunCommand(cmdField.text) }
                    .padding(horizontal = 5.dp, vertical = 2.dp)
            )
        }

        Spacer(modifier = Modifier.height(6.dp))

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
                    style = monoStyle.copy(fontSize = 10.5.sp, fontWeight = if (isCtrlBtn) FontWeight.Bold else FontWeight.Normal),
                    color = if (isCtrlBtn) keyActiveFg else termTextColor,
                    modifier = Modifier
                        .clip(RoundedCornerShape(7.dp))
                        .background(if (isCtrlBtn) keyActiveBg else chipBg)
                        .border(1.dp, if (isCtrlBtn) accentCyan.copy(alpha = 0.4f) else Color.Transparent, RoundedCornerShape(7.dp))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) { if (isCtrlBtn) onExtraKey(quick) else onRunCommand(quick) }
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                )
            }
        }

        val row1 = listOf("ESC", "/", "-", "~", "HOME", "UP", "END")
        val row2 = listOf("TAB", "CTRL", "ALT", "|", "LEFT", "DOWN", "RIGHT")
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            listOf(row1, row2).forEach { keysRow ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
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
                                .clip(RoundedCornerShape(7.dp))
                                .background(if (active) keyActiveBg else keyBg)
                                .border(
                                    1.dp,
                                    if (active) accentCyan.copy(alpha = 0.65f) else Color.Transparent,
                                    RoundedCornerShape(7.dp)
                                )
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
                                    fontSize = 10.sp,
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
