package com.h4x.assistant.ui.theme

import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.media.MediaPlayer
import android.net.Uri
import android.view.Surface
import android.view.TextureView
import android.view.View
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.h4x.assistant.R
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/**
 * Full-screen live wallpaper engine supporting:
 * - Original bundled MP4 video (`sakura_original`)
 * - 10 semi-realistic anime girl portraits animated at 60fps with subtle breathing parallax,
 *   gentle drift, ambient glow shimmer, and theme-matched real-time GPU particle FX
 * - Optional custom gallery photo or MP4 video chosen by the user
 */
@Composable
fun LiveWallpaperBackground(
    scrimAlpha: Float,
    wallpaperId: String = WallpaperCatalog.ID_ORIGINAL_VIDEO,
    motionEnabled: Boolean = true,
    customUri: String? = null,
    modifier: Modifier = Modifier
) {
    val palette = LocalH4XPalette.current
    val animatedScrimAlpha by animateFloatAsState(
        targetValue = scrimAlpha,
        animationSpec = tween(220),
        label = "wallpaper_scrim_alpha"
    )

    val isCustom = wallpaperId == WallpaperCatalog.ID_CUSTOM_GALLERY && !customUri.isNullOrBlank()
    val selectedItem = remember(wallpaperId) { WallpaperCatalog.byId(wallpaperId) }

    Box(modifier = modifier.fillMaxSize()) {
        when {
            isCustom -> {
                CustomGalleryLiveWallpaper(
                    uriString = customUri!!,
                    motionEnabled = motionEnabled
                )
            }
            selectedItem.isVideo -> {
                BundledVideoLiveWallpaper(item = selectedItem)
            }
            else -> {
                AnimatedAnimeLiveWallpaper(
                    item = selectedItem,
                    motionEnabled = motionEnabled
                )
            }
        }

        if (animatedScrimAlpha > 0.005f) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(palette.background.copy(alpha = animatedScrimAlpha))
            )
        }
    }
}

@Composable
private fun CustomGalleryLiveWallpaper(
    uriString: String,
    motionEnabled: Boolean
) {
    val context = LocalContext.current
    val uri = remember(uriString) { runCatching { Uri.parse(uriString) }.getOrNull() }
    val mimeType = remember(uri) {
        if (uri == null) "" else runCatching { context.contentResolver.getType(uri).orEmpty() }.getOrDefault("")
    }
    val isVideoUri = mimeType.startsWith("video/") || uriString.lowercase().endsWith(".mp4")

    if (uri != null && isVideoUri) {
        UriVideoLiveWallpaper(
            videoUri = uri,
            fallbackRes = R.drawable.h4x_wallpaper_poster,
            anchorX = 0.50f,
            anchorY = 0.40f
        )
    } else {
        val customBitmap = remember(uri) {
            if (uri == null) null else runCatching {
                context.contentResolver.openInputStream(uri)?.use { stream ->
                    BitmapFactory.decodeStream(stream)?.asImageBitmap()
                }
            }.getOrNull()
        }
        val item = WallpaperCatalog.byId(WallpaperCatalog.ID_ORIGINAL_VIDEO).copy(
            particleStyle = WallpaperCatalog.ParticleStyle.STARLIGHT
        )
        if (customBitmap != null) {
            val anim = rememberInfiniteTransition(label = "custom_wall_motion")
            val breath by anim.animateFloat(
                initialValue = 0f,
                targetValue = 1f,
                animationSpec = infiniteRepeatable(tween(11_000, easing = LinearEasing), RepeatMode.Reverse),
                label = "custom_breath"
            )
            Image(
                bitmap = customBitmap,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        if (motionEnabled) {
                            val s = 1.03f + breath * 0.055f
                            scaleX = s
                            scaleY = s
                            translationX = (breath - 0.5f) * 18f
                            translationY = (0.5f - breath) * 12f
                        }
                    }
            )
            if (motionEnabled) {
                LiveParticleOverlay(item = item, modifier = Modifier.fillMaxSize())
            }
        } else {
            BundledVideoLiveWallpaper(item = WallpaperCatalog.byId(WallpaperCatalog.ID_ORIGINAL_VIDEO))
        }
    }
}

