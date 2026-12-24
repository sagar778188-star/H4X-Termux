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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.h4x.assistant.ui.theme.H4XIcons
import com.h4x.assistant.ui.theme.H4XTypography
import com.h4x.assistant.ui.theme.LocalH4XPalette

@Composable
fun HairlineDivider(modifier: Modifier = Modifier) {
    val palette = LocalH4XPalette.current
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(1.dp)
            .background(palette.divider.copy(alpha = 0.65f))
    )
}

@Composable
fun SettingsSectionHeader(
    title: String,
    accent: Color? = null,
    modifier: Modifier = Modifier
) {
    val palette = LocalH4XPalette.current
    val dotColor = accent ?: palette.accentCyan
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(start = 4.dp, top = 12.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp)
    ) {
        Box(
            modifier = Modifier
                .size(6.dp)
                .clip(CircleShape)
                .background(dotColor)
        )
        Text(
            text = title.uppercase(),
            style = H4XTypography.captionMono.copy(
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 1.8.sp
            ),
            color = dotColor.copy(alpha = 0.92f)
        )
    }
}

@Composable
fun NeonGlassCard(
    modifier: Modifier = Modifier,
    borderAccent: Color? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val palette = LocalH4XPalette.current
    val strokeColor = (borderAccent ?: palette.cardBorder).copy(alpha = if (palette.isDark) 0.58f else 0.72f)
    val bgBrush = if (palette.isDark) {
        Brush.verticalGradient(
            colors = listOf(
                palette.surfaceElevated.copy(alpha = 0.80f),
                palette.surface.copy(alpha = 0.90f)
            )
        )
    } else {
        Brush.verticalGradient(
            colors = listOf(
                palette.surface.copy(alpha = 0.96f),
                palette.surfaceElevated.copy(alpha = 0.55f)
            )
        )
    }
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(bgBrush)
            .border(1.dp, strokeColor, RoundedCornerShape(18.dp)),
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
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                modifier = Modifier
                    .width(3.dp)
                    .height(20.dp)
                    .clip(RoundedCornerShape(99.dp))
                    .background(
                        Brush.verticalGradient(listOf(palette.accentCyan, palette.accentViolet))
                    )
            )
            Text(
                text = title.uppercase(),
                style = H4XTypography.titleLight.copy(
                    fontSize = 18.sp,
                    letterSpacing = 1.6.sp
                ),
                color = palette.primary
            )
        }

        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(99.dp))
                .background(palette.surfaceElevated.copy(alpha = if (palette.isDark) 0.9f else 0.95f))
                .border(1.dp, palette.accentCyan.copy(alpha = 0.42f), RoundedCornerShape(99.dp))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onBack
                )
                .padding(horizontal = 13.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            H4XIcons.Back(color = palette.accentCyan, size = 13.dp)
            Text(
                text = backLabel.uppercase(),
                style = H4XTypography.captionMono.copy(fontWeight = FontWeight.SemiBold),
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
    val trackColor by animateColorAsState(
        targetValue = if (checked) palette.accentCyan.copy(alpha = 0.28f) else palette.surfaceElevated,
        animationSpec = tween(180),
        label = "switch_track"
    )
    val borderColor by animateColorAsState(
        targetValue = if (checked) palette.accentCyan else palette.cardBorder,
        animationSpec = tween(180),
        label = "switch_border"
    )
    val thumbColor by animateColorAsState(
        targetValue = if (checked) palette.accentCyan else palette.secondary,
        animationSpec = tween(180),
        label = "switch_thumb"
    )
    Box(
        modifier = Modifier
            .width(46.dp)
            .height(25.dp)
            .clip(RoundedCornerShape(99.dp))
            .background(trackColor)
            .border(1.dp, borderColor, RoundedCornerShape(99.dp))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) { onCheckedChange(!checked) }
            .padding(3.dp)
    ) {
        Box(
            modifier = Modifier
                .size(18.dp)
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
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(99.dp))
            .background(accent.copy(alpha = 0.14f))
            .border(1.dp, accent.copy(alpha = 0.35f), RoundedCornerShape(99.dp))
            .padding(horizontal = 9.dp, vertical = 4.dp)
    ) {
        Text(
            text = text,
            style = H4XTypography.captionMono.copy(fontWeight = FontWeight.SemiBold),
            color = accent,
            maxLines = 1
        )
    }
}

@Composable
fun SettingsSpacer() {
    Spacer(modifier = Modifier.height(6.dp))
}
