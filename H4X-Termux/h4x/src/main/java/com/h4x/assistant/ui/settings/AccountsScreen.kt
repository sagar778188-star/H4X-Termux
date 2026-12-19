package com.h4x.assistant.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.h4x.assistant.agent.AgentProviders
import com.h4x.assistant.auth.AccountStore
import com.h4x.assistant.auth.GoogleAuth
import com.h4x.assistant.data.H4XPreferences
import com.h4x.assistant.tools.TermuxBridge
import com.h4x.assistant.ui.theme.H4XTypography
import com.h4x.assistant.ui.theme.LocalH4XPalette
import java.io.File

/**
 * Accounts & agents: sign in with Google (opens the browser, then returns here),
 * keep several accounts and switch between them, and pick which coding agent writes code.
 */
@Composable
fun AccountsScreen(
    onBack: () -> Unit,
    onOpenNotes: () -> Unit
) {
    val palette = LocalH4XPalette.current
    val context = LocalContext.current
    val store = remember { AccountStore.get(context) }
    val prefs = remember { H4XPreferences(context.applicationContext) }

    val accounts by store.accounts.collectAsState()
    val activeEmail by store.activeEmail.collectAsState()

    var status by remember { mutableStateOf("") }
    var signingIn by remember { mutableStateOf(false) }

    var clientId by remember { mutableStateOf(store.clientId()) }
    var clientSecret by remember { mutableStateOf(store.clientSecret()) }

    var provider by remember { mutableStateOf(prefs.getAgentProvider()) }
    var agentKey by remember(provider) { mutableStateOf(prefs.getAgentKey(provider).orEmpty()) }
    var agentModel by remember(provider) { mutableStateOf(prefs.getAgentModel(provider).orEmpty()) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.background)
            .safeDrawingPadding()
            .padding(horizontal = 24.dp, vertical = 12.dp)
    ) {
        SettingsTopBar(title = "accounts", backLabel = "done", onBack = onBack)
        Spacer(modifier = Modifier.height(8.dp))

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            SectionLabel("google accounts")

            val cliOauthFile = File("/data/data/com.termux/files/home/.gemini/oauth_creds.json")
            val cliConnected = cliOauthFile.exists()
            ActionRow(
                label = "gemini cli google login (no client id)",
                value = if (cliConnected) "connected · re-auth" else "sign in"
            ) {
                val bridge = TermuxBridge(context.applicationContext)
                if (!bridge.diagnoseStatus().bootstrapReady) {
                    status = "open Termux icon once first so setup completes"
                } else {
                    status = "opening Termux for official Google browser login..."
                    Thread {
                        bridge.runCommand(
                            command = "command -v gemini >/dev/null 2>&1 || { pkg install -y nodejs-lts && npm install -g @google/gemini-cli; }; gemini",
                            background = false
                        )
                    }.start()
                }
            }

            Text(
                text = "note: direct antigravity/antigem login belongs privately to the antigem app; for zero-key google login in H4X, use gemini cli above or your own oauth client below.",
                style = H4XTypography.statusMono,
                color = palette.secondary
            )

            if (accounts.isEmpty()) {
                Text(
                    text = "no account yet. add one to sign in with google.",
                    style = H4XTypography.bodyLight,
                    color = palette.secondary
                )
            }

            accounts.forEach { acc ->
                val isActive = acc.email.equals(activeEmail, ignoreCase = true)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(palette.secondary.copy(alpha = if (isActive) 0.16f else 0.09f))
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(CircleShape)
                                .background(palette.secondary.copy(alpha = 0.28f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = acc.name.take(1).uppercase().ifBlank { "?" },
                                style = H4XTypography.bodyLight,
                                color = palette.primary
                            )
                        }
                        Spacer(modifier = Modifier.size(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(text = acc.name, style = H4XTypography.bodyLight, color = palette.primary)
                            Text(text = acc.email, style = H4XTypography.statusMono, color = palette.secondary)
                        }
                        if (isActive) {
                            Text(text = "active", style = H4XTypography.statusMono, color = palette.primary)
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(22.dp)) {
                        if (!isActive) {
                            ActionText("switch") {
                                store.setActive(acc.email)
                                status = "using ${acc.email}"
                            }
                        }
                        ActionText("sign out") {
                            store.remove(acc.email)
                            status = "signed out ${acc.email}"
                        }
                    }
                }
            }

            ActionRow(
                label = "add google account",
                value = if (signingIn) "opening..." else "sign in"
            ) {
                if (signingIn) return@ActionRow
                store.saveClient(clientId, clientSecret)
                signingIn = true
                status = "opening google..."
                GoogleAuth.signIn(context) { result ->
                    signingIn = false
                    status = result.fold(
                        onSuccess = { "signed in as ${it.email}" },
                        onFailure = { "failed: ${(it.message ?: "error").take(80)}" }
                    )
                }
            }

            if (status.isNotBlank()) {
                Text(text = status, style = H4XTypography.statusMono, color = palette.secondary)
            }

            SectionLabel("google oauth client")
            Text(
                text = "create a Desktop-app OAuth client in Google Cloud Console and paste its id and secret.",
                style = H4XTypography.statusMono,
                color = palette.secondary
            )
            FieldBox(value = clientId, placeholder = "client id", onChange = { clientId = it.trim() })
            FieldBox(
                value = clientSecret,
                placeholder = "client secret",
                password = true,
                onChange = { clientSecret = it.trim() }
            )
            ActionText("save client") {
                store.saveClient(clientId, clientSecret)
                status = "client saved"
            }

            SectionLabel("coding agent")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AgentProviders.all.forEach { p ->
                    val selected = p == provider
                    Text(
                        text = AgentProviders.label(p),
                        style = H4XTypography.statusMono,
                        color = if (selected) palette.primary else palette.secondary,
                        modifier = Modifier
                            .clip(RoundedCornerShape(99.dp))
                            .background(palette.secondary.copy(alpha = if (selected) 0.24f else 0.09f))
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null
                            ) {
                                provider = p
                                prefs.setAgentProvider(p)
                            }
                            .padding(horizontal = 12.dp, vertical = 7.dp)
                    )
                }
            }

            if (provider == AgentProviders.GEMINI) {
                Text(
                    text = "gemini uses the active google account, or the api key from settings.",
                    style = H4XTypography.statusMono,
                    color = palette.secondary
                )
            } else {
                FieldBox(
                    value = agentKey,
                    placeholder = "${AgentProviders.label(provider)} api key",
                    password = true,
                    onChange = { agentKey = it.trim() }
                )
            }
            FieldBox(
                value = agentModel,
                placeholder = "model (default: ${AgentProviders.defaultModel(provider)})",
                onChange = { agentModel = it.trim() }
            )
            ActionText("save agent") {
                if (provider != AgentProviders.GEMINI) prefs.setAgentKey(provider, agentKey)
                prefs.setAgentModel(provider, agentModel)
                status = "agent saved"
            }

            ActionRow(label = "notes", value = "open", onClick = onOpenNotes)

            Spacer(modifier = Modifier.height(24.dp))
        }
    }
}

