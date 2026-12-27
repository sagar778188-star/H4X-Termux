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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.h4x.assistant.data.AdaptiveLearningStore
import com.h4x.assistant.data.ConversationMemoryStore
import com.h4x.assistant.data.H4XPreferences
import com.h4x.assistant.data.SaraBackupManager
import com.h4x.assistant.data.SkillsLoader
import com.h4x.assistant.ui.theme.H4XTypography
import com.h4x.assistant.ui.theme.LocalH4XPalette
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Self-Learning Brain & Long-Term Memory Hub:
 * Tabs: Brain | Facts | Lessons | Skills | Chat
 */
@Composable
fun MemoryScreen(onBack: () -> Unit) {
    val palette = LocalH4XPalette.current
    val context = LocalContext.current
    val prefs = remember { H4XPreferences(context.applicationContext) }
    val store = remember { ConversationMemoryStore.get(context) }
    val brain = remember { AdaptiveLearningStore.get(context) }
    val facts by store.facts.collectAsState()
    val turns by store.turns.collectAsState()
    val brainState by brain.state.collectAsState()
    val autoLearn by prefs.autoLearnEnabledFlow.collectAsState()

    val stats = remember(brainState, facts.size) { brain.getBrainStats(facts.size) }
    val fmt = remember { SimpleDateFormat("dd MMM, HH:mm", Locale.getDefault()) }

    var activeTab by remember { mutableIntStateOf(0) } // 0=Brain, 1=Facts, 2=Lessons, 3=Skills, 4=Chat
    var status by remember { mutableStateOf("") }

    var factDraft by remember { mutableStateOf("") }
    var teachTrigger by remember { mutableStateOf("") }
    var teachReply by remember { mutableStateOf("") }
    var skillNameDraft by remember { mutableStateOf("") }
    var skillBodyDraft by remember { mutableStateOf("") }
    var skillsTick by remember { mutableIntStateOf(0) }
    val loadedSkills = remember(skillsTick) { SkillsLoader.listLoadedSkills(context) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .padding(horizontal = 20.dp, vertical = 10.dp)
    ) {
        SettingsTopBar(title = "Brain & Memory", backLabel = "Done", onBack = onBack)

        // Compact Brain Level Banner
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(Color.Black.copy(alpha = 0.42f))
                .border(1.dp, palette.accentCyan.copy(alpha = 0.45f), RoundedCornerShape(16.dp))
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = "Sara Brain · LVL ${stats.level}",
                        style = H4XTypography.bodyMedium.copy(fontWeight = FontWeight.Bold, fontSize = 16.sp),
                        color = palette.accentCyan
                    )
                    Text(
                        text = "${stats.xp} XP · ${stats.totalLearnedCount} items · ${brainState.reflectionPasses} reflections",
                        style = H4XTypography.captionMono,
                        color = palette.secondary
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = if (autoLearn) "LEARN ON" else "PAUSED",
                        style = H4XTypography.captionMono.copy(fontWeight = FontWeight.Bold),
                        color = if (autoLearn) palette.success else palette.warning
                    )
                    MonochromeSwitch(
                        checked = autoLearn,
                        onCheckedChange = { prefs.setAutoLearnEnabled(it) }
                    )
                }
            }
            // XP Progress bar
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(RoundedCornerShape(99.dp))
                    .background(Color.White.copy(alpha = 0.14f))
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(stats.progressFraction.coerceIn(0.03f, 1f))
                        .height(6.dp)
                        .clip(RoundedCornerShape(99.dp))
                        .background(palette.accentCyan)
                )
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        // Tab Bar
        val tabs = listOf(
            "Brain",
            "Facts (${facts.size})",
            "Lessons (${brainState.taughtRules.size + brainState.corrections.size})",
            "Skills (${loadedSkills.size})",
            "Chat (${turns.size})"
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            tabs.forEachIndexed { idx, label ->
                val active = activeTab == idx
                Text(
                    text = label,
                    style = H4XTypography.captionMono.copy(
                        fontWeight = if (active) FontWeight.Bold else FontWeight.Normal
                    ),
                    color = if (active) palette.accentCyan else palette.primary.copy(alpha = 0.72f),
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(
                            if (active) palette.accentCyan.copy(alpha = 0.18f)
                            else Color.Black.copy(alpha = 0.30f)
                        )
                        .border(
                            1.dp,
                            if (active) palette.accentCyan else Color.White.copy(alpha = 0.15f),
                            RoundedCornerShape(10.dp)
                        )
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) { activeTab = idx }
                        .padding(horizontal = 12.dp, vertical = 7.dp)
                )
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        // Backup / Restore v2 row
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            ActionChip("Backup All", palette.accentCyan) {
                status = SaraBackupManager.exportBackup(context).message
            }
            ActionChip("Restore", palette.success) {
                status = SaraBackupManager.restoreBackup(context).message
            }
            ActionChip("Reflect Now", palette.accentViolet) {
                val key = prefs.getApiKey()
                if (key.isNullOrBlank()) {
                    status = "Add Gemini API key first to reflect."
                } else {
                    brain.maybeReflectInBackground(key, store)
                    status = "Self-reflection started in background."
                }
            }
        }

        if (status.isNotBlank()) {
            Spacer(modifier = Modifier.height(6.dp))
            Text(text = status, style = H4XTypography.captionMono, color = palette.accentCyan)
        }

        Spacer(modifier = Modifier.height(10.dp))

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            when (activeTab) {
                // ===== TAB 0: BRAIN PROFILE =====
                0 -> {
                    GlassInfoBlock(title = "Detected Style & Habits", accent = palette.accentCyan) {
                        Text("Language: ${stats.languageStyle}", style = H4XTypography.bodyLight, color = palette.primary)
                        Text("Reply length: ${stats.replyLengthPref}", style = H4XTypography.bodyLight, color = palette.primary)
                        Text("Peak active time: ${stats.peakTimeLabel}", style = H4XTypography.bodyLight, color = palette.primary)
                        Text(
                            "Turns learned: ${brainState.totalTurnsLearned} · Praises: ${brainState.totalPositiveFeedback} · Corrections: ${brainState.totalCorrections}",
                            style = H4XTypography.captionMono,
                            color = palette.secondary
                        )
                        if (stats.topSlang.isNotEmpty()) {
                            Text(
                                "Mirroring vibe: ${stats.topSlang.joinToString(", ")}",
                                style = H4XTypography.captionMono,
                                color = palette.accentViolet
                            )
                        }
                    }

                    if (stats.topTopics.isNotEmpty()) {
                        GlassInfoBlock(title = "Top Interests", accent = palette.accentViolet) {
                            stats.topTopics.forEach { (topic, count) ->
                                Text("• $topic ($count chats)", style = H4XTypography.statusMono, color = palette.primary)
                            }
                        }
                    }

                    if (stats.topTools.isNotEmpty()) {
                        GlassInfoBlock(title = "Most Used Tools", accent = palette.success) {
                            stats.topTools.forEach { (tool, count) ->
                                Text("• $tool ($count×)", style = H4XTypography.statusMono, color = palette.primary)
                            }
                        }
                    }

                    if (brainState.styleNotes.isNotEmpty()) {
                        GlassInfoBlock(title = "AI-Distilled Preferences", accent = palette.accentMagenta) {
                            brainState.styleNotes.forEach { note ->
                                Text("• $note", style = H4XTypography.bodyLight, color = palette.primary)
                            }
                        }
                    }

                    if (brainState.macros.isNotEmpty()) {
                        GlassInfoBlock(title = "Voice Routine Macros (${brainState.macros.size})", accent = palette.accentCyan) {
                            brainState.macros.forEach { m ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(m.name, style = H4XTypography.statusMono.copy(fontWeight = FontWeight.Bold), color = palette.accentCyan)
                                        Text(m.commands, style = H4XTypography.captionMono, color = palette.secondary)
                                    }
                                    Text(
                                        "del",
                                        style = H4XTypography.captionMono,
                                        color = palette.warning,
                                        modifier = Modifier.clickable { brain.deleteMacro(m.id) }.padding(4.dp)
                                    )
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(6.dp))
                    ActionChip("Clear All Memory & Brain", palette.warning) {
                        store.clearAll()
                        brain.clearAll()
                        status = "Cleared all memory and self-learning data."
                    }
                }

                // ===== TAB 1: SAVED FACTS =====
                1 -> {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        DraftField(
                            value = factDraft,
                            placeholder = "add a fact Sara should remember...",
                            onValueChange = { factDraft = it },
                            modifier = Modifier.weight(1f)
                        )
                        ActionChip("Save", palette.accentCyan) {
                            val added = store.rememberFact(factDraft, "manual")
                            if (added != null) {
                                factDraft = ""
                                status = "Saved fact."
                            }
                        }
                    }

                    if (facts.isEmpty()) {
                        Text(
                            text = "No saved facts yet. Say \"yaad rakhna ...\" while talking.",
                            style = H4XTypography.bodyLight,
                            color = palette.secondary
                        )
                    }
                    facts.forEach { item ->
                        GlassCardRow(
                            meta = "${item.category} · ${fmt.format(Date(item.createdAt))}",
                            body = item.fact,
                            onDelete = {
                                store.forgetFactById(item.id)
                                status = "Fact deleted."
                            }
                        )
                    }
                }

                // ===== TAB 2: TAUGHT LESSONS & CORRECTIONS =====
                2 -> {
                    GlassInfoBlock(title = "Teach Sara Directly", accent = palette.accentCyan) {
                        DraftField(
                            value = teachTrigger,
                            placeholder = "When I say (trigger)...",
                            onValueChange = { teachTrigger = it }
                        )
                        DraftField(
                            value = teachReply,
                            placeholder = "Sara should reply / do...",
                            onValueChange = { teachReply = it }
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            ActionChip("Save Lesson", palette.accentCyan) {
                                val r = brain.teachRule(teachTrigger, teachReply, "custom")
                                if (r != null) {
                                    teachTrigger = ""
                                    teachReply = ""
                                    status = "Sara learned: ${r.trigger}"
                                }
                            }
                            ActionChip("Save Correction", palette.warning) {
                                val note = teachReply.ifBlank { teachTrigger }
                                val c = brain.recordFeedback("correction", note)
                                if (c != null) {
                                    teachTrigger = ""
                                    teachReply = ""
                                    status = "Correction saved."
                                }
                            }
                        }
                    }

                    Text(
                        "Taught Rules (${brainState.taughtRules.size})",
                        style = H4XTypography.statusMono,
                        color = palette.accentCyan
                    )
                    brainState.taughtRules.forEach { rule ->
                        GlassCardRow(
                            meta = "${rule.category} · used ${rule.hits}× · ${fmt.format(Date(rule.createdAt))}",
                            body = "\"${rule.trigger}\" → \"${rule.response}\"",
                            onDelete = {
                                brain.deleteRule(rule.id)
                                status = "Lesson deleted."
                            }
                        )
                    }

                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        "Owner Corrections & Feedback (${brainState.corrections.size})",
                        style = H4XTypography.statusMono,
                        color = palette.warning
                    )
                    brainState.corrections.forEach { corr ->
                        GlassCardRow(
                            meta = "${corr.kind} · ${fmt.format(Date(corr.createdAt))}",
                            body = corr.note,
                            onDelete = {
                                brain.deleteCorrection(corr.id)
                                status = "Correction deleted."
                            }
                        )
                    }
                }

                // ===== TAB 3: DYNAMIC CUSTOM SKILLS =====
                3 -> {
                    GlassInfoBlock(title = "Add / Update Custom Skill (.md)", accent = palette.success) {
                        DraftField(
                            value = skillNameDraft,
                            placeholder = "Skill name (e.g. my_termux_tips)",
                            onValueChange = { skillNameDraft = it }
                        )
                        DraftField(
                            value = skillBodyDraft,
                            placeholder = "Instructions, commands, or tips...",
                            onValueChange = { skillBodyDraft = it },
                            singleLine = false
                        )
                        ActionChip("Save Skill", palette.success) {
                            val res = SkillsLoader.saveSkill(context, skillNameDraft, skillBodyDraft)
                            res.fold(
                                onSuccess = { f ->
                                    skillNameDraft = ""
                                    skillBodyDraft = ""
                                    skillsTick++
                                    status = "Saved skill: ${f.name}"
                                },
                                onFailure = { e -> status = e.message ?: "Failed to save skill." }
                            )
                        }
                    }

                    if (loadedSkills.isEmpty()) {
                        Text(
                            "No custom skills yet. Add one above or ask Sara by voice!",
                            style = H4XTypography.bodyLight,
                            color = palette.secondary
                        )
                    }
                    loadedSkills.forEach { sk ->
                        GlassCardRow(
                            meta = "${sk.name}.md · ${sk.chars} bytes",
                            body = remember(sk.path, skillsTick) {
                                SkillsLoader.readSkill(context, sk.name).take(220)
                            },
                            onDelete = {
                                SkillsLoader.deleteSkill(context, sk.name)
                                skillsTick++
                                status = "Deleted ${sk.name}.md"
                            }
                        )
                    }
                }

                // ===== TAB 4: RECENT TURNS =====
                4 -> {
                    val rolling = remember(turns.size) { store.getRollingSummary() }
                    if (rolling.isNotBlank()) {
                        GlassInfoBlock(title = "Rolling Long-Term Summary", accent = palette.accentViolet) {
                            Text(rolling, style = H4XTypography.captionMono, color = palette.primary)
                        }
                    }
                    turns.takeLast(30).reversed().forEach { t ->
                        GlassCardRow(
                            meta = "${t.role} · ${fmt.format(Date(t.atMs))}",
                            body = t.text,
                            onDelete = null
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(18.dp))
        }
    }
}

