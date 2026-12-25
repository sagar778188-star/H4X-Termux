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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.h4x.assistant.data.ConversationMemoryStore
import com.h4x.assistant.data.SaraBackupManager
import com.h4x.assistant.data.SkillsLoader
import com.h4x.assistant.ui.theme.H4XTypography
import com.h4x.assistant.ui.theme.LocalH4XPalette
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Lets the user view, add, or delete H4X's long-term facts and recent session memory.
 */
@Composable
fun MemoryScreen(onBack: () -> Unit) {
    val palette = LocalH4XPalette.current
    val context = LocalContext.current
    val store = remember { ConversationMemoryStore.get(context) }
    val facts by store.facts.collectAsState()
    val turns by store.turns.collectAsState()

    var draft by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("") }
    val fmt = remember { SimpleDateFormat("dd MMM, HH:mm", Locale.getDefault()) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .padding(horizontal = 24.dp, vertical = 12.dp)
    ) {
        SettingsTopBar(title = "memory", backLabel = "done", onBack = onBack)
        Spacer(modifier = Modifier.height(8.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(12.dp))
                    .padding(horizontal = 14.dp, vertical = 12.dp)
            ) {
                if (draft.isEmpty()) {
                    Text(
                        text = "add something Sara should remember...",
                        style = H4XTypography.statusMono,
                        color = palette.secondary
                    )
                }
                BasicTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    textStyle = H4XTypography.statusMono.copy(color = palette.primary),
                    cursorBrush = SolidColor(palette.primary),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
            Text(
                text = "save",
                style = H4XTypography.statusMono,
                color = palette.primary,
                modifier = Modifier
                    .clip(RoundedCornerShape(12.dp))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) {
                        val added = store.rememberFact(draft, "manual")
                        if (added != null) {
                            draft = ""
                            status = "saved"
                        }
                    }
                    .padding(horizontal = 16.dp, vertical = 12.dp)
            )
        }

        if (status.isNotBlank()) {
            Spacer(modifier = Modifier.height(8.dp))
            Text(text = status, style = H4XTypography.statusMono, color = palette.secondary)
        }

        val loadedSkills = remember { SkillsLoader.listLoadedSkills(context) }
        Spacer(modifier = Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = "backup",
                style = H4XTypography.statusMono,
                color = palette.accentCyan,
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .background(palette.accentCyan.copy(alpha = 0.14f))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) {
                        status = SaraBackupManager.exportBackup(context).message
                    }
                    .padding(horizontal = 14.dp, vertical = 8.dp)
            )
            Text(
                text = "restore",
                style = H4XTypography.statusMono,
                color = palette.success,
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .background(palette.success.copy(alpha = 0.14f))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) {
                        status = SaraBackupManager.restoreBackup(context).message
                    }
                    .padding(horizontal = 14.dp, vertical = 8.dp)
            )
            Text(
                text = "skills: ${loadedSkills.size}",
                style = H4XTypography.statusMono,
                color = palette.secondary,
                modifier = Modifier.padding(horizontal = 6.dp, vertical = 8.dp)
            )
        }

        Spacer(modifier = Modifier.height(10.dp))

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = "saved facts (${facts.size})",
                style = H4XTypography.statusMono,
                color = palette.secondary
            )

            if (facts.isEmpty()) {
                Text(
                    text = "no saved facts yet. tell Sara \"yaad rakhna ...\" while talking.",
                    style = H4XTypography.bodyLight,
                    color = palette.secondary
                )
            }

            facts.forEach { item ->
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = "${item.category} · ${fmt.format(Date(item.createdAt))}",
                        style = H4XTypography.statusMono,
                        color = palette.secondary
                    )
                    Text(
                        text = item.fact,
                        style = H4XTypography.bodyLight,
                        color = palette.primary
                    )
                    Text(
                        text = "delete",
                        style = H4XTypography.statusMono,
                        color = palette.secondary,
                        modifier = Modifier
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null
                            ) {
                                store.forgetFactById(item.id)
                                status = "deleted"
                            }
                            .padding(top = 2.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "recent session context (${turns.size})",
                style = H4XTypography.statusMono,
                color = palette.secondary
            )

            turns.takeLast(10).reversed().forEach { t ->
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = "${t.role} · ${fmt.format(Date(t.atMs))}",
                        style = H4XTypography.statusMono,
                        color = palette.secondary
                    )
                    Text(
                        text = t.text,
                        style = H4XTypography.statusMono,
                        color = palette.primary
                    )
                }
            }

            if (facts.isNotEmpty() || turns.isNotEmpty()) {
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = "clear all memory",
                    style = H4XTypography.statusMono,
                    color = palette.secondary,
                    modifier = Modifier
                        .clip(RoundedCornerShape(99.dp))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) {
                            store.clearAll()
                            status = "memory cleared"
                        }
                        .padding(horizontal = 14.dp, vertical = 9.dp)
                )
            }
        }
    }
}
