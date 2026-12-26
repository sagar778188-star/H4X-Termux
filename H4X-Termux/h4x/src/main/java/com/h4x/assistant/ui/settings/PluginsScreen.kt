package com.h4x.assistant.ui.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.h4x.assistant.data.PluginManager
import com.h4x.assistant.data.PluginStudioBridge
import com.h4x.assistant.data.PluginStudioBridge.BubbleRole
import com.h4x.assistant.data.PluginStudioBridge.StudioTab
import com.h4x.assistant.tools.TermuxBridge
import com.h4x.assistant.ui.theme.H4XIcons
import com.h4x.assistant.ui.theme.H4XTypography
import com.h4x.assistant.ui.theme.LocalH4XPalette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val SurfaceBg = Color(0xCC0B1020)
private val CardBg = Color(0xE011182C)
private val CardBorder = Color(0x33FFFFFF)
private val InputBg = Color(0xF0151D33)
private val UserBubbleBrush = Brush.horizontalGradient(listOf(Color(0xFF2563EB), Color(0xFF7C3AED)))
private val AccentCyan = Color(0xFF22D3EE)
private val AccentViolet = Color(0xFFA78BFA)
private val AccentGreen = Color(0xFF34D399)
private val AccentWarn = Color(0xFFFBBF24)
private val AccentRed = Color(0xFFFB7185)
private val TextPrimary = Color(0xFFF8FAFC)
private val TextMuted = Color(0xFF94A3B8)

/**
 * Redesigned `Plugin Sara` AI Chatbot Studio:
 * - Clean modern Gemini/ChatGPT-style conversational interface with crisp normal typography
 *   (and respects global Normal/Cursive setting automatically via H4XTypography).
 * - Default tab: Chat (attach video/ZIP/skill, quick 1-tap editing actions, live voice MIC, smart routing).
 * - Clean secondary tabs: Plugins (manage ON/OFF, upload, GitHub) & Skills (live SKILL.md/plugin.json editor).
 */
