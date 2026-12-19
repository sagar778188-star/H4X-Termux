package com.h4x.assistant.tools

import android.Manifest
import android.annotation.SuppressLint
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageFormat
import android.graphics.Matrix
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.SurfaceTexture
import android.graphics.YuvImage
import android.graphics.drawable.GradientDrawable
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.media.Image
import android.media.ImageReader
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.provider.MediaStore
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import kotlinx.coroutines.runBlocking
import java.io.ByteArrayOutputStream
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicReference

/**
 * Floating draggable camera preview overlay (front + back) with real-time JPEG frames
 * for Gemini Live vision and MP4 video recording.
 */
object FloatingCameraOverlay {

    private val mainHandler = Handler(Looper.getMainLooper())

    private var appContext: Context? = null
    private var windowManager: WindowManager? = null
    private var root: LinearLayout? = null
    private var textureView: TextureView? = null
    private var statusBadge: TextView? = null
    private var recBtn: TextView? = null
    private var flipBtn: TextView? = null

    private var camThread: HandlerThread? = null
    private var camHandler: Handler? = null
    private var cameraDevice: CameraDevice? = null
    private var captureSession: CameraCaptureSession? = null
    private var imageReader: ImageReader? = null
    private var mediaRecorder: MediaRecorder? = null

    @Volatile
    private var currentFacing: Int = CameraCharacteristics.LENS_FACING_BACK
    @Volatile
    private var sensorOrientation: Int = 90
    @Volatile
    private var recording: Boolean = false
    @Volatile
    private var openFlag: Boolean = false
    @Volatile
    private var pendingAutoRecord: Boolean = false
    @Volatile
    private var activeTempFile: File? = null
    @Volatile
    private var activeMediaUri: Uri? = null

    private val latestJpegRef = AtomicReference<ByteArray?>(null)
    @Volatile
    private var lastFrameCaptureMs: Long = 0L

    fun isOpen(): Boolean = openFlag
    fun isRecording(): Boolean = recording
    fun currentFacingLabel(): String =
        if (currentFacing == CameraCharacteristics.LENS_FACING_FRONT) "front" else "back"

    fun latestFrameJpeg(): ByteArray? = latestJpegRef.get()