@Composable
private fun BundledVideoLiveWallpaper(item: WallpaperCatalog.WallpaperItem) {
    val context = LocalContext.current
    val uri = remember(context.packageName) {
        Uri.parse("android.resource://${context.packageName}/${R.raw.h4x_wallpaper}")
    }
    UriVideoLiveWallpaper(
        videoUri = uri,
        fallbackRes = item.drawableRes,
        anchorX = item.anchorX,
        anchorY = item.anchorY
    )
}

@Composable
private fun UriVideoLiveWallpaper(
    videoUri: Uri,
    fallbackRes: Int,
    anchorX: Float,
    anchorY: Float
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val cropAlignment = remember(anchorX, anchorY) {
        BiasAlignment(
            horizontalBias = anchorX * 2f - 1f,
            verticalBias = anchorY * 2f - 1f
        )
    }

    var videoReady by remember(videoUri) { mutableStateOf(false) }
    val videoAlpha by animateFloatAsState(
        targetValue = if (videoReady) 1f else 0f,
        animationSpec = tween(250),
        label = "wallpaper_video_alpha"
    )
    val holder = remember(videoUri) { WallpaperPlayerHolder(videoUri) }

    DisposableEffect(lifecycleOwner, context, videoUri) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> holder.setShouldPlay(true)
                Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP -> holder.setShouldPlay(false)
                Lifecycle.Event.ON_DESTROY -> holder.release()
                else -> Unit
            }
        }
        holder.setShouldPlay(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            holder.release()
        }
    }

    Image(
        painter = painterResource(id = fallbackRes),
        contentDescription = null,
        contentScale = ContentScale.Crop,
        alignment = cropAlignment,
        modifier = Modifier.fillMaxSize()
    )

    AndroidView(
        factory = { ctx ->
            TextureView(ctx).apply {
                isClickable = false
                isFocusable = false
                isFocusableInTouchMode = false
                isEnabled = false
                isOpaque = false
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                    override fun onSurfaceTextureAvailable(
                        surfaceTexture: SurfaceTexture,
                        width: Int,
                        height: Int
                    ) {
                        holder.attach(
                            context = ctx.applicationContext,
                            textureView = this@apply,
                            surfaceTexture = surfaceTexture,
                            anchorX = anchorX,
                            anchorY = anchorY,
                            onFirstFrame = { post { videoReady = true } },
                            onPlaybackFailed = { post { videoReady = false } }
                        )
                        holder.applyCoverTransform(this@apply, width, height, anchorX, anchorY)
                    }

                    override fun onSurfaceTextureSizeChanged(
                        surfaceTexture: SurfaceTexture,
                        width: Int,
                        height: Int
                    ) {
                        holder.applyCoverTransform(this@apply, width, height, anchorX, anchorY)
                    }

                    override fun onSurfaceTextureDestroyed(surfaceTexture: SurfaceTexture): Boolean {
                        holder.release()
                        return true
                    }

                    override fun onSurfaceTextureUpdated(surfaceTexture: SurfaceTexture) {
                        if (!videoReady && holder.isPlayingNow()) {
                            videoReady = true
                        }
                    }
                }
            }
        },
        modifier = Modifier
            .fillMaxSize()
            .alpha(videoAlpha)
    )
}

