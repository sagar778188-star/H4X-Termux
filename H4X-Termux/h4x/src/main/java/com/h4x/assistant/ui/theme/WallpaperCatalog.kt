package com.h4x.assistant.ui.theme

import androidx.annotation.DrawableRes
import androidx.compose.ui.graphics.Color
import com.h4x.assistant.R

/**
 * Built-in catalog of 11 live anime girl wallpapers (+ custom gallery photo/MP4 video support):
 * - Sakura Live: original looping MP4 video (blinking eyes + hair + petals).
 * - Azure Rain, Violet Cyber, Golden Dusk: pixel-aligned dual-frame LIVE BLINK portraits (true natural eye-blinks + 60fps FX!).
 * - Remaining 7: animated breathing parallax + custom theme particle FX (clearly labeled LIVE FX).
 */
object WallpaperCatalog {

    enum class ParticleStyle {
        VIDEO_NATIVE,
        RAIN_DROPS,
        VIOLET_PETALS,
        FIRE_EMBERS,
        GOLDEN_MOTES,
        SNOWFLAKES,
        NEON_RAIN,
        FIREFLIES,
        SAKURA_PETALS,
        STARLIGHT,
        PEACH_PETALS
    }

    data class WallpaperItem(
        val id: String,
        val name: String,
        val vibe: String,
        @DrawableRes val drawableRes: Int,
        @DrawableRes val blinkDrawableRes: Int? = null,
        val isVideo: Boolean = false,
        val particleStyle: ParticleStyle,
        val accentColor: Color,
        val secondaryAccent: Color,
        val anchorX: Float = 0.50f,
        val anchorY: Float = 0.36f
    ) {
        val badgeLabel: String
            get() = when {
                isVideo -> "MP4 VIDEO"
                blinkDrawableRes != null -> "LIVE BLINK"
                else -> "LIVE FX"
            }
    }

    const val ID_ORIGINAL_VIDEO = "sakura_original"
    const val ID_CUSTOM_GALLERY = "custom_gallery"

