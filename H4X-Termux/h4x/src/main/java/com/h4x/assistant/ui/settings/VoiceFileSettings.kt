package com.h4x.assistant.ui.settings

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.h4x.assistant.live.CustomVoiceFile
import com.h4x.assistant.live.PromptBuilder
import com.h4x.assistant.ui.theme.H4XIcons
import com.h4x.assistant.ui.theme.LocalH4XPalette

/** Settings rows that edit Sara's custom voice replies & speaking style inside the app. */
@Composable
fun VoiceFileSettings() {
    val palette = LocalH4XPalette.current
    val context = LocalContext.current
    var openFile by remember { mutableStateOf<String?>(null) }
    var text by remember { mutableStateOf("") }

    fun openEditor(name: String) {
        val default = if (name == CustomVoiceFile.REPLIES_FILE) {
            CustomVoiceFile.repliesDefault()
        } else {
            PromptBuilder.defaultStyle()
        }
        text = CustomVoiceFile.read(name, default, context)
        openFile = name
    }

    val sharedAccess = CustomVoiceFile.hasSharedStorageAccess()

    SettingsActionRow(
        label = "Apne Jawab",
        subtitle = if (sharedAccess) "/sdcard/H4X/awaaz.txt" else "Input aur output likhein",
        value = "Edit",
        accent = palette.accentCyan,
        icon = { H4XIcons.Chat(palette.accentCyan, 16.dp) },
        onClick = { openEditor(CustomVoiceFile.REPLIES_FILE) }
    )
    SettingsActionRow(
        label = "Bolne ka Andaaz",
        subtitle = if (sharedAccess) "/sdcard/H4X/sara_style.txt" else "Khali save karne par default wapas",
        value = "Edit",
        accent = palette.accentViolet,
        icon = { H4XIcons.Mic(palette.accentViolet, 16.dp) },
        onClick = { openEditor(CustomVoiceFile.STYLE_FILE) }
    )

    openFile?.let { name ->
        val pathHint = CustomVoiceFile.displayPath(context, name)
        val canOpenAllFiles = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && !CustomVoiceFile.hasSharedStorageAccess()
        AlertDialog(
            onDismissRequest = { openFile = null },
            title = { Text(name) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = if (canOpenAllFiles) {
                            "Saved inside app storage (works without permission). For /sdcard/H4X access, tap 'All Files' below."
                        } else {
                            pathHint
                        },
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace
                    )
                    OutlinedTextField(
                        value = text,
                        onValueChange = { text = it },
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 160.dp, max = 360.dp)
                    )
                    if (canOpenAllFiles) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                            TextButton(onClick = {
                                runCatching {
                                    context.startActivity(
                                        Intent(
                                            Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                                            Uri.parse("package:${context.packageName}")
                                        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                    )
                                }.onFailure {
                                    runCatching {
                                        context.startActivity(
                                            Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)
                                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                        )
                                    }
                                }
                            }) {
                                Text("All Files")
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val ok = CustomVoiceFile.save(name, text, context)
                    val message = if (ok) {
                        "Save ho gaya! Voice dobara shuru karein"
                    } else {
                        "Save nahi hua"
                    }
                    Toast.makeText(context, message, Toast.LENGTH_LONG).show()
                    if (ok) openFile = null
                }) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = { openFile = null }) { Text("Cancel") }
            }
        )
    }
}