@Composable
private fun AnimatedAnimeLiveWallpaper(
    item: WallpaperCatalog.WallpaperItem,
    motionEnabled: Boolean
) {
    val alignment = remember(item.anchorX, item.anchorY) {
        BiasAlignment(
            horizontalBias = item.anchorX * 2f - 1f,
            verticalBias = item.anchorY * 2f - 1f
        )
    }
    val transition = rememberInfiniteTransition(label = "anime_live_wall_${item.id}")
    val breath by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 12_500, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "ken_burns_breath"
    )
    val shimmer by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 6_400, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "aura_shimmer"
    )

    // Real natural eye-blink controller for dual-frame LIVE BLINK wallpapers
    val blinkAlpha = remember(item.id) { androidx.compose.animation.core.Animatable(0f) }
    androidx.compose.runtime.LaunchedEffect(item.id, item.blinkDrawableRes, motionEnabled) {
        if (item.blinkDrawableRes == null || !motionEnabled) {
            blinkAlpha.snapTo(0f)
            return@LaunchedEffect
        }
        val rng = Random(item.id.hashCode() + 7)
        while (true) {
            // Eyes open naturally for 2.6 - 4.2 seconds
            kotlinx.coroutines.delay(2600L + rng.nextLong(1600L))
            // Natural quick blink: close -> brief hold -> open
            blinkAlpha.animateTo(1f, animationSpec = tween(durationMillis = 90, easing = LinearEasing))
            kotlinx.coroutines.delay(75L)
            blinkAlpha.animateTo(0f, animationSpec = tween(durationMillis = 115, easing = LinearEasing))
            // Occasional realistic double-blink (~28% chance)
            if (rng.nextInt(100) < 28) {
                kotlinx.coroutines.delay(130L)
                blinkAlpha.animateTo(1f, animationSpec = tween(durationMillis = 85, easing = LinearEasing))
                kotlinx.coroutines.delay(65L)
                blinkAlpha.animateTo(0f, animationSpec = tween(durationMillis = 110, easing = LinearEasing))
            }
        }
    }

    val motionModifier = Modifier
        .fillMaxSize()
        .graphicsLayer {
            if (motionEnabled) {
                val s = 1.035f + breath * 0.06f
                scaleX = s
                scaleY = s
                translationX = sin(breath * PI).toFloat() * 14f - 7f
                translationY = (0.5f - breath) * 16f
            }
        }

    Box(modifier = Modifier.fillMaxSize()) {
        // Base open-eye frame
        Image(
            painter = painterResource(id = item.drawableRes),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            alignment = alignment,
            modifier = motionModifier
        )
        // Pixel-aligned closed-eye blink frame overlaid smoothly in sync with parallax
        val blinkRes = item.blinkDrawableRes
        if (blinkRes != null && motionEnabled) {
            Image(
                painter = painterResource(id = blinkRes),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                alignment = alignment,
                modifier = motionModifier.alpha(blinkAlpha.value)
            )
        }

        if (motionEnabled) {
            // Subtle breathing color aura along top & bottom edges for cinematic live feel
            Canvas(modifier = Modifier.fillMaxSize()) {
                val glowAlpha = 0.07f + shimmer * 0.08f
                drawRect(
                    brush = Brush.verticalGradient(
                        colors = listOf(
                            item.accentColor.copy(alpha = glowAlpha),
                            Color.Transparent,
                            item.secondaryAccent.copy(alpha = glowAlpha * 0.85f)
                        )
                    )
                )
            }
            LiveParticleOverlay(item = item, modifier = Modifier.fillMaxSize())
        }
    }
}

private data class LiveParticle(
    val xSeed: Float,
    val ySeed: Float,
    val speed: Float,
    val size: Float,
    val drift: Float,
    val alpha: Float,
    val phase: Float,
    val useSecondary: Boolean
)

