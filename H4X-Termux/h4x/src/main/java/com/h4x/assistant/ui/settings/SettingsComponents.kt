package com.h4x.assistant.ui.settings

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.h4x.assistant.ui.theme.H4XIcons
import com.h4x.assistant.ui.theme.H4XTypography
import com.h4x.assistant.ui.theme.LocalH4XPalette

@Composable
fun HairlineDivider(modifier: Modifier = Modifier) {
    // Box-free clean spacing over live wallpaper.
    Spacer(modifier = modifier.height(2.dp))
}

@Composable
fun SettingsSectionHeader(
    title: String,
    accent: Color? = null,
    modifier: Modifier = Modifier
) {
    val palette = LocalH4XPalette.current
    val textColor = accent ?: palette.accentCyan
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(start = 2.dp, top = 16.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp)
    ) {
        Box(
            modifier = Modifier
                .size(6.dp)
                .clip(CircleShape)
                .background(textColor)
        )
        Text(
            text = title.replaceFirstChar { it.uppercase() },
            style = H4XTypography.statusMono.copy(fontWeight = FontWeight.Bold),
            color = textColor
        )
    }
}

@Composable
fun NeonGlassCard(
    modifier: Modifier = Modifier,
    borderAccent: Color? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    // Fully transparent, no box/card fill, no border — live wallpaper stays unobstructed.
    Column(
        modifier = modifier.fillMaxWidth(),
        content = content
    )
}

@Composable
fun SettingsTopBar(
    title: String,
    backLabel: String = "back",
    onBack: () -> Unit
) {
    val palette = LocalH4XPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 12.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = title.replaceFirstChar { it.uppercase() },
            style = H4XTypography.titleLight,
            color = palette.primary
        )

        Row(
            modifier = Modifier
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onBack
                )
                .padding(horizontal = 6.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            H4XIcons.Back(color = palette.accentCyan, size = 15.dp)
            Text(
                text = backLabel.replaceFirstChar { it.uppercase() },
                style = H4XTypography.statusMono.copy(fontWeight = FontWeight.Bold),
                color = palette.accentCyan
            )
        }
    }
}

@Composable
fun MonochromeSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    val palette = LocalH4XPalette.current
    val borderColor by animateColorAsState(
        targetValue = if (checked) palette.accentCyan else palette.primary.copy(alpha = 0.6f),
        animationSpec = tween(180),
        label = "switch_border"
    )
    val thumbColor by animateColorAsState(
        targetValue = if (checked) palette.accentCyan else palette.primary.copy(alpha = 0.7f),
        animationSpec = tween(180),
        label = "switch_thumb"
    )
    Box(
        modifier = Modifier
            .width(44.dp)
            .height(24.dp)
            .clip(RoundedCornerShape(99.dp))
            .border(1.3.dp, borderColor, RoundedCornerShape(99.dp))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) { onCheckedChange(!checked) }
            .padding(3.dp)
    ) {
        Box(
            modifier = Modifier
                .size(16.dp)
                .align(if (checked) Alignment.CenterEnd else Alignment.CenterStart)
                .clip(CircleShape)
                .background(thumbColor)
        )
    }
}

@Composable
fun SettingsBadgePill(
    text: String,
    accent: Color,
    modifier: Modifier = Modifier
) {
    Text(
        text = text,
        style = H4XTypography.captionMono.copy(fontWeight = FontWeight.Bold),
        color = accent,
        maxLines = 1,
        modifier = modifier.padding(horizontal = 4.dp, vertical = 2.dp)
    )
}

@Composable
fun SettingsSpacer() {
    Spacer(modifier = Modifier.height(6.dp))
}