    val ALL: List<WallpaperItem> = listOf(
        WallpaperItem(
            id = ID_ORIGINAL_VIDEO,
            name = "Sakura Live",
            vibe = "Original Video · Blinking",
            drawableRes = R.drawable.h4x_wallpaper_poster,
            isVideo = true,
            particleStyle = ParticleStyle.VIDEO_NATIVE,
            accentColor = Color(0xFFFF6B9D),
            secondaryAccent = Color(0xFFFFB7C5),
            anchorX = 0.62f,
            anchorY = 0.36f
        ),
        WallpaperItem(
            id = "azure_rain",
            name = "Azure Rain",
            vibe = "Blinking · Sapphire Storm",
            drawableRes = R.drawable.wall_azure_rain,
            blinkDrawableRes = R.drawable.wall_azure_rain_blink,
            particleStyle = ParticleStyle.RAIN_DROPS,
            accentColor = Color(0xFF38BDF8),
            secondaryAccent = Color(0xFFBAE6FD),
            anchorX = 0.50f,
            anchorY = 0.36f
        ),
        WallpaperItem(
            id = "violet_cyber",
            name = "Violet Cyber",
            vibe = "Blinking · Amethyst Glow",
            drawableRes = R.drawable.wall_violet_cyber,
            blinkDrawableRes = R.drawable.wall_violet_cyber_blink,
            particleStyle = ParticleStyle.VIOLET_PETALS,
            accentColor = Color(0xFFC084FC),
            secondaryAccent = Color(0xFFE879F9),
            anchorX = 0.50f,
            anchorY = 0.38f
        ),
        WallpaperItem(
            id = "golden_dusk",
            name = "Golden Dusk",
            vibe = "Blinking · Sunlit Amber",
            drawableRes = R.drawable.wall_golden_dusk,
            blinkDrawableRes = R.drawable.wall_golden_dusk_blink,
            particleStyle = ParticleStyle.GOLDEN_MOTES,
            accentColor = Color(0xFFFBBF24),
            secondaryAccent = Color(0xFFFDE68A),
            anchorX = 0.50f,
            anchorY = 0.38f
        ),
        WallpaperItem(
            id = "crimson_ember",
            name = "Crimson Ember",
            vibe = "FX · Ruby Flames",
            drawableRes = R.drawable.wall_crimson_ember,
            particleStyle = ParticleStyle.FIRE_EMBERS,
            accentColor = Color(0xFFFB7185),
            secondaryAccent = Color(0xFFF97316),
            anchorX = 0.50f,
            anchorY = 0.38f
        ),
        WallpaperItem(
            id = "winter_frost",
            name = "Winter Frost",
            vibe = "FX · Crystal Snow",
            drawableRes = R.drawable.wall_winter_frost,
            particleStyle = ParticleStyle.SNOWFLAKES,
            accentColor = Color(0xFF7DD3FC),
            secondaryAccent = Color(0xFFFFFFFF),
            anchorX = 0.50f,
            anchorY = 0.38f
        ),
        WallpaperItem(
            id = "neon_tokyo",
            name = "Neon Tokyo",
            vibe = "FX · Cyberpunk Dual",
            drawableRes = R.drawable.wall_neon_tokyo,
            particleStyle = ParticleStyle.NEON_RAIN,
            accentColor = Color(0xFF22D3EE),
            secondaryAccent = Color(0xFFF43F5E),
            anchorX = 0.50f,
            anchorY = 0.38f
        ),
        WallpaperItem(
            id = "emerald_forest",
            name = "Emerald Mist",
            vibe = "FX · Forest Fireflies",
            drawableRes = R.drawable.wall_emerald_forest,
            particleStyle = ParticleStyle.FIREFLIES,
            accentColor = Color(0xFF34D399),
            secondaryAccent = Color(0xFFD9F99D),
            anchorX = 0.50f,
            anchorY = 0.38f
        ),
        WallpaperItem(
            id = "sakura_night",
            name = "Sakura Night",
            vibe = "FX · Moonlit Petals",
            drawableRes = R.drawable.wall_sakura_night,
            particleStyle = ParticleStyle.SAKURA_PETALS,
            accentColor = Color(0xFFF472B6),
            secondaryAccent = Color(0xFFFCE7F3),
            anchorX = 0.50f,
            anchorY = 0.38f
        ),
        WallpaperItem(
            id = "starlight_indigo",
            name = "Starlight",
            vibe = "FX · Cosmic Galaxy",
            drawableRes = R.drawable.wall_starlight_indigo,
            particleStyle = ParticleStyle.STARLIGHT,
            accentColor = Color(0xFF818CF8),
            secondaryAccent = Color(0xFFFDE047),
            anchorX = 0.50f,
            anchorY = 0.38f
        ),
        WallpaperItem(
            id = "peach_sunset",
            name = "Peach Sunset",
            vibe = "FX · Rose Gold Breeze",
            drawableRes = R.drawable.wall_peach_sunset,
            particleStyle = ParticleStyle.PEACH_PETALS,
            accentColor = Color(0xFFFB923C),
            secondaryAccent = Color(0xFFFECACA),
            anchorX = 0.50f,
            anchorY = 0.38f
        )
    )

    fun byId(id: String?): WallpaperItem {
        if (id.isNullOrBlank()) return ALL.first()
        return ALL.firstOrNull { it.id.equals(id.trim(), ignoreCase = true) } ?: ALL.first()
    }

    fun matchByQuery(query: String): WallpaperItem? {
        val q = query.trim().lowercase().replace(Regex("[^a-z0-9 ]"), " ").replace(Regex("\\s+"), " ")
        if (q.isEmpty()) return null
        return ALL.firstOrNull { it.id.lowercase() == q || it.name.lowercase() == q }
            ?: ALL.firstOrNull {
                val n = it.name.lowercase()
                val v = it.vibe.lowercase()
                val idNorm = it.id.replace("_", " ")
                n.contains(q) || q.contains(n) || v.contains(q) || idNorm.contains(q)
            }
    }

    fun nextAfter(currentId: String): WallpaperItem {
        val idx = ALL.indexOfFirst { it.id == currentId }
        return ALL[(idx + 1) % ALL.size]
    }
}