@Composable
fun LiveParticleOverlay(
    item: WallpaperCatalog.WallpaperItem,
    particleCount: Int = 34,
    modifier: Modifier = Modifier
) {
    val particles = remember(item.id, particleCount) {
        val rng = Random(item.id.hashCode())
        List(particleCount) {
            LiveParticle(
                xSeed = rng.nextFloat(),
                ySeed = rng.nextFloat(),
                speed = 0.45f + rng.nextFloat() * 0.9f,
                size = 0.6f + rng.nextFloat() * 1.15f,
                drift = (rng.nextFloat() - 0.5f) * 2f,
                alpha = 0.30f + rng.nextFloat() * 0.55f,
                phase = rng.nextFloat() * 2f * PI.toFloat(),
                useSecondary = rng.nextBoolean()
            )
        }
    }

    val transition = rememberInfiniteTransition(label = "particles_${item.id}")
    val t by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 16_000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "particle_clock"
    )

    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f) return@Canvas

        for (p in particles) {
            val col = if (p.useSecondary) item.secondaryAccent else item.accentColor
            when (item.particleStyle) {
                WallpaperCatalog.ParticleStyle.RAIN_DROPS,
                WallpaperCatalog.ParticleStyle.NEON_RAIN -> {
                    val isNeon = item.particleStyle == WallpaperCatalog.ParticleStyle.NEON_RAIN
                    val prog = (p.ySeed + t * p.speed * 6f) % 1f
                    val px = ((p.xSeed + prog * 0.14f) % 1f) * w
                    val py = prog * (h + 90f) - 45f
                    val len = (if (isNeon) 44f else 32f) * p.size
                    drawLine(
                        color = col.copy(alpha = p.alpha * (if (isNeon) 0.55f else 0.42f)),
                        start = Offset(px, py),
                        end = Offset(px + len * 0.16f, py + len),
                        strokeWidth = if (isNeon) 2.4f * p.size else 1.7f * p.size
                    )
                }

                WallpaperCatalog.ParticleStyle.FIRE_EMBERS -> {
                    val prog = (p.ySeed - t * p.speed * 2.4f).mod(1f)
                    val sway = sin((t * 8f * p.speed) + p.phase) * 26f * p.drift
                    val px = (p.xSeed * w + sway).mod(w)
                    val py = prog * h
                    val r = 4.2f * p.size
                    drawCircle(
                        color = col.copy(alpha = p.alpha * 0.35f),
                        radius = r * 2.4f,
                        center = Offset(px, py)
                    )
                    drawCircle(
                        color = Color(0xFFFFF7ED).copy(alpha = p.alpha * 0.9f),
                        radius = r * 0.7f,
                        center = Offset(px, py)
                    )
                }

                WallpaperCatalog.ParticleStyle.SNOWFLAKES -> {
                    val prog = (p.ySeed + t * p.speed * 1.6f) % 1f
                    val sway = sin((t * 6f * p.speed) + p.phase) * 32f
                    val px = (p.xSeed * w + sway).mod(w)
                    val py = prog * h
                    val r = 3.8f * p.size
                    drawCircle(
                        color = Color.White.copy(alpha = p.alpha * 0.75f),
                        radius = r,
                        center = Offset(px, py)
                    )
                    drawCircle(
                        color = item.accentColor.copy(alpha = p.alpha * 0.28f),
                        radius = r * 2.2f,
                        center = Offset(px, py)
                    )
                }

                WallpaperCatalog.ParticleStyle.FIREFLIES,
                WallpaperCatalog.ParticleStyle.GOLDEN_MOTES,
                WallpaperCatalog.ParticleStyle.STARLIGHT -> {
                    val twinkle = (0.45f + 0.55f * sin(t * 2f * PI.toFloat() * (2f + p.speed * 2f) + p.phase))
                    val px = (p.xSeed * w + cos(t * 2f * PI.toFloat() + p.phase) * 22f * p.drift).mod(w)
                    val py = (p.ySeed * h + sin(t * 2f * PI.toFloat() * p.speed + p.phase) * 28f).mod(h)
                    val r = 3.4f * p.size * (0.7f + twinkle * 0.5f)
                    drawCircle(
                        color = col.copy(alpha = p.alpha * 0.30f * twinkle),
                        radius = r * 3.0f,
                        center = Offset(px, py)
                    )
                    drawCircle(
                        color = Color.White.copy(alpha = p.alpha * 0.85f * twinkle),
                        radius = r * 0.65f,
                        center = Offset(px, py)
                    )
                }

                else -> {
                    // SAKURA_PETALS, VIOLET_PETALS, PEACH_PETALS, VIDEO_NATIVE fallback
                    drawFloatingPetal(
                        p = p,
                        t = t,
                        w = w,
                        h = h,
                        color = col
                    )
                }
            }
        }
    }
}

private fun DrawScope.drawFloatingPetal(
    p: LiveParticle,
    t: Float,
    w: Float,
    h: Float,
    color: Color
) {
    val prog = (p.ySeed + t * p.speed * 1.45f) % 1f
    val sway = sin((t * 5f * p.speed) + p.phase) * 44f
    val px = ((p.xSeed * w) + sway).mod(w)
    val py = prog * (h + 50f) - 25f
    val deg = ((t * 360f * p.speed) + p.phase * 57f) % 360f
    val rx = 10f * p.size
    val ry = 5.5f * p.size
    rotate(degrees = deg, pivot = Offset(px, py)) {
        drawOval(
            color = color.copy(alpha = p.alpha * 0.62f),
            topLeft = Offset(px - rx, py - ry),
            size = androidx.compose.ui.geometry.Size(rx * 2f, ry * 2f)
        )
    }
}

private class WallpaperPlayerHolder(private val videoUri: Uri) {
    private var mediaPlayer: MediaPlayer? = null
    private var surface: Surface? = null
    private var isPrepared = false
    private var shouldPlay = true
    private var videoWidth = 720
    private var videoHeight = 1280

    fun isPlayingNow(): Boolean {
        val mp = mediaPlayer ?: return false
        return isPrepared && runCatching { mp.isPlaying }.getOrDefault(false)
    }

    fun setShouldPlay(play: Boolean) {
        shouldPlay = play
        val mp = mediaPlayer ?: return
        if (!isPrepared) return
        runCatching {
            if (play && !mp.isPlaying) {
                mp.start()
            } else if (!play && mp.isPlaying) {
                mp.pause()
            }
        }
    }

