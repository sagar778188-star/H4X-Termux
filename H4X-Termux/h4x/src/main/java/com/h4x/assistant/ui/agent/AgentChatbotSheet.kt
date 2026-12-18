package com.h4x.assistant.ui.agent

import android.app.Activity
import android.content.Intent
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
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
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.h4x.assistant.agent.AgentAuthStore
import com.h4x.assistant.agent.CodingAgentEngine
import com.h4x.assistant.agent.GitHubCloudBuilder
import com.h4x.assistant.agent.GitHubCloudBuilder.BuildProgress
import com.h4x.assistant.tools.TermuxBridge
import com.h4x.assistant.ui.theme.H4XTypography
import com.h4x.assistant.ui.theme.LocalH4XPalette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private enum class ApprovalState { PENDING, RUNNING, ALLOWED, DENIED }

@Immutable
private data class AgentChatMessage(
    val id: Long,
    val isUser: Boolean,
    val text: String,
    val proposedCommand: String? = null,
    val isDestructive: Boolean = false,
    val approvalState: ApprovalState = ApprovalState.PENDING,
    val commandOutput: String? = null,
    val buildProgress: BuildProgress? = null
)

private sealed interface MdSegment {
    data class Prose(val text: String) : MdSegment
    data class CodeBlock(val lang: String, val code: String) : MdSegment
}

/**
 * ChatGPT-style dark Liquid Glass AI Coding Chatbot with markdown code cards,
 * Termux Agent confirmation flow, voice input, and 1-tap GitHub Cloud APK build.
 */