@Composable
fun PluginsScreen(
    standaloneMode: Boolean = false,
    saraActive: Boolean = false,
    saraStatusText: String = "Ready",
    latestSaraCaption: String = "",
    onToggleSaraVoice: () -> Unit = {},
    onSendToSara: (String) -> Unit = {},
    onOpenSaraApp: () -> Unit = {},
    onOpenTermuxApp: () -> Unit = {},
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val manager = remember { PluginManager.get(context.applicationContext) }
    val termux = remember { TermuxBridge(context.applicationContext) }
    val palette = LocalH4XPalette.current

    val plugins by manager.plugins.collectAsState()
    val activeTab by PluginStudioBridge.activeTab.collectAsState()
    val selectedPluginId by PluginStudioBridge.selectedPluginId.collectAsState()
    val videoPath by PluginStudioBridge.selectedVideoPath.collectAsState()
    val messages by PluginStudioBridge.chatMessages.collectAsState()

    var chatInput by remember { mutableStateOf("") }
    var showAttachMenu by remember { mutableStateOf(false) }
    var showGithubSheet by remember { mutableStateOf(false) }
    var githubUrl by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }

    // Skill Editor state
    var editSkillMode by remember { mutableStateOf(true) }
    var editorDraft by remember { mutableStateOf("") }
    val activeEditPlugin = remember(selectedPluginId, plugins) {
        plugins.firstOrNull { it.manifest.id == selectedPluginId } ?: plugins.firstOrNull()
    }
    LaunchedEffect(activeEditPlugin?.manifest?.id, editSkillMode, activeEditPlugin?.skillMarkdown) {
        if (activeEditPlugin != null) {
            editorDraft = if (editSkillMode) {
                activeEditPlugin.skillMarkdown
            } else {
                manager.readManifestRaw(activeEditPlugin.manifest.id)
            }
        }
    }

    val listState = rememberLazyListState()
    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty()) {
            listState.animateScrollToItem(messages.lastIndex)
        }
    }

    val pluginFilePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            showAttachMenu = false
            busy = true
            PluginStudioBridge.addChatBubble(BubbleRole.STATUS, "Importing plugin/skill pack…", "IMPORT")
            scope.launch {
                val res = withContext(Dispatchers.IO) { manager.importFromUri(uri) }
                busy = false
                res.fold(
                    onSuccess = { ids ->
                        PluginStudioBridge.addChatBubble(
                            BubbleRole.SARA,
                            "Installed plugin(s): ${ids.joinToString(", ")}. Ready to use right here or by voice!",
                            "PLUGIN ADDED"
                        )
                    },
                    onFailure = { e ->
                        PluginStudioBridge.addChatBubble(
                            BubbleRole.STATUS,
                            "Could not import file: ${e.message ?: "error"}",
                            "ERROR",
                            isError = true
                        )
                    }
                )
            }
        }
    }

    val videoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            showAttachMenu = false
            busy = true
            PluginStudioBridge.addChatBubble(BubbleRole.STATUS, "Preparing selected video…", "VIDEO")
            scope.launch {
                val res = withContext(Dispatchers.IO) { manager.stageMediaUriForTermux(uri) }
                busy = false
                res.fold(
                    onSuccess = { path ->
                        PluginStudioBridge.setVideoPath(path)
                        val name = File(path).name
                        PluginStudioBridge.addChatBubble(
                            BubbleRole.SARA,
                            "Video ready: $name\nTell me what to do — e.g. \"make 9:16 reel\", \"trim 0 15\", \"cyberpunk filter\", \"speed 1.5\", \"thumbnail Title\", or \"compress\".",
                            "ATTACHED",
                            outputPath = path
                        )
                    },
                    onFailure = { e ->
                        PluginStudioBridge.addChatBubble(
                            BubbleRole.STATUS,
                            "Failed to load video: ${e.message}",
                            "ERROR",
                            isError = true
                        )
                    }
                )
            }
        }
    }

    fun runPluginCommand(pluginId: String, badge: String, args: String, outputPath: String = "") {
        val cmdRes = manager.buildTermuxCommand(pluginId, args)
        cmdRes.onFailure { e ->
            PluginStudioBridge.addChatBubble(
                BubbleRole.STATUS,
                e.message ?: "Cannot run plugin.",
                "ERROR",
                isError = true
            )
            return
        }
        val cmd = cmdRes.getOrThrow()
        busy = true
        PluginStudioBridge.addChatBubble(BubbleRole.STATUS, "Running $badge in Termux…", "WORKING")
        scope.launch {
            val out = withContext(Dispatchers.IO) { termux.runCommand(cmd, background = true) }
            busy = false
            val ok = out.get("ok")?.asBoolean == true
            val stdout = out.get("stdout")?.asString?.trim().orEmpty()
            val stderr = out.get("stderr")?.asString?.trim().orEmpty()
            val hint = out.get("hint")?.asString?.trim().orEmpty()
            val text = when {
                ok && outputPath.isNotBlank() -> "Done! Saved to:\n$outputPath"
                ok && stdout.isNotBlank() -> stdout.takeLast(500)
                ok -> "$badge completed successfully."
                stderr.isNotBlank() -> stderr.takeLast(350)
                hint.isNotBlank() -> hint
                else -> "Command failed. Tap 'Setup FFmpeg' first if media tools aren't installed."
            }
            PluginStudioBridge.addChatBubble(
                role = if (ok) BubbleRole.SARA else BubbleRole.STATUS,
                text = text,
                badge = if (ok) "DONE" else "ERROR",
                outputPath = if (ok) outputPath else "",
                isError = !ok
            )
        }
    }

    fun handleChatSend(raw: String) {
        val text = raw.trim()
        if (text.isEmpty() || busy) return
        chatInput = ""
        showAttachMenu = false
        PluginStudioBridge.addChatBubble(BubbleRole.USER, text)

        val lower = text.lowercase()
        val src = videoPath.trim()
        val qSrc = "'${src.replace("'", "'\\''")}'"
        val ts = System.currentTimeMillis() / 1000

        // Smart natural-language routing right inside the Chatbot!
        when {
            lower.contains("github.com/") -> {
                busy = true
                PluginStudioBridge.addChatBubble(BubbleRole.STATUS, "Installing plugin from GitHub…", "GITHUB")
                scope.launch {
                    val res = withContext(Dispatchers.IO) { manager.installFromGitHub(text) }
                    busy = false
                    res.fold(
                        onSuccess = { ids ->
                            PluginStudioBridge.addChatBubble(
                                BubbleRole.SARA,
                                "Installed from GitHub: ${ids.joinToString(", ")}",
                                "INSTALLED"
                            )
                        },
                        onFailure = { e ->
                            PluginStudioBridge.addChatBubble(
                                BubbleRole.STATUS,
                                "GitHub install failed: ${e.message}",
                                "ERROR",
                                isError = true
                            )
                        }
                    )
                }
            }

            lower.contains("setup") && (lower.contains("ffmpeg") || lower.contains("media") || lower.contains("tool")) -> {
                runPluginCommand("termux-media-setup", "FFmpeg Setup", "install")
            }

            lower == "plugins" || lower.contains("list plugin") -> {
                val listText = plugins.joinToString("\n") { p ->
                    "• ${p.manifest.name} (${if (p.enabled) "ON" else "OFF"}) — ${p.manifest.category}"
                }
                PluginStudioBridge.addChatBubble(BubbleRole.SARA, listText.ifBlank { "No plugins installed." }, "PLUGINS")
            }

            lower.contains("reel") || lower.contains("9:16") || lower.contains("short") -> {
                if (src.isEmpty()) {
                    PluginStudioBridge.addChatBubble(BubbleRole.SARA, "First tap + and pick a video, then I'll turn it into a 9:16 Reel!", "NEED VIDEO")
                } else {
                    val out = "/sdcard/Movies/H4X_Edits/reel_$ts.mp4"
                    runPluginCommand("reel-video-editor", "9:16 Reel", "reels $qSrc $out", out)
                }
            }

            lower.contains("trim") || lower.contains("cut") -> {
                if (src.isEmpty()) {
                    PluginStudioBridge.addChatBubble(BubbleRole.SARA, "Tap + and pick a video first, then send like \"trim 5 15\".", "NEED VIDEO")
                } else {
                    val nums = Regex("""\d+(?:\.\d+)?""").findAll(lower).map { it.value }.toList()
                    val start = nums.getOrNull(0) ?: "0"
                    val dur = nums.getOrNull(1) ?: "15"
                    val out = "/sdcard/Movies/H4X_Edits/trim_$ts.mp4"
                    runPluginCommand("reel-video-editor", "Trim ${start}s+${dur}s", "trim $qSrc $start $dur $out", out)
                }
            }

            lower.contains("speed") || lower.contains("slow") || lower.contains("fast") -> {
                if (src.isEmpty()) {
                    PluginStudioBridge.addChatBubble(BubbleRole.SARA, "Tap + and pick a video first, then send like \"speed 1.5\" or \"slowmo\".", "NEED VIDEO")
                } else {
                    val num = Regex("""\d+(?:\.\d+)?""").find(lower)?.value
                        ?: if (lower.contains("slow")) "0.6" else "1.5"
                    val out = "/sdcard/Movies/H4X_Edits/speed_$ts.mp4"
                    runPluginCommand("reel-video-editor", "Speed ${num}x", "speed $qSrc $num $out", out)
                }
            }

            lower.contains("filter") || lower.contains("cyberpunk") || lower.contains("cinematic") || lower.contains("warm") || lower.contains("cool") || lower.contains("bw") -> {
                if (src.isEmpty()) {
                    PluginStudioBridge.addChatBubble(BubbleRole.SARA, "Tap + and pick a video first, then choose cyberpunk, cinematic, warm, cool, or bw!", "NEED VIDEO")
                } else {
                    val style = listOf("cyberpunk", "cinematic", "warm", "cool", "bw").firstOrNull { lower.contains(it) } ?: "cyberpunk"
                    val out = "/sdcard/Movies/H4X_Edits/${style}_$ts.mp4"
                    runPluginCommand("reel-video-editor", "Filter ($style)", "filter $qSrc $style $out", out)
                }
            }

            lower.contains("thumbnail") || lower.contains("cover") || lower.contains("poster") -> {
                if (src.isEmpty()) {
                    PluginStudioBridge.addChatBubble(BubbleRole.SARA, "Tap + and pick a video first, then send like \"thumbnail My Video\".", "NEED VIDEO")
                } else {
                    val title = text.replace(Regex("(?i)make|create|thumbnail|cover|poster"), "").trim().ifBlank { "H4X" }
                    val safeTitle = title.replace("'", "'\\''")
                    val out = "/sdcard/Movies/H4X_Edits/cover_$ts.jpg"
                    runPluginCommand("thumbnail-poster-maker", "Cover Thumbnail", "reel $qSrc '$safeTitle' $out", out)
                }
            }

            lower.contains("compress") || lower.contains("small") -> {
                if (src.isEmpty()) {
                    PluginStudioBridge.addChatBubble(BubbleRole.SARA, "Tap + and pick a video first to compress it.", "NEED VIDEO")
                } else {
                    val out = "/sdcard/Movies/H4X_Edits/small_$ts.mp4"
                    runPluginCommand("reel-video-editor", "Compress Video", "compress $qSrc $out", out)
                }
            }

            lower.contains("mp3") || lower.contains("extract audio") || lower.contains("audio") -> {
                if (src.isEmpty()) {
                    PluginStudioBridge.addChatBubble(BubbleRole.SARA, "Tap + and pick a video first to extract MP3 audio.", "NEED VIDEO")
                } else {
                    val out = "/sdcard/Movies/H4X_Edits/audio_$ts.mp3"
                    runPluginCommand("reel-video-editor", "Extract MP3", "audio $qSrc $out", out)
                }
            }

            lower.startsWith("text ") || lower.contains("watermark") -> {
                if (src.isEmpty()) {
                    PluginStudioBridge.addChatBubble(BubbleRole.SARA, "Tap + and pick a video first, then send like \"text My Name\".", "NEED VIDEO")
                } else {
                    val overlay = text.replace(Regex("(?i)^(text|watermark)\\s*"), "").trim().ifBlank { "Sara Edit" }
                    val out = "/sdcard/Movies/H4X_Edits/text_$ts.mp4"
                    runPluginCommand("reel-video-editor", "Text Overlay", "text $qSrc '${overlay.replace("'", "'\\''")}' $out", out)
                }
            }

            else -> {
                // Forward natural conversation straight to Sara AI voice/text brain!
                onSendToSara(text)
                PluginStudioBridge.addChatBubble(
                    BubbleRole.SARA,
                    "Sent to Sara! You can also use quick actions like \"make 9:16 reel\", \"trim 0 15\", \"cyberpunk filter\", \"speed 1.5\", \"thumbnail Title\", or \"setup ffmpeg\".",
                    "SARA"
                )
            }
        }
    }

    // Main frosted container for crisp modern contrast
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(SurfaceBg)
            .safeDrawingPadding()
            .imePadding()
    ) {
        // === CLEAN TOP HEADER ===
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.weight(1f)
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(UserBubbleBrush)
                ) {
                    Text(
                        text = "P",
                        style = H4XTypography.bodyMedium.copy(
                            color = Color.White,
                            fontWeight = FontWeight.Bold,
                            shadow = null
                        )
                    )
                }
                Column {
                    Text(
                        text = "Plugin Sara",
                        style = H4XTypography.titleLight.copy(fontSize = 18.sp, shadow = null),
                        color = TextPrimary,
                        maxLines = 1
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(if (saraActive) AccentCyan else AccentGreen)
                        )
                        Text(
                            text = if (saraActive) "Listening · $saraStatusText" else "${plugins.count { it.enabled }} plugins ready",
                            style = H4XTypography.captionMono.copy(fontSize = 11.sp, shadow = null),
                            color = TextMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            if (standaloneMode) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    HeaderIconBtn("Sara", AccentViolet, onOpenSaraApp)
                    HeaderIconBtn("Termux", AccentGreen, onOpenTermuxApp)
                }
            } else {
                HeaderIconBtn("Done", AccentCyan, onBack)
            }
        }

        // === MODERN SEGMENTED TAB BAR (Chat | Plugins | Skills) ===
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(Color(0xFF0E1526))
                .border(1.dp, CardBorder, RoundedCornerShape(14.dp))
                .padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            StudioTab.entries.forEach { tab ->
                val selected = activeTab == tab
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (selected) Color(0xFF1F2B4D) else Color.Transparent)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) { PluginStudioBridge.setTab(tab) }
                        .padding(vertical = 8.dp)
                ) {
                    Text(
                        text = if (tab == StudioTab.PLUGINS) "Plugins (${plugins.size})" else tab.label,
                        style = H4XTypography.statusMono.copy(
                            fontSize = 13.sp,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                            shadow = null
                        ),
                        color = if (selected) TextPrimary else TextMuted,
                        maxLines = 1
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        // === TAB CONTENT ===
        when (activeTab) {
            // ---------- CHATBOT TAB ----------
            StudioTab.CHAT -> {
                LazyColumn(
                    state = listState,
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                ) {
                    // Quick starter action grid when chat is fresh
                    if (messages.size <= 2) {
                        item {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(18.dp))
                                    .background(CardBg)
                                    .border(1.dp, CardBorder, RoundedCornerShape(18.dp))
                                    .padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = "Quick Video & Plugin Actions",
                                    style = H4XTypography.statusMono.copy(
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold,
                                        shadow = null
                                    ),
                                    color = AccentCyan
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    QuickStarterCard("9:16 Reel", "Vertical + blur bg", AccentCyan, Modifier.weight(1f)) {
                                        handleChatSend("make 9:16 reel")
                                    }
                                    QuickStarterCard("Cyberpunk", "Neon color grade", AccentViolet, Modifier.weight(1f)) {
                                        handleChatSend("cyberpunk filter")
                                    }
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    QuickStarterCard("Thumbnail", "Cover with title", AccentRed, Modifier.weight(1f)) {
                                        handleChatSend("make thumbnail H4X")
                                    }
                                    QuickStarterCard("Setup FFmpeg", "Install media tools", AccentGreen, Modifier.weight(1f)) {
                                        handleChatSend("setup ffmpeg")
                                    }
                                }
                            }
                        }
                    }

                    items(messages, key = { it.id }) { bubble ->
                        ChatBubbleRow(bubble)
                    }
                }

                // Live Sara voice caption bar when speaking
                if (saraActive && latestSaraCaption.isNotBlank()) {
                    Text(
                        text = "Sara: $latestSaraCaption",
                        style = H4XTypography.captionMono.copy(shadow = null),
                        color = AccentCyan,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(Color(0xFF0E1B2E))
                            .padding(horizontal = 16.dp, vertical = 6.dp)
                    )
                }

                // Attached video pill above composer
                if (videoPath.isNotBlank()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 4.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color(0xFF172540))
                            .border(1.dp, AccentCyan.copy(alpha = 0.4f), RoundedCornerShape(12.dp))
                            .padding(horizontal = 12.dp, vertical = 7.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Video: ${File(videoPath).name}",
                            style = H4XTypography.captionMono.copy(fontSize = 12.sp, shadow = null),
                            color = AccentCyan,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            text = "Remove",
                            style = H4XTypography.captionMono.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold, shadow = null),
                            color = AccentRed,
                            modifier = Modifier
                                .clickable { PluginStudioBridge.setVideoPath("") }
                                .padding(start = 10.dp)
                        )
                    }
                }

                // Attach popup drawer above composer
                AnimatedVisibility(visible = showAttachMenu) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        AttachOptionBtn("Pick Video", AccentCyan, Modifier.weight(1f)) {
                            videoPicker.launch(arrayOf("video/*"))
                        }
                        AttachOptionBtn("Plugin ZIP/MD", AccentViolet, Modifier.weight(1f)) {
                            pluginFilePicker.launch(arrayOf("*/*"))
                        }
                        AttachOptionBtn("GitHub URL", AccentGreen, Modifier.weight(1f)) {
                            showAttachMenu = false
                            showGithubSheet = !showGithubSheet
                        }
                    }
                }

                AnimatedVisibility(visible = showGithubSheet) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(12.dp))
                                .background(InputBg)
                                .border(1.dp, AccentViolet.copy(alpha = 0.5f), RoundedCornerShape(12.dp))
                                .padding(horizontal = 12.dp, vertical = 10.dp)
                        ) {
                            if (githubUrl.isEmpty()) {
                                Text("owner/repo or github link", style = H4XTypography.captionMono.copy(shadow = null), color = TextMuted)
                            }
                            BasicTextField(
                                value = githubUrl,
                                onValueChange = { githubUrl = it },
                                textStyle = H4XTypography.statusMono.copy(color = TextPrimary, shadow = null),
                                cursorBrush = SolidColor(AccentCyan),
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(12.dp))
                                .background(AccentViolet)
                                .clickable {
                                    val u = githubUrl.trim()
                                    if (u.isNotBlank()) {
                                        githubUrl = ""
                                        showGithubSheet = false
                                        handleChatSend(if (u.contains("github.com")) u else "https://github.com/$u")
                                    }
                                }
                                .padding(horizontal = 14.dp, vertical = 10.dp)
                        ) {
                            Text("Add", style = H4XTypography.statusMono.copy(color = Color.White, fontWeight = FontWeight.Bold, shadow = null))
                        }
                    }
                }

                // === MODERN BOTTOM CHAT COMPOSER ===
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    // + Attach button
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .background(InputBg)
                            .border(1.dp, CardBorder, CircleShape)
                            .clickable { showAttachMenu = !showAttachMenu }
                    ) {
                        Text(
                            text = if (showAttachMenu) "×" else "+",
                            style = TextStyle(fontSize = 22.sp, fontWeight = FontWeight.Bold, color = AccentCyan)
                        )
                    }

                    // Input box
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(24.dp))
                            .background(InputBg)
                            .border(1.dp, CardBorder, RoundedCornerShape(24.dp))
                            .padding(horizontal = 16.dp, vertical = 12.dp)
                    ) {
                        if (chatInput.isEmpty()) {
                            Text(
                                text = "Ask Plugin Sara to edit video...",
                                style = H4XTypography.bodyLight.copy(fontSize = 14.sp, shadow = null),
                                color = TextMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        BasicTextField(
                            value = chatInput,
                            onValueChange = { chatInput = it },
                            textStyle = H4XTypography.bodyLight.copy(fontSize = 14.5.sp, color = TextPrimary, shadow = null),
                            cursorBrush = SolidColor(AccentCyan),
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                            keyboardActions = KeyboardActions(onSend = { handleChatSend(chatInput) }),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }

                    // Mic or Send button
                    if (chatInput.isBlank()) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(44.dp)
                                .clip(CircleShape)
                                .background(if (saraActive) AccentRed else Color(0xFF1D4ED8))
                                .clickable { onToggleSaraVoice() }
                        ) {
                            H4XIcons.Mic(color = Color.White, size = 18.dp)
                        }
                    } else {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(44.dp)
                                .clip(CircleShape)
                                .background(UserBubbleBrush)
                                .clickable { handleChatSend(chatInput) }
                        ) {
                            Text(
                                text = "↑",
                                style = TextStyle(fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Color.White)
                            )
                        }
                    }
                }
            }

            // ---------- PLUGINS MANAGER TAB ----------
            StudioTab.PLUGINS -> {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 14.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        AttachOptionBtn("+ Upload ZIP/File", AccentCyan) { pluginFilePicker.launch(arrayOf("*/*")) }
                        AttachOptionBtn("Setup FFmpeg", AccentGreen) {
                            PluginStudioBridge.setTab(StudioTab.CHAT)
                            runPluginCommand("termux-media-setup", "FFmpeg Setup", "install")
                        }
                        AttachOptionBtn("Restore 4 Defaults", AccentViolet) {
                            manager.ensureBundledPluginsInstalled(forceOverwrite = true)
                            PluginStudioBridge.addChatBubble(BubbleRole.SARA, "Restored all 4 built-in plugins.", "DEFAULTS")
                        }
                    }

                    plugins.forEach { plugin ->
                        val catColor = when (plugin.manifest.category.uppercase()) {
                            "VIDEO" -> AccentCyan
                            "CAPTIONS" -> AccentViolet
                            "THUMBNAIL" -> AccentRed
                            "SETUP" -> AccentGreen
                            else -> AccentWarn
                        }
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(16.dp))
                                .background(CardBg)
                                .border(1.dp, if (plugin.enabled) catColor.copy(alpha = 0.45f) else CardBorder, RoundedCornerShape(16.dp))
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "${plugin.manifest.category} · ${if (plugin.bundled) "Built-in" else "Imported"}",
                                        style = H4XTypography.captionMono.copy(fontSize = 10.5.sp, fontWeight = FontWeight.Bold, shadow = null),
                                        color = catColor
                                    )
                                    Text(
                                        text = plugin.manifest.name,
                                        style = H4XTypography.bodyMedium.copy(fontSize = 16.sp, fontWeight = FontWeight.Bold, shadow = null),
                                        color = TextPrimary
                                    )
                                }
                                MonochromeSwitch(
                                    checked = plugin.enabled,
                                    onCheckedChange = { manager.setPluginEnabled(plugin.manifest.id, it) }
                                )
                            }
                            Text(
                                text = plugin.manifest.description,
                                style = H4XTypography.bodyLight.copy(fontSize = 13.5.sp, shadow = null),
                                color = TextMuted
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                AttachOptionBtn("Use in Chat", AccentCyan) {
                                    PluginStudioBridge.selectPlugin(plugin.manifest.id)
                                    PluginStudioBridge.setTab(StudioTab.CHAT)
                                }
                                AttachOptionBtn("Edit SKILL", catColor) {
                                    PluginStudioBridge.selectPlugin(plugin.manifest.id)
                                    editSkillMode = true
                                    PluginStudioBridge.setTab(StudioTab.SKILLS)
                                }
                                if (!plugin.bundled) {
                                    AttachOptionBtn("Delete", AccentRed) {
                                        manager.deletePlugin(plugin.manifest.id)
                                    }
                                }
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(16.dp))
                }
            }

            // ---------- LIVE SKILL.MD / PLUGIN.JSON EDITOR TAB ----------
            StudioTab.SKILLS -> {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 14.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        plugins.forEach { p ->
                            val sel = p.manifest.id == activeEditPlugin?.manifest?.id
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(if (sel) Color(0xFF1F2B4D) else CardBg)
                                    .border(1.dp, if (sel) AccentCyan else CardBorder, RoundedCornerShape(10.dp))
                                    .clickable { PluginStudioBridge.selectPlugin(p.manifest.id) }
                                    .padding(horizontal = 12.dp, vertical = 7.dp)
                            ) {
                                Text(
                                    text = p.manifest.name,
                                    style = H4XTypography.captionMono.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold, shadow = null),
                                    color = if (sel) AccentCyan else TextMuted
                                )
                            }
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        AttachOptionBtn("SKILL.md", if (editSkillMode) AccentViolet else TextMuted) { editSkillMode = true }
                        AttachOptionBtn("plugin.json", if (!editSkillMode) AccentViolet else TextMuted) { editSkillMode = false }
                        Spacer(modifier = Modifier.weight(1f))
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .background(AccentGreen)
                                .clickable {
                                    val targetId = activeEditPlugin?.manifest?.id ?: return@clickable
                                    val res = if (editSkillMode) {
                                        manager.updateSkillMarkdown(targetId, editorDraft)
                                    } else {
                                        manager.updateManifestJson(targetId, editorDraft)
                                    }
                                    res.fold(
                                        onSuccess = {
                                            PluginStudioBridge.addChatBubble(
                                                BubbleRole.SARA,
                                                "Saved ${if (editSkillMode) "SKILL.md" else "plugin.json"} for ${activeEditPlugin?.manifest?.name}!",
                                                "SAVED"
                                            )
                                            PluginStudioBridge.setTab(StudioTab.CHAT)
                                        },
                                        onFailure = { e ->
                                            PluginStudioBridge.addChatBubble(
                                                BubbleRole.STATUS,
                                                "Save error: ${e.message}",
                                                "ERROR",
                                                isError = true
                                            )
                                        }
                                    )
                                }
                                .padding(horizontal = 16.dp, vertical = 8.dp)
                        ) {
                            Text(
                                text = "Save",
                                style = H4XTypography.captionMono.copy(
                                    color = Color(0xFF042F2E),
                                    fontWeight = FontWeight.Bold,
                                    shadow = null
                                )
                            )
                        }
                    }

                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(Color(0xF00B1120))
                            .border(1.dp, CardBorder, RoundedCornerShape(14.dp))
                            .padding(14.dp)
                    ) {
                        BasicTextField(
                            value = editorDraft,
                            onValueChange = { editorDraft = it },
                            textStyle = TextStyle(
                                fontFamily = FontFamily.Monospace,
                                fontSize = 13.sp,
                                lineHeight = 19.sp,
                                color = TextPrimary
                            ),
                            cursorBrush = SolidColor(AccentCyan),
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalScroll(rememberScrollState())
                        )
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                }
            }
        }
    }
}

