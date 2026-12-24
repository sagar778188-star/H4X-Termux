package com.h4x.assistant.ui.theme

import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.media.MediaPlayer
import android.net.Uri
import android.view.Surface
import android.view.TextureView
import android.view.View
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.h4x.assistant.R

/**
 * Full-screen bundled live video wallpaper rendered behind all Compose UI.
 * - Uses bundled res/raw/h4x_wallpaper.mp4 (no external URL, no extra dependencies).
 * - Autoplay, muted, looping, inline, no controls.
 * - Preserves aspect ratio (cover) anchored to keep the face and eyes visible.
 * - Never intercepts taps, clicks, or scrolling.
 * - Pauses when the app is not visible; falls back to bundled still frame on error.
 */
@Composable
fun LiveWallpaperBackground(
    scrimAlpha: Float,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val palette = LocalH4XPalette.current
    val lifecycleOwner = LocalLifecycleOwner.current

    // Crop anchor tuned for h4x_wallpaper.mp4 (720x1280) so both eyes and face stay framed.
    val anchorX = 0.62f
    val anchorY = 0.36f
    val cropAlignment = remember {
        BiasAlignment(
            horizontalBias = anchorX * 2f - 1f,
            verticalBias = anchorY * 2f - 1f
        )
    }

    var videoReady by remember { mutableStateOf(false) }
    val videoAlpha by animateFloatAsState(
        targetValue = if (videoReady) 1f else 0f,
        animationSpec = tween(250),
        label = "wallpaper_video_alpha"
    )
    val animatedScrimAlpha by animateFloatAsState(
        targetValue = scrimAlpha,
        animationSpec = tween(220),
        label = "wallpaper_scrim_alpha"
    )

    val holder = remember { WallpaperPlayerHolder() }

    DisposableEffect(lifecycleOwner, context) {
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

    Box(modifier = modifier.fillMaxSize()) {
        // Fallback still frame shown before first video frame or if playback fails.
        Image(
            painter = painterResource(id = R.drawable.h4x_wallpaper_poster),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            alignment = cropAlignment,
            modifier = Modifier.fillMaxSize()
        )

        // Muted looping video on non-interactive TextureView.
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

        // Optional overlay scrim (only applied if scrimAlpha > 0).
        if (animatedScrimAlpha > 0.005f) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(palette.background.copy(alpha = animatedScrimAlpha))
            )
        }
    }
}

private class WallpaperPlayerHolder {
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

        val uri = Uri.parse("android.resource://${context.packageName}/${R.raw.h4x_wallpaper}")
        val player = MediaPlayer()
        mediaPlayer = player

        runCatching {
            player.setDataSource(context, uri)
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