    fun open(context: Context, facing: String = "back", autoRecord: Boolean = false): String? {
        val app = context.applicationContext
        if (!Settings.canDrawOverlays(app)) {
            return "overlay_permission_needed"
        }
        val camOk = ContextCompat.checkSelfPermission(app, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED || runBlocking {
            PermissionProxyActivity.ensurePermissions(app, arrayOf(Manifest.permission.CAMERA))
        }
        if (!camOk) {
            return "camera_permission_needed"
        }

        val targetFacing = if (facing.lowercase().contains("front") || facing.lowercase().contains("selfie")) {
            CameraCharacteristics.LENS_FACING_FRONT
        } else {
            CameraCharacteristics.LENS_FACING_BACK
        }

        appContext = app
        currentFacing = targetFacing
        pendingAutoRecord = autoRecord

        mainHandler.post {
            ensureWindow(app)
            if (textureView?.isAvailable == true) {
                startCameraThreadAndOpen()
            }
        }
        return null
    }

    fun switchFacing(facing: String? = null): String {
        val target = when {
            facing == null -> if (currentFacing == CameraCharacteristics.LENS_FACING_FRONT) {
                CameraCharacteristics.LENS_FACING_BACK
            } else {
                CameraCharacteristics.LENS_FACING_FRONT
            }
            facing.lowercase().contains("front") || facing.lowercase().contains("selfie") ->
                CameraCharacteristics.LENS_FACING_FRONT
            else -> CameraCharacteristics.LENS_FACING_BACK
        }
        currentFacing = target
        mainHandler.post {
            updateBadge()
            stopRecordingInternal(notifyToast = false)
            closeCameraOnly()
            if (textureView?.isAvailable == true && openFlag) {
                startCameraThreadAndOpen()
            }
        }
        return currentFacingLabel()
    }

    fun setRecording(start: Boolean): Pair<Boolean, String> {
        if (!openFlag) return false to "camera is not open"
        return if (start) {
            if (recording) return true to "already recording"
            mainHandler.post { beginRecordingSession() }
            true to "started recording video (${currentFacingLabel()} camera)"
        } else {
            if (!recording) return false to "not recording"
            mainHandler.post {
                val saved = stopRecordingInternal(notifyToast = true)
                Toast.makeText(appContext ?: return@post, saved ?: "recording saved", Toast.LENGTH_SHORT).show()
            }
            true to "stopped and saved video to Movies/H4X"
        }
    }

    fun close() {
        mainHandler.post {
            openFlag = false
            stopRecordingInternal(notifyToast = false)
            closeCameraOnly()
            camThread?.quitSafely()
            camThread = null
            camHandler = null
            root?.let { v -> runCatching { windowManager?.removeView(v) } }
            root = null
            textureView = null
            statusBadge = null
            recBtn = null
            flipBtn = null
            latestJpegRef.set(null)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun ensureWindow(app: Context) {
        if (root != null) {
            openFlag = true
            updateBadge()
            return
        }
        val wm = app.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        windowManager = wm
        val d = app.resources.displayMetrics.density
        fun dp(v: Int) = (v * d + 0.5f).toInt()

        val container = LinearLayout(app).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                setColor(0xEE0B0E14.toInt())
                cornerRadius = dp(18).toFloat()
            }
            setPadding(dp(8), dp(8), dp(8), dp(8))
        }

        // Top drag bar + controls
        val header = LinearLayout(app).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), dp(2), dp(4), dp(6))
        }

        val badge = TextView(app).apply {
            text = "cam · ${currentFacingLabel()}"
            textSize = 11f
            setTextColor(0xFFE6EDF3.toInt())
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        statusBadge = badge

        fun pill(label: String, color: Int, onClick: () -> Unit): TextView = TextView(app).apply {
            text = label
            textSize = 11f
            setTextColor(color)
            background = GradientDrawable().apply {
                setColor(0x22FFFFFF)
                cornerRadius = dp(99).toFloat()
            }
            setPadding(dp(8), dp(4), dp(8), dp(4))
            setOnClickListener { onClick() }
        }

        val flip = pill("flip", 0xFFD0D7DE.toInt()) { switchFacing(null) }
        flipBtn = flip

        val rec = pill("rec", 0xFFFF6B6B.toInt()) {
            if (recording) setRecording(false) else setRecording(true)
        }
        recBtn = rec

        val close = pill("×", 0xFF9AA4B2.toInt()) { close() }

        val gap = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            marginStart = dp(6)
        }
        header.addView(badge)
        header.addView(flip, gap)
        header.addView(rec, gap)
        header.addView(close, gap)

        val previewFrame = FrameLayout(app).apply {
            layoutParams = LinearLayout.LayoutParams(dp(188), dp(244))
            background = GradientDrawable().apply {
                setColor(0xFF000000.toInt())
                cornerRadius = dp(12).toFloat()
            }
            clipToOutline = true
        }

        val tv = TextureView(app).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
            surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                override fun onSurfaceTextureAvailable(st: SurfaceTexture, width: Int, height: Int) {
                    if (openFlag) startCameraThreadAndOpen()
                }
                override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, width: Int, height: Int) {}
                override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean = true
                override fun onSurfaceTextureUpdated(st: SurfaceTexture) {}
            }
        }
        textureView = tv
        previewFrame.addView(tv)

        container.addView(header)
        container.addView(previewFrame)

        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.END
            x = dp(16)
            y = dp(90)
        }

        var downX = 0f
        var downY = 0f
        var startX = 0
        var startY = 0
        header.setOnTouchListener { _, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = ev.rawX; downY = ev.rawY
                    startX = lp.x; startY = lp.y
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (ev.rawX - downX).toInt()
                    val dy = (ev.rawY - downY).toInt()
                    lp.x = startX - dx // Gravity.END
                    lp.y = startY + dy
                    runCatching { wm.updateViewLayout(container, lp) }
                    true
                }
                else -> false
            }
        }

        runCatching {
            wm.addView(container, lp)
            root = container
            openFlag = true
            updateBadge()
        }
    }

    private fun updateBadge() {
        statusBadge?.text = if (recording) {
            "REC · ${currentFacingLabel()}"
        } else {
            "cam · ${currentFacingLabel()}"
        }
        recBtn?.text = if (recording) "stop" else "rec"
        recBtn?.setTextColor(if (recording) 0xFF7EE787.toInt() else 0xFFFF6B6B.toInt())
    }

    @SuppressLint("MissingPermission")
    private fun startCameraThreadAndOpen() {
        val app = appContext ?: return
        if (camThread == null) {
            val ht = HandlerThread("H4XCam").apply { start() }
            camThread = ht
            camHandler = Handler(ht.looper)
        }
        val handler = camHandler ?: return
        val cm = app.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        val camId = cm.cameraIdList.firstOrNull { id ->
            cm.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING) == currentFacing
        } ?: cm.cameraIdList.firstOrNull() ?: return

        val chars = cm.getCameraCharacteristics(camId)
        sensorOrientation = chars.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90

        runCatching {
            cm.openCamera(camId, object : CameraDevice.StateCallback() {
                override fun onOpened(camera: CameraDevice) {
                    cameraDevice = camera
                    createSession(includeRecorder = pendingAutoRecord)
                    pendingAutoRecord = false
                }
                override fun onDisconnected(camera: CameraDevice) {
                    runCatching { camera.close() }
                    if (cameraDevice === camera) cameraDevice = null
                }
                override fun onError(camera: CameraDevice, error: Int) {
                    runCatching { camera.close() }
                    if (cameraDevice === camera) cameraDevice = null
                }
            }, handler)
        }
    }

    private fun createSession(includeRecorder: Boolean) {
        val camera = cameraDevice ?: return
        val tv = textureView ?: return
        val st = tv.surfaceTexture ?: return
        val handler = camHandler ?: return

        st.setDefaultBufferSize(640, 480)
        val previewSurface = Surface(st)

        imageReader?.close()
        val reader = ImageReader.newInstance(640, 480, ImageFormat.YUV_420_888, 2).apply {
            setOnImageAvailableListener({ r ->
                val img = runCatching { r.acquireLatestImage() }.getOrNull() ?: return@setOnImageAvailableListener
                try {
                    val now = System.currentTimeMillis()
                    if (now - lastFrameCaptureMs >= 800L) {
                        lastFrameCaptureMs = now
                        yuvImageToJpeg(img, sensorOrientation, currentFacing == CameraCharacteristics.LENS_FACING_FRONT)
                            ?.let { latestJpegRef.set(it) }
                    }
                } finally {
                    img.close()
                }
            }, handler)
        }
        imageReader = reader

        val surfaces = mutableListOf(previewSurface, reader.surface)
        var recSurface: Surface? = null
        if (includeRecorder) {
            recSurface = prepareMediaRecorderSurface()
            if (recSurface != null) surfaces.add(recSurface)
        }

        val reqBuilder = runCatching {
            camera.createCaptureRequest(
                if (recSurface != null) CameraDevice.TEMPLATE_RECORD else CameraDevice.TEMPLATE_PREVIEW
            ).apply {
                addTarget(previewSurface)
                addTarget(reader.surface)
                if (recSurface != null) addTarget(recSurface)
                set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO)
            }
        }.getOrNull() ?: return

        runCatching {
            @Suppress("DEPRECATION")
            camera.createCaptureSession(surfaces, object : CameraCaptureSession.StateCallback() {
                override fun onConfigured(session: CameraCaptureSession) {
                    if (cameraDevice !== camera) return
                    captureSession = session
                    runCatching { session.setRepeatingRequest(reqBuilder.build(), null, handler) }
                    if (recSurface != null) {
                        val ok = runCatching { mediaRecorder?.start(); true }.getOrDefault(false)
                        recording = ok
                        mainHandler.post { updateBadge() }
                    }
                }
                override fun onConfigureFailed(session: CameraCaptureSession) {}
            }, handler)
        }
    }

    private fun beginRecordingSession() {
        if (!openFlag || cameraDevice == null) return
        captureSession?.close()
        captureSession = null
        createSession(includeRecorder = true)
    }

    private fun stopRecordingInternal(notifyToast: Boolean): String? {
        if (!recording) return null
        recording = false
        val rec = mediaRecorder
        mediaRecorder = null
        runCatching { rec?.stop() }
        runCatching { rec?.reset() }
        runCatching { rec?.release() }

        var savedLabel: String? = null
        val temp = activeTempFile
        val uri = activeMediaUri
        val app = appContext
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && uri != null && app != null) {
            val cv = ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }
            runCatching { app.contentResolver.update(uri, cv, null, null) }
            savedLabel = "Saved video in Movies/H4X"
        } else if (temp != null && temp.exists()) {
            savedLabel = "Saved video: ${temp.name}"
        }
        activeTempFile = null
        activeMediaUri = null

        if (openFlag && cameraDevice != null) {
            captureSession?.close()
            captureSession = null
            createSession(includeRecorder = false)
        }
        updateBadge()
        if (notifyToast && savedLabel != null) return savedLabel
        return savedLabel
    }

    @Suppress("DEPRECATION")
    private fun prepareMediaRecorderSurface(): Surface? {
        val app = appContext ?: return null
        val name = "H4X_${SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())}.mp4"
        val mr = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) MediaRecorder(app) else MediaRecorder()

        val targetFd = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, name)
                put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/H4X")
                put(MediaStore.Video.Media.IS_PENDING, 1)
            }
            val uri = app.contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
            activeMediaUri = uri
            uri?.let { app.contentResolver.openFileDescriptor(it, "w")?.fileDescriptor }
        } else {
            val dir = File(app.getExternalFilesDir(Environment.DIRECTORY_MOVIES), "H4X").apply { mkdirs() }
            val f = File(dir, name)
            activeTempFile = f
            null
        }

        // Try video + mic audio; if Android mic is busy in voice call/session, fall back to clean video-only.
        val preparedWithAudio = configureRecorder(mr, withAudio = true, targetFd = targetFd)
        if (preparedWithAudio) {
            mediaRecorder = mr
            return mr.surface
        }
        runCatching { mr.reset() }
        val preparedVideoOnly = configureRecorder(mr, withAudio = false, targetFd = targetFd)
        if (preparedVideoOnly) {
            mediaRecorder = mr
            return mr.surface
        }
        runCatching { mr.release() }
        return null
    }

    @Suppress("DEPRECATION")
    private fun configureRecorder(
        mr: MediaRecorder,
        withAudio: Boolean,
        targetFd: java.io.FileDescriptor?
    ): Boolean {
        return runCatching {
            if (withAudio) mr.setAudioSource(MediaRecorder.AudioSource.CAMCORDER)
            mr.setVideoSource(MediaRecorder.VideoSource.SURFACE)
            mr.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            if (targetFd != null) {
                mr.setOutputFile(targetFd)
            } else {
                mr.setOutputFile(activeTempFile?.absolutePath ?: return false)
            }
            mr.setVideoEncodingBitRate(2_000_000)
            mr.setVideoFrameRate(30)
            mr.setVideoSize(640, 480)
            mr.setVideoEncoder(MediaRecorder.VideoEncoder.H264)
            if (withAudio) {
                mr.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                mr.setAudioSamplingRate(16000)
            }
            mr.setOrientationHint(sensorOrientation)
            mr.prepare()
            true
        }.getOrDefault(false)
    }

    private fun closeCameraOnly() {
        runCatching { captureSession?.close() }
        captureSession = null
        runCatching { cameraDevice?.close() }
        cameraDevice = null
        runCatching { imageReader?.close() }
        imageReader = null
    }

    private fun yuvImageToJpeg(img: Image, rotationDeg: Int, mirrorHorizontal: Boolean): ByteArray? {
        return runCatching {
            val w = img.width
            val h = img.height
            val yPlane = img.planes[0]
            val uPlane = img.planes[1]
            val vPlane = img.planes[2]

            val nv21 = ByteArray(w * h + (w * h) / 2)
            val yBuf = yPlane.buffer
            val yRowStride = yPlane.rowStride
            var pos = 0
            if (yRowStride == w) {
                yBuf.get(nv21, 0, w * h)
                pos = w * h
            } else {
                for (row in 0 until h) {
                    yBuf.position(row * yRowStride)
                    yBuf.get(nv21, pos, w)
                    pos += w
                }
            }

            val uBuf = uPlane.buffer
            val vBuf = vPlane.buffer
            val uvRowStride = vPlane.rowStride
            val uvPixelStride = vPlane.pixelStride
            val chromaH = h / 2
            val chromaW = w / 2
            for (row in 0 until chromaH) {
                val rowOff = row * uvRowStride
                for (col in 0 until chromaW) {
                    val idx = rowOff + col * uvPixelStride
                    nv21[pos++] = vBuf.get(idx)
                    nv21[pos++] = uBuf.get(idx)
                }
            }

            val yuv = YuvImage(nv21, ImageFormat.NV21, w, h, null)
            val rawOut = ByteArrayOutputStream()
            yuv.compressToJpeg(Rect(0, 0, w, h), 75, rawOut)
            val rawBytes = rawOut.toByteArray()
            val bmp = BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size) ?: return null

            val m = Matrix().apply {
                postRotate(rotationDeg.toFloat())
                if (mirrorHorizontal) postScale(-1f, 1f)
            }
            val rotated = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
            if (rotated !== bmp) bmp.recycle()

            val out = ByteArrayOutputStream()
            rotated.compress(Bitmap.CompressFormat.JPEG, 65, out)
            rotated.recycle()
            out.toByteArray()
        }.getOrNull()
    }
}