    fun attach(
        context: android.content.Context,
        textureView: TextureView,
        surfaceTexture: SurfaceTexture,
        anchorX: Float,
        anchorY: Float,
        onFirstFrame: () -> Unit,
        onPlaybackFailed: () -> Unit
    ) {
        release()
        isPrepared = false
        val newSurface = Surface(surfaceTexture)
        surface = newSurface

        val player = MediaPlayer()
        mediaPlayer = player

        runCatching {
            player.setDataSource(context, videoUri)
            player.setSurface(newSurface)
            player.isLooping = true
            player.setVolume(0f, 0f)
            player.setVideoScalingMode(MediaPlayer.VIDEO_SCALING_MODE_SCALE_TO_FIT)
            player.setOnVideoSizeChangedListener { _, width, height ->
                if (width > 0 && height > 0) {
                    videoWidth = width
                    videoHeight = height
                    if (textureView.width > 0 && textureView.height > 0) {
                        applyCoverTransform(textureView, textureView.width, textureView.height, anchorX, anchorY)
                    }
                }
            }
            player.setOnInfoListener { _, what, _ ->
                if (what == MediaPlayer.MEDIA_INFO_VIDEO_RENDERING_START) {
                    onFirstFrame()
                    true
                } else {
                    false
                }
            }
            player.setOnPreparedListener { mp ->
                if (mediaPlayer !== mp) return@setOnPreparedListener
                isPrepared = true
                mp.setVolume(0f, 0f)
                if (mp.videoWidth > 0 && mp.videoHeight > 0) {
                    videoWidth = mp.videoWidth
                    videoHeight = mp.videoHeight
                }
                if (textureView.width > 0 && textureView.height > 0) {
                    applyCoverTransform(textureView, textureView.width, textureView.height, anchorX, anchorY)
                }
                if (shouldPlay) {
                    runCatching { mp.start() }.onFailure { onPlaybackFailed() }
                }
            }
            player.setOnErrorListener { _, _, _ ->
                onPlaybackFailed()
                true
            }
            player.prepareAsync()
        }.onFailure {
            onPlaybackFailed()
            release()
        }
    }

    fun applyCoverTransform(
        textureView: TextureView,
        viewWidth: Int,
        viewHeight: Int,
        anchorX: Float,
        anchorY: Float
    ) {
        if (viewWidth <= 0 || viewHeight <= 0 || videoWidth <= 0 || videoHeight <= 0) return
        val videoRatio = videoWidth.toFloat() / videoHeight.toFloat()
        val viewRatio = viewWidth.toFloat() / viewHeight.toFloat()

        val displayWidth: Float
        val displayHeight: Float
        val scaleX: Float
        val scaleY: Float

        if (viewRatio > videoRatio) {
            displayWidth = viewWidth.toFloat()
            displayHeight = viewWidth.toFloat() / videoRatio
            scaleX = 1f
            scaleY = displayHeight / viewHeight.toFloat()
        } else {
            displayWidth = viewHeight.toFloat() * videoRatio
            displayHeight = viewHeight.toFloat()
            scaleX = displayWidth / viewWidth.toFloat()
            scaleY = 1f
        }

        val extraX = (displayWidth - viewWidth.toFloat()).coerceAtLeast(0f)
        val extraY = (displayHeight - viewHeight.toFloat()).coerceAtLeast(0f)
        val tx = -(extraX * anchorX.coerceIn(0f, 1f))
        val ty = -(extraY * anchorY.coerceIn(0f, 1f))

        val matrix = Matrix().apply {
            setScale(scaleX, scaleY)
            postTranslate(tx, ty)
        }
        textureView.setTransform(matrix)
    }

    fun release() {
        isPrepared = false
        val mp = mediaPlayer
        mediaPlayer = null
        if (mp != null) {
            runCatching { mp.setOnPreparedListener(null) }
            runCatching { mp.setOnErrorListener(null) }
            runCatching { mp.setOnInfoListener(null) }
            runCatching { mp.setOnVideoSizeChangedListener(null) }
            runCatching { mp.setSurface(null) }
            runCatching { if (mp.isPlaying) mp.stop() }
            runCatching { mp.release() }
        }
        val s = surface
        surface = null
        if (s != null) {
            runCatching { s.release() }
        }
    }
}
