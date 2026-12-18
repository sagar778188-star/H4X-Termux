package com.h4x.assistant.ui.settings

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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.h4x.assistant.data.H4XConstants
import com.h4x.assistant.data.H4XPreferences
import com.h4x.assistant.live.VoicePreviewPlayer
import com.h4x.assistant.ui.theme.H4XTypography
import com.h4x.assistant.ui.theme.LocalH4XPalette

private enum class VoiceFilter { ALL, FEMALE, MALE }

/**
 * Borderless monochrome picker for the 8 Gemini Live male & female voices with live audio preview per row.
 */
@Composable
fun VoicePickerScreen(
    prefs: H4XPreferences,
    selectedVoice: String,
    onSelectVoice: (String) -> Unit,
    onBack: () -> Unit
) {
    val palette = LocalH4XPalette.current
    val context = LocalContext.current
    val previewPlayer = remember { VoicePreviewPlayer(context, prefs) }

    var playingVoice by remember { mutableStateOf<String?>(null) }
    var previewError by remember { mutableStateOf<String?>(null) }
    var filter by remember { mutableStateOf(VoiceFilter.ALL) }

    val visibleVoices = remember(filter) {
        when (filter) {
            VoiceFilter.ALL -> H4XConstants.ALL_VOICES
            VoiceFilter.FEMALE -> H4XConstants.ALL_VOICES.filter { H4XConstants.isFemaleVoice(it) }
            VoiceFilter.MALE -> H4XConstants.ALL_VOICES.filter { !H4XConstants.isFemaleVoice(it) }
        }
    }

    DisposableEffect(Unit) {
        onDispose { previewPlayer.stop() }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.background)
            .safeDrawingPadding()
            .padding(horizontal = 24.dp, vertical = 12.dp)
    ) {
        SettingsTopBar(title = "voice", backLabel = "back", onBack = onBack)

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            listOf(
                VoiceFilter.ALL to "all (8)",
                VoiceFilter.FEMALE to "female (4)",
                VoiceFilter.MALE to "male (4)"
            ).forEach { (option, label) ->
                val active = filter == option
                Text(
                    text = label,
                    style = H4XTypography.statusMono,
                    color = if (active) palette.primary else palette.secondary,
                    modifier = Modifier
                        .clip(RoundedCornerShape(99.dp))
                        .background(palette.secondary.copy(alpha = if (active) 0.18f else 0.08f))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) { filter = option }
                        .padding(horizontal = 12.dp, vertical = 6.dp)
                )
            }
        }

        if (!previewError.isNullOrBlank()) {
            Text(
                text = previewError.orEmpty(),
                style = H4XTypography.statusMono,
                color = palette.secondary,
                modifier = Modifier.padding(bottom = 8.dp)
            )
        } else {
            Spacer(modifier = Modifier.height(4.dp))
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(visibleVoices) { voice ->
                val isSelected = voice.equals(selectedVoice, ignoreCase = true)
                val isPlaying = playingVoice == voice
                val genderTag = H4XConstants.voiceGenderLabel(voice)

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(palette.secondary.copy(alpha = if (isSelected) 0.14f else 0.09f))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) {
                            onSelectVoice(voice)
                        }
                        .padding(horizontal = 16.dp, vertical = 16.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = voice.lowercase(),
                            style = H4XTypography.bodyLight,
                            color = if (isSelected) palette.primary else palette.secondary
                        )
                        Text(
                            text = genderTag,
                            style = H4XTypography.statusMono,
                            color = palette.secondary
                        )
                        if (isSelected) {
                            Text(
                                text = "selected",
                                style = H4XTypography.statusMono,
                                color = palette.primary
                            )
                        }
                    }

                    Text(
                        text = if (isPlaying) "stop" else "play",
                        style = H4XTypography.statusMono,
                        color = palette.primary,
                        modifier = Modifier
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null
                            ) {
                                previewError = null
                                if (isPlaying) {
                                    previewPlayer.stop()
                                    playingVoice = null
                                } else {
                                    onSelectVoice(voice)
                                    previewPlayer.playPreview(
                                        voiceName = voice,
                                        onState = { playingVoice = it },
                                        onError = { previewError = it }
                                    )
                                }
                            }
                            .padding(horizontal = 6.dp, vertical = 4.dp)
                    )
                }
            }
        }
    }
}
