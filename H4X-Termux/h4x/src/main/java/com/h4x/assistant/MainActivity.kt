package com.h4x.assistant

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.h4x.assistant.data.H4XConstants
import com.h4x.assistant.license.LicenseGate
import com.h4x.assistant.license.LicenseManager
import com.h4x.assistant.service.H4XController
import com.h4x.assistant.service.H4XFloatingOverlayService
import com.h4x.assistant.ui.home.HomeScreen
import com.h4x.assistant.ui.settings.AccessibilityExplainerView
import com.h4x.assistant.ui.settings.ApiKeyEntryView
import com.h4x.assistant.ui.settings.NameEntryView
import com.h4x.assistant.ui.settings.AccountsScreen
import com.h4x.assistant.ui.settings.MemoryScreen
import com.h4x.assistant.ui.settings.NotesScreen
import com.h4x.assistant.ui.settings.SettingsScreen
import com.h4x.assistant.ui.settings.TermuxSetupView
import com.h4x.assistant.ui.settings.VoiceLockScreen
import com.h4x.assistant.ui.settings.VoicePickerScreen
import com.h4x.assistant.ui.theme.H4XTheme
import com.h4x.assistant.ui.theme.H4XTypography
import com.h4x.assistant.ui.theme.LiveWallpaperBackground
import com.h4x.assistant.ui.theme.LocalH4XPalette

class MainActivity : ComponentActivity() {

    private enum class Route {
        HOME,
        SETTINGS,
        API_KEY,
        NAME_ENTRY,
        VOICE_PICKER,
        ACCESSIBILITY_EXPLAINER,
        TERMUX_SETUP,
        ACCOUNTS,
        NOTES,
        VOICE_LOCK,
        MEMORY,
        LOCAL_MODEL,
        CALL_HANDLING,
        WALLPAPERS,
        PLUGINS
    }

    private lateinit var controller: H4XController
    private var showBatteryPrompt by mutableStateOf(false)
    private var showOverlayPrompt by mutableStateOf(false)
    private var showAccessibilityPrompt by mutableStateOf(false)

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        controller.syncWakeWordServiceState()
        maybeShowBatteryPrompt()
        maybeShowOverlayPrompt()
        maybeShowAccessibilityPrompt()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        controller = H4XController.getInstance(applicationContext)
        runCatching { LicenseManager.start(applicationContext) }
        handleIncomingShareIntent(intent)