@Composable
private fun ActionChip(label: String, accent: Color, onClick: () -> Unit) {
    Text(
        text = label,
        style = H4XTypography.captionMono.copy(fontWeight = FontWeight.Bold),
        color = accent,
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(accent.copy(alpha = 0.14f))
            .border(1.dp, accent.copy(alpha = 0.45f), RoundedCornerShape(10.dp))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick
            )
            .padding(horizontal = 12.dp, vertical = 7.dp)
    )
}

@Composable
private fun DraftField(
    value: String,
    placeholder: String,
    onValueChange: (String) -> Unit,
    singleLine: Boolean = true,
    modifier: Modifier = Modifier
) {
    val palette = LocalH4XPalette.current
    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(Color.Black.copy(alpha = 0.35f))
            .border(1.dp, Color.White.copy(alpha = 0.18f), RoundedCornerShape(10.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp)
    ) {
        if (value.isEmpty()) {
            Text(text = placeholder, style = H4XTypography.captionMono, color = palette.secondary)
        }
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            textStyle = H4XTypography.statusMono.copy(color = palette.primary),
            cursorBrush = SolidColor(palette.accentCyan),
            singleLine = singleLine,
            modifier = Modifier.fillMaxWidth()
        )
    }
}

@Composable
private fun GlassInfoBlock(
    title: String,
    accent: Color,
    content: @Composable () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(Color.Black.copy(alpha = 0.36f))
            .border(1.dp, accent.copy(alpha = 0.32f), RoundedCornerShape(14.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text(
            text = title,
            style = H4XTypography.statusMono.copy(fontWeight = FontWeight.Bold),
            color = accent
        )
        content()
    }
}

@Composable
private fun GlassCardRow(
    meta: String,
    body: String,
    onDelete: (() -> Unit)?
) {
    val palette = LocalH4XPalette.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(Color.Black.copy(alpha = 0.32f))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(text = meta, style = H4XTypography.captionMono, color = palette.secondary)
            if (onDelete != null) {
                Text(
                    text = "delete",
                    style = H4XTypography.captionMono,
                    color = palette.warning,
                    modifier = Modifier
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = onDelete
                        )
                        .padding(horizontal = 4.dp, vertical = 2.dp)
                )
            }
        }
        Text(text = body, style = H4XTypography.bodyLight, color = palette.primary)
    }
}
