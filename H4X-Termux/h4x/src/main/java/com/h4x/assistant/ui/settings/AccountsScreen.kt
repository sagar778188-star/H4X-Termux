package com.h4x.assistant.ui.settings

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
import androidx.compose.material3.AlertDialog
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.h4x.assistant.agent.AgentProviders
import com.h4x.assistant.auth.AccountStore
import com.h4x.assistant.auth.GoogleAuth
import com.h4x.assistant.data.H4XPreferences
import com.h4x.assistant.ui.theme.H4XTypography
import com.h4x.assistant.ui.theme.LocalH4XPalette

/**
 * Accounts & Agents UI matching a clean browser-login card workflow:
 * - Active account card with Ready badge, Sign out, and Switch
 * - Saved accounts switcher with Active / Switch / Remove / Add account
 * - "Sign In with Browser" confirmation dialog -> Chrome PKCE login -> auto-save & return
 * - Direct HTTPS coding agents (Gemini, DeepSeek, Qwen Offline, OpenAI/Codex, Claude) — zero Termux needed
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
    val activeAccount = accounts.firstOrNull { it.email.equals(activeEmail, ignoreCase = true) }

    var status by remember { mutableStateOf("") }
    var signingIn by remember { mutableStateOf(false) }
    var showSavedList by remember { mutableStateOf(false) }
    var showBrowserDialog by remember { mutableStateOf(false) }
    var showClientSetup by remember { mutableStateOf(store.clientId().isBlank()) }

    var clientId by remember { mutableStateOf(store.clientId()) }
    var clientSecret by remember { mutableStateOf(store.clientSecret()) }

    var provider by remember { mutableStateOf(prefs.getAgentProvider()) }
    var agentKey by remember(provider) { mutableStateOf(prefs.getAgentKey(provider).orEmpty()) }
    var agentModel by remember(provider) { mutableStateOf(prefs.getAgentModel(provider).orEmpty()) }

    fun launchBrowserSignIn() {
        if (signingIn) return
        store.saveClient(clientId, clientSecret)
        if (store.clientId().isBlank()) {
            showClientSetup = true
            status = "Paste your Google Cloud Desktop OAuth Client ID first (below)."
            return
        }
        signingIn = true
        status = "Opening Chrome for Google login..."
        GoogleAuth.signIn(context) { result ->
            signingIn = false
            status = result.fold(
                onSuccess = {
                    showSavedList = false
                    "Signed in & saved: ${it.email}"
                },
                onFailure = { "Login failed: ${(it.message ?: "error").take(80)}" }
            )
        }
    }

    if (showBrowserDialog) {
        AlertDialog(
            onDismissRequest = { showBrowserDialog = false },
            containerColor = Color(0xFF101826),
            title = {
                Text(
                    text = "Sign In with Browser",
                    color = Color.White,
                    fontWeight = FontWeight.Bold,
                    fontSize = 18.sp
                )
            },
            text = {
                Text(
                    text = "Sara will open Chrome so you can pick your Google account. Once authenticated, return to Sara and your account will be saved automatically (zero Termux setup).",
                    color = Color(0xFFCBD5E1),
                    fontSize = 13.sp,
                    lineHeight = 19.sp
                )
            },
            dismissButton = {
                Text(
                    text = "Cancel",
                    color = Color(0xFF94A3B8),
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .clickable { showBrowserDialog = false }
                        .padding(horizontal = 12.dp, vertical = 8.dp)
                )
            },
            confirmButton = {
                Text(
                    text = "Open Browser",
                    color = palette.accentCyan,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color(0x2238BDF8))
                        .clickable {
                            showBrowserDialog = false
                            launchBrowserSignIn()
                        }
                        .padding(horizontal = 14.dp, vertical = 8.dp)
                )
            }
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .padding(horizontal = 20.dp, vertical = 10.dp)
    ) {
        SettingsTopBar(title = "Accounts", backLabel = "Done", onBack = onBack)
        Spacer(modifier = Modifier.height(6.dp))

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // === ACTIVE ACCOUNT CARD ===
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color(0xCC0D1524))
                    .border(1.dp, Color(0x334CF0FF), RoundedCornerShape(16.dp))
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .background(Color(0xFF2563EB)),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = (activeAccount?.name ?: "G").take(1).uppercase(),
                            color = Color.White,
                            fontWeight = FontWeight.Bold,
                            fontSize = 18.sp
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = activeAccount?.name ?: "Not signed in",
                            color = Color.White,
                            fontWeight = FontWeight.Bold,
                            fontSize = 16.sp
                        )
                        Text(
                            text = activeAccount?.email ?: "Tap Add account to sign in with Chrome",
                            color = Color(0xFF94A3B8),
                            fontSize = 12.sp,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(99.dp))
                            .background(if (activeAccount != null) Color(0x2810B981) else Color(0x28F59E0B))
                            .padding(horizontal = 10.dp, vertical = 4.dp)
                    ) {
                        Text(
                            text = if (activeAccount != null) "Ready" else "Setup",
                            color = if (activeAccount != null) Color(0xFF34D399) else Color(0xFFFBBF24),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (activeAccount != null) {
                        CardPillButton(
                            label = "Sign out",
                            fg = Color(0xFFF87171),
                            bg = Color(0x22EF4444),
                            modifier = Modifier.weight(1f)
                        ) {
                            store.remove(activeAccount.email)
                            status = "Signed out ${activeAccount.email}"
                        }
                    }
                    CardPillButton(
                        label = if (showSavedList) "Hide saved" else "Switch (${accounts.size})",
                        fg = Color(0xFFE2E8F0),
                        bg = Color(0x2294A3B8),
                        modifier = Modifier.weight(1f)
                    ) {
                        showSavedList = !showSavedList
                    }
                    CardPillButton(
                        label = if (signingIn) "Opening..." else "Add account",
                        fg = Color(0xFF051018),
                        bg = palette.accentCyan,
                        modifier = Modifier.weight(1f)
                    ) {
                        if (clientId.isBlank()) {
                            showClientSetup = true
                            status = "Add your Google Desktop OAuth Client ID first."
                        } else {
                            showBrowserDialog = true
                        }
                    }
                }
            }

            // === SAVED ACCOUNTS SWITCHER ===
            if (showSavedList || accounts.size > 1) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(Color(0xC20B1220))
                        .border(1.dp, Color(0x28FFFFFF), RoundedCornerShape(16.dp))
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "Saved accounts",
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp
                    )
                    if (accounts.isEmpty()) {
                        Text(
                            text = "No Google accounts saved yet.",
                            color = Color(0xFF94A3B8),
                            fontSize = 12.sp
                        )
                    }
                    accounts.forEach { acc ->
                        val isActive = acc.email.equals(activeEmail, ignoreCase = true)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (isActive) Color(0x2238BDF8) else Color(0x14FFFFFF))
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(32.dp)
                                    .clip(CircleShape)
                                    .background(if (isActive) palette.accentCyan else Color(0xFF334155)),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = acc.name.take(1).uppercase().ifBlank { "?" },
                                    color = if (isActive) Color(0xFF051018) else Color.White,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 13.sp
                                )
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = acc.email,
                                    color = Color.White,
                                    fontSize = 12.sp,
                                    fontFamily = FontFamily.Monospace
                                )
                                Text(
                                    text = if (isActive) "Active now" else "Saved",
                                    color = if (isActive) palette.accentCyan else Color(0xFF94A3B8),
                                    fontSize = 11.sp
                                )
                            }
                            if (!isActive) {
                                Text(
                                    text = "Switch",
                                    color = palette.accentCyan,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 12.sp,
                                    modifier = Modifier
                                        .clickable {
                                            store.setActive(acc.email)
                                            status = "Switched to ${acc.email}"
                                        }
                                        .padding(horizontal = 6.dp, vertical = 4.dp)
                                )
                            }
                            Text(
                                text = "Remove",
                                color = Color(0xFFF87171),
                                fontSize = 11.sp,
                                modifier = Modifier
                                    .clickable {
                                        store.remove(acc.email)
                                        status = "Removed ${acc.email}"
                                    }
                                    .padding(horizontal = 4.dp, vertical = 4.dp)
                            )
                        }
                    }
                }
            }

            if (status.isNotBlank()) {
                Text(
                    text = status,
                    style = H4XTypography.captionMono,
                    color = palette.accentCyan,
                    modifier = Modifier.padding(horizontal = 4.dp)
                )
            }

            // === COLLAPSIBLE OAUTH CLIENT SETUP (LEGITIMATE OWN CLIENT) ===
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color(0xB80B1220))
                    .border(1.dp, Color(0x22FFFFFF), RoundedCornerShape(14.dp))
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { showClientSetup = !showClientSetup },
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Google OAuth Client (1-time setup)",
                        color = Color.White,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 13.sp
                    )
                    Text(
                        text = if (showClientSetup) "Hide" else if (clientId.isNotBlank()) "Saved" else "Setup",
                        color = if (clientId.isNotBlank()) Color(0xFF34D399) else Color(0xFFFBBF24),
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace
                    )
                }

                if (showClientSetup) {
                    Text(
                        text = "Paste your own Google Cloud \"Desktop app\" OAuth Client ID & Secret once so Chrome login works directly in Sara without Termux. (Sara never copies private Antigravity credentials.)",
                        color = Color(0xFF94A3B8),
                        fontSize = 11.sp,
                        lineHeight = 16.sp
                    )
                    FieldBox(value = clientId, placeholder = "OAuth Client ID", onChange = { clientId = it.trim() })
                    FieldBox(
                        value = clientSecret,
                        placeholder = "OAuth Client Secret (optional for PKCE)",
                        password = true,
                        onChange = { clientSecret = it.trim() }
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        CardPillButton(
                            label = "Save client",
                            fg = Color(0xFF051018),
                            bg = palette.accentCyan
                        ) {
                            store.saveClient(clientId, clientSecret)
                            status = if (clientId.isNotBlank()) "OAuth client saved! Tap Add account." else "Cleared client ID."
                        }
                    }
                }
            }

            // === DIRECT HTTPS CODING AGENTS (NO TERMUX NEEDED) ===
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color(0xC20B1220))
                    .border(1.dp, Color(0x28FFFFFF), RoundedCornerShape(16.dp))
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "Coding Agent (Zero Termux)",
                    color = Color.White,
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.sp
                )
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    AgentProviders.all.forEach { p ->
                        val selected = p == provider
                        Text(
                            text = AgentProviders.label(p),
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                            color = if (selected) Color(0xFF051018) else Color(0xFFCBD5E1),
                            modifier = Modifier
                                .clip(RoundedCornerShape(99.dp))
                                .background(if (selected) palette.accentCyan else Color(0x22FFFFFF))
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

                when (provider) {
                    AgentProviders.GEMINI -> {
                        Text(
                            text = "Uses your Gemini API key from Settings or the signed-in Google account above.",
                            color = Color(0xFF94A3B8),
                            fontSize = 11.sp
                        )
                    }
                    AgentProviders.QWEN_LOCAL -> {
                        Text(
                            text = "Runs locally via llama.cpp offline model configured in Settings -> Offline Qwen Model.",
                            color = Color(0xFF94A3B8),
                            fontSize = 11.sp
                        )
                    }
                    else -> {
                        Text(
                            text = "DeepSeek / OpenAI / Claude use HTTPS API keys (they do not provide public Chrome-account OAuth for third-party Android APKs).",
                            color = Color(0xFF94A3B8),
                            fontSize = 11.sp,
                            lineHeight = 15.sp
                        )
                        FieldBox(
                            value = agentKey,
                            placeholder = "${AgentProviders.label(provider)} API key",
                            password = true,
                            onChange = { agentKey = it.trim() }
                        )
                    }
                }
                FieldBox(
                    value = agentModel,
                    placeholder = "Model (default: ${AgentProviders.defaultModel(provider)})",
                    onChange = { agentModel = it.trim() }
                )
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    CardPillButton(
                        label = "Save agent",
                        fg = Color(0xFF051018),
                        bg = palette.accentCyan
                    ) {
                        if (provider != AgentProviders.GEMINI && provider != AgentProviders.QWEN_LOCAL) {
                            prefs.setAgentKey(provider, agentKey)
                        }
                        prefs.setAgentModel(provider, agentModel)
                        status = "Saved ${AgentProviders.label(provider)} config"
                    }
                    CardPillButton(
                        label = "Open Notes",
                        fg = Color.White,
                        bg = Color(0x22FFFFFF)
                    ) { onOpenNotes() }
                }
            }

            Spacer(modifier = Modifier.height(20.dp))
        }
    }
}

@Composable
private fun CardPillButton(
    label: String,
    fg: Color,
    bg: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(bg)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick
            )
            .padding(horizontal = 10.dp, vertical = 9.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = fg,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1
        )
    }
}

@Composable
private fun FieldBox(
    value: String,
    placeholder: String,
    password: Boolean = false,
    onChange: (String) -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(Color(0x80020617))
            .border(1.dp, Color(0x2894A3B8), RoundedCornerShape(10.dp))
            .padding(horizontal = 12.dp, vertical = 11.dp)
    ) {
        if (value.isEmpty()) {
            Text(
                text = placeholder,
                color = Color(0xFF64748B),
                fontSize = 12.sp,
                fontFamily = FontFamily.Monospace
            )
        }
        BasicTextField(
            value = value,
            onValueChange = onChange,
            singleLine = true,
            visualTransformation = if (password) PasswordVisualTransformation() else VisualTransformation.None,
            textStyle = H4XTypography.captionMono.copy(
                color = Color.White,
                fontFamily = FontFamily.Monospace,
                fontSize = 12.sp
            ),
            cursorBrush = SolidColor(Color(0xFF38BDF8)),
            modifier = Modifier.fillMaxWidth()
        )
    }
}