        setContent {
            androidx.compose.runtime.LaunchedEffect(Unit) {
                requestStartupPermissions()
            }
            val isDarkTheme by controller.prefs.isDarkThemeFlow.collectAsState()
            val useCursiveFont by controller.prefs.useCursiveFontFlow.collectAsState()
            val echoGuardEnabled by controller.prefs.echoGuardFlow.collectAsState()
            val visionEnabled by controller.prefs.visionEnabledFlow.collectAsState()
            val orbState by controller.orbState.collectAsState()
            val audioLevel by controller.audioLevel.collectAsState()
            val hasApiKey by controller.prefs.hasApiKeyFlow.collectAsState()
            val maskedKey by controller.prefs.maskedApiKeyFlow.collectAsState()
            val maskedKey1 by controller.prefs.maskedApiKey1Flow.collectAsState()
            val maskedKey2 by controller.prefs.maskedApiKey2Flow.collectAsState()
            val apiKey1Enabled by controller.prefs.apiKey1EnabledFlow.collectAsState()
            val apiKey2Enabled by controller.prefs.apiKey2EnabledFlow.collectAsState()
            val aiEngineMode by controller.prefs.aiEngineModeFlow.collectAsState()
            val licenseState by LicenseManager.state.collectAsState()
            val licenseSummary = remember(licenseState) { LicenseManager.statusSummary() }
            val userName by controller.prefs.userNameFlow.collectAsState()
            val selectedVoice by controller.prefs.voiceFlow.collectAsState()
            val wakeWordEnabled by controller.prefs.wakeWordEnabledFlow.collectAsState()
            val floatingOverlayEnabled by controller.prefs.floatingOverlayEnabledFlow.collectAsState()
            val talkMode by controller.prefs.personaModeFlow.collectAsState()
            val isDark by controller.prefs.isDarkThemeFlow.collectAsState()
            val wallpaperId by controller.prefs.wallpaperIdFlow.collectAsState()
            val wallpaperMotion by controller.prefs.wallpaperMotionFlow.collectAsState()
            val customWallpaperUri by controller.prefs.customWallpaperUriFlow.collectAsState()
            val inSession by controller.inLiveSession.collectAsState()
            val micMuted by controller.micMuted.collectAsState()
            val chatEntries by controller.chatEntries.collectAsState()
            val transientError by controller.transientError.collectAsState()
            val speakerVerdict by controller.speakerVerdict.collectAsState()
            val phoneTaskRunning by controller.phoneTaskRunning.collectAsState()
            val gamingModeRunning by controller.gamingModeRunning.collectAsState()
            val actionLog by controller.actionLog.collectAsState()

            var route by remember { mutableStateOf(Route.HOME) }

            BackHandler(enabled = route != Route.HOME) {
                route = when (route) {
                    Route.API_KEY, Route.NAME_ENTRY, Route.VOICE_PICKER, Route.ACCESSIBILITY_EXPLAINER, Route.TERMUX_SETUP, Route.ACCOUNTS, Route.VOICE_LOCK, Route.MEMORY, Route.LOCAL_MODEL, Route.CALL_HANDLING, Route.WALLPAPERS, Route.PLUGINS -> Route.SETTINGS
                    Route.NOTES -> Route.ACCOUNTS
                    Route.SETTINGS -> Route.HOME
                    Route.HOME -> Route.HOME
                }
            }

            H4XTheme(isDark = isDarkTheme, useCursive = useCursiveFont) {
                LicenseGate {
                Box(modifier = Modifier.fillMaxSize()) {
                    val wallpaperScrimAlpha = 0f
                    LiveWallpaperBackground(
                        scrimAlpha = wallpaperScrimAlpha,
                        wallpaperId = wallpaperId,
                        motionEnabled = wallpaperMotion,
                        customUri = customWallpaperUri
                    )
                    AnimatedContent(
                        targetState = route,
                        transitionSpec = {
                            fadeIn(animationSpec = tween(220)) togetherWith
                                fadeOut(animationSpec = tween(180))
                        },
                        label = "h4x_nav"
                    ) { currentRoute ->
                        when (currentRoute) {
                            Route.HOME -> HomeScreen(
                                orbState = orbState,
                                audioLevel = audioLevel,
                                hasApiKey = hasApiKey,
                                inSession = inSession,
                                micMuted = micMuted,
                                echoGuardEnabled = echoGuardEnabled,
                                visionEnabled = visionEnabled,
                                voiceGenderLabel = H4XConstants.voiceGenderLabel(selectedVoice),
                                talkMode = talkMode,
                                userName = userName,
                                licenseLabel = licenseSummary,
                                apiSummary = maskedKey,
                                engineMode = aiEngineMode,
                                useCursiveFont = useCursiveFont,
                                chatEntries = chatEntries,
                                transientError = transientError,
                                speakerVerdict = speakerVerdict,
                                phoneTaskRunning = phoneTaskRunning,
                                gamingModeRunning = gamingModeRunning,
                                actionLog = actionLog,
                                onStopTask = { controller.cancelActiveTask() },
                                onToggleGamingMode = { controller.toggleGamingMode(launchGame = true) },
                                onOrbTap = { controller.toggleManualSession() },
                                onEndSession = { controller.endLiveSession() },
                                onToggleMute = { controller.toggleMicMute() },
                                onToggleEchoGuard = { controller.toggleEchoGuard() },
                                onToggleVision = { controller.toggleVision() },
                                onToggleVoiceGender = {
                                    val currentlyFemale = H4XConstants.isFemaleVoice(selectedVoice)
                                    controller.setVoiceGender(!currentlyFemale)
                                },
                                onToggleTalkMode = { controller.togglePersonaMode() },
                                onSelectEngineMode = { mode -> controller.prefs.setAiEngineMode(mode) },
                                onToggleFontStyle = { controller.prefs.setCursiveFontEnabled(!useCursiveFont) },
                                onSendTextOrLink = { text -> controller.submitUserTextOrLink(text) },
                                onClearChat = { controller.clearChatHistory() },
                                onOpenSettings = { route = Route.SETTINGS },
                                onOpenApiKeys = { route = Route.API_KEY },
                                onOpenPhoneControl = { route = Route.ACCESSIBILITY_EXPLAINER }
                            )

                            Route.SETTINGS -> SettingsScreen(
                                maskedApiKey = maskedKey,
                                maskedApiKey1 = maskedKey1,
                                maskedApiKey2 = maskedKey2,
                                apiKey1Enabled = apiKey1Enabled,
                                apiKey2Enabled = apiKey2Enabled,
                                onToggleApiKey1 = { controller.prefs.setApiKey1Enabled(it) },
                                onToggleApiKey2 = { controller.prefs.setApiKey2Enabled(it) },
                                userName = userName,
                                selectedVoice = selectedVoice,
                                wakeWordEnabled = wakeWordEnabled,
                                floatingOverlayEnabled = floatingOverlayEnabled,
                                isDarkTheme = isDarkTheme,
                                useCursiveFont = useCursiveFont,
                                onBack = { route = Route.HOME },
                                onOpenApiKey = { route = Route.API_KEY },
                                onOpenNameEntry = { route = Route.NAME_ENTRY },
                                onOpenVoicePicker = { route = Route.VOICE_PICKER },
                                onSelectVoiceGender = { female -> controller.setVoiceGender(female) },
                                onToggleWakeWord = { enabled ->
                                    controller.prefs.setWakeWordEnabled(enabled)
                                    controller.syncWakeWordServiceState()
                                },
                                onToggleFloatingOverlay = { enabled ->
                                    if (enabled && !Settings.canDrawOverlays(this@MainActivity)) {
                                        controller.prefs.setFloatingOverlayEnabled(true)
                                        openOverlayPermissionSettings()
                                    } else {
                                        controller.prefs.setFloatingOverlayEnabled(enabled)
                                        H4XFloatingOverlayService.sync(this@MainActivity, enabled)
                                    }
                                },
                                onToggleTheme = { dark ->
                                    controller.prefs.setDarkTheme(dark)
                                },
                                onToggleFontStyle = { cursive ->
                                    controller.prefs.setCursiveFontEnabled(cursive)
                                },
                                onOpenPhoneControlExplainer = {
                                    route = Route.ACCESSIBILITY_EXPLAINER
                                },
                                onOpenTermuxSetup = {
                                    route = Route.TERMUX_SETUP
                                },
                                onOpenAccounts = { route = Route.ACCOUNTS },
                                onOpenNotes = { route = Route.NOTES },
                                onOpenVoiceLock = { route = Route.VOICE_LOCK },
                                onOpenMemory = { route = Route.MEMORY },
                                onOpenLocalModel = { route = Route.LOCAL_MODEL },
                                onOpenCallHandling = { route = Route.CALL_HANDLING },
                                onOpenWallpapers = { route = Route.WALLPAPERS },
                                onOpenPlugins = { route = Route.PLUGINS },
                                onPersonaModeChanged = { mode -> controller.setPersonaMode(mode) },
                                onRequestCallPermissions = { requestCallPermissionsIfNeeded() }
                            )

                            Route.API_KEY -> ApiKeyEntryView(
                                initialKey1 = controller.prefs.getApiKey1().orEmpty(),
                                initialKey2 = controller.prefs.getApiKey2().orEmpty(),
                                initialEnabled1 = controller.prefs.isApiKey1Enabled(),
                                initialEnabled2 = controller.prefs.isApiKey2Enabled(),
                                onSave = { key1, en1, key2, en2 ->
                                    controller.prefs.setApiKey1(key1)
                                    controller.prefs.setApiKey1Enabled(en1)
                                    controller.prefs.setApiKey2(key2)
                                    controller.prefs.setApiKey2Enabled(en2)
                                    route = Route.SETTINGS
                                },
                                onClear1 = {
                                    controller.prefs.clearApiKey1()
                                },
                                onClear2 = {
                                    controller.prefs.clearApiKey2()
                                },
                                onCancel = { route = Route.SETTINGS }
                            )

                            Route.NAME_ENTRY -> NameEntryView(
                                initialName = userName,
                                onSave = { name ->
                                    controller.prefs.setUserName(name)
                                    route = Route.SETTINGS
                                },
                                onCancel = { route = Route.SETTINGS }
                            )

                            Route.VOICE_PICKER -> VoicePickerScreen(
                                prefs = controller.prefs,
                                selectedVoice = selectedVoice,
                                onSelectVoice = { voice -> controller.selectVoice(voice) },
                                onBack = { route = Route.SETTINGS }
                            )

                            Route.ACCESSIBILITY_EXPLAINER -> AccessibilityExplainerView(
                                onBack = { route = Route.SETTINGS }
                            )

                            Route.TERMUX_SETUP -> TermuxSetupView(
                                onBack = { route = Route.SETTINGS }
                            )

                            Route.ACCOUNTS -> AccountsScreen(
                                onBack = { route = Route.SETTINGS },
                                onOpenNotes = { route = Route.NOTES }
                            )

                            Route.NOTES -> NotesScreen(
                                onBack = { route = Route.ACCOUNTS }
                            )

                            Route.VOICE_LOCK -> VoiceLockScreen(
                                onBack = { route = Route.SETTINGS }
                            )

                            Route.MEMORY -> MemoryScreen(
                                onBack = { route = Route.SETTINGS }
                            )

                            Route.LOCAL_MODEL -> com.h4x.assistant.ui.settings.LocalModelScreen(
                                onBack = { route = Route.SETTINGS },
                                onEngineModeChanged = { _ -> }
                            )

                            Route.CALL_HANDLING -> com.h4x.assistant.ui.settings.CallHandlingScreen(
                                onBack = { route = Route.SETTINGS },
                                onReadSummaryAloud = { spokenPrompt ->
                                    route = Route.HOME
                                    controller.submitUserTextOrLink(spokenPrompt)
                                }
                            )

                            Route.WALLPAPERS -> com.h4x.assistant.ui.settings.WallpaperPickerScreen(
                                prefs = controller.prefs,
                                onBack = { route = Route.SETTINGS }
                            )

                            Route.PLUGINS -> com.h4x.assistant.ui.settings.PluginsScreen(
                                onBack = { route = Route.SETTINGS }
                            )
                        }
                    }

                    if (showBatteryPrompt) {
                        PermissionPromptOverlay(
                            title = "background wake word",
                            body = "Allow unrestricted battery use so Sara can keep listening for \"hey sara\" when the screen is off.",
                            onAllow = {
                                controller.prefs.markBatteryPromptShown()
                                showBatteryPrompt = false
                                openBatteryExemptionSettings()
                            },
                            onDismiss = {
                                controller.prefs.markBatteryPromptShown()
                                showBatteryPrompt = false
                                maybeShowOverlayPrompt()
                            }
                        )
                    } else if (showOverlayPrompt) {
                        PermissionPromptOverlay(
                            title = "floating sara button",
                            body = "Allow Display over other apps so the floating Sara button stays accessible above Termux and other apps.",
                            onAllow = {
                                controller.prefs.markOverlayPromptShown()
                                showOverlayPrompt = false
                                openOverlayPermissionSettings()
                            },
                            onDismiss = {
                                controller.prefs.markOverlayPromptShown()
                                showOverlayPrompt = false
                                maybeShowAccessibilityPrompt()
                            }
                        )
                    } else if (showAccessibilityPrompt) {
                        PermissionPromptOverlay(
                            title = "phone control (accessibility)",
                            body = "Enable Sara Accessibility to see screens, type text, and send messages. On Android 13-15 APK installs, first tap App Info -> 3 dots -> Allow restricted settings.",
                            onAllow = {
                                controller.prefs.markAccessibilityPromptShown()
                                showAccessibilityPrompt = false
                                route = Route.ACCESSIBILITY_EXPLAINER
                            },
                            onDismiss = {
                                controller.prefs.markAccessibilityPromptShown()
                                showAccessibilityPrompt = false
                            }
                        )
                    }
                }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingShareIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        LicenseManager.touch()
        controller.syncWakeWordServiceState()
        H4XFloatingOverlayService.sync(this, controller.prefs.isFloatingOverlayEnabled())
        Thread {
            runCatching { com.h4x.assistant.service.AccessibilityGuardian.ensureEnabled(applicationContext) }
        }.start()
    }

    private fun handleIncomingShareIntent(intent: Intent?) {
        if (intent == null) return
        if (intent.getBooleanExtra("open_plugins", false)) {
            intent.removeExtra("open_plugins")
            com.h4x.assistant.data.PluginStudioBridge.triggerOpenPluginsInPlace()
            return
        }
        if (intent.action != Intent.ACTION_SEND) return
        val mime = intent.type.orEmpty().lowercase()
        val streamUri: Uri? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(Intent.EXTRA_STREAM)
        }
        val pm = com.h4x.assistant.data.PluginManager.get(applicationContext)

        if (streamUri != null && mime.startsWith("video/")) {
            com.h4x.assistant.data.PluginStudioBridge.triggerOpenPluginsInPlace("chat")
            com.h4x.assistant.data.PluginStudioBridge.addChatBubble(
                com.h4x.assistant.data.PluginStudioBridge.BubbleRole.STATUS,
                "Loading shared video…",
                "VIDEO"
            )
            Thread {
                kotlinx.coroutines.runBlocking {
                    val staged = pm.stageMediaUriForTermux(streamUri)
                    staged.fold(
                        onSuccess = { path ->
                            com.h4x.assistant.data.PluginStudioBridge.setVideoPath(path)
                            com.h4x.assistant.data.PluginStudioBridge.addChatBubble(
                                com.h4x.assistant.data.PluginStudioBridge.BubbleRole.SARA,
                                "Video attached! What should I do? (e.g. Make 9:16 Reel, Trim 0 15, Cyberpunk Filter, Speed 1.5, Make Thumbnail)",
                                "VIDEO READY",
                                outputPath = path
                            )
                        },
                        onFailure = { e ->
                            com.h4x.assistant.data.PluginStudioBridge.addChatBubble(
                                com.h4x.assistant.data.PluginStudioBridge.BubbleRole.STATUS,
                                "Video load failed: ${e.message}",
                                "ERROR",
                                isError = true
                            )
                        }
                    )
                }
            }.start()
            return
        }

        if (streamUri != null && mime.contains("zip")) {
            com.h4x.assistant.data.PluginStudioBridge.triggerOpenPluginsInPlace("chat")
            Thread {
                kotlinx.coroutines.runBlocking {
                    val res = pm.importFromUri(streamUri)
                    res.fold(
                        onSuccess = { ids ->
                            com.h4x.assistant.data.PluginStudioBridge.addChatBubble(
                                com.h4x.assistant.data.PluginStudioBridge.BubbleRole.SARA,
                                "Installed plugin(s): ${ids.joinToString(", ")}. Ready to use!",
                                "PLUGIN"
                            )
                        },
                        onFailure = { e ->
                            com.h4x.assistant.data.PluginStudioBridge.addChatBubble(
                                com.h4x.assistant.data.PluginStudioBridge.BubbleRole.STATUS,
                                "Import failed: ${e.message}",
                                "ERROR",
                                isError = true
                            )
                        }
                    )
                }
            }.start()
            return
        }

        val shared = intent.getStringExtra(Intent.EXTRA_TEXT)?.trim().orEmpty()
        if (shared.isNotEmpty()) {
            controller.submitUserTextOrLink(shared)
            intent.removeExtra(Intent.EXTRA_TEXT)
        }
    }

    private fun requestStartupPermissions() {
        val needed = mutableListOf(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            needed.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (isTermuxInstalled() && packageName != "com.termux") {
            needed.add("com.termux.permission.RUN_COMMAND")
        }
        val missing = needed.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isEmpty()) {
            controller.syncWakeWordServiceState()
            maybeShowBatteryPrompt()
            maybeShowOverlayPrompt()
            maybeShowAccessibilityPrompt()
            H4XFloatingOverlayService.sync(this, controller.prefs.isFloatingOverlayEnabled())
        } else {
            permissionLauncher.launch(missing.toTypedArray())
        }
    }

    private fun requestCallPermissionsIfNeeded() {
        val needed = listOf(
            Manifest.permission.READ_PHONE_STATE,
            Manifest.permission.ANSWER_PHONE_CALLS
        ).filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (needed.isNotEmpty()) {
            permissionLauncher.launch(needed.toTypedArray())
        }
    }

    private fun isTermuxInstalled(): Boolean {
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                packageManager.getPackageInfo("com.termux", PackageManager.PackageInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                packageManager.getPackageInfo("com.termux", 0)
            }
            true
        }.getOrDefault(false)
    }

