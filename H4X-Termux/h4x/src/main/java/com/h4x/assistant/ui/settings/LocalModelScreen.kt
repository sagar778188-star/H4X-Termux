package com.h4x.assistant.ui.settings

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.h4x.assistant.data.H4XPreferences
import com.h4x.assistant.tools.LocalQwenClient
import com.h4x.assistant.ui.theme.H4XTypography
import com.h4x.assistant.ui.theme.LocalH4XPalette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Manages the local Qwen 2.5 Coder GGUF model via Termux llama.cpp (`llama-server`)
 * and switches between Hybrid (Gemini + Qwen), Gemini Cloud, and Qwen Offline modes.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LocalModelScreen(
    onBack: () -> Unit,
    onEngineModeChanged: (String) -> Unit
) {
    val palette = LocalH4XPalette.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs = remember { H4XPreferences(context.applicationContext) }
    val client = remember { LocalQwenClient(context.applicationContext, prefs) }

    var modelLabel by remember { mutableStateOf("checking...") }
    var llamaReady by remember { mutableStateOf(false) }
    var serverUp by remember { mutableStateOf(false) }
    var engineMode by remember { mutableStateOf(prefs.getAiEngineMode()) }
    var status by remember { mutableStateOf("") }
    var testReply by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }

    suspend fun refreshStatus() {
        withContext(Dispatchers.IO) {
            val mf = client.findModelFile()
            modelLabel = if (mf != null) {
                val mb = mf.length() / (1024L * 1024L)
                "${mf.name} ($mb MB)\n${mf.parent.orEmpty()}"
            } else {
                "not found (copy .gguf to Downloads or pick file)"
            }
            llamaReady = client.findLlamaServerBinary() != null
            serverUp = client.isServerHealthy()
        }
    }

    LaunchedEffect(Unit) {
        refreshStatus()
    }

    val filePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri == null || busy) return@rememberLauncherForActivityResult
        busy = true
        status = "importing .gguf into Termux ~/models/..."
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                client.importFromUri(uri) { prog -> status = prog }
            }
            status = res.fold(
                onSuccess = { "imported: ${it.name}" },
                onFailure = { "import failed: ${it.message}" }
            )
            refreshStatus()
            busy = false
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.background)
            .safeDrawingPadding()
            .padding(horizontal = 24.dp, vertical = 12.dp)
    ) {
        SettingsTopBar(title = "offline qwen model", backLabel = "done", onBack = onBack)
        Spacer(modifier = Modifier.height(8.dp))

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            InfoCard(title = "gguf model file", body = modelLabel)
            InfoCard(
                title = "llama.cpp server (termux)",
                body = when {
                    serverUp -> "running on 127.0.0.1:${prefs.getLocalModelPort()}"
                    llamaReady -> "installed · stopped"
                    else -> "not installed yet"
                }
            )

            Text(
                text = "engine mode",
                style = H4XTypography.statusMono,
                color = palette.secondary
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                listOf(
                    "hybrid" to "hybrid (gemini + qwen)",
                    "gemini" to "gemini only",
                    "qwen_offline" to "qwen offline"
                ).forEach { (id, label) ->
                    val selected = engineMode == id
                    ModelPill(
                        label = label,
                        selected = selected,
                        onClick = {
                            engineMode = id
                            prefs.setAiEngineMode(id)
                            onEngineModeChanged(id)
                        }
                    )
                }
            }
            Text(
                text = when (engineMode) {
                    "hybrid" -> "uses Gemini Live voice + Google Search online, and Local Qwen for offline/coding delegation."
                    "qwen_offline" -> "runs locally on your phone via llama-server with offline Android speech—zero internet needed."
                    else -> "uses Gemini cloud models only."
                },
                style = H4XTypography.statusMono,
                color = palette.secondary
            )

            Text(
                text = "1. load model file",
                style = H4XTypography.statusMono,
                color = palette.secondary
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ModelPill(
                    label = "pick .gguf file",
                    selected = false,
                    onClick = {
                        if (!busy) filePicker.launch(arrayOf("*/*"))
                    }
                )
                ModelPill(
                    label = "scan downloads",
                    selected = false,
                    onClick = {
                        if (busy) return@ModelPill
                        busy = true
                        status = "checking /sdcard/Download..."
                        scope.launch {
                            val res = withContext(Dispatchers.IO) {
                                client.copyFromDownloadsToTermux { prog -> status = prog }
                            }
                            status = res.fold(
                                onSuccess = { "loaded: ${it.name}" },
                                onFailure = { it.message ?: "not found in Downloads" }
                            )
                            refreshStatus()
                            busy = false
                        }
                    }
                )
            }

            Text(
                text = "2. termux engine & server",
                style = H4XTypography.statusMono,
                color = palette.secondary
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ModelPill(
                    label = if (llamaReady) "re-check llama.cpp" else "install llama.cpp",
                    selected = llamaReady,
                    onClick = {
                        if (busy) return@ModelPill
                        busy = true
                        status = "installing/compiling llama-server in Termux (opens terminal)..."
                        scope.launch {
                            val res = withContext(Dispatchers.IO) { client.installLlamaCppInTermux() }
                            status = res.get("hint")?.asString
                                ?: if (res.get("ok")?.asBoolean == true) "llama-server ready" else "check Termux terminal output"
                            refreshStatus()
                            busy = false
                        }
                    }
                )
                ModelPill(
                    label = if (serverUp) "stop server" else "start server",
                    selected = serverUp,
                    onClick = {
                        if (busy) return@ModelPill
                        busy = true
                        scope.launch {
                            if (serverUp) {
                                withContext(Dispatchers.IO) { client.stopServer() }
                                status = "server stopped"
                            } else {
                                status = "starting llama-server (loading GGUF into RAM)..."
                                val res = withContext(Dispatchers.IO) {
                                    client.startServer { msg -> status = msg }
                                }
                                status = res.fold(
                                    onSuccess = { it },
                                    onFailure = { it.message ?: "start failed" }
                                )
                            }
                            refreshStatus()
                            busy = false
                        }
                    }
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ModelPill(
                    label = "test local qwen",
                    selected = false,
                    onClick = {
                        if (busy) return@ModelPill
                        busy = true
                        status = "starting/querying local qwen..."
                        testReply = "thinking locally..."
                        scope.launch {
                            val res = withContext(Dispatchers.IO) {
                                val up = client.startServer { msg -> status = msg }
                                if (up.isFailure) {
                                    Result.failure(up.exceptionOrNull()!!)
                                } else {
                                    client.chatOnce(
                                        "You are Qwen running offline inside H4X-Termux. Reply concisely.",
                                        "Write a 2-line bash command to check open ports on localhost."
                                    )
                                }
                            }
                            status = if (res.isSuccess) "local qwen ready" else ""
                            testReply = res.getOrElse { "failed: ${it.message}" }
                            refreshStatus()
                            busy = false
                        }
                    }
                )
                ModelPill(
                    label = "server log",
                    selected = false,
                    onClick = {
                        if (busy) return@ModelPill
                        scope.launch {
                            val log = withContext(Dispatchers.IO) {
                                client.readServerLogTail(14).ifBlank { "no llama_server.log entries yet" }
                            }
                            testReply = log
                        }
                    }
                )
            }

            if (status.isNotBlank()) {
                Text(text = status, style = H4XTypography.statusMono, color = palette.primary)
            }
            if (testReply.isNotBlank()) {
                InfoCard(title = "qwen reply", body = testReply)
            }
        }
    }
}

@Composable
private fun InfoCard(title: String, body: String) {
    val palette = LocalH4XPalette.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(palette.secondary.copy(alpha = 0.09f))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text(text = title, style = H4XTypography.statusMono, color = palette.secondary)
        Text(text = body, style = H4XTypography.bodyLight, color = palette.primary)
    }
}

@Composable
private fun ModelPill(label: String, selected: Boolean, onClick: () -> Unit) {
    val palette = LocalH4XPalette.current
    Text(
        text = label,
        style = H4XTypography.statusMono,
        color = if (selected) palette.primary else palette.secondary,
        modifier = Modifier
            .clip(RoundedCornerShape(99.dp))
            .background(palette.secondary.copy(alpha = if (selected) 0.24f else 0.10f))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick
            )
            .padding(horizontal = 12.dp, vertical = 9.dp)
    )
}
