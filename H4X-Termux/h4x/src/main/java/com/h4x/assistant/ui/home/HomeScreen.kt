package com.h4x.assistant.ui.home

import android.content.Intent
import android.graphics.BitmapFactory
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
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
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
import com.h4x.assistant.data.PluginStudioBridge
import com.h4x.assistant.service.H4XController
import com.h4x.assistant.tools.ImageGenerator
import com.h4x.assistant.tools.TermuxBridge
import com.h4x.assistant.tools.TermuxLiveBridge
import com.h4x.assistant.tools.TermuxLiveBridge.LiveLineKind
import com.h4x.assistant.tools.TermuxLiveBridge.LiveTerminalLine
import com.h4x.assistant.ui.orb.OrbState
import com.h4x.assistant.ui.settings.PluginsScreen
import com.h4x.assistant.ui.theme.H4XIcons
import com.h4x.assistant.ui.theme.H4XTypography
import com.h4x.assistant.ui.theme.LocalH4XPalette
import com.h4x.assistant.ui.theme.TextDropShadow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private fun formatTermuxDir(path: String): String = TermuxLiveBridge.formatDir(path)

/**
 * Gemini-style borderless liquid-glass Sara UI floating directly over the live wallpaper:
 * - Clean minimal home: 2-line menu, model dropdown, temp chat icon, avatar, sparkle greeting, 3 suggestions.
 * - Floating pill composer with Chat | Task toggle, + menu, input, mic, blue Live waveform / Send arrow.
 * - Slide-out translucent drawer: New chat, Library, Images, Scheduled, Plugins & Skills, Videos, Termux, Recent history.
 * - Rotating 4-sided glowing Live Diamond overlay when voice session is active.
 * - Zero heavy opaque boxes or harsh borders — live wallpaper shines cleanly everywhere.
 * - Respects global Normal / Cursive font toggle automatically via H4XTypography.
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
    userName: String = "Sagar",
    licenseLabel: String = "PRO",
    apiSummary: String = "not set",
    engineMode: String = "hybrid",
    useCursiveFont: Boolean = false,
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
    onSelectEngineMode: (String) -> Unit = {},
    onToggleFontStyle: () -> Unit = {},
    onSendTextOrLink: (String) -> Unit,
    onClearChat: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenApiKeys: () -> Unit = {},
    onOpenPhoneControl: () -> Unit = {}
) {
    val palette = LocalH4XPalette.current
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val termuxBridge = remember { TermuxBridge(context.applicationContext) }

    var activeView by remember { mutableStateOf(SaraView.HOME) }
    var drawerOpen by remember { mutableStateOf(false) }
    var modelSheetOpen by remember { mutableStateOf(false) }
    var plusSheetOpen by remember { mutableStateOf(false) }
    var accountModalOpen by remember { mutableStateOf(false) }
    var liveOverlayDismissed by remember { mutableStateOf(false) }
    var composerMode by remember { mutableStateOf("chat") } // "chat" | "task"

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
    val currentWorkdir by TermuxLiveBridge.currentWorkdir.collectAsState()
    val openSeq by TermuxLiveBridge.openTerminalSeq.collectAsState()
    var seenOpenSeq by remember { mutableIntStateOf(openSeq) }
    val openPluginsSeq by PluginStudioBridge.openPluginsSeq.collectAsState()
    var seenPluginsSeq by remember { mutableIntStateOf(openPluginsSeq) }
    val latestGenImage by ImageGenerator.latestImage.collectAsState()

    val cmdHistory = remember { mutableStateListOf<String>() }
    var historyCursor by remember { mutableIntStateOf(-1) }

    // Automatically open Live Diamond Overlay when a voice session starts
    LaunchedEffect(inSession) {
        if (inSession) {
            liveOverlayDismissed = false
        }
    }

    LaunchedEffect(openSeq) {
        if (openSeq > seenOpenSeq) {
            seenOpenSeq = openSeq
            glassTerminalOpen = true
            activeView = SaraView.HOME
        }
    }

    LaunchedEffect(openPluginsSeq) {
        if (openPluginsSeq > seenPluginsSeq) {
            seenPluginsSeq = openPluginsSeq
            activeView = SaraView.PLUGINS
            glassTerminalOpen = false
        }
    }

    LaunchedEffect(glassTerminalOpen) {
        if (glassTerminalOpen) {
            bootstrapReady = termuxBridge.diagnoseStatus().bootstrapReady
        }
    }

    val modelLabel = when (engineMode) {
        "qwen_offline" -> "Qwen"
        "gemini" -> "Gemini"
        else -> "Hybrid"
    }

    val statusText = when {
        !transientError.isNullOrBlank() -> transientError
        !hasApiKey -> "Add API key"
        inSession && micMuted && orbState == OrbState.LISTENING -> "Muted"
        inSession && speakerVerdict == OwnerVoiceGuard.SpeakerVerdict.GUEST -> "Guest locked"
        inSession && speakerVerdict == OwnerVoiceGuard.SpeakerVerdict.OWNER && orbState == OrbState.LISTENING -> "Listening · Owner"
        else -> orbState.statusLabel()
    }.replaceFirstChar { it.uppercase() }

    val listState = rememberLazyListState()
    LaunchedEffect(chatEntries.size, chatEntries.lastOrNull()?.text, activeView) {
        if (activeView == SaraView.HOME && chatEntries.isNotEmpty()) {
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
        glassField = TextFieldValue(updated, TextRange(start + snippet.length))
    }

    fun handleCtrlShortcut(ch: Char): Boolean {
        return when (ch.lowercaseChar()) {
            'c' -> { cancelRunningCommand(); true }
            'l' -> { TermuxLiveBridge.clearLines(); ctrlActive = false; true }
            'd' -> { ctrlActive = false; glassTerminalOpen = false; true }
            'u' -> { glassField = TextFieldValue(""); ctrlActive = false; true }
            'a' -> { glassField = glassField.copy(selection = TextRange(0)); ctrlActive = false; true }
            'e' -> { glassField = glassField.copy(selection = TextRange(glassField.text.length)); ctrlActive = false; true }
            else -> { ctrlActive = false; false }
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
                        .lines().map { it.trim() }.filter { it.isNotEmpty() }
                } else emptyList()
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
        if (cmd.equals("clear", ignoreCase = true)) { TermuxLiveBridge.clearLines(); return }
        if (cmd.equals("exit", ignoreCase = true)) { glassTerminalOpen = false; return }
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
            if (res.get("ok")?.asBoolean != true) {
                val msg = res.get("hint")?.asString.orEmpty().ifBlank {
                    res.get("error")?.asString.orEmpty().ifBlank { "command failed" }
                }
                appendGlassLog(LiveLineKind.STDERR, msg)
            }
            activeCmdJob = null
        }
    }

    fun sendCurrentDraft() {
        val trimmed = inputDraft.trim()
        if (trimmed.isEmpty()) return
        inputDraft = ""
        activeView = SaraView.HOME
        glassTerminalOpen = false
        onSendTextOrLink(trimmed)
    }

    fun openPluginsView(pluginId: String? = null) {
        if (!pluginId.isNullOrBlank()) {
            PluginStudioBridge.selectPlugin(pluginId)
            PluginStudioBridge.setTab(PluginStudioBridge.StudioTab.CHAT)
        }
        glassTerminalOpen = false
        activeView = SaraView.PLUGINS
    }

    // ==================== ROOT STACK ====================
    Box(modifier = Modifier.fillMaxSize()) {
        // Subtle blue ambient bottom glow (matches HTML clone, stays translucent over live wallpaper)
        GeminiAmbientGlow()

        if (activeView == SaraView.PLUGINS) {
            // Full integrated Plugins & Video Studio RIGHT INSIDE Sara (no separate 3rd app!)
            PluginsScreen(
                standaloneMode = false,
                saraActive = inSession,
                saraStatusText = if (inSession) statusText else "Ready",
                latestSaraCaption = chatEntries.lastOrNull()?.text?.take(90).orEmpty(),
                onToggleSaraVoice = {
                    liveOverlayDismissed = false
                    onOrbTap()
                },
                onSendToSara = { prompt ->
                    activeView = SaraView.HOME
                    onSendTextOrLink(prompt)
                },
                onOpenSaraApp = { activeView = SaraView.HOME },
                onOpenTermuxApp = { termuxBridge.openTermuxActivity() },
                onBack = { activeView = SaraView.HOME }
            )
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .safeDrawingPadding()
                    .imePadding()
            ) {
                // === TOP BAR (Exact HTML Clone: 2-line menu, Sara Model ▾, temp chat icon, avatar) ===
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(38.dp)
                                .clip(CircleShape)
                                .clickable { drawerOpen = true }
                        ) {
                            GeminiHamburgerIcon(color = Color(0xFFF0F2F6), size = 20.dp)
                        }

                        if (activeView == SaraView.HOME && !glassTerminalOpen) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(12.dp))
                                    .clickable { modelSheetOpen = true }
                                    .padding(horizontal = 6.dp, vertical = 4.dp)
                            ) {
                                Text(
                                    text = "Sara",
                                    style = H4XTypography.titleLight.copy(fontSize = 19.sp),
                                    color = Color.White,
                                    maxLines = 1
                                )
                                Text(
                                    text = modelLabel,
                                    style = H4XTypography.bodyLight.copy(fontSize = 17.sp),
                                    color = Color(0xFFC5CCD8),
                                    maxLines = 1
                                )
                                GeminiCaretDownIcon(color = Color(0xFFC5CCD8), size = 12.dp)
                            }
                        } else {
                            Text(
                                text = when {
                                    glassTerminalOpen -> "Termux"
                                    activeView == SaraView.LIBRARY -> "Library"
                                    activeView == SaraView.IMAGES -> "Images"
                                    activeView == SaraView.VIDEOS -> "Videos"
                                    activeView == SaraView.SCHEDULED -> "Scheduled"
                                    else -> "Sara"
                                },
                                style = H4XTypography.titleLight.copy(fontSize = 19.sp),
                                color = Color.White
                            )
                        }
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (phoneTaskRunning) {
                            Text(
                                text = "Stop",
                                style = H4XTypography.captionMono.copy(fontWeight = FontWeight.Bold),
                                color = palette.danger,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(99.dp))
                                    .background(palette.danger.copy(alpha = 0.2f))
                                    .clickable(onClick = onStopTask)
                                    .padding(horizontal = 10.dp, vertical = 5.dp)
                            )
                        }
                        if (gamingModeRunning) {
                            Text(
                                text = "Coach",
                                style = H4XTypography.captionMono.copy(fontWeight = FontWeight.Bold),
                                color = palette.success,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(99.dp))
                                    .background(palette.success.copy(alpha = 0.18f))
                                    .clickable(onClick = onToggleGamingMode)
                                    .padding(horizontal = 10.dp, vertical = 5.dp)
                            )
                        }

                        // New / Temp Chat Icon
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(38.dp)
                                .clip(CircleShape)
                                .clickable {
                                    if (glassTerminalOpen) {
                                        glassTerminalOpen = false
                                    } else {
                                        onClearChat()
                                        activeView = SaraView.HOME
                                    }
                                }
                        ) {
                            GeminiTempChatIcon(color = Color(0xFFF0F2F6), size = 21.dp)
                        }

                        // Circular Initial Avatar (S)
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(33.dp)
                                .clip(CircleShape)
                                .background(Color(0xFFB554D6))
                                .clickable { accountModalOpen = true }
                        ) {
                            Text(
                                text = userName.firstOrNull()?.uppercase() ?: "S",
                                style = H4XTypography.statusMono.copy(fontWeight = FontWeight.Bold),
                                color = Color.White
                            )
                        }
                    }
                }

                // === TRANSIENT ERROR / NO-API BANNER (borderless floating pill) ===
                if (!transientError.isNullOrBlank() || !hasApiKey) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 2.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(Color.Black.copy(alpha = 0.34f))
                            .clickable { if (!hasApiKey) onOpenApiKeys() }
                            .padding(horizontal = 12.dp, vertical = 7.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = if (!hasApiKey) "No active API key — tap to add or turn ON" else transientError!!,
                            style = H4XTypography.captionMono,
                            color = if (!hasApiKey) palette.warning else palette.danger,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                // === MAIN STAGE ===
                when {
                    glassTerminalOpen -> {
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp)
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
                                        if (added != null && handleCtrlShortcut(added)) return@TermuxFloatingSheet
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
                                        "ESC" -> { ctrlActive = false; altActive = false; glassField = TextFieldValue("") }
                                        "TAB" -> autocompleteTab()
                                        "CTRL" -> ctrlActive = !ctrlActive
                                        "ALT" -> altActive = !altActive
                                        "^C" -> cancelRunningCommand()
                                        "^L" -> { TermuxLiveBridge.clearLines(); ctrlActive = false }
                                        "^D" -> { ctrlActive = false; glassTerminalOpen = false }
                                        "HOME" -> glassField = glassField.copy(selection = TextRange(0))
                                        "END" -> glassField = glassField.copy(selection = TextRange(glassField.text.length))
                                        "LEFT" -> glassField = glassField.copy(selection = TextRange((glassField.selection.start - 1).coerceAtLeast(0)))
                                        "RIGHT" -> glassField = glassField.copy(selection = TextRange((glassField.selection.start + 1).coerceAtMost(glassField.text.length)))
                                        "UP" -> if (cmdHistory.isNotEmpty()) {
                                            val nextIdx = if (historyCursor == -1) cmdHistory.lastIndex else (historyCursor - 1).coerceAtLeast(0)
                                            historyCursor = nextIdx
                                            val h = cmdHistory[nextIdx]
                                            glassField = TextFieldValue(h, TextRange(h.length))
                                        }
                                        "DOWN" -> if (cmdHistory.isNotEmpty() && historyCursor != -1) {
                                            if (historyCursor >= cmdHistory.lastIndex) {
                                                historyCursor = -1; glassField = TextFieldValue("")
                                            } else {
                                                historyCursor++
                                                val h = cmdHistory[historyCursor]
                                                glassField = TextFieldValue(h, TextRange(h.length))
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
                    }

                    activeView == SaraView.LIBRARY -> GeminiLibraryView(
                        latestGenImage = latestGenImage,
                        onOpenPrompt = { p -> activeView = SaraView.HOME; onSendTextOrLink(p) },
                        onOpenPlugins = { openPluginsView(null) },
                        modifier = Modifier.weight(1f)
                    )

                    activeView == SaraView.IMAGES -> GeminiImagesView(
                        onGeneratePrompt = { p -> activeView = SaraView.HOME; onSendTextOrLink(p) },
                        modifier = Modifier.weight(1f)
                    )

                    activeView == SaraView.VIDEOS -> GeminiVideosView(
                        onOpenPluginsStudio = { pid -> openPluginsView(pid) },
                        onRunVideoPrompt = { p -> activeView = SaraView.HOME; onSendTextOrLink("Video edit request: $p") },
                        modifier = Modifier.weight(1f)
                    )

                    activeView == SaraView.SCHEDULED -> GeminiScheduledView(
                        onRunTask = { p -> activeView = SaraView.HOME; onSendTextOrLink(p) },
                        modifier = Modifier.weight(1f)
                    )

                    else -> {
                        // === HOME (CHAT) — Exact HTML Clone Layout, Borderless Liquid Glass ===
                        if (chatEntries.isEmpty()) {
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxWidth()
                                    .padding(horizontal = 22.dp),
                                verticalArrangement = Arrangement.SpaceBetween
                            ) {
                                // Center colorful sparkle + "Ready when you are"
                                Column(
                                    modifier = Modifier
                                        .weight(1f)
                                        .fillMaxWidth()
                                        .clickable(
                                            interactionSource = remember { MutableInteractionSource() },
                                            indication = null
                                        ) {
                                            liveOverlayDismissed = false
                                            onOrbTap()
                                        },
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.Center
                                ) {
                                    GeminiSparkle(size = 42.dp)
                                    Spacer(modifier = Modifier.height(16.dp))
                                    Text(
                                        text = "Ready when you are",
                                        style = H4XTypography.titleLight.copy(fontSize = 27.sp),
                                        color = Color.White,
                                        textAlign = TextAlign.Center
                                    )
                                }

                                // 3 Clean Single-Line Text Suggestions (no 4-box grid!)
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(bottom = 14.dp),
                                    verticalArrangement = Arrangement.spacedBy(16.dp)
                                ) {
                                    SuggestionRow(
                                        label = "Open Plugins & Video Studio",
                                        icon = { H4XIcons.Cpu(Color(0xFFE3E3E3), 18.dp) },
                                        onClick = { openPluginsView(null) }
                                    )
                                    SuggestionRow(
                                        label = "Open Termux quick terminal",
                                        icon = { H4XIcons.Terminal(Color(0xFF4DFFB8), 18.dp) },
                                        onClick = { glassTerminalOpen = true }
                                    )
                                    SuggestionRow(
                                        label = "Create an AI cyberpunk image",
                                        icon = { H4XIcons.Spark(Color(0xFFA8C7FA), 18.dp) },
                                        onClick = { onSendTextOrLink("/img futuristic glowing neon city portrait") }
                                    )
                                }
                            }
                        } else {
                            // Chat Thread (matches HTML Clone: right soft pill user bubble, left sparkle AI response)
                            LazyColumn(
                                state = listState,
                                verticalArrangement = Arrangement.spacedBy(14.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 6.dp)
                            ) {
                                items(chatEntries, key = { it.id }) { entry ->
                                    val isUser = entry.role == H4XController.ChatRole.USER
                                    val isTool = entry.role == H4XController.ChatRole.TOOL
                                    if (isUser) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.End
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .widthIn(max = 290.dp)
                                                    .clip(
                                                        RoundedCornerShape(
                                                            topStart = 22.dp,
                                                            topEnd = 6.dp,
                                                            bottomStart = 22.dp,
                                                            bottomEnd = 22.dp
                                                        )
                                                    )
                                                    .background(Color(0x66242736))
                                                    .padding(horizontal = 15.dp, vertical = 10.dp)
                                            ) {
                                                Text(
                                                    text = entry.text,
                                                    style = H4XTypography.bodyLight,
                                                    color = Color.White
                                                )
                                            }
                                        }
                                    } else {
                                        val isErrorMsg = entry.text.startsWith("[error]", ignoreCase = true)
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .then(
                                                    if (isErrorMsg) {
                                                        Modifier
                                                            .clip(RoundedCornerShape(16.dp))
                                                            .background(Color.Black.copy(alpha = 0.38f))
                                                            .padding(horizontal = 10.dp, vertical = 8.dp)
                                                    } else Modifier
                                                )
                                                .clickable(
                                                    interactionSource = remember { MutableInteractionSource() },
                                                    indication = null
                                                ) { onOrbTap() },
                                            verticalAlignment = Alignment.Top,
                                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                                        ) {
                                            GeminiSparkle(
                                                size = 20.dp,
                                                monochrome = when {
                                                    isErrorMsg -> palette.danger
                                                    isTool -> palette.success
                                                    else -> Color(0xFF6BA5FF)
                                                },
                                                modifier = Modifier.padding(top = 3.dp)
                                            )
                                            if (entry.text.contains("```")) {
                                                com.h4x.assistant.ui.components.RichCodeText(
                                                    text = entry.text,
                                                    textStyle = H4XTypography.bodyLight,
                                                    textColor = Color(0xFFF5F8FF),
                                                    textAlign = TextAlign.Start,
                                                    previewTitle = "Sara Preview",
                                                    modifier = Modifier.weight(1f)
                                                )
                                            } else {
                                                Text(
                                                    text = entry.text,
                                                    style = H4XTypography.bodyLight,
                                                    color = if (isErrorMsg) Color(0xFFFFC5CE) else Color(0xFFF5F8FF),
                                                    modifier = Modifier.weight(1f)
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        // Compact Generated Image Preview right above composer
                        if (latestGenImage != null) {
                            val item = latestGenImage!!
                            val bmp = remember(item.id) {
                                runCatching { BitmapFactory.decodeByteArray(item.bytes, 0, item.bytes.size)?.asImageBitmap() }.getOrNull()
                            }
                            if (bmp != null) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 16.dp, vertical = 6.dp)
                                        .clip(RoundedCornerShape(18.dp))
                                        .background(GlassCardFill)
                                        .padding(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = item.prompt.take(30),
                                            style = H4XTypography.captionMono,
                                            color = palette.accentCyan,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f)
                                        )
                                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                            if (item.shareUri != null) {
                                                Text(
                                                    text = "Share",
                                                    style = H4XTypography.captionMono.copy(fontWeight = FontWeight.Bold),
                                                    color = palette.accentCyan,
                                                    modifier = Modifier.clickable {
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
                                            Text(
                                                text = "Close",
                                                style = H4XTypography.captionMono.copy(fontWeight = FontWeight.Bold),
                                                color = palette.danger,
                                                modifier = Modifier.clickable { ImageGenerator.dismissLatest() }
                                            )
                                        }
                                    }
                                    Image(
                                        bitmap = bmp,
                                        contentDescription = item.prompt,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(170.dp)
                                            .clip(RoundedCornerShape(14.dp))
                                    )
                                }
                            }
                        }

                        // Action Log mini toggle (only when actions exist)
                        if (actionLogOpen && actionLog.isNotEmpty()) {
                            val timeFmt = remember { java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.getDefault()) }
                            LazyColumn(
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(100.dp)
                                    .padding(horizontal = 16.dp, vertical = 4.dp)
                            ) {
                                items(actionLog.reversed()) { entry ->
                                    val ts = timeFmt.format(java.util.Date(entry.timestampMs))
                                    Text(
                                        text = "$ts · ${entry.tool} · ${entry.detail.ifBlank { if (entry.ok) "ok" else "failed" }}",
                                        style = TextStyle(
                                            fontFamily = FontFamily.Monospace,
                                            fontSize = 11.sp,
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
                }

                // === INLINE LIVE VOICE BAR (original tap-to-talk feel — NO blocking full-screen overlay!) ===
                if (inSession && !glassTerminalOpen && activeView != SaraView.VIDEOS) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 2.dp)
                            .clip(RoundedCornerShape(99.dp))
                            .background(Color(0x5E121626))
                            .padding(horizontal = 14.dp, vertical = 7.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier
                                .weight(1f)
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null,
                                    onClick = onToggleMute
                                )
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(8.dp)
                                    .clip(CircleShape)
                                    .background(
                                        when {
                                            micMuted -> palette.danger
                                            orbState == OrbState.SPEAKING -> palette.accentMagenta
                                            orbState == OrbState.THINKING -> palette.accentViolet
                                            else -> palette.success
                                        }
                                    )
                            )
                            Text(
                                text = if (micMuted) "Muted · tap to speak" else statusText,
                                style = H4XTypography.captionMono.copy(fontWeight = FontWeight.Bold),
                                color = Color.White,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Text(
                                text = if (visionEnabled) "Vis" else "NoVis",
                                style = H4XTypography.captionMono.copy(fontWeight = FontWeight.SemiBold),
                                color = if (visionEnabled) palette.accentViolet else Color(0xFFC5CCD8),
                                modifier = Modifier.clickable(onClick = onToggleVision)
                            )
                            Text(
                                text = if (echoGuardEnabled) "Guard" else "Duplex",
                                style = H4XTypography.captionMono.copy(fontWeight = FontWeight.SemiBold),
                                color = if (echoGuardEnabled) palette.success else Color(0xFFC5CCD8),
                                modifier = Modifier.clickable(onClick = onToggleEchoGuard)
                            )
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .size(28.dp)
                                    .clip(CircleShape)
                                    .background(if (micMuted) Color(0x66FF5C77) else Color.White.copy(alpha = 0.14f))
                                    .clickable(onClick = onToggleMute)
                            ) {
                                if (micMuted) H4XIcons.MicOff(Color(0xFFFF8AA0), 15.dp)
                                else H4XIcons.Mic(Color.White, 15.dp)
                            }
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .size(28.dp)
                                    .clip(CircleShape)
                                    .background(Color(0xD9EA4335))
                                    .clickable(onClick = onEndSession)
                            ) {
                                GeminiCloseIcon(Color.White, 14.dp)
                            }
                        }
                    }
                }

                // === BOTTOM COMPOSER (Exact HTML Clone: Chat | Task pill + floating glass pill bar) ===
                if (!glassTerminalOpen && activeView != SaraView.VIDEOS) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (activeView == SaraView.HOME) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                ModeTogglePill("Chat", selected = composerMode == "chat") { composerMode = "chat" }
                                ModeTogglePill("Task", selected = composerMode == "task") { composerMode = "task" }
                                ModeTogglePill("Plugins", selected = false) { openPluginsView(null) }
                            }
                        }

                        // Floating Translucent Liquid-Glass Input Pill
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(30.dp))
                                .background(GlassPillFill)
                                .padding(start = 8.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .size(38.dp)
                                    .clip(CircleShape)
                                    .clickable { plusSheetOpen = true }
                            ) {
                                GeminiPlusIcon(color = Color(0xFFE3E3E3), size = 21.dp)
                            }

                            Box(modifier = Modifier.weight(1f)) {
                                if (inputDraft.isEmpty()) {
                                    Text(
                                        text = when {
                                            activeView == SaraView.SCHEDULED -> "Describe a task"
                                            composerMode == "task" -> "Describe a task"
                                            else -> "Ask Sara"
                                        },
                                        style = H4XTypography.bodyLight.copy(fontSize = 15.5.sp),
                                        color = Color(0xFFC2C8D4),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                BasicTextField(
                                    value = inputDraft,
                                    onValueChange = { inputDraft = it },
                                    singleLine = true,
                                    textStyle = H4XTypography.bodyLight.copy(fontSize = 15.5.sp, color = Color.White),
                                    cursorBrush = SolidColor(Color(0xFFA8C7FA)),
                                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                                    keyboardActions = KeyboardActions(onSend = { sendCurrentDraft() }),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 6.dp)
                                )
                            }

                            if (inputDraft.isBlank()) {
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier
                                        .size(38.dp)
                                        .clip(CircleShape)
                                        .clickable {
                                            liveOverlayDismissed = false
                                            onOrbTap()
                                        }
                                ) {
                                    H4XIcons.Mic(color = Color(0xFFE3E3E3), size = 19.dp)
                                }
                                // Blue Live Waveform Button (toggles inline live voice directly over wallpaper!)
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier
                                        .size(40.dp)
                                        .clip(CircleShape)
                                        .background(if (inSession) Color(0xD90E7A5F) else LiveBlueButton)
                                        .clickable {
                                            liveOverlayDismissed = false
                                            onOrbTap()
                                        }
                                ) {
                                    GeminiWaveformIcon(color = Color(0xFFE3E3E3), size = 20.dp)
                                }
                            } else {
                                // Send Arrow Button (shown when typing)
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier
                                        .size(40.dp)
                                        .clip(CircleShape)
                                        .background(Color(0xFF2E3342))
                                        .clickable { sendCurrentDraft() }
                                ) {
                                    GeminiArrowUpIcon(color = Color.White, size = 18.dp)
                                }
                            }
                        }
                    }
                }
            }
        }

        // === SLIDE-OUT NAVIGATION DRAWER ===
        GeminiNavDrawer(
            visible = drawerOpen,
            activeView = activeView,
            userName = userName,
            licenseLabel = licenseLabel,
            chatEntries = chatEntries,
            onClose = { drawerOpen = false },
            onNewChat = {
                onClearChat()
                glassTerminalOpen = false
                activeView = SaraView.HOME
            },
            onSelectView = { view ->
                glassTerminalOpen = false
                activeView = view
            },
            onOpenTermux = {
                activeView = SaraView.HOME
                glassTerminalOpen = true
            },
            onSelectHistoryPrompt = { prompt ->
                activeView = SaraView.HOME
                glassTerminalOpen = false
                inputDraft = prompt
            },
            onOpenAccount = { accountModalOpen = true },
            onOpenSettings = onOpenSettings
        )

        // === MODEL SWITCHER SHEET ===
        GeminiModelSheet(
            visible = modelSheetOpen,
            currentEngineMode = engineMode,
            onSelect = { mode, _ -> onSelectEngineMode(mode) },
            onClose = { modelSheetOpen = false }
        )

        // === PLUS MENU SHEET ===
        GeminiPlusSheet(
            visible = plusSheetOpen,
            onSelectView = { view ->
                glassTerminalOpen = false
                activeView = view
            },
            onOpenTermux = {
                activeView = SaraView.HOME
                glassTerminalOpen = true
            },
            onToggleCoach = onToggleGamingMode,
            onPaste = {
                val clip = clipboard.getText()?.text?.trim().orEmpty()
                if (clip.isNotEmpty()) inputDraft = clip
            },
            onClose = { plusSheetOpen = false }
        )

        // === ACCOUNT / QUICK CONTROLS MODAL ===
        GeminiAccountModal(
            visible = accountModalOpen,
            userName = userName,
            licenseLabel = licenseLabel,
            apiSummary = apiSummary,
            talkMode = talkMode,
            voiceGenderLabel = voiceGenderLabel,
            useCursive = useCursiveFont,
            onClose = { accountModalOpen = false },
            onOpenSettings = onOpenSettings,
            onOpenApiKeys = onOpenApiKeys,
            onOpenPlugins = { openPluginsView(null) },
            onOpenPhoneControl = onOpenPhoneControl,
            onToggleTalkMode = onToggleTalkMode,
            onToggleVoiceGender = onToggleVoiceGender,
            onToggleFont = onToggleFontStyle
        )

        // (Inline tap-to-talk mode active directly over wallpaper — no blocking full-screen dark overlay!)
    }
}

@Composable
private fun SuggestionRow(
    label: String,
    icon: @Composable () -> Unit,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        icon()
        Text(
            text = label,
            style = H4XTypography.bodyLight.copy(fontSize = 15.5.sp),
            color = Color(0xFFEDF1F7),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun ModeTogglePill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(99.dp))
            .background(if (selected) Color(0x7024252E) else Color.Transparent)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick
            )
            .padding(horizontal = 16.dp, vertical = 6.dp)
    ) {
        Text(
            text = label,
            style = H4XTypography.captionMono.copy(
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
            ),
            color = if (selected) Color.White else Color(0xFFD0D5DF)
        )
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

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 4.dp, vertical = 4.dp)
    ) {
        Row(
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
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Text(
                    text = "Full",
                    style = H4XTypography.statusMono,
                    color = accentCyan,
                    modifier = Modifier.clickable(onClick = onOpenFullTermux)
                )
                Text(
                    text = "Hide",
                    style = H4XTypography.statusMono,
                    color = primaryColor,
                    modifier = Modifier.clickable(onClick = onClose)
                )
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
                Text(
                    text = "Setup",
                    style = H4XTypography.statusMono,
                    color = Color(0xFFFFD166),
                    modifier = Modifier.clickable(onClick = onOpenFullTermux)
                )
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
                    LiveLineKind.COMMAND -> Text(
                        text = buildAnnotatedString {
                            withStyle(SpanStyle(color = accentCyan, fontWeight = FontWeight.Medium)) { append(entry.promptDir) }
                            withStyle(SpanStyle(color = accentGreen, fontWeight = FontWeight.Bold)) { append(" $ ") }
                            withStyle(SpanStyle(color = primaryColor)) { append(entry.text) }
                        },
                        style = monoStyle
                    )
                    LiveLineKind.STDOUT -> Text(text = entry.text, style = monoStyle, color = primaryColor)
                    LiveLineKind.STDERR -> Text(text = entry.text, style = monoStyle, color = errColor)
                    LiveLineKind.INFO -> Text(text = entry.text, style = monoStyle, color = infoColor)
                }
            }
            if (liveTypingDraft.isNotEmpty()) {
                item(key = "live_typing_draft") {
                    Text(
                        text = buildAnnotatedString {
                            withStyle(SpanStyle(color = accentCyan)) { append(displayDir) }
                            withStyle(SpanStyle(color = accentGreen, fontWeight = FontWeight.Bold)) { append(" $ ") }
                            withStyle(SpanStyle(color = primaryColor)) { append(liveTypingDraft) }
                            withStyle(SpanStyle(color = accentGreen, fontWeight = FontWeight.Bold)) { append("▌") }
                        },
                        style = monoStyle
                    )
                }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(GlassPillFill)
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                text = "$",
                style = monoStyle.copy(fontWeight = FontWeight.Bold),
                color = accentGreen
            )
            Box(modifier = Modifier.weight(1f)) {
                if (cmdField.text.isEmpty()) {
                    Text(
                        text = if (ctrlActive) "CTRL+ (c/l/d/u/a/e)" else "command or 'ai ...'",
                        style = monoStyle,
                        color = if (ctrlActive) accentCyan else secondaryColor.copy(alpha = 0.8f),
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
                    keyboardActions = KeyboardActions(onSend = { if (cmdField.text.isNotBlank()) onRunCommand(cmdField.text) }),
                    modifier = Modifier.fillMaxWidth()
                )
            }
            Text(
                text = "Paste",
                style = H4XTypography.captionMono,
                color = accentCyan,
                modifier = Modifier.clickable(onClick = onPasteToTerminal)
            )
            Text(
                text = if (busy) "..." else "↵",
                style = monoStyle.copy(fontSize = 15.sp, fontWeight = FontWeight.Bold),
                color = accentGreen,
                modifier = Modifier.clickable { if (cmdField.text.isNotBlank()) onRunCommand(cmdField.text) }
            )
        }

        Spacer(modifier = Modifier.height(6.dp))

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(bottom = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            listOf("^C", "^L", "^D", "ls -la", "pwd", "cd ~", "whoami", "clear").forEach { quick ->
                val isCtrl = quick.startsWith("^")
                Text(
                    text = quick,
                    style = monoStyle.copy(fontSize = 11.5.sp, fontWeight = if (isCtrl) FontWeight.Bold else FontWeight.Medium),
                    color = if (isCtrl) accentCyan else primaryColor,
                    modifier = Modifier.clickable { if (isCtrl) onExtraKey(quick) else onRunCommand(quick) }.padding(vertical = 3.dp)
                )
            }
        }

        val row1 = listOf("ESC", "/", "-", "~", "HOME", "UP", "END")
        val row2 = listOf("TAB", "CTRL", "ALT", "|", "LEFT", "DOWN", "RIGHT")
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            listOf(row1, row2).forEach { keysRow ->
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    keysRow.forEach { key ->
                        val active = (key == "CTRL" && ctrlActive) || (key == "ALT" && altActive)
                        val display = when (key) {
                            "UP" -> "↑"; "DOWN" -> "↓"; "LEFT" -> "←"; "RIGHT" -> "→"; else -> key
                        }
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clickable { onExtraKey(key) }
                                .padding(vertical = 6.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = display,
                                style = monoStyle.copy(fontSize = 11.sp, fontWeight = if (active) FontWeight.Bold else FontWeight.Medium),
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
