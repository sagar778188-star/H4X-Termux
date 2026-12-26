package com.h4x.assistant.ui.settings

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.h4x.assistant.data.H4XPreferences
import com.h4x.assistant.ui.theme.H4XTypography
import com.h4x.assistant.ui.theme.LocalH4XPalette
import com.h4x.assistant.ui.theme.WallpaperCatalog

/**
 * 1-Tap Live Anime Girl Wallpaper Picker (11 bundled live wallpapers + custom gallery photo/video).
 * Changes apply instantly behind the UI!
 */
@Composable
fun WallpaperPickerScreen(
    prefs: H4XPreferences,
    onBack: () -> Unit
) {
    val palette = LocalH4XPalette.current
    val context = LocalContext.current
    val activeId by prefs.wallpaperIdFlow.collectAsState()
    val motionEnabled by prefs.wallpaperMotionFlow.collectAsState()
    val customUri by prefs.customWallpaperUriFlow.collectAsState()

    val galleryPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
            prefs.setCustomWallpaperUri(uri.toString())
            prefs.setWallpaperId(WallpaperCatalog.ID_CUSTOM_GALLERY)
        }
    }

    val activeLabel = remember(activeId) {
        if (activeId == WallpaperCatalog.ID_CUSTOM_GALLERY) "Custom Gallery"
        else WallpaperCatalog.byId(activeId).name
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .padding(horizontal = 18.dp, vertical = 10.dp)
    ) {
        SettingsTopBar(title = "Live Wallpapers", backLabel = "Done", onBack = onBack)

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Active: $activeLabel",
                    style = H4XTypography.bodyMedium.copy(fontWeight = FontWeight.Bold),
                    color = palette.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "${WallpaperCatalog.ALL.size} anime live walls · tap any to switch",
                    style = H4XTypography.captionMono,
                    color = palette.secondary
                )
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = if (motionEnabled) "FX ON" else "FX OFF",
                    style = H4XTypography.captionMono.copy(fontWeight = FontWeight.Bold),
                    color = if (motionEnabled) palette.accentCyan else palette.secondary
                )
                MonochromeSwitch(
                    checked = motionEnabled,
                    onCheckedChange = { prefs.setWallpaperMotionEnabled(it) }
                )
            }
        }

        // Quick action pills
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            QuickWallChip(
                label = "Next",
                accent = palette.accentCyan,
                modifier = Modifier.weight(1f),
                onClick = {
                    val next = WallpaperCatalog.nextAfter(activeId)
                    prefs.setWallpaperId(next.id)
                }
            )
            QuickWallChip(
                label = "Random",
                accent = palette.accentViolet,
                modifier = Modifier.weight(1f),
                onClick = {
                    val pick = WallpaperCatalog.ALL.filterNot { it.id == activeId }.randomOrNull()
                        ?: WallpaperCatalog.ALL.first()
                    prefs.setWallpaperId(pick.id)
                }
            )
            QuickWallChip(
                label = if (customUri != null) "Change MP4" else "+ MP4 / Photo",
                accent = palette.accentMagenta,
                modifier = Modifier.weight(1.3f),
                onClick = { galleryPicker.launch(arrayOf("image/*", "video/*")) }
            )
        }

        LazyVerticalGrid(
            columns = GridCells.Fixed(2),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.weight(1f)
        ) {
            items(WallpaperCatalog.ALL, key = { it.id }) { item ->
                val selected = activeId == item.id
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(0.62f)
                        .clip(RoundedCornerShape(18.dp))
                        .border(
                            width = if (selected) 2.2.dp else 1.dp,
                            color = if (selected) item.accentColor else Color.White.copy(alpha = 0.22f),
                            shape = RoundedCornerShape(18.dp)
                        )
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) {
                            prefs.setWallpaperId(item.id)
                        }
                ) {
                    Image(
                        painter = painterResource(id = item.drawableRes),
                        contentDescription = item.name,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                    // Bottom readability gradient
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(
                                Brush.verticalGradient(
                                    colors = listOf(
                                        Color.Transparent,
                                        Color.Transparent,
                                        Color.Black.copy(alpha = 0.78f)
                                    )
                                )
                            )
                    )

                    // Top-left type badge (MP4 VIDEO / LIVE BLINK / LIVE FX)
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(8.dp)
                            .clip(RoundedCornerShape(99.dp))
                            .background(Color.Black.copy(alpha = 0.62f))
                            .padding(horizontal = 8.dp, vertical = 3.dp)
                    ) {
                        Text(
                            text = item.badgeLabel,
                            style = H4XTypography.captionMono.copy(fontSize = 9.sp, fontWeight = FontWeight.Bold),
                            color = if (item.isVideo || item.blinkDrawableRes != null) item.accentColor else Color.White.copy(alpha = 0.85f)
                        )
                    }

                    // Active dot indicator
                    if (selected) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(9.dp)
                                .size(12.dp)
                                .clip(CircleShape)
                                .background(item.accentColor)
                                .border(1.5.dp, Color.White, CircleShape)
                        )
                    }

                    Column(
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .fillMaxWidth()
                            .padding(10.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(item.accentColor)
                            )
                            Text(
                                text = item.name,
                                style = H4XTypography.bodyMedium.copy(
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold
                                ),
                                color = Color.White,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Spacer(modifier = Modifier.height(1.dp))
                        Text(
                            text = if (selected) "Active Now" else item.vibe,
                            style = H4XTypography.captionMono.copy(fontSize = 10.sp),
                            color = if (selected) item.accentColor else Color.White.copy(alpha = 0.78f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun QuickWallChip(
    label: String,
    accent: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(Color.Black.copy(alpha = 0.42f))
            .border(1.dp, accent.copy(alpha = 0.65f), RoundedCornerShape(12.dp))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick
            )
            .padding(vertical = 9.dp, horizontal = 8.dp)
    ) {
        Text(
            text = label,
            style = H4XTypography.captionMono.copy(fontWeight = FontWeight.Bold),
            color = accent,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}