    private fun maybeShowBatteryPrompt() {
        if (!controller.prefs.isWakeWordEnabled() || controller.prefs.hasShownBatteryPrompt()) {
            return
        }
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        if (!pm.isIgnoringBatteryOptimizations(packageName)) {
            showBatteryPrompt = true
        } else {
            controller.prefs.markBatteryPromptShown()
        }
    }

    private fun maybeShowOverlayPrompt() {
        if (showBatteryPrompt) return
        if (!controller.prefs.isFloatingOverlayEnabled() || controller.prefs.hasShownOverlayPrompt()) {
            return
        }
        if (!Settings.canDrawOverlays(this)) {
            showOverlayPrompt = true
        } else {
            controller.prefs.markOverlayPromptShown()
        }
    }

    private fun maybeShowAccessibilityPrompt() {
        if (showBatteryPrompt || showOverlayPrompt) return
        if (controller.prefs.hasShownAccessibilityPrompt()) return
        if (!com.h4x.assistant.service.H4XAccessibilityService.isEnabled(this)) {
            showAccessibilityPrompt = true
        } else {
            controller.prefs.markAccessibilityPromptShown()
        }
    }

    private fun openOverlayPermissionSettings() {
        val intent = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION).apply {
            data = Uri.parse("package:$packageName")
        }
        runCatching { startActivity(intent) }.onFailure {
            runCatching { startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION)) }
        }
    }

    @SuppressLint("BatteryLife")
    private fun openBatteryExemptionSettings() {
        val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
            data = Uri.parse("package:$packageName")
        }
        runCatching { startActivity(intent) }.onFailure {
            runCatching { startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
        }
    }
}

@Composable
private fun PermissionPromptOverlay(
    title: String,
    body: String,
    onAllow: () -> Unit,
    onDismiss: () -> Unit
) {
    val palette = LocalH4XPalette.current

    Box(
        modifier = Modifier
            .fillMaxSize()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = {}
            )
            .padding(24.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(22.dp)
        ) {
            Text(
                text = title.replaceFirstChar { it.uppercase() },
                style = H4XTypography.titleLight,
                color = palette.accentCyan
            )
            Spacer(modifier = Modifier.height(12.dp))
            Text(
                text = body,
                style = H4XTypography.bodyLight,
                color = palette.primary
            )
            Spacer(modifier = Modifier.height(22.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(18.dp, Alignment.End),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Later",
                    style = H4XTypography.bodyMedium,
                    color = palette.secondary,
                    modifier = Modifier
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = onDismiss
                        )
                        .padding(horizontal = 8.dp, vertical = 6.dp)
                )
                Text(
                    text = "Allow",
                    style = H4XTypography.bodyMedium,
                    color = palette.accentCyan,
                    modifier = Modifier
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = onAllow
                        )
                        .padding(horizontal = 8.dp, vertical = 6.dp)
                )
            }
        }
    }
}
