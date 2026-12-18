package com.h4x.assistant.ui.agent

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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.h4x.assistant.agent.AgentAuthStore
import com.h4x.assistant.agent.AgentAuthStore.AiProvider
import com.h4x.assistant.agent.AgentAuthStore.ConnectionStatus
import com.h4x.assistant.tools.TermuxBridge
import com.h4x.assistant.ui.theme.H4XTypography
import com.h4x.assistant.ui.theme.LocalH4XPalette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Multi-user borderless Liquid Glass "AI Account & Login" screen backed by EncryptedSharedPreferences.
 */
@Composable
fun AgentAuthScreen(
    authStore: AgentAuthStore,
    onBack: () -> Unit
) {
    val palette = LocalH4XPalette.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val termuxBridge = remember { TermuxBridge(context.applicationContext) }
    val authState by authStore.state.collectAsState()

    var editingProvider by remember { mutableStateOf(authState.activeProvider) }
    var feedbackMsg by remember { mutableStateOf<String?>(null) }

    val activeSnap = authState.providers[editingProvider]
        ?: AgentAuthStore.ProviderSnapshot(
            provider = editingProvider,
            status = ConnectionStatus.NOT_LOGGED_IN,
            maskedKey = "not set",
            selectedModel = editingProvider.defaultModel,
            endpointUrl = editingProvider.defaultEndpoint,
            cliAuthDetected = false
        )

    var keyDraft by remember(editingProvider) { mutableStateOf("") }
    var endpointDraft by remember(editingProvider) { mutableStateOf(activeSnap.endpointUrl) }
    var customModelDraft by remember(editingProvider) { mutableStateOf(activeSnap.selectedModel) }
    var showKey by remember(editingProvider) { mutableStateOf(false) }

    var ghRepo by remember { mutableStateOf(authState.github.repo) }
    var ghBranch by remember { mutableStateOf(authState.github.branch) }
    var ghWorkflow by remember { mutableStateOf(authState.github.workflowFile) }
    var ghDir by remember { mutableStateOf(authState.github.projectDir) }
    var ghTokenDraft by remember { mutableStateOf("") }

    val glassBrush = if (palette.isDark) {
        Brush.verticalGradient(listOf(Color(0xD80A121C), Color(0xEC04070B)))
    } else {
        Brush.verticalGradient(listOf(Color(0xE8F8FAFC), Color(0xFFE2E8F0)))
    }
    val cyanAccent = if (palette.isDark) Color(0xFF38BDF8) else Color(0xFF0284C7)
    val greenAccent = if (palette.isDark) Color(0xFF4ADE80) else Color(0xFF15803D)
    val redAccent = Color(0xFFF87171)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.background)
            .safeDrawingPadding()
            .padding(horizontal = 20.dp, vertical = 12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "ai account & login",
                style = H4XTypography.titleLight.copy(fontWeight = FontWeight.Medium),
                color = palette.primary
            )
            Text(
                text = "done",
                style = H4XTypography.statusMono,
                color = cyanAccent,
                modifier = Modifier
                    .clip(RoundedCornerShape(99.dp))
                    .background(palette.secondary.copy(alpha = 0.14f))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onBack
                    )
                    .padding(horizontal = 12.dp, vertical = 6.dp)
            )
        }

        if (!feedbackMsg.isNullOrBlank()) {
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = feedbackMsg.orEmpty(),
                style = H4XTypography.statusMono.copy(letterSpacing = 0.8.sp),
                color = greenAccent
            )
        }

        Spacer(modifier = Modifier.height(12.dp))

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Provider cards overview
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(glassBrush)
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "select provider",
                    style = H4XTypography.statusMono,
                    color = palette.secondary
                )
                AiProvider.entries.forEach { provider ->
                    val snap = authState.providers[provider]
                    val isSelectedForAgent = authState.activeProvider == provider
                    val isEditing = editingProvider == provider
                    val statusText = when (snap?.status) {
                        ConnectionStatus.CONNECTED -> "connected"
                        ConnectionStatus.CLI_AUTH -> "cli auth"
                        else -> "not logged in"
                    }
                    val statusColor = when (snap?.status) {
                        ConnectionStatus.CONNECTED -> greenAccent
                        ConnectionStatus.CLI_AUTH -> cyanAccent
                        else -> palette.secondary
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(
                                if (isEditing) cyanAccent.copy(alpha = 0.16f)
                                else palette.secondary.copy(alpha = 0.08f)
                            )
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null
                            ) {
                                editingProvider = provider
                                authStore.setActiveProvider(provider)
                                feedbackMsg = "active agent: ${provider.displayName}"
                            }
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = provider.displayName,
                                    style = H4XTypography.bodyLight.copy(fontSize = 14.5.sp),
                                    color = palette.primary
                                )
                                if (isSelectedForAgent) {
                                    Text(
                                        text = "active",
                                        style = H4XTypography.statusMono.copy(fontSize = 9.5.sp, letterSpacing = 1.sp),
                                        color = cyanAccent,
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(99.dp))
                                            .background(cyanAccent.copy(alpha = 0.16f))
                                            .padding(horizontal = 7.dp, vertical = 2.dp)
                                    )
                                }
                            }
                            Text(
                                text = "${snap?.selectedModel ?: provider.defaultModel} · ${snap?.maskedKey ?: "not set"}",
                                style = H4XTypography.statusMono.copy(fontSize = 10.sp, letterSpacing = 0.5.sp),
                                color = palette.secondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Text(
                            text = statusText,
                            style = H4XTypography.statusMono.copy(fontSize = 10.sp, letterSpacing = 0.8.sp),
                            color = statusColor
                        )
                    }
                }
            }

            // Provider credential editor
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(glassBrush)
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "${editingProvider.displayName.lowercase()} credentials",
                    style = H4XTypography.statusMono,
                    color = cyanAccent
                )
                Text(
                    text = editingProvider.subtitle,
                    style = H4XTypography.bodyLight.copy(fontSize = 12.5.sp),
                    color = palette.secondary
                )
                if (editingProvider == AiProvider.GEMINI) {
                    Text(
                        text = "Separate from H4X Voice API key. Signs into your Google account via official Gemini CLI OAuth (Antigravity 'agy' hub requires AntiGem/desktop private runtime).",
                        style = H4XTypography.statusMono.copy(fontSize = 9.5.sp, letterSpacing = 0.4.sp),
                        color = palette.secondary.copy(alpha = 0.85f)
                    )
                }

                val oauthBtnLabel = when (editingProvider) {
                    AiProvider.GEMINI -> "login with google account"
                    AiProvider.OPENAI -> "login with chatgpt account"
                    AiProvider.ANTHROPIC -> "login with claude account"
                    AiProvider.CUSTOM -> "login opencode cli"
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    AuthActionChip(oauthBtnLabel, cyanAccent, cyanAccent.copy(alpha = 0.18f)) {
                        scope.launch {
                            withContext(Dispatchers.IO) {
                                termuxBridge.runCommand(editingProvider.termuxInstallHint, background = false)
                            }
                            authStore.refresh()
                        }
                        feedbackMsg = "opened Termux for ${editingProvider.displayName} account login"
                    }
                    AuthActionChip("re-check auth", palette.secondary, palette.secondary.copy(alpha = 0.12f)) {
                        authStore.refresh()
                        feedbackMsg = "refreshed Termux CLI auth status"
                    }
                }

                AuthInputField(
                    label = "or separate api key (isolated from voice key)",
                    placeholder = if (activeSnap.maskedKey == "not set") "paste api key..." else "saved: ${activeSnap.maskedKey} (enter to replace)",
                    value = keyDraft,
                    onValueChange = { keyDraft = it },
                    secret = !showKey
                )

                if (editingProvider == AiProvider.CUSTOM || editingProvider == AiProvider.OPENAI) {
                    AuthInputField(
                        label = "api base url",
                        placeholder = editingProvider.defaultEndpoint,
                        value = endpointDraft,
                        onValueChange = { endpointDraft = it },
                        secret = false
                    )
                }

                Text(
                    text = "model",
                    style = H4XTypography.statusMono.copy(fontSize = 10.5.sp),
                    color = palette.secondary
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    editingProvider.availableModels.forEach { mdl ->
                        val selected = customModelDraft == mdl
                        Text(
                            text = mdl,
                            style = H4XTypography.statusMono.copy(fontSize = 10.5.sp, letterSpacing = 0.4.sp),
                            color = if (selected) cyanAccent else palette.secondary,
                            modifier = Modifier
                                .clip(RoundedCornerShape(99.dp))
                                .background(
                                    if (selected) cyanAccent.copy(alpha = 0.18f)
                                    else palette.secondary.copy(alpha = 0.10f)
                                )
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null
                                ) {
                                    customModelDraft = mdl
                                    authStore.saveProviderConfig(editingProvider, null, mdl, endpointDraft)
                                    feedbackMsg = "model set: $mdl"
                                }
                                .padding(horizontal = 10.dp, vertical = 5.dp)
                        )
                    }
                }

                if (editingProvider == AiProvider.CUSTOM) {
                    AuthInputField(
                        label = "custom model id",
                        placeholder = "e.g. qwen2.5-coder:7b",
                        value = customModelDraft,
                        onValueChange = { customModelDraft = it },
                        secret = false
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    AuthActionChip("save", greenAccent, greenAccent.copy(alpha = 0.16f)) {
                        authStore.saveProviderConfig(
                            provider = editingProvider,
                            apiKey = if (keyDraft.isNotBlank()) keyDraft else null,
                            model = customModelDraft,
                            endpointUrl = endpointDraft
                        )
                        authStore.setActiveProvider(editingProvider)
                        keyDraft = ""
                        feedbackMsg = "saved ${editingProvider.displayName}"
                    }
                    AuthActionChip(if (showKey) "hide key" else "show key", palette.primary, palette.secondary.copy(alpha = 0.14f)) {
                        showKey = !showKey
                    }
                    AuthActionChip("clear key", redAccent, redAccent.copy(alpha = 0.14f)) {
                        authStore.clearProvider(editingProvider)
                        keyDraft = ""
                        feedbackMsg = "cleared ${editingProvider.displayName}"
                    }
                }
            }

            // GitHub Cloud APK Build Config
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(glassBrush)
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "github cloud apk build",
                    style = H4XTypography.statusMono,
                    color = cyanAccent
                )
                AuthInputField(
                    label = "repository (owner/repo)",
                    placeholder = "username/my-android-app",
                    value = ghRepo,
                    onValueChange = { ghRepo = it },
                    secret = false
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(modifier = Modifier.weight(1f)) {
                        AuthInputField("branch", "main", ghBranch, { ghBranch = it }, secret = false)
                    }
                    Box(modifier = Modifier.weight(1f)) {
                        AuthInputField("workflow", "build.yml", ghWorkflow, { ghWorkflow = it }, secret = false)
                    }
                }
                AuthInputField(
                    label = "termux project directory",
                    placeholder = "/data/data/com.termux/files/home/projects",
                    value = ghDir,
                    onValueChange = { ghDir = it },
                    secret = false
                )
                AuthInputField(
                    label = "github personal access token (repo + workflow)",
                    placeholder = if (authState.github.hasToken) "saved: ${authState.github.maskedToken}" else "ghp_...",
                    value = ghTokenDraft,
                    onValueChange = { ghTokenDraft = it },
                    secret = true
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AuthActionChip("save github", greenAccent, greenAccent.copy(alpha = 0.16f)) {
                        authStore.saveGitHubConfig(
                            token = if (ghTokenDraft.isNotBlank()) ghTokenDraft else null,
                            repo = ghRepo,
                            branch = ghBranch,
                            workflowFile = ghWorkflow,
                            projectDir = ghDir
                        )
                        ghTokenDraft = ""
                        feedbackMsg = "saved GitHub build config"
                    }
                    AuthActionChip("clear token", redAccent, redAccent.copy(alpha = 0.14f)) {
                        authStore.saveGitHubConfig("", ghRepo, ghBranch, ghWorkflow, ghDir)
                        ghTokenDraft = ""
                        feedbackMsg = "cleared GitHub token"
                    }
                }
            }

            // Full Logout button
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(redAccent.copy(alpha = 0.14f))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) {
                        authStore.logoutAll()
                        keyDraft = ""
                        ghTokenDraft = ""
                        ghRepo = ""
                        feedbackMsg = "logged out & cleared all encrypted keys"
                    }
                    .padding(vertical = 14.dp),
                horizontalArrangement = Arrangement.Center
            ) {
                Text(
                    text = "logout / clear all keys",
                    style = H4XTypography.statusMono,
                    color = redAccent
                )
            }
            Spacer(modifier = Modifier.height(12.dp))
        }
    }
}