@Composable
private fun ChatBubbleRow(bubble: PluginStudioBridge.ChatBubble) {
    val isUser = bubble.role == BubbleRole.USER
    val fmt = remember { SimpleDateFormat("HH:mm", Locale.getDefault()) }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start
    ) {
        if (!isUser) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .padding(end = 8.dp, top = 2.dp)
                    .size(28.dp)
                    .clip(CircleShape)
                    .background(if (bubble.isError) AccentRed.copy(alpha = 0.25f) else Color(0xFF1E293B))
                    .border(1.dp, if (bubble.isError) AccentRed else AccentCyan.copy(alpha = 0.5f), CircleShape)
            ) {
                Text(
                    text = if (bubble.isError) "!" else "S",
                    style = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.Bold, color = if (bubble.isError) AccentRed else AccentCyan)
                )
            }
        }

        Column(
            modifier = Modifier
                .widthIn(max = 290.dp)
                .clip(
                    RoundedCornerShape(
                        topStart = if (isUser) 18.dp else 4.dp,
                        topEnd = if (isUser) 4.dp else 18.dp,
                        bottomStart = 18.dp,
                        bottomEnd = 18.dp
                    )
                )
                .then(
                    if (isUser) {
                        Modifier.background(UserBubbleBrush)
                    } else {
                        Modifier
                            .background(if (bubble.isError) Color(0xFF2D1520) else CardBg)
                            .border(1.dp, if (bubble.isError) AccentRed.copy(alpha = 0.5f) else CardBorder, RoundedCornerShape(18.dp))
                    }
                )
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            if (bubble.badge.isNotBlank() && !isUser) {
                Text(
                    text = bubble.badge,
                    style = H4XTypography.captionMono.copy(fontSize = 10.sp, fontWeight = FontWeight.Bold, shadow = null),
                    color = if (bubble.isError) AccentRed else AccentCyan
                )
            }
            Text(
                text = bubble.text,
                style = H4XTypography.bodyLight.copy(fontSize = 14.sp, lineHeight = 20.sp, shadow = null),
                color = if (isUser) Color.White else TextPrimary
            )
            Text(
                text = fmt.format(Date(bubble.atMs)),
                style = TextStyle(fontSize = 10.sp, color = if (isUser) Color.White.copy(alpha = 0.7f) else TextMuted),
                modifier = Modifier.align(Alignment.End)
            )
        }
    }
}