@Composable
fun AgentChatbotSheet(
    authStore: AgentAuthStore,
    onOpenLogin: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalH4XPalette.current
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()

    val termuxBridge = remember { TermuxBridge(context.applicationContext) }
    val engine = remember { CodingAgentEngine(authStore, termuxBridge) }
    val cloudBuilder = remember { GitHubCloudBuilder(context.applicationContext, authStore, termuxBridge) }
    val authState by authStore.state.collectAsState()

    var agentMode by remember { mutableStateOf(true) }
    var draft by remember { mutableStateOf("") }
    var thinking by remember { mutableStateOf(false) }
    var nextId by remember { mutableLongStateOf(2L) }
    val messages = remember {
        mutableStateListOf(
            AgentChatMessage(
                id = 1L,
                isUser = false,
                text = "H4X Coding Agent ready. Switch between Chat Only or Termux Agent Mode, or tap 'build apk' for cloud builds."
            )
        )
    }
    val listState = rememberLazyListState()

    LaunchedEffect(messages.size, messages.lastOrNull()?.commandOutput, messages.lastOrNull()?.buildProgress) {
        if (messages.isNotEmpty()) {
            listState.animateScrollToItem(messages.lastIndex)
        }
    }

    val voiceLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { res ->
        if (res.resultCode == Activity.RESULT_OK) {
            val spoken = res.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
            if (!spoken.isNullOrBlank()) {
                draft = if (draft.isBlank()) spoken else "$draft $spoken"
            }
        }
    }

    val sheetBrush = if (palette.isDark) {
        Brush.verticalGradient(listOf(Color(0xE8070D14), Color(0xF2030508)))
    } else {
        Brush.verticalGradient(listOf(Color(0xECFFFFFF), Color(0xE0EBF1F7)))
    }
    val cyan = if (palette.isDark) Color(0xFF38BDF8) else Color(0xFF0284C7)
    val green = if (palette.isDark) Color(0xFF4ADE80) else Color(0xFF15803D)
    val amber = Color(0xFFFBBF24)
    val red = Color(0xFFF87171)

    fun updateMsg(id: Long, transform: (AgentChatMessage) -> AgentChatMessage) {
        val idx = messages.indexOfFirst { it.id == id }
        if (idx >= 0) {
            messages[idx] = transform(messages[idx])
        }
    }

    fun sendPrompt(rawPrompt: String) {
        val query = rawPrompt.trim()
        if (query.isEmpty() || thinking) return
        messages.add(AgentChatMessage(nextId++, isUser = true, text = query))
        thinking = true

        val history = messages.dropLast(1).map {
            CodingAgentEngine.ChatTurn(isUser = it.isUser, text = it.text)
        }
        val projectDir = authState.github.projectDir

        scope.launch {
            val resp = withContext(Dispatchers.IO) {
                engine.complete(history, query, agentMode, projectDir)
            }
            if (resp.ok) {
                messages.add(
                    AgentChatMessage(
                        id = nextId++,
                        isUser = false,
                        text = resp.text,
                        proposedCommand = resp.proposedCommand,
                        isDestructive = resp.isDestructive
                    )
                )
            } else {
                messages.add(
                    AgentChatMessage(
                        id = nextId++,
                        isUser = false,
                        text = resp.error ?: "Failed to reach provider."
                    )
                )
            }
            thinking = false
        }
    }

    fun runInTermuxWithFollowUp(msgId: Long, cmd: String, followUpWithAi: Boolean) {
        updateMsg(msgId) { it.copy(approvalState = ApprovalState.RUNNING) }
        val projectDir = authState.github.projectDir
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                termuxBridge.runCommand(cmd, background = true, workdir = projectDir)
            }
            val ok = res.get("ok")?.asBoolean == true
            val stdout = res.get("stdout")?.asString.orEmpty()
            val stderr = res.get("stderr")?.asString.orEmpty()
            val hint = res.get("hint")?.asString.orEmpty()
            val combined = buildString {
                if (stdout.isNotBlank()) appendLine(stdout.trimEnd())
                if (stderr.isNotBlank()) appendLine(stderr.trimEnd())
                if (!ok && hint.isNotBlank()) appendLine(hint)
            }.trim().ifBlank { if (ok) "ok (exit 0)" else "command failed" }

            updateMsg(msgId) {
                it.copy(approvalState = ApprovalState.ALLOWED, commandOutput = combined)
            }
            if (followUpWithAi && agentMode) {
                sendPrompt("Command `$cmd` finished with output:\n```\n${combined.take(2000)}\n```\nContinue or summarize briefly.")
            }
        }
    }

    fun launchCloudBuild() {
        if (thinking) return
        val buildMsgId = nextId++
        messages.add(
            AgentChatMessage(
                id = buildMsgId,
                isUser = false,
                text = "Cloud APK build started:",
                buildProgress = BuildProgress(BuildProgress.Phase.QUEUED, "Preparing GitHub Actions build...")
            )
        )
        scope.launch(Dispatchers.IO) {
            cloudBuilder.runBuild { prog ->
                scope.launch(Dispatchers.Main) {
                    updateMsg(buildMsgId) { it.copy(buildProgress = prog) }
                }
            }
        }
    }

    val activeSnap = authState.providers[authState.activeProvider]
    val mono = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 11.5.sp, lineHeight = 16.sp)

    Column(
        modifier = modifier
            .fillMaxSize()
            .clip(RoundedCornerShape(22.dp))
            .background(sheetBrush)
            .padding(horizontal = 12.dp, vertical = 10.dp)
    ) {
        // Chatbot Header
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "h4x coding agent",
                    style = H4XTypography.statusMono.copy(fontWeight = FontWeight.SemiBold),
                    color = cyan
                )
                Text(
                    text = "${authState.activeProvider.displayName} · ${activeSnap?.selectedModel ?: ""}",
                    style = mono.copy(fontSize = 10.sp),
                    color = palette.secondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                AgentPill(
                    label = if (agentMode) "termux agent" else "chat only",
                    fg = if (agentMode) green else palette.secondary,
                    bg = (if (agentMode) green else palette.secondary).copy(alpha = 0.16f)
                ) { agentMode = !agentMode }
                AgentPill("login", cyan, cyan.copy(alpha = 0.15f), onOpenLogin)
                AgentPill("hide", palette.primary, palette.secondary.copy(alpha = 0.15f), onClose)
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        // Scrollable Message List
        LazyColumn(
            state = listState,
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
        ) {
            items(messages, key = { it.id }) { msg ->
                AgentMessageBubble(
                    msg = msg,
                    isDark = palette.isDark,
                    primary = palette.primary,
                    secondary = palette.secondary,
                    cyan = cyan,
                    green = green,
                    amber = amber,
                    red = red,
                    mono = mono,
                    onCopyCode = { clipboard.setText(AnnotatedString(it)) },
                    onRunCode = { code ->
                        scope.launch(Dispatchers.IO) {
                            termuxBridge.runCommand(code, background = true, workdir = authState.github.projectDir)
                        }
                    },
                    onAllowCmd = { cmd -> runInTermuxWithFollowUp(msg.id, cmd, followUpWithAi = true) },
                    onDenyCmd = {
                        updateMsg(msg.id) {
                            it.copy(approvalState = ApprovalState.DENIED, commandOutput = "Denied by user.")
                        }
                    },
                    onInstallApk = { apk -> GitHubCloudBuilder.installApk(context, apk) }
                )
            }
            if (thinking) {
                item(key = "agent_thinking") {
                    Text(
                        text = "agent thinking...",
                        style = mono,
                        color = cyan,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp)
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(6.dp))

        // Quick Action Chips
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            AgentPill("fix error", palette.primary, palette.secondary.copy(alpha = 0.14f)) {
                sendPrompt("Inspect the current project error in ${authState.github.projectDir} and suggest a fix.")
            }
            AgentPill("create project", palette.primary, palette.secondary.copy(alpha = 0.14f)) {
                sendPrompt("Help me scaffold a clean starter project inside ${authState.github.projectDir}.")
            }
            AgentPill("build apk", green, green.copy(alpha = 0.16f)) {
                launchCloudBuild()
            }
            AgentPill("git status", cyan, cyan.copy(alpha = 0.14f)) {
                val id = nextId++
                messages.add(AgentChatMessage(id, isUser = false, text = "Git status:", proposedCommand = "git status"))
                runInTermuxWithFollowUp(id, "git status", followUpWithAi = false)
            }
            AgentPill("clear", palette.secondary, palette.secondary.copy(alpha = 0.10f)) {
                messages.clear()
            }
        }

        Spacer(modifier = Modifier.height(6.dp))

        // Input Box + Mic + Send
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(if (palette.isDark) Color(0xFF0E1520) else Color(0x16000000))
                .padding(horizontal = 12.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Box(modifier = Modifier.weight(1f)) {
                if (draft.isEmpty()) {
                    Text(
                        text = if (agentMode) "ask coding agent (termux enabled)..." else "ask coding chat...",
                        style = H4XTypography.bodyLight.copy(fontSize = 13.5.sp),
                        color = palette.secondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                BasicTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    maxLines = 3,
                    textStyle = H4XTypography.bodyLight.copy(fontSize = 13.5.sp, color = palette.primary),
                    cursorBrush = SolidColor(cyan),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = {
                        val txt = draft
                        draft = ""
                        sendPrompt(txt)
                    }),
                    modifier = Modifier.fillMaxWidth()
                )
            }

            AgentPill("mic", cyan, cyan.copy(alpha = 0.14f)) {
                val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    putExtra(RecognizerIntent.EXTRA_PROMPT, "Speak coding instruction")
                }
                runCatching { voiceLauncher.launch(intent) }
            }

            AgentPill(
                label = if (thinking) "..." else "send",
                fg = if (draft.isNotBlank() && !thinking) green else palette.secondary,
                bg = green.copy(alpha = if (draft.isNotBlank() && !thinking) 0.18f else 0.08f)
            ) {
                val txt = draft
                draft = ""
                sendPrompt(txt)
            }
        }
    }
}

