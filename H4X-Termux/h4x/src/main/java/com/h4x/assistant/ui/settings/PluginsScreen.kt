package com.h4x.assistant.ui.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.h4x.assistant.data.PluginManager
import com.h4x.assistant.data.PluginStudioBridge
import com.h4x.assistant.data.PluginStudioBridge.StudioTab
import com.h4x.assistant.tools.TermuxBridge
import com.h4x.assistant.ui.theme.H4XTypography
import com.h4x.assistant.ui.theme.LocalH4XPalette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Full 4-tab `Plugin Sara` Studio (used both as the 3rd standalone launcher app
 * AND inside Sara Settings -> Plugins & Video Packs):
 *  - Plugins: Upload .zip/.md/.json/.py/.sh or GitHub pack, ON/OFF toggle, Run, Delete
 *  - Video Editor: Visual 1-tap FFmpeg Studio (9:16 Reel, Trim, Speed, Filter, Text, Music, Subtitles, Thumbnail, Audio, Compress)
 *  - Skill Editor: Edit & save SKILL.md and plugin.json live on phone
 *  - Output Log: Real-time execution logs mirrored from BOTH touch & Sara voice commands
 */
@Composable
fun PluginsScreen(
    standaloneMode: Boolean = false,
    saraActive: Boolean = false,
    saraStatusText: String = "tap to talk",
    latestSaraCaption: String = "",
    onToggleSaraVoice: () -> Unit = {},
    onOpenSaraApp: () -> Unit = {},
    onOpenTermuxApp: () -> Unit = {},
    onBack: () -> Unit
) {
    val palette = LocalH4XPalette.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val manager = remember { PluginManager.get(context.applicationContext) }
    val termux = remember { TermuxBridge(context.applicationContext) }

    val plugins by manager.plugins.collectAsState()
    val activeTab by PluginStudioBridge.activeTab.collectAsState()
    val selectedPluginId by PluginStudioBridge.selectedPluginId.collectAsState()
    val videoPath by PluginStudioBridge.selectedVideoPath.collectAsState()
    val selectedAction by PluginStudioBridge.selectedAction.collectAsState()
    val bridgeStatus by PluginStudioBridge.statusBanner.collectAsState()
    val logs by PluginStudioBridge.logs.collectAsState()

    var githubUrl by remember { mutableStateOf("") }
    var showGithubBox by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }

    // Video editor params
    var param1 by remember { mutableStateOf("") }
    var param2 by remember { mutableStateOf("") }
    var customRunTarget by remember { mutableStateOf<PluginManager.InstalledPlugin?>(null) }
    var customRunArgs by remember { mutableStateOf("") }

    // Skill / Manifest live editor state
    var editSkillMode by remember { mutableStateOf(true) } // true=SKILL.md, false=plugin.json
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

    val fmt = remember { SimpleDateFormat("HH:mm:ss", Locale.getDefault()) }

    val pluginFilePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            busy = true
            PluginStudioBridge.setStatus("Importing plugin pack…")
            scope.launch {
                val res = withContext(Dispatchers.IO) { manager.importFromUri(uri) }
                busy = false
                res.fold(
                    onSuccess = { ids ->
                        val msg = "Installed: ${ids.joinToString(", ")}"
                        PluginStudioBridge.setStatus(msg)
                        PluginStudioBridge.appendLog("import", true, msg)
                    },
                    onFailure = { e ->
                        val msg = "Import failed: ${e.message ?: "error"}"
                        PluginStudioBridge.setStatus(msg)
                        PluginStudioBridge.appendLog("import", false, msg)
                    }
                )
            }
        }
    }

    val videoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            busy = true
            PluginStudioBridge.setStatus("Copying video for Termux FFmpeg…")
            scope.launch {
                val res = withContext(Dispatchers.IO) { manager.stageMediaUriForTermux(uri) }
                busy = false
                res.fold(
                    onSuccess = { path ->
                        PluginStudioBridge.setVideoPath(path)
                        PluginStudioBridge.setStatus("Video ready: $path")
                        PluginStudioBridge.appendLog("video", true, "Picked video: $path")
                    },
                    onFailure = { e ->
                        PluginStudioBridge.setStatus("Video load failed: ${e.message}")
                        PluginStudioBridge.appendLog("video", false, e.message ?: "copy failed")
                    }
                )
            }
        }
    }

    fun executePlugin(pluginId: String, label: String, args: String) {
        val cmdRes = manager.buildTermuxCommand(pluginId, args)
        cmdRes.onFailure { e ->
            val msg = e.message ?: "Cannot run plugin."
            PluginStudioBridge.setStatus(msg)
            PluginStudioBridge.appendLog(pluginId, false, msg)
            return
        }
        val cmd = cmdRes.getOrThrow()
        busy = true
        PluginStudioBridge.setStatus("Running $label in Termux…")
        PluginStudioBridge.appendLog(pluginId, true, "$ $label $args")
        scope.launch {
            val out = withContext(Dispatchers.IO) { termux.runCommand(cmd, background = true) }
            busy = false
            val ok = out.get("ok")?.asBoolean == true
            val stdout = out.get("stdout")?.asString?.trim().orEmpty()
            val stderr = out.get("stderr")?.asString?.trim().orEmpty()
            val hint = out.get("hint")?.asString?.trim().orEmpty()
            val msg = when {
                ok && stdout.isNotBlank() -> stdout.takeLast(350)
                ok -> "$label finished!"
                stderr.isNotBlank() -> "Error: ${stderr.takeLast(300)}"
                hint.isNotBlank() -> hint
                else -> "Failed. Check Termux & run Setup FFmpeg."
            }
            PluginStudioBridge.setStatus(msg)
            PluginStudioBridge.appendLog(pluginId, ok, msg)
        }
    }

    fun runVisualVideoAction() {
        val src = videoPath.trim()
        if (src.isEmpty()) {
            PluginStudioBridge.setStatus("Pick a video first (or share one from Gallery).")
            return
        }
        val qSrc = "'${src.replace("'", "'\\''")}'"
        val ts = System.currentTimeMillis() / 1000
        when (selectedAction) {
            "reels" -> executePlugin("reel-video-editor", "Reel 9:16", "reels $qSrc /sdcard/Movies/H4X_Edits/reel_$ts.mp4")
            "trim" -> {
                val start = param1.trim().ifBlank { "0" }
                val dur = param2.trim().ifBlank { "15" }
                executePlugin("reel-video-editor", "Trim", "trim $qSrc $start $dur /sdcard/Movies/H4X_Edits/trim_$ts.mp4")
            }
            "speed" -> {
                val factor = param1.trim().ifBlank { "1.5" }
                executePlugin("reel-video-editor", "Speed ${factor}x", "speed $qSrc $factor /sdcard/Movies/H4X_Edits/speed_$ts.mp4")
            }
            "filter" -> {
                val style = param1.trim().ifBlank { "cyberpunk" }.lowercase()
                executePlugin("reel-video-editor", "Filter ($style)", "filter $qSrc $style /sdcard/Movies/H4X_Edits/${style}_$ts.mp4")
            }
            "text" -> {
                val txt = param1.trim().ifBlank { "Sara Edit" }.replace("'", "'\\''")
                executePlugin("reel-video-editor", "Text Overlay", "text $qSrc '$txt' /sdcard/Movies/H4X_Edits/text_$ts.mp4")
            }
            "music" -> {
                val audio = param1.trim()
                if (audio.isBlank()) {
                    PluginStudioBridge.setStatus("Enter audio .mp3 path first.")
                    return
                }
                val vol = param2.trim().ifBlank { "0.25" }
                executePlugin("reel-video-editor", "Music Mix", "music $qSrc '${audio.replace("'", "'\\''")}' /sdcard/Movies/H4X_Edits/music_$ts.mp4 $vol")
            }
            "subtitles" -> {
                val srt = param1.trim()
                if (srt.isBlank()) {
                    PluginStudioBridge.setStatus("Enter .srt subtitle path (or make one first).")
                    return
                }
                executePlugin("reel-video-editor", "Burn Subtitles", "subtitles $qSrc '${srt.replace("'", "'\\''")}' /sdcard/Movies/H4X_Edits/subs_$ts.mp4")
            }
            "thumbnail" -> {
                val title = param1.trim().ifBlank { "H4X" }.replace("'", "'\\''")
                executePlugin("thumbnail-poster-maker", "Thumbnail", "reel $qSrc '$title' /sdcard/Movies/H4X_Edits/cover_$ts.jpg")
            }
            "audio" -> executePlugin("reel-video-editor", "Extract Audio", "audio $qSrc /sdcard/Movies/H4X_Edits/audio_$ts.mp3")
            "compress" -> executePlugin("reel-video-editor", "Compress", "compress $qSrc /sdcard/Movies/H4X_Edits/small_$ts.mp4")
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .padding(horizontal = 18.dp, vertical = 10.dp)
    ) {
        if (standaloneMode) {
            // Standalone 3rd-app header with live Sara Voice Control bar!
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Plugin Sara",
                        style = H4XTypography.titleLight.copy(fontSize = 22.sp, fontWeight = FontWeight.Bold),
                        color = palette.accentCyan
                    )
                    Text(
                        text = "${plugins.count { it.enabled }} active · Video Studio & Skill Hub",
                        style = H4XTypography.captionMono,
                        color = palette.secondary
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PluginChip("Sara", palette.accentViolet, onClick = onOpenSaraApp)
                    PluginChip("Termux", palette.success, onClick = onOpenTermuxApp)
                }
            }

            Spacer(modifier = Modifier.height(8.dp))
            // Voice Control Pill right inside Plugin Sara!
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color.Black.copy(alpha = 0.50f))
                    .border(
                        1.2.dp,
                        if (saraActive) palette.accentCyan else palette.accentViolet.copy(alpha = 0.45f),
                        RoundedCornerShape(14.dp)
                    )
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onToggleSaraVoice
                    )
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(10.dp)
                        .clip(CircleShape)
                        .background(if (saraActive) palette.accentCyan else palette.accentViolet)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (saraActive) "Sara Voice ON · $saraStatusText" else "Tap to talk to Sara (control by voice)",
                        style = H4XTypography.captionMono.copy(fontWeight = FontWeight.Bold),
                        color = if (saraActive) palette.accentCyan else palette.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (latestSaraCaption.isNotBlank()) {
                        Text(
                            text = latestSaraCaption,
                            style = H4XTypography.captionMono.copy(fontSize = 10.sp),
                            color = palette.secondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                Text(
                    text = if (saraActive) "STOP" else "MIC",
                    style = H4XTypography.captionMono.copy(fontWeight = FontWeight.Bold),
                    color = if (saraActive) palette.warning else palette.accentCyan
                )
            }
            Spacer(modifier = Modifier.height(10.dp))
        } else {
            SettingsTopBar(title = "Plugin Sara Studio", backLabel = "Done", onBack = onBack)
        }

        // Studio 4-tab bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            StudioTab.entries.forEach { tab ->
                val selected = activeTab == tab
                val label = when (tab) {
                    StudioTab.LOGS -> "Logs (${logs.size})"
                    else -> tab.label
                }
                Text(
                    text = label,
                    style = H4XTypography.captionMono.copy(
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal
                    ),
                    color = if (selected) palette.accentCyan else palette.primary.copy(alpha = 0.72f),
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(
                            if (selected) palette.accentCyan.copy(alpha = 0.18f)
                            else Color.Black.copy(alpha = 0.34f)
                        )
                        .border(
                            1.dp,
                            if (selected) palette.accentCyan else Color.White.copy(alpha = 0.16f),
                            RoundedCornerShape(10.dp)
                        )
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) { PluginStudioBridge.setTab(tab) }
                        .padding(horizontal = 12.dp, vertical = 7.dp)
                )
            }
        }

        if (bridgeStatus.isNotBlank()) {
            Spacer(modifier = Modifier.height(7.dp))
            Text(
                text = bridgeStatus,
                style = H4XTypography.captionMono,
                color = palette.accentCyan,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis
            )
        }

        Spacer(modifier = Modifier.height(10.dp))

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            when (activeTab) {
                // ===== TAB 1: PLUGINS =====
                StudioTab.PLUGINS -> {
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        PluginChip("+ Upload ZIP / File", palette.accentCyan) {
                            pluginFilePicker.launch(arrayOf("*/*"))
                        }
                        PluginChip("+ GitHub", palette.accentViolet) {
                            showGithubBox = !showGithubBox
                        }
                        PluginChip("Setup FFmpeg", palette.success) {
                            executePlugin("termux-media-setup", "Setup FFmpeg", "install")
                        }
                        PluginChip("Defaults", palette.accentMagenta) {
                            manager.ensureBundledPluginsInstalled(forceOverwrite = true)
                            PluginStudioBridge.setStatus("Restored 4 built-in video & media plugins.")
                        }
                    }

                    if (showGithubBox) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            StudioField(
                                value = githubUrl,
                                placeholder = "owner/repo or https://github.com/...",
                                onValueChange = { githubUrl = it },
                                modifier = Modifier.weight(1f)
                            )
                            PluginChip(if (busy) "..." else "Install", palette.accentViolet) {
                                if (githubUrl.isNotBlank() && !busy) {
                                    busy = true
                                    val t = githubUrl.trim()
                                    PluginStudioBridge.setStatus("Downloading plugin from GitHub…")
                                    scope.launch {
                                        val res = withContext(Dispatchers.IO) { manager.installFromGitHub(t) }
                                        busy = false
                                        res.fold(
                                            onSuccess = { ids ->
                                                githubUrl = ""
                                                showGithubBox = false
                                                val msg = "Installed from GitHub: ${ids.joinToString(", ")}"
                                                PluginStudioBridge.setStatus(msg)
                                                PluginStudioBridge.appendLog("github", true, msg)
                                            },
                                            onFailure = { e ->
                                                val msg = "GitHub failed: ${e.message}"
                                                PluginStudioBridge.setStatus(msg)
                                                PluginStudioBridge.appendLog("github", false, msg)
                                            }
                                        )
                                    }
                                }
                            }
                        }
                    }

                    val pending = customRunTarget
                    if (pending != null) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(Color.Black.copy(alpha = 0.65f))
                                .border(1.5.dp, palette.accentCyan, RoundedCornerShape(14.dp))
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                "Confirm Run: ${pending.manifest.name}",
                                style = H4XTypography.bodyMedium.copy(fontWeight = FontWeight.Bold),
                                color = palette.accentCyan
                            )
                            StudioField(
                                value = customRunArgs,
                                placeholder = "Script args (e.g. check or reels /sdcard/in.mp4)",
                                onValueChange = { customRunArgs = it }
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                PluginChip("Confirm & Run", palette.success) {
                                    val id = pending.manifest.id
                                    val nm = pending.manifest.name
                                    val a = customRunArgs
                                    customRunTarget = null
                                    customRunArgs = ""
                                    executePlugin(id, nm, a)
                                }
                                PluginChip("Cancel", palette.warning) {
                                    customRunTarget = null
                                    customRunArgs = ""
                                }
                            }
                        }
                    }

                    plugins.forEach { plugin ->
                        val badgeColor = when (plugin.manifest.category.uppercase()) {
                            "VIDEO" -> palette.accentCyan
                            "CAPTIONS" -> palette.accentViolet
                            "THUMBNAIL" -> palette.accentMagenta
                            "SETUP" -> palette.success
                            else -> palette.warning
                        }
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(Color.Black.copy(alpha = 0.44f))
                                .border(
                                    1.dp,
                                    if (plugin.enabled) badgeColor.copy(alpha = 0.5f) else Color.White.copy(alpha = 0.14f),
                                    RoundedCornerShape(14.dp)
                                )
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Text(plugin.manifest.category.uppercase(), style = H4XTypography.captionMono.copy(fontSize = 9.sp, fontWeight = FontWeight.Bold), color = badgeColor)
                                        Text(if (plugin.bundled) "BUILT-IN" else "IMPORTED", style = H4XTypography.captionMono.copy(fontSize = 9.sp), color = palette.secondary)
                                    }
                                    Text(plugin.manifest.name, style = H4XTypography.bodyMedium.copy(fontWeight = FontWeight.Bold), color = palette.primary)
                                }
                                MonochromeSwitch(
                                    checked = plugin.enabled,
                                    onCheckedChange = { manager.setPluginEnabled(plugin.manifest.id, it) }
                                )
                            }
                            Text(plugin.manifest.description, style = H4XTypography.bodyLight, color = palette.primary.copy(alpha = 0.88f))
                            Row(
                                modifier = Modifier.horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                if (plugin.manifest.category.equals("VIDEO", true)) {
                                    PluginChip("Open Studio", palette.accentCyan) {
                                        PluginStudioBridge.setTab(StudioTab.EDITOR)
                                    }
                                }
                                if (plugin.scriptFiles.isNotEmpty() || plugin.manifest.entryScript.isNotBlank()) {
                                    PluginChip("Run", palette.success) {
                                        customRunTarget = plugin
                                        customRunArgs = plugin.manifest.actions.firstOrNull()?.substringBefore(" <").orEmpty()
                                    }
                                }
                                PluginChip("Edit SKILL", badgeColor) {
                                    PluginStudioBridge.selectPlugin(plugin.manifest.id)
                                    editSkillMode = true
                                    PluginStudioBridge.setTab(StudioTab.SKILLS)
                                }
                                if (!plugin.bundled) {
                                    PluginChip("Delete", palette.warning) {
                                        manager.deletePlugin(plugin.manifest.id)
                                        PluginStudioBridge.setStatus("Deleted ${plugin.manifest.name}.")
                                    }
                                }
                            }
                        }
                    }
                }

                // ===== TAB 2: VISUAL VIDEO EDITOR =====
                StudioTab.EDITOR -> {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(Color.Black.copy(alpha = 0.45f))
                            .border(1.dp, palette.accentCyan.copy(alpha = 0.45f), RoundedCornerShape(14.dp))
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text("1. Input Video", style = H4XTypography.statusMono.copy(fontWeight = FontWeight.Bold), color = palette.accentCyan)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            StudioField(
                                value = videoPath,
                                placeholder = "/sdcard/DCIM/Camera/video.mp4",
                                onValueChange = { PluginStudioBridge.setVideoPath(it) },
                                modifier = Modifier.weight(1f)
                            )
                            PluginChip("Pick Video", palette.accentCyan) {
                                videoPicker.launch(arrayOf("video/*"))
                            }
                        }
                        Text(
                            "Or Share any video from Gallery directly into 'Plugin Sara'!",
                            style = H4XTypography.captionMono.copy(fontSize = 10.sp),
                            color = palette.secondary
                        )
                    }

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(Color.Black.copy(alpha = 0.45f))
                            .border(1.dp, palette.accentViolet.copy(alpha = 0.42f), RoundedCornerShape(14.dp))
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text("2. Choose Edit Action (FFmpeg Plugin)", style = H4XTypography.statusMono.copy(fontWeight = FontWeight.Bold), color = palette.accentViolet)
                        val actions = listOf(
                            "reels" to "9:16 Reel",
                            "trim" to "Trim",
                            "speed" to "Speed",
                            "filter" to "Filter",
                            "text" to "Text Overlay",
                            "music" to "Add Music",
                            "subtitles" to "Subtitles",
                            "thumbnail" to "Cover Thumb",
                            "audio" to "Extract MP3",
                            "compress" to "Compress"
                        )
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            actions.forEach { (key, label) ->
                                val active = selectedAction == key
                                PluginChip(label, if (active) palette.accentCyan else palette.secondary) {
                                    PluginStudioBridge.setAction(key)
                                    param1 = when (key) {
                                        "trim" -> "0"
                                        "speed" -> "1.5"
                                        "filter" -> "cyberpunk"
                                        "text" -> "Sara Edit"
                                        "thumbnail" -> "H4X"
                                        else -> ""
                                    }
                                    param2 = when (key) {
                                        "trim" -> "15"
                                        "music" -> "0.25"
                                        else -> ""
                                    }
                                }
                            }
                        }

                        when (selectedAction) {
                            "trim" -> {
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    StudioField(param1, "Start sec (0)", { param1 = it }, Modifier.weight(1f))
                                    StudioField(param2, "Duration sec (15)", { param2 = it }, Modifier.weight(1f))
                                }
                            }
                            "speed" -> StudioField(param1, "Factor (0.5 slow, 1.5 fast, 2.0 hyper)", { param1 = it })
                            "filter" -> {
                                StudioField(param1, "cinematic | warm | cool | bw | cyberpunk", { param1 = it })
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    listOf("cinematic", "warm", "cool", "bw", "cyberpunk").forEach { st ->
                                        PluginChip(st, palette.accentMagenta) { param1 = st }
                                    }
                                }
                            }
                            "text" -> StudioField(param1, "Overlay / watermark text", { param1 = it })
                            "music" -> {
                                StudioField(param1, "Audio path (/sdcard/Download/bg.mp3)", { param1 = it })
                                StudioField(param2, "Music volume (0.25)", { param2 = it })
                            }
                            "subtitles" -> StudioField(param1, "Subtitle .srt path", { param1 = it })
                            "thumbnail" -> StudioField(param1, "Cover title text", { param1 = it })
                            else -> Unit
                        }

                        Spacer(modifier = Modifier.height(2.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            PluginChip(if (busy) "Rendering…" else "▶ Render Video", palette.success) {
                                if (!busy) runVisualVideoAction()
                            }
                            PluginChip("Setup FFmpeg", palette.accentCyan) {
                                executePlugin("termux-media-setup", "Setup FFmpeg", "install")
                            }
                        }
                        Text(
                            "Output saves directly to /sdcard/Movies/H4X_Edits/ (shows in Phone Gallery).",
                            style = H4XTypography.captionMono.copy(fontSize = 10.sp),
                            color = palette.secondary
                        )
                    }
                }

                // ===== TAB 3: LIVE SKILL.MD / PLUGIN.JSON EDITOR =====
                StudioTab.SKILLS -> {
                    Text("Select plugin to edit live:", style = H4XTypography.captionMono, color = palette.secondary)
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        plugins.forEach { p ->
                            val active = p.manifest.id == activeEditPlugin?.manifest?.id
                            PluginChip(p.manifest.name, if (active) palette.accentCyan else palette.secondary) {
                                PluginStudioBridge.selectPlugin(p.manifest.id)
                            }
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PluginChip("SKILL.md", if (editSkillMode) palette.accentViolet else palette.secondary) {
                            editSkillMode = true
                        }
                        PluginChip("plugin.json", if (!editSkillMode) palette.accentViolet else palette.secondary) {
                            editSkillMode = false
                        }
                        PluginChip("Save Changes", palette.success) {
                            val targetId = activeEditPlugin?.manifest?.id ?: return@PluginChip
                            val res = if (editSkillMode) {
                                manager.updateSkillMarkdown(targetId, editorDraft)
                            } else {
                                manager.updateManifestJson(targetId, editorDraft)
                            }
                            res.fold(
                                onSuccess = {
                                    val msg = "Saved ${if (editSkillMode) "SKILL.md" else "plugin.json"} for $targetId!"
                                    PluginStudioBridge.setStatus(msg)
                                    PluginStudioBridge.appendLog("editor", true, msg)
                                },
                                onFailure = { e ->
                                    PluginStudioBridge.setStatus("Save failed: ${e.message}")
                                }
                            )
                        }
                    }

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(280.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color.Black.copy(alpha = 0.56f))
                            .border(1.dp, palette.accentViolet.copy(alpha = 0.45f), RoundedCornerShape(12.dp))
                            .padding(12.dp)
                    ) {
                        BasicTextField(
                            value = editorDraft,
                            onValueChange = { editorDraft = it },
                            textStyle = H4XTypography.captionMono.copy(color = palette.primary),
                            cursorBrush = SolidColor(palette.accentCyan),
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                }

                // ===== TAB 4: LIVE OUTPUT LOGS =====
                StudioTab.LOGS -> {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Live runs from Touch & Sara Voice", style = H4XTypography.captionMono, color = palette.secondary)
                        PluginChip("Clear", palette.warning) { PluginStudioBridge.clearLogs() }
                    }
                    if (logs.isEmpty()) {
                        Text(
                            "No plugin runs yet. Try Video Editor or ask Sara by voice!",
                            style = H4XTypography.bodyLight,
                            color = palette.secondary
                        )
                    }
                    logs.forEach { entry ->
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(Color.Black.copy(alpha = 0.42f))
                                .border(
                                    1.dp,
                                    if (entry.ok) palette.success.copy(alpha = 0.35f) else palette.warning.copy(alpha = 0.45f),
                                    RoundedCornerShape(10.dp)
                                )
                                .padding(10.dp)
                        ) {
                            Text(
                                text = "${entry.source} · ${fmt.format(Date(entry.atMs))}",
                                style = H4XTypography.captionMono.copy(fontSize = 10.sp, fontWeight = FontWeight.Bold),
                                color = if (entry.ok) palette.success else palette.warning
                            )
                            Text(
                                text = entry.message,
                                style = H4XTypography.captionMono,
                                color = palette.primary
                            )
                        }
                    }
                }
            }
            Spacer(modifier = Modifier.height(18.dp))
        }
    }
}

@Composable
private fun StudioField(
    value: String,
    placeholder: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalH4XPalette.current
    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(Color.Black.copy(alpha = 0.45f))
            .border(1.dp, Color.White.copy(alpha = 0.22f), RoundedCornerShape(10.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp)
    ) {
        if (value.isEmpty()) {
            Text(placeholder, style = H4XTypography.captionMono, color = palette.secondary)
        }
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            textStyle = H4XTypography.statusMono.copy(color = palette.primary),
            cursorBrush = SolidColor(palette.accentCyan),
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
    }
}

@Composable
private fun PluginChip(
    label: String,
    accent: Color,
    onClick: () -> Unit
) {
    Text(
        text = label,
        style = H4XTypography.captionMono.copy(fontWeight = FontWeight.Bold),
        color = accent,
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(accent.copy(alpha = 0.14f))
            .border(1.dp, accent.copy(alpha = 0.50f), RoundedCornerShape(10.dp))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick
            )
            .padding(horizontal = 11.dp, vertical = 6.dp)
    )
}