@Composable
private fun SectionLabel(text: String) {
    val palette = LocalH4XPalette.current
    Text(
        text = text,
        style = H4XTypography.statusMono,
        color = palette.secondary,
        modifier = Modifier.padding(top = 10.dp)
    )
}

@Composable
private fun ActionText(label: String, onClick: () -> Unit) {
    val palette = LocalH4XPalette.current
    Text(
        text = label,
        style = H4XTypography.statusMono,
        color = palette.primary,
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
private fun ActionRow(label: String, value: String, onClick: () -> Unit) {
    val palette = LocalH4XPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(palette.secondary.copy(alpha = 0.09f))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick
            )
            .padding(horizontal = 16.dp, vertical = 18.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(text = label, style = H4XTypography.bodyLight, color = palette.primary)
        Text(text = value, style = H4XTypography.statusMono, color = palette.secondary)
    }
}

@Composable
private fun FieldBox(
    value: String,
    placeholder: String,
    password: Boolean = false,
    onChange: (String) -> Unit
) {
    val palette = LocalH4XPalette.current
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(palette.secondary.copy(alpha = 0.12f))
            .padding(horizontal = 14.dp, vertical = 14.dp)
    ) {
        if (value.isEmpty()) {
            Text(text = placeholder, style = H4XTypography.statusMono, color = palette.secondary)
        }
        BasicTextField(
            value = value,
            onValueChange = onChange,
            singleLine = true,
            visualTransformation = if (password) PasswordVisualTransformation() else VisualTransformation.None,
            textStyle = H4XTypography.statusMono.copy(color = palette.primary),
            cursorBrush = SolidColor(palette.primary),
            modifier = Modifier.fillMaxWidth()
        )
    }
}