@Composable
private fun QuickStarterCard(
    title: String,
    subtitle: String,
    accent: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(Color(0xFF172038))
            .border(1.dp, accent.copy(alpha = 0.35f), RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp)
    ) {
        Text(
            text = title,
            style = H4XTypography.statusMono.copy(fontSize = 13.sp, fontWeight = FontWeight.Bold, shadow = null),
            color = accent,
            maxLines = 1
        )
        Text(
            text = subtitle,
            style = H4XTypography.captionMono.copy(fontSize = 10.5.sp, shadow = null),
            color = TextMuted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun AttachOptionBtn(
    label: String,
    accent: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(accent.copy(alpha = 0.14f))
            .border(1.dp, accent.copy(alpha = 0.45f), RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp)
    ) {
        Text(
            text = label,
            style = H4XTypography.captionMono.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold, shadow = null),
            color = accent,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun HeaderIconBtn(
    label: String,
    accent: Color,
    onClick: () -> Unit
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(Color(0xFF172038))
            .border(1.dp, accent.copy(alpha = 0.5f), RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 11.dp, vertical = 6.dp)
    ) {
        Text(
            text = label,
            style = H4XTypography.captionMono.copy(fontSize = 12.sp, fontWeight = FontWeight.Bold, shadow = null),
            color = accent,
            maxLines = 1
        )
    }
}
