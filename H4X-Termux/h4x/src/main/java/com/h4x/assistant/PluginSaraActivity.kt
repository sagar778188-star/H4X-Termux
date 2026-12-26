package com.h4x.assistant

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import com.h4x.assistant.data.PluginManager
import com.h4x.assistant.data.PluginStudioBridge
import com.h4x.assistant.service.H4XController
import com.h4x.assistant.ui.settings.PluginsScreen
import com.h4x.assistant.ui.theme.H4XTheme
import com.h4x.assistant.ui.theme.LiveWallpaperBackground
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * 3rd standalone launcher app bundled inside the SAME single APK:
 *   1. Termux        (Linux shell)
 *   2. Sara          (Voice Command Assistant)
 *   3. Plugin Sara   (Claude-style Plugins, Skill Editor & Video Editing Studio)
 *
 * Fully controllable by Sara via voice through PluginStudioBridge!
 */
class PluginSaraActivity : ComponentActivity() {

    private lateinit var controller: H4XController

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        controller = H4XController.getInstance(applicationContext)
        handleIncomingIntent(intent)

        setContent {
            val isDark by controller.prefs.isDarkThemeFlow.collectAsState()
            val wallpaperId by controller.prefs.wallpaperIdFlow.collectAsState()
            val wallpaperMotion by controller.prefs.wallpaperMotionFlow.collectAsState()
            val customUri by controller.prefs.customWallpaperUriFlow.collectAsState()
            val orbState by controller.orbState.collectAsState()
            val inSession by controller.inLiveSession.collectAsState()
            val chatEntries by controller.chatEntries.collectAsState()

            H4XTheme(isDark = isDark) {
                Box(modifier = Modifier.fillMaxSize()) {
                    LiveWallpaperBackground(
                        scrimAlpha = 0.25f,
                        wallpaperId = wallpaperId,
                        motionEnabled = wallpaperMotion,
                        customUri = customUri
                    )
                    PluginsScreen(
                        standaloneMode = true,
                        saraActive = inSession,
                        saraStatusText = if (inSession) orbState.name.lowercase() else "tap to talk",
                        latestSaraCaption = chatEntries.lastOrNull()?.text?.take(90).orEmpty(),
                        onToggleSaraVoice = { controller.toggleManualSession() },
                        onOpenSaraApp = {
                            runCatching {
                                startActivity(Intent(this@PluginSaraActivity, MainActivity::class.java).apply {
                                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                                })
                            }
                        },
                        onOpenTermuxApp = {
                            runCatching {
                                startActivity(Intent().apply {
                                    setClassName(packageName, "com.termux.app.TermuxActivity")
                                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                })
                            }
                        },
                        onBack = { finish() }
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent == null || intent.action != Intent.ACTION_SEND) return
        val mime = intent.type.orEmpty().lowercase()
        val streamUri: Uri? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(Intent.EXTRA_STREAM)
        }
        val sharedText = intent.getStringExtra(Intent.EXTRA_TEXT).orEmpty().trim()
        val pm = PluginManager.get(applicationContext)

        if (streamUri != null && mime.startsWith("video/")) {
            PluginStudioBridge.setTab(PluginStudioBridge.StudioTab.EDITOR)
            PluginStudioBridge.setStatus("Copying shared video for editing…")
            CoroutineScope(Dispatchers.IO).launch {
                val staged = pm.stageMediaUriForTermux(streamUri)
                staged.fold(
                    onSuccess = { path ->
                        PluginStudioBridge.setVideoPath(path)
                        PluginStudioBridge.setStatus("Video ready: $path")
                        PluginStudioBridge.appendLog("share", true, "Loaded video: $path")
                    },
                    onFailure = { e ->
                        PluginStudioBridge.setStatus("Video load failed: ${e.message}")
                        PluginStudioBridge.appendLog("share", false, e.message ?: "copy failed")
                    }
                )
            }
        } else if (streamUri != null && (mime.contains("zip") || mime.startsWith("text/"))) {
            PluginStudioBridge.setTab(PluginStudioBridge.StudioTab.PLUGINS)
            PluginStudioBridge.setStatus("Importing shared plugin…")
            CoroutineScope(Dispatchers.IO).launch {
                val res = pm.importFromUri(streamUri)
                res.fold(
                    onSuccess = { ids ->
                        val msg = "Installed plugin(s): ${ids.joinToString(", ")}"
                        PluginStudioBridge.setStatus(msg)
                        PluginStudioBridge.appendLog("import", true, msg)
                    },
                    onFailure = { e ->
                        PluginStudioBridge.setStatus("Import failed: ${e.message}")
                        PluginStudioBridge.appendLog("import", false, e.message ?: "import failed")
                    }
                )
            }
        } else if (sharedText.contains("github.com/", true)) {
            PluginStudioBridge.setTab(PluginStudioBridge.StudioTab.PLUGINS)
            PluginStudioBridge.setStatus("Installing GitHub plugin…")
            CoroutineScope(Dispatchers.IO).launch {
                val res = pm.installFromGitHub(sharedText)
                res.fold(
                    onSuccess = { ids ->
                        val msg = "Installed from GitHub: ${ids.joinToString(", ")}"
                        PluginStudioBridge.setStatus(msg)
                        PluginStudioBridge.appendLog("github", true, msg)
                    },
                    onFailure = { e ->
                        PluginStudioBridge.setStatus("GitHub failed: ${e.message}")
                        PluginStudioBridge.appendLog("github", false, e.message ?: "github failed")
                    }
                )
            }
        }
    }
}