@Composable
private fun AgentMessageBubble(
    msg: AgentChatMessage,
    isDark: Boolean,
    primary: Color,
    secondary: Color,
    cyan: Color,
    green: Color,
    amber: Color,
    red: Color,
    mono: TextStyle,
    onCopyCode: (String) -> Unit,
    onRunCode: (String) -> Unit,
    onAllowCmd: (String) -> Unit,
    onDenyCmd: () -> Unit,
    onInstallApk: (File) -> Unit
) {
    val bubbleBg = when {
        msg.isUser && isDark -> Color(0x2838BDF8)
        msg.isUser -> Color(0x180284C7)
        isDark -> Color(0x16FFFFFF)
        else -> Color(0x10000000)
    }
    val segments = remember(msg.text) { parseMarkdownCodeBlocks(msg.text) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(bubbleBg)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = if (msg.isUser) "you" else "agent",
            style = mono.copy(fontSize = 10.sp, fontWeight = FontWeight.SemiBold),
            color = if (msg.isUser) cyan else green
        )

        segments.forEach { seg ->
            when (seg) {
                is MdSegment.Prose -> {
                    if (seg.text.isNotBlank()) {
                        Text(
                            text = seg.text,
                            style = H4XTypography.bodyLight.copy(fontSize = 13.5.sp, lineHeight = 19.sp),
                            color = primary
                        )
                    }
                }
                is MdSegment.CodeBlock -> {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (isDark) Color(0xFF0A0F16) else Color(0xFFE2E8F0))
                            .padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = seg.lang.ifBlank { "code" },
                                style = mono.copy(fontSize = 10.sp),
                                color = secondary
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                AgentPill("copy", primary, secondary.copy(alpha = 0.16f)) {
                                    onCopyCode(seg.code)
                                }
                                AgentPill("run in termux", green, green.copy(alpha = 0.18f)) {
                                    onRunCode(seg.code)
                                }
                            }
                        }
                        Text(
                            text = seg.code,
                            style = mono,
                            color = if (isDark) Color(0xFFE2E8F0) else Color(0xFF0F172A),
                            modifier = Modifier.horizontalScroll(rememberScrollState())
                        )
                    }
                }
            }
        }

        val cmd = msg.proposedCommand
        if (!cmd.isNullOrBlank()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(if (isDark) Color(0xFF0C141E) else Color(0x16000000))
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = if (msg.isDestructive) "confirm command (modifies files/packages)" else "run in termux",
                    style = mono.copy(fontSize = 10.sp),
                    color = if (msg.isDestructive) amber else cyan
                )
                Text(text = "$ $cmd", style = mono, color = primary)

                when (msg.approvalState) {
                    ApprovalState.PENDING -> {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            AgentPill("allow", green, green.copy(alpha = 0.20f)) { onAllowCmd(cmd) }
                            AgentPill("deny", red, red.copy(alpha = 0.16f), onDenyCmd)
                        }
                    }
                    ApprovalState.RUNNING -> Text("running in termux...", style = mono, color = cyan)
                    ApprovalState.ALLOWED -> Text("executed", style = mono.copy(fontSize = 10.sp), color = green)
                    ApprovalState.DENIED -> Text("denied", style = mono.copy(fontSize = 10.sp), color = red)
                }

                if (!msg.commandOutput.isNullOrBlank()) {
                    Text(
                        text = msg.commandOutput,
                        style = mono.copy(fontSize = 10.5.sp),
                        color = if (isDark) Color(0xFFCBD5E1) else Color(0xFF1E293B),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (isDark) Color(0xFF05080D) else Color(0x12000000))
                            .padding(8.dp)
                    )
                }
            }
        }

        val build = msg.buildProgress
        if (build != null) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(if (isDark) Color(0xFF0C141E) else Color(0x16000000))
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                val color = when (build.phase) {
                    BuildProgress.Phase.READY -> green
                    BuildProgress.Phase.FAILED -> red
                    else -> cyan
                }
                Text(text = build.statusText, style = mono, color = color)
                if (!build.errorMessage.isNullOrBlank()) {
                    Text(text = build.errorMessage, style = mono.copy(fontSize = 10.sp), color = red)
                }
                if (!build.runUrl.isNullOrBlank()) {
                    Text(text = build.runUrl, style = mono.copy(fontSize = 9.5.sp), color = secondary)
                }
                if (build.phase == BuildProgress.Phase.READY && build.apkFile != null) {
                    AgentPill("download & install apk", green, green.copy(alpha = 0.22f)) {
                        onInstallApk(build.apkFile)
                    }
                }
            }
        }
    }
}

