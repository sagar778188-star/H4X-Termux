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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.unit.dp
import com.h4x.assistant.data.H4XPreferences
import com.h4x.assistant.ui.theme.H4XTypography
import com.h4x.assistant.ui.theme.LocalH4XPalette

/**
 * Monochrome view to set the owner's name recognized by H4X (default: Samuel).
 */
@Composable
fun NameEntryView(
    initialName: String,
    onSave: (String) -> Unit,
    onCancel: () -> Unit
) {
    val palette = LocalH4XPalette.current
    var draft by remember { mutableStateOf(initialName) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.background)
            .safeDrawingPadding()
            .padding(horizontal = 24.dp, vertical = 12.dp)
    ) {
        SettingsTopBar(title = "your name", backLabel = "cancel", onBack = onCancel)

        Spacer(modifier = Modifier.height(28.dp))

        Text(
            text = "H4X recognizes and calls you by this name.",
            style = H4XTypography.bodyLight,
            color = palette.secondary
        )

        Spacer(modifier = Modifier.height(20.dp))

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(palette.secondary.copy(alpha = 0.12f))
                .padding(horizontal = 14.dp, vertical = 16.dp)
        ) {
            if (draft.isEmpty()) {
                Text(
                    text = H4XPreferences.DEFAULT_OWNER_NAME,
                    style = H4XTypography.bodyLight,
                    color = palette.secondary
                )
            }
            BasicTextField(
                value = draft,
                onValueChange = { draft = it },
                singleLine = true,
                textStyle = H4XTypography.bodyLight.copy(color = palette.primary),
                cursorBrush = SolidColor(palette.primary),
                modifier = Modifier.fillMaxWidth()
            )
        }

        Spacer(modifier = Modifier.height(16.dp))

        Text(
            text = "reset to samuel",
            style = H4XTypography.statusMono,
            color = palette.secondary,
            modifier = Modifier
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null
                ) { draft = H4XPreferences.DEFAULT_OWNER_NAME }
                .padding(vertical = 6.dp)
        )

        Spacer(modifier = Modifier.weight(1f))

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 18.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "cancel",
                style = H4XTypography.statusMono,
                color = palette.secondary,
                modifier = Modifier
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onCancel
                    )
                    .padding(vertical = 6.dp)
            )
            Text(
                text = "save",
                style = H4XTypography.statusMono,
                color = palette.primary,
                modifier = Modifier
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) { onSave(draft) }
                    .padding(vertical = 6.dp)
            )
        }
    }
}
