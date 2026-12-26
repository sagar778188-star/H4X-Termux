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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import com.h4x.assistant.tools.TermuxBridge
import com.h4x.assistant.ui.theme.H4XTypography
import com.h4x.assistant.ui.theme.LocalH4XPalette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Claude-style Plugins & Video Editing Packs Hub:
 * - Upload .zip / .md / .json / .py / .sh plugin packs from phone storage
 * - Install plugins straight from a GitHub repo link
 * - Toggle ON/OFF, inspect SKILL.md, delete, and run video/media plugins in Termux with confirmation
 */
@Composable
fun PluginsScreen(onBack: () -> Unit) {
    val palette = LocalH4XPalette.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val manager = remember { PluginManager.get(context.applicationContext) }
    val termux = remember { TermuxBridge(context.applicationContext) }
    val plugins by manager.plugins.collectAsState()

    var status by remember { mutableStateOf("") }
    var githubUrl by remember { mutableStateOf("") }
    var showGithubBox by remember { mutableStateOf(false) }
    var expandedId by remember { mutableStateOf<String?>(null) }
    var runPluginTarget by remember { mutableStateOf<PluginManager.InstalledPlugin?>(null) }
    var runArgsDraft by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }

    val filePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            busy = true
            scope.launch {
                val res = withContext(Dispatchers.IO) { manager.importFromUri(uri) }
                busy = false
                status = res.fold(
                    onSuccess = { ids -> "Installed plugin(s): ${ids.joinToString(", ")}" },
                    onFailure = { e -> "Import failed: ${e.message ?: "error"}" }
                )
            }
        }
    }

    fun executePlugin(plugin: PluginManager.InstalledPlugin, args: String) {
        val cmdRes = manager.buildTermuxCommand(plugin.manifest.id, args)
        cmdRes.onFailure { e ->
            status = e.message ?: "Cannot run plugin."
            return
        }
        val cmd = cmdRes.getOrThrow()
        busy = true
        status = "Running ${plugin.manifest.name} in Termux…"
        scope.launch {
            val out = withContext(Dispatchers.IO) {
                termux.runCommand(cmd, background = true)
            }
            busy = false
            val ok = out.get("ok")?.asBoolean == true
            val stdout = out.get("stdout")?.asString?.trim().orEmpty()
            val stderr = out.get("stderr")?.asString?.trim().orEmpty()
            val hint = out.get("hint")?.asString?.trim().orEmpty()
            status = when {
                ok && stdout.isNotBlank() -> stdout.takeLast(300)
                ok -> "${plugin.manifest.name} finished."
                stderr.isNotBlank() -> "Error: ${stderr.takeLast(240)}"
                hint.isNotBlank() -> hint
                else -> "Plugin command failed. Check Termux setup."
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .padding(horizontal = 20.dp, vertical = 10.dp)
    ) {
        SettingsTopBar(title = "Plugins & Video Packs", backLabel = "Done", onBack = onBack)

        Text(
            text = "${plugins.count { it.enabled }} active / ${plugins.size} installed · Upload .zip, .md, .py, .sh or GitHub pack",
            style = H4XTypography.captionMono,
            color = palette.secondary
        )
        Spacer(modifier = Modifier.height(10.dp))

        // Top action buttons
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            PluginChip("+ Upload ZIP / File", palette.accentCyan) {
                filePicker.launch(arrayOf("*/*"))
            }
            PluginChip("+ GitHub", palette.accentViolet) {
                showGithubBox = !showGithubBox
            }
            PluginChip("Setup FFmpeg", palette.success) {
                manager.findPlugin("termux-media-setup")?.let { executePlugin(it, "install") }
            }
            PluginChip("Defaults", palette.accentMagenta) {
                manager.ensureBundledPluginsInstalled(forceOverwrite = true)
                status = "Restored 4 built-in video & media plugins."
            }
        }

        if (showGithubBox) {
            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color.Black.copy(alpha = 0.42f))
                        .border(1.dp, palette.accentViolet.copy(alpha = 0.5f), RoundedCornerShape(10.dp))
                        .padding(horizontal = 12.dp, vertical = 10.dp)
                ) {
                    if (githubUrl.isEmpty()) {
                        Text(
                            "owner/repo or https://github.com/...",
                            style = H4XTypography.captionMono,
                            color = palette.secondary
                        )
                    }
                    BasicTextField(
                        value = githubUrl,
                        onValueChange = { githubUrl = it },
                        textStyle = H4XTypography.statusMono.copy(color = palette.primary),
                        cursorBrush = SolidColor(palette.accentViolet),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                PluginChip(if (busy) "..." else "Install", palette.accentViolet) {
                    if (githubUrl.isNotBlank() && !busy) {
                        busy = true
                        status = "Downloading plugin from GitHub…"
                        val target = githubUrl.trim()
                        scope.launch {
                            val res = withContext(Dispatchers.IO) { manager.installFromGitHub(target) }
                            busy = false
                            status = res.fold(
                                onSuccess = { ids ->
                                    githubUrl = ""
                                    showGithubBox = false
                                    "Installed from GitHub: ${ids.joinToString(", ")}"
                                },
                                onFailure = { e -> "GitHub failed: ${e.message ?: "error"}" }
                            )
                        }
                    }
                }
            }
        }

        if (status.isNotBlank()) {
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = status,
                style = H4XTypography.captionMono,
                color = palette.accentCyan,
                maxLines = 4,
                overflow = TextOverflow.Ellipsis
            )
        }

        // Confirmation / Runner card
        val pending = runPluginTarget
        if (pending != null) {
            Spacer(modifier = Modifier.height(10.dp))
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
                    "Run Plugin: ${pending.manifest.name}",
                    style = H4XTypography.bodyMedium.copy(fontWeight = FontWeight.Bold),
                    color = palette.accentCyan
                )
                if (pending.manifest.actions.isNotEmpty()) {
                    Text(
                        "Quick examples:\n" + pending.manifest.actions.take(4).joinToString("\n") { "• $it" },
                        style = H4XTypography.captionMono,
                        color = palette.secondary
                    )
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color.Black.copy(alpha = 0.5f))
                        .border(1.dp, Color.White.copy(alpha = 0.25f), RoundedCornerShape(10.dp))
                        .padding(horizontal = 12.dp, vertical = 10.dp)
                ) {
                    if (runArgsDraft.isEmpty()) {
                        Text(
                            "Arguments (e.g. reels /sdcard/DCIM/v.mp4)",
                            style = H4XTypography.captionMono,
                            color = palette.secondary
                        )
                    }
                    BasicTextField(
                        value = runArgsDraft,
                        onValueChange = { runArgsDraft = it },
                        textStyle = H4XTypography.statusMono.copy(color = palette.primary),
                        cursorBrush = SolidColor(palette.accentCyan),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    PluginChip("Confirm & Run", palette.success) {
                        val p = pending
                        val a = runArgsDraft
                        runPluginTarget = null
                        runArgsDraft = ""
                        executePlugin(p, a)
                    }
                    PluginChip("Cancel", palette.warning) {
                        runPluginTarget = null
                        runArgsDraft = ""
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            plugins.forEach { plugin ->
                val isExpanded = expandedId == plugin.manifest.id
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
                        .background(Color.Black.copy(alpha = 0.42f))
                        .border(
                            1.dp,
                            if (plugin.enabled) badgeColor.copy(alpha = 0.48f) else Color.White.copy(alpha = 0.14f),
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
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = plugin.manifest.category.uppercase(),
                                    style = H4XTypography.captionMono.copy(fontSize = 9.sp, fontWeight = FontWeight.Bold),
                                    color = badgeColor
                                )
                                Text(
                                    text = if (plugin.bundled) "BUILT-IN" else "IMPORTED",
                                    style = H4XTypography.captionMono.copy(fontSize = 9.sp),
                                    color = palette.secondary
                                )
                            }
                            Text(
                                text = plugin.manifest.name,
                                style = H4XTypography.bodyMedium.copy(fontWeight = FontWeight.Bold),
                                color = palette.primary
                            )
                        }
                        MonochromeSwitch(
                            checked = plugin.enabled,
                            onCheckedChange = { manager.setPluginEnabled(plugin.manifest.id, it) }
                        )
                    }
                    Text(
                        text = plugin.manifest.description,
                        style = H4XTypography.bodyLight,
                        color = palette.primary.copy(alpha = 0.88f)
                    )
                    if (plugin.manifest.triggers.isNotEmpty()) {
                        Text(
                            text = "Triggers: ${plugin.manifest.triggers.take(6).joinToString(", ")}",
                            style = H4XTypography.captionMono,
                            color = palette.secondary
                        )
                    }

                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (plugin.scriptFiles.isNotEmpty() || plugin.manifest.entryScript.isNotBlank()) {
                            PluginChip("Run", palette.success) {
                                runPluginTarget = plugin
                                runArgsDraft = plugin.manifest.actions.firstOrNull()?.substringBefore(" <").orEmpty()
                            }
                        }
                        PluginChip(if (isExpanded) "Hide SKILL.md" else "SKILL.md", badgeColor) {
                            expandedId = if (isExpanded) null else plugin.manifest.id
                        }
                        if (!plugin.bundled) {
                            PluginChip("Delete", palette.warning) {
                                manager.deletePlugin(plugin.manifest.id)
                                status = "Deleted ${plugin.manifest.name}."
                            }
                        }
                    }

                    if (isExpanded) {
                        Text(
                            text = plugin.skillMarkdown.ifBlank { "(No SKILL.md content)" },
                            style = H4XTypography.captionMono,
                            color = palette.primary.copy(alpha = 0.85f),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(Color.Black.copy(alpha = 0.45f))
                                .padding(10.dp)
                        )
                        if (plugin.scriptFiles.isNotEmpty()) {
                            Text(
                                text = "Scripts: ${plugin.scriptFiles.joinToString(", ")}",
                                style = H4XTypography.captionMono,
                                color = palette.secondary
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
            .border(1.dp, accent.copy(alpha = 0.48f), RoundedCornerShape(10.dp))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick
            )
            .padding(horizontal = 11.dp, vertical = 6.dp)
    )
}