@Composable
private fun AgentPill(
    label: String,
    fg: Color,
    bg: Color,
    onClick: () -> Unit
) {
    Text(
        text = label,
        style = H4XTypography.statusMono.copy(fontSize = 10.sp, letterSpacing = 0.6.sp),
        color = fg,
        modifier = Modifier
            .clip(RoundedCornerShape(99.dp))
            .background(bg)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick
            )
            .padding(horizontal = 9.dp, vertical = 5.dp)
    )
}

private fun parseMarkdownCodeBlocks(raw: String): List<MdSegment> {
    val result = ArrayList<MdSegment>()
    val regex = Regex("""```([a-zA-Z0-9_-]*)\n([\s\S]*?)```""")
    var lastEnd = 0
    for (m in regex.findAll(raw)) {
        if (m.range.first > lastEnd) {
            result.add(MdSegment.Prose(raw.substring(lastEnd, m.range.first).trim()))
        }
        result.add(MdSegment.CodeBlock(m.groupValues[1], m.groupValues[2].trimEnd()))
        lastEnd = m.range.last + 1
    }
    if (lastEnd < raw.length) {
        result.add(MdSegment.Prose(raw.substring(lastEnd).trim()))
    }
    if (result.isEmpty() && raw.isNotBlank()) {
        result.add(MdSegment.Prose(raw.trim()))
    }
    return result
}
