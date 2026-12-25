package com.h4x.assistant.ui.settings

import android.content.Intent
import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.h4x.assistant.agent.AgentOverlay
import com.h4x.assistant.agent.NotesStore
import com.h4x.assistant.ui.components.RichCodeText
import com.h4x.assistant.ui.theme.H4XTypography
import com.h4x.assistant.ui.theme.LocalH4XPalette
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Notes saved by voice ("save it in my note") or from the Agent window. */
@Composable
fun NotesScreen(onBack: () -> Unit) {
    val palette = LocalH4XPalette.current
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val store = remember { NotesStore.get(context) }
    val notes by store.notes.collectAsState()
    var openId by remember { mutableStateOf<String?>(null) }
    var info by remember { mutableStateOf("") }
    val fmt = remember { SimpleDateFormat("dd MMM, HH:mm", Locale.getDefault()) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .padding(horizontal = 24.dp, vertical = 12.dp)
    ) {
        SettingsTopBar(title = "notes", backLabel = "done", onBack = onBack)
        Spacer(modifier = Modifier.height(8.dp))

        if (notes.isEmpty()) {
            Text(
                text = "no notes yet. say \"save it in my note\" after the agent writes code.",
                style = H4XTypography.bodyLight,
                color = palette.secondary
            )
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            notes.forEach { note ->
                val open = openId == note.id
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) { openId = if (open) null else note.id }
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(text = note.title, style = H4XTypography.bodyLight, color = palette.primary)
                    Text(
                        text = "${note.source} · ${fmt.format(Date(note.createdAt))}",
                        style = H4XTypography.statusMono,
                        color = palette.secondary
                    )
                    if (open) {
                        RichCodeText(
                            text = note.content,
                            textStyle = H4XTypography.statusMono.copy(fontFamily = FontFamily.Monospace, fontSize = 12.sp),
                            textColor = palette.primary,
                            previewTitle = note.title
                        )
                    } else {
                        Text(
                            text = note.content.take(160),
                            style = H4XTypography.statusMono.copy(fontFamily = FontFamily.Monospace, fontSize = 12.sp),
                            color = palette.primary,
                            maxLines = 4
                        )
                    }
                    if (open) {
                        Row(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                            NoteAction("copy") {
                                clipboard.setText(AnnotatedString(note.content))
                                info = "copied"
                            }
                            if (CodePreviewActivity.isPreviewable(note.content)) {
                                NoteAction("preview") {
                                    CodePreviewActivity.launch(context, note.title, note.content)
                                }
                            }
                            NoteAction("open note copy") {
                                val err = AgentOverlay.openBlankOrLatest(context, note.title, note.content)
                                info = if (err == null) "opened in note copy" else "allow overlay permission first"
                            }
                            NoteAction("share") {
                                val send = Intent(Intent.ACTION_SEND).apply {
                                    type = "text/plain"
                                    putExtra(Intent.EXTRA_TEXT, note.content)
                                }
                                context.startActivity(
                                    Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                )
                            }
                            NoteAction("delete") {
                                store.delete(note.id)
                                openId = null
                                info = "deleted"
                            }
                        }
                    }
                }
            }
            if (info.isNotBlank()) {
                Text(text = info, style = H4XTypography.statusMono, color = palette.secondary)
            }
            Spacer(modifier = Modifier.height(24.dp))
        }
    }
}

@Composable
private fun NoteAction(label: String, onClick: () -> Unit) {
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
