package com.h4x.assistant.ui.settings

import android.app.role.RoleManager
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.h4x.assistant.calls.CallHandlingPrefs
import com.h4x.assistant.calls.CallSummaryStore
import com.h4x.assistant.ui.theme.H4XIcons
import com.h4x.assistant.ui.theme.H4XTypography
import com.h4x.assistant.ui.theme.LocalH4XPalette
import com.h4x.assistant.ui.theme.TextDropShadow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Equal AI-style Call Screening, Conditional Carrier Forwarding, Backend Sync,
 * and AI Call Summaries UI (box-free floating design matching Sara/H4X settings).
 */
@Composable
fun CallHandlingScreen(
    onBack: () -> Unit,
    onReadSummaryAloud: (String) -> Unit
) {
    val context = LocalContext.current
    val palette = LocalH4XPalette.current
    val scope = rememberCoroutineScope()

    LaunchedEffect(Unit) {
        CallSummaryStore.ensureLoaded(context)
    }

    var roleHeld by remember { mutableStateOf(CallHandlingPrefs.isCallScreeningRoleHeld(context)) }
    var mode by remember { mutableStateOf(CallHandlingPrefs.getMode(context)) }
    var forwardingNumber by remember { mutableStateOf(CallHandlingPrefs.getForwardingNumber(context)) }
    var backendUrl by remember { mutableStateOf(CallHandlingPrefs.getBackendUrl(context)) }
    var backendToken by remember { mutableStateOf(CallHandlingPrefs.getBackendToken(context)) }
    var syncStatus by remember { mutableStateOf<String?>(null) }
    var syncing by remember { mutableStateOf(false) }
    var expandedId by remember { mutableStateOf<String?>(null) }

    val records by CallSummaryStore.recordsFlow.collectAsState()
    val timeFmt = remember { SimpleDateFormat("dd MMM, hh:mm a", Locale.getDefault()) }

    val roleLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        roleHeld = CallHandlingPrefs.isCallScreeningRoleHeld(context)
    }

    fun requestScreeningRole() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val rm = context.getSystemService(RoleManager::class.java)
            if (rm != null && rm.isRoleAvailable(RoleManager.ROLE_CALL_SCREENING) &&
                !rm.isRoleHeld(RoleManager.ROLE_CALL_SCREENING)
            ) {
                roleLauncher.launch(rm.createRequestRoleIntent(RoleManager.ROLE_CALL_SCREENING))
                return
            }
        }
        syncStatus = "Requires Android 10+ Caller ID & spam role"
    }

    fun dialMmiCode(rawCode: String) {
        val encoded = rawCode.replace("#", "%23")
        val intent = Intent(Intent.ACTION_DIAL, Uri.parse("tel:$encoded"))
        runCatching { context.startActivity(intent) }
            .onFailure { syncStatus = "Could not open phone dialer" }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .padding(horizontal = 20.dp, vertical = 12.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            H4XIcons.Back(
                color = palette.primary,
                size = 20.dp,
                modifier = Modifier
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onBack
                    )
                    .padding(4.dp)
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "AI Call Handling",
                    style = H4XTypography.titleLight.copy(fontSize = 23.sp),
                    color = palette.primary
                )
                Text(
                    text = "Equal AI-style screening + cloud summary",
                    style = H4XTypography.captionMono,
                    color = palette.secondary.copy(alpha = 0.85f)
                )
            }
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // 1. Call Screening Role
            SettingsSectionHeader(title = "Call Screening Role", accent = palette.success)
            SettingsActionRow(
                label = "Caller ID & Screening",
                subtitle = "Lets app route incoming calls without replacing dialer",
                value = if (roleHeld) "Active" else "Enable",
                valueColor = if (roleHeld) palette.success else palette.warning,
                accent = palette.success,
                icon = { H4XIcons.Shield(if (roleHeld) palette.success else palette.warning, 16.dp) },
                onClick = { requestScreeningRole() }
            )

            // 2. Screening Mode
            SettingsSectionHeader(title = "Incoming Call Rule", accent = palette.accentCyan)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                listOf(
                    CallHandlingPrefs.MODE_OFF to "Off",
                    CallHandlingPrefs.MODE_NOTIFY to "Notify",
                    CallHandlingPrefs.MODE_UNKNOWN to "Unknown→AI",
                    CallHandlingPrefs.MODE_ALL to "All→AI"
                ).forEach { (key, label) ->
                    val selected = mode == key
                    Text(
                        text = label,
                        style = H4XTypography.statusMono.copy(
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                            textDecoration = if (selected) TextDecoration.Underline else TextDecoration.None
                        ),
                        color = if (selected) palette.accentCyan else palette.primary.copy(alpha = 0.68f),
                        modifier = Modifier
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null
                            ) {
                                mode = key
                                CallHandlingPrefs.setMode(context, key)
                            }
                            .padding(vertical = 6.dp)
                    )
                }
            }

            // 3. Carrier Conditional Forwarding (Twilio / Exotel / Plivo virtual number)
            SettingsSectionHeader(title = "AI Forwarding Number", accent = palette.accentViolet)
            Text(
                text = "Virtual Twilio / Exotel / Plivo number (your own account):",
                style = H4XTypography.captionMono,
                color = palette.secondary.copy(alpha = 0.85f)
            )
            MinimalTextInput(
                value = forwardingNumber,
                placeholder = "+91XXXXXXXXXX or +1XXXXXXXXXX",
                onValueChange = {
                    forwardingNumber = it
                    CallHandlingPrefs.setForwardingNumber(context, it)
                }
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                val cleanNum = forwardingNumber.replace(Regex("[^+0-9]"), "")
                CallActionText(
                    label = "Busy (*67#)",
                    color = if (cleanNum.isNotBlank()) palette.accentCyan else palette.secondary.copy(0.5f)
                ) {
                    if (cleanNum.isBlank()) syncStatus = "Enter forwarding number first"
                    else dialMmiCode("*67*$cleanNum#")
                }
                CallActionText(
                    label = "No Ans (*61#)",
                    color = if (cleanNum.isNotBlank()) palette.accentViolet else palette.secondary.copy(0.5f)
                ) {
                    if (cleanNum.isBlank()) syncStatus = "Enter forwarding number first"
                    else dialMmiCode("*61*$cleanNum#")
                }
                CallActionText(
                    label = "All (*21#)",
                    color = if (cleanNum.isNotBlank()) palette.warning else palette.secondary.copy(0.5f)
                ) {
                    if (cleanNum.isBlank()) syncStatus = "Enter forwarding number first"
                    else dialMmiCode("*21*$cleanNum#")
                }
                CallActionText(label = "Stop (##002#)", color = palette.danger) {
                    dialMmiCode("##002#")
                }
            }

            // 4. Cloud Summary Backend Sync
            SettingsSectionHeader(title = "Summary Backend Server", accent = palette.accentMagenta)
            Text(
                text = "Deploy included ai-call-backend/ (Twilio <-> Gemini Live) and paste URL:",
                style = H4XTypography.captionMono,
                color = palette.secondary.copy(alpha = 0.85f)
            )
            MinimalTextInput(
                value = backendUrl,
                placeholder = "https://your-ai-call-backend.example.com",
                onValueChange = {
                    backendUrl = it
                    CallHandlingPrefs.setBackendUrl(context, it)
                }
            )
            MinimalTextInput(
                value = backendToken,
                placeholder = "Optional Bearer Token (API_BEARER_TOKEN)",
                onValueChange = {
                    backendToken = it
                    CallHandlingPrefs.setBackendToken(context, it)
                }
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                CallActionText(
                    label = if (syncing) "Syncing…" else "Sync Summaries Now",
                    color = palette.success
                ) {
                    if (syncing) return@CallActionText
                    syncing = true
                    syncStatus = null
                    scope.launch {
                        val (_, msg) = withContext(Dispatchers.IO) {
                            CallSummaryStore.syncFromBackend(context, notifyNew = false)
                        }
                        syncStatus = msg
                        syncing = false
                    }
                }
                if (records.isNotEmpty()) {
                    CallActionText(label = "Clear Log", color = palette.danger) {
                        CallSummaryStore.clearAll(context)
                    }
                }
            }
            if (!syncStatus.isNullOrBlank()) {
                Text(
                    text = syncStatus!!,
                    style = H4XTypography.captionMono,
                    color = palette.warning
                )
            }

            // 5. Call Summaries Log
            SettingsSectionHeader(title = "Call Summaries (${records.size})", accent = palette.accentCyan)
            if (records.isEmpty()) {
                Text(
                    text = "No screened or AI-handled calls yet.",
                    style = H4XTypography.captionMono,
                    color = palette.secondary.copy(alpha = 0.78f)
                )
            } else {
                records.forEach { rec ->
                    val expanded = expandedId == rec.id
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null
                            ) { expandedId = if (expanded) null else rec.id }
                            .padding(vertical = 6.dp),
                        verticalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = rec.callerName.ifBlank { rec.callerNumber.ifBlank { "Unknown" } },
                                style = H4XTypography.bodyMedium,
                                color = palette.primary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                text = timeFmt.format(Date(rec.timestampMs)),
                                style = H4XTypography.captionMono,
                                color = palette.accentCyan
                            )
                        }
                        if (rec.summary.isNotBlank()) {
                            Text(
                                text = rec.summary,
                                style = H4XTypography.captionMono,
                                color = palette.secondary
                            )
                        }
                        if (expanded && rec.transcript.isNotBlank()) {
                            Text(
                                text = rec.transcript,
                                style = TextStyle(
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 11.sp,
                                    lineHeight = 15.sp,
                                    color = palette.primary.copy(alpha = 0.9f),
                                    shadow = TextDropShadow
                                )
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                            Text(
                                text = rec.status.uppercase(),
                                style = H4XTypography.captionMono.copy(fontWeight = FontWeight.Bold),
                                color = when (rec.status) {
                                    "completed" -> palette.success
                                    "screened" -> palette.accentViolet
                                    else -> palette.secondary
                                }
                            )
                            if (rec.summary.isNotBlank()) {
                                CallActionText(label = "Tell me", color = palette.accentCyan) {
                                    val spokenPrompt =
                                        "Summarize and tell me aloud in Hindi/Hinglish what caller '${rec.callerName}' (${rec.callerNumber}) wanted: ${rec.summary}"
                                    onReadSummaryAloud(spokenPrompt)
                                }
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(24.dp))
        }
    }
}

@Composable
private fun MinimalTextInput(
    value: String,
    placeholder: String,
    onValueChange: (String) -> Unit
) {
    val palette = LocalH4XPalette.current
    Column(modifier = Modifier.fillMaxWidth()) {
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = true,
            textStyle = TextStyle(
                fontFamily = FontFamily.Monospace,
                fontSize = 13.5.sp,
                color = palette.primary,
                shadow = TextDropShadow
            ),
            cursorBrush = SolidColor(palette.accentCyan),
            decorationBox = { inner ->
                if (value.isEmpty()) {
                    Text(
                        text = placeholder,
                        style = TextStyle(
                            fontFamily = FontFamily.Monospace,
                            fontSize = 13.sp,
                            color = palette.secondary.copy(alpha = 0.55f),
                            shadow = TextDropShadow
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                inner()
            },
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 8.dp)
        )
        Spacer(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
        )
    }
}

@Composable
private fun CallActionText(
    label: String,
    color: androidx.compose.ui.graphics.Color,
    onClick: () -> Unit
) {
    Text(
        text = label,
        style = H4XTypography.captionMono.copy(fontWeight = FontWeight.Bold),
        color = color,
        modifier = Modifier
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick
            )
            .padding(vertical = 4.dp)
    )
}