@Composable
private fun AuthInputField(
    label: String,
    placeholder: String,
    value: String,
    onValueChange: (String) -> Unit,
    secret: Boolean
) {
    val palette = LocalH4XPalette.current
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            text = label,
            style = H4XTypography.statusMono.copy(fontSize = 10.sp, letterSpacing = 0.5.sp),
            color = palette.secondary
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(if (palette.isDark) Color(0xFF0E1621) else Color(0x14000000))
                .padding(horizontal = 12.dp, vertical = 10.dp)
        ) {
            if (value.isEmpty()) {
                Text(
                    text = placeholder,
                    style = H4XTypography.bodyLight.copy(fontSize = 13.sp),
                    color = palette.secondary.copy(alpha = 0.7f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                singleLine = true,
                visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
                textStyle = H4XTypography.bodyLight.copy(fontSize = 13.sp, color = palette.primary),
                cursorBrush = SolidColor(palette.primary),
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

@Composable
private fun AuthActionChip(
    label: String,
    fg: Color,
    bg: Color,
    onClick: () -> Unit
) {
    Text(
        text = label,
        style = H4XTypography.statusMono.copy(fontSize = 10.5.sp, letterSpacing = 0.6.sp),
        color = fg,
        modifier = Modifier
            .clip(RoundedCornerShape(99.dp))
            .background(bg)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick
            )
            .padding(horizontal = 12.dp, vertical = 7.dp)
    )
}
