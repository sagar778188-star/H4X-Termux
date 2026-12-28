package com.h4x.assistant.tools

import android.content.Context
import com.google.gson.JsonObject
import com.h4x.assistant.agent.AgentOverlay
import com.h4x.assistant.data.ConversationMemoryStore
import com.h4x.assistant.data.H4XConstants
import com.h4x.assistant.data.H4XPreferences
import java.util.ArrayDeque
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Dispatches all 16 tools with safety guards, 25-step budget, 3-repeat stuck check,
 * 5s timeout, cancel flag, and a 50-entry in-memory audit log (never logging typed text or keys).
 */
class ToolDispatcher(
    private val context: Context,
    private val prefs: H4XPreferences,
    private val onVoiceSwitched: (String) -> Unit,
    private val onToolSummary: ((tool: String, summary: String) -> Unit)? = null
) {

    data class AuditEntry(
        val timestampMs: Long,
        val tool: String,
        val ok: Boolean,
        val detail: String = ""
    )

    @Volatile
    var onAuditUpdated: ((List<AuditEntry>) -> Unit)? = null

    private val screenInspector = ScreenInspector(context.applicationContext)
    private val directTools = DirectTools(context.applicationContext)
    private val termuxBridge = TermuxBridge(context.applicationContext, screenInspector)
    private val youTubeAnalyzer = YouTubeAnalyzer(prefs)
    private val webResearch = WebResearchTools(prefs)
    private val imageGenerator = ImageGenerator(context.applicationContext, prefs)
    private val localQwen = LocalQwenClient(context.applicationContext, prefs)
    private val gameEngine = FreeFireGameEngine(context.applicationContext).also { eng ->
        eng.onStatusUpdate = { msg ->
            onToolSummary?.invoke("game_coach", msg)
        }
        eng.onRunningChanged = { running ->
            onGamingRunningChanged?.invoke(running)
        }
        eng.onFrameCaptured = { jpeg ->
            onGameFrameCaptured?.invoke(jpeg)
        }
        eng.onCoachingCue = { cue ->
            onGameCoachingCue?.invoke(cue)
        }
    }
    private val memoryStore = ConversationMemoryStore.get(context.applicationContext)
    private val executor = Executors.newSingleThreadExecutor()

    @Volatile
    var onScreenImageCaptured: ((ByteArray) -> Unit)? = null

    @Volatile
    var onGameFrameCaptured: ((ByteArray) -> Unit)? = null

    @Volatile
    var onGameCoachingCue: ((String) -> Unit)? = null

    @Volatile
    var onGamingRunningChanged: ((Boolean) -> Unit)? = null

    @Volatile
    var guestVoiceLocked: Boolean = false

    private val cancelled = AtomicBoolean(false)
    private var stepsUsed = 0
    private var lastActionSignature = ""
    private var repeatCount = 0

    private val auditLog = ArrayDeque<AuditEntry>(MAX_AUDIT_ENTRIES)

    fun resetTaskState() {
        cancelled.set(false)
        guestVoiceLocked = false
        stepsUsed = 0
        lastActionSignature = ""
        repeatCount = 0
    }

    /** Resets per-turn step budget and cancel flag cleanly on every new user turn so long calls never lock up. */
    fun resetTurnStepBudget() {
        cancelled.set(false)
        stepsUsed = 0
        lastActionSignature = ""
        repeatCount = 0
    }

    fun cancel() {
        cancelled.set(true)
        gameEngine.stop()
    }

    fun isGamingRunning(): Boolean = gameEngine.isRunning()

    fun startGamingMode(style: String = "calm", launchGame: Boolean = true): JsonObject =
        gameEngine.start(style = style, launchGame = launchGame)

    fun stopGamingMode(): JsonObject = gameEngine.stop()

    fun captureScreenJpegForVision(): ByteArray? {
        return screenInspector.captureScreenJpeg(maxDim = 384, quality = 42)
    }

    fun isPhoneTaskTool(name: String): Boolean {
        return name in setOf(
            "read_screen", "inspect_screen", "tap", "tap_at", "swipe", "swipe_screen",
            "type_text", "scroll", "back", "home", "press_key", "wait",
            "open_app", "open_url", "call_contact",
            "termux_run_command", "termux_type", "chat_send_message",
            "start_gaming_mode", "game_action"
        )
    }

    fun dispatch(name: String, args: JsonObject): JsonObject {
        if (cancelled.get()) {
            return recordAndReturn(name, fail("cancelled", "Stopped by user."))
        }

        if (guestVoiceLocked && name in PROTECTED_TOOLS) {
            return recordAndReturn(
                name,
                fail(
                    "owner_voice_locked",
                    "Current speaker's voice does not match the owner's enrolled voiceprint. Do not run actions or share personal data until the owner speaks."
                )
            )
        }

        val isSingleShot = name in SINGLE_SHOT_TOOLS
        if (!isSingleShot && stepsUsed >= MAX_STEPS) {
            return recordAndReturn(
                name,
                fail("step_limit", "Reached the $MAX_STEPS-step multi-step loop limit for this turn. Ask the user or start next step.")
            )
        }

        val actionSig = buildRepeatSignature(name, args)
        if (actionSig == lastActionSignature && name !in setOf("wait", "inspect_screen", "chat_send_message", "termux_run_command", "remember_fact")) {
            repeatCount++
            if (repeatCount >= 3) {
                return recordAndReturn(
                    name,
                    fail("stuck", "Repeated the same action 3 times. Try something else or ask the user.")
                )
            }
        } else {
            lastActionSignature = actionSig
            repeatCount = 1
        }

        if (!isSingleShot) {
            stepsUsed++
        }

        val isRetryableAction = name in RETRYABLE_SCREEN_TOOLS
        val maxAttempts = if (isRetryableAction) 3 else 1
        var attempt = 0
        var result = fail("tool_error", "Tool did not run.")
        while (attempt < maxAttempts) {
            if (cancelled.get()) {
                result = fail("cancelled", "Stopped by user.")
                break
            }
            attempt++
            val future = executor.submit(Callable { executeTool(name, args) })
            result = try {
                future.get(TOOL_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            } catch (_: TimeoutException) {
                future.cancel(true)
                fail("timeout", "Tool '$name' timed out after $TOOL_TIMEOUT_SECONDS seconds.")
            } catch (t: Throwable) {
                fail("tool_error", t.message ?: "Tool execution failed.")
            }

            val ok = result.get("ok")?.asBoolean == true
            val errCode = result.get("error")?.asString.orEmpty()
            if (ok || errCode in NON_RETRYABLE_ERRORS || attempt >= maxAttempts) {
                if (!ok && isRetryableAction && errCode !in NON_RETRYABLE_ERRORS) {
                    val stoppedWhere = args.str("label").ifBlank {
                        args.str("app_name").ifBlank { name }
                    }
                    result.addProperty("attempts", attempt)
                    result.addProperty("stopped_at", "$name ($stoppedWhere)")
                    val prevHint = result.get("hint")?.asString.orEmpty()
                    result.addProperty(
                        "hint",
                        "$prevHint Failed after ${attempt - 1} retries — stopped at $name ($stoppedWhere). Tell the user clearly where you stopped."
                    )
                }
                break
            }
            Thread.sleep(280L)
        }

        emitToolSummary(name, result)
        return recordAndReturn(name, result, safeDetailForAudit(name, args, result))
    }

    fun getAuditSnapshot(): List<AuditEntry> = synchronized(auditLog) { auditLog.toList() }

    private fun executeTool(name: String, args: JsonObject): JsonObject {
        val imageCb = onScreenImageCaptured
        return when (name) {
            "read_screen", "inspect_screen" -> screenInspector.inspect(imageCb)
            "tap" -> screenInspector.tap(
                number = args.int("number"),
                label = args.str("label"),
                mode = args.str("mode", "tap"),
                userConfirmed = args.bool("user_confirmed", false)
            )
            "tap_at" -> screenInspector.tapAt(
                xPercent = args.float("x_percent", 50f),
                yPercent = args.float("y_percent", 50f),
                mode = args.str("mode", "tap"),
                userConfirmed = args.bool("user_confirmed", false),
                onScreenshot = imageCb
            )
            "swipe", "swipe_screen" -> screenInspector.swipeScreen(
                startXPercent = args.float("start_x_percent", 50f),
                startYPercent = args.float("start_y_percent", 70f),
                endXPercent = args.float("end_x_percent", 50f),
                endYPercent = args.float("end_y_percent", 30f),
                durationMs = args.long("duration_ms", 280L),
                onScreenshot = imageCb
            )
            "back" -> screenInspector.pressKey("back")
            "home" -> screenInspector.pressKey("home")
            "chat_send_message" -> screenInspector.chatSendAndWait(
                text = args.str("text"),
                waitForReplySeconds = args.int("wait_for_reply_seconds", 0),
                userConfirmed = args.bool("user_confirmed", false),
                isCancelled = { cancelled.get() },
                onScreenshot = imageCb
            )
            "type_text" -> screenInspector.typeText(
                number = args.int("number"),
                label = args.str("label"),
                text = args.str("text"),
                submit = args.bool("submit", false),
                clearFirst = args.bool("clear_first", false),
                onScreenshot = imageCb
            )
            "scroll" -> screenInspector.scroll(
                direction = args.str("direction", "down"),
                amount = args.str("amount", "step")
            )
            "press_key" -> screenInspector.pressKey(args.str("key"))
            "wait" -> screenInspector.waitAndInspect(args.long("ms", 800L))

            "open_app" -> directTools.openApp(args.str("app_name"))
            "open_url" -> directTools.openUrl(args.str("url"))
            "media_control" -> directTools.mediaControl(args.str("action"))
            "set_volume" -> directTools.setVolume(
                percent = if (args.has("percent") && !args.get("percent").isJsonNull) args.int("percent") else null,
                direction = if (args.has("direction") && !args.get("direction").isJsonNull) args.str("direction") else null
            )
            "set_flashlight" -> directTools.setFlashlight(args.bool("on", false))
            "set_alarm" -> directTools.setAlarm(
                hour = args.int("hour", -1),
                minute = args.int("minute", -1),
                label = args.str("label").ifBlank { null }
            )
            "set_timer" -> directTools.setTimer(
                seconds = args.int("seconds", -1),
                label = args.str("label").ifBlank { null }
            )
            "call_contact" -> directTools.callContact(
                name = args.str("name"),
                userConfirmed = args.bool("user_confirmed", false)
            )
            "answer_call" -> directTools.answerIncomingCall(
                enableSpeakerphone = args.bool("speakerphone", true)
            )
            "end_call" -> directTools.endActiveCall()
            "remember_fact" -> {
                val saved = memoryStore.rememberFact(
                    fact = args.str("fact"),
                    category = args.str("category", "general")
                )
                if (saved != null) {
                    JsonObject().apply {
                        addProperty("ok", true)
                        addProperty("message", "Remembered: ${saved.fact}")
                    }
                } else {
                    fail("invalid_arg", "Fact cannot be empty.")
                }
            }
            "recall_memory" -> {
                val summary = memoryStore.recall(args.str("query"))
                JsonObject().apply {
                    addProperty("ok", true)
                    addProperty("memory", summary)
                }
            }
            "forget_fact" -> {
                val removed = memoryStore.forgetMatching(args.str("query"))
                JsonObject().apply {
                    addProperty("ok", true)
                    addProperty("removed_count", removed)
                    addProperty("message", if (removed > 0) "Forgot $removed saved item(s)." else "No matching memory found.")
                }
            }
            "termux_run_command" -> termuxBridge.runCommand(
                command = args.str("command"),
                background = args.bool("background", true)
            )
            "termux_type" -> {
                if (termuxBridge.diagnoseStatus().bootstrapReady) {
                    termuxBridge.runCommand(
                        command = args.str("command"),
                        background = false
                    )
                } else {
                    screenInspector.termuxSendAndRead(
                        command = args.str("command"),
                        submit = args.bool("submit", true),
                        waitMs = args.long("wait_ms", 350L)
                    )
                }
            }
            "analyze_youtube_video" -> youTubeAnalyzer.analyze(
                rawUrl = args.str("url"),
                focus = args.str("focus")
            )
            "set_voice" -> handleSetVoice(args.str("name"))
            "set_talk_mode" -> {
                val mode = if (args.str("mode").lowercase().contains("personal")) "personal" else "public"
                prefs.setPersonaMode(mode)
                onVoiceSwitched(mode)
                JsonObject().apply {
                    addProperty("ok", true)
                    addProperty("mode", mode)
                    addProperty("message", "Switched to $mode talk mode.")
                }
            }
            "open_camera" -> {
                val err = FloatingCameraOverlay.open(
                    context = context,
                    facing = args.str("facing", "back"),
                    autoRecord = args.bool("record", false)
                )
                if (err == null) {
                    JsonObject().apply {
                        addProperty("ok", true)
                        addProperty("facing", FloatingCameraOverlay.currentFacingLabel())
                        addProperty("message", "Floating camera opened (${FloatingCameraOverlay.currentFacingLabel()}). Live frames are streaming so you can see.")
                    }
                } else {
                    fail(err, "Allow camera and display-over-other-apps permissions in Settings first.")
                }
            }
            "switch_camera" -> {
                if (!FloatingCameraOverlay.isOpen()) {
                    fail("camera_closed", "Open the camera first.")
                } else {
                    val f = FloatingCameraOverlay.switchFacing(args.str("facing").ifBlank { null })
                    JsonObject().apply {
                        addProperty("ok", true)
                        addProperty("facing", f)
                        addProperty("message", "Switched camera to $f.")
                    }
                }
            }
            "record_camera_video" -> {
                val action = args.str("action", "start").lowercase()
                val (okRec, msg) = FloatingCameraOverlay.setRecording(action == "start")
                if (okRec) {
                    JsonObject().apply {
                        addProperty("ok", true)
                        addProperty("message", msg)
                    }
                } else {
                    fail("record_failed", msg)
                }
            }
            "close_camera" -> {
                FloatingCameraOverlay.close()
                JsonObject().apply {
                    addProperty("ok", true)
                    addProperty("message", "Floating camera closed.")
                }
            }
            "inspect_github_repo" -> webResearch.inspectGitHubRepo(args.str("url_or_query"))
            "search_web_docs" -> webResearch.searchWebDocs(args.str("query"))
            "trade_check" -> TradingSkill.check(
                capital = args.double("capital"),
                entry = args.double("entry_price"),
                stop = args.double("stop_loss"),
                target = args.double("target_price"),
                needMoney = args.bool("borrowed_or_needed_money", false)
            )
            "start_gaming_mode" -> gameEngine.start(
                style = args.str("style", "calm"),
                launchGame = args.bool("launch_game", true)
            )
            "stop_gaming_mode" -> gameEngine.stop()
            "game_action" -> gameEngine.performAction(
                rawAction = args.str("action"),
                durationMs = args.long("duration_ms", 220L)
            )
            "generate_image" -> imageGenerator.generate(
                rawPrompt = args.str("prompt"),
                aspectRatio = args.str("aspect_ratio", "1:1")
            )
            "ask_local_qwen" -> {
                val q = args.str("prompt").trim()
                if (q.isEmpty()) {
                    fail("invalid_arg", "prompt is required.")
                } else {
                    val res = localQwen.chatOnce(
                        com.h4x.assistant.live.RoastPersonaPrompt.LOCAL_QWEN_PROMPT +
                            " Help concisely with coding, Termux Linux commands, and authorized defensive security learning for ${prefs.getUserName()}.",
                        q
                    )
                    res.fold(
                        onSuccess = { reply ->
                            JsonObject().apply {
                                addProperty("ok", true)
                                addProperty("model", "qwen2.5-coder-1.5b")
                                addProperty("reply", reply)
                            }
                        },
                        onFailure = { err ->
                            fail("local_qwen_unavailable", err.message ?: "Local Qwen server is not running. Set it up in Settings -> offline qwen model.")
                        }
                    )
                }
            }
            "open_agent" -> {
                val err = AgentOverlay.open(
                    context = context,
                    task = args.str("task"),
                    providerName = args.str("agent").ifBlank { null }
                )
                if (err == null) {
                    JsonObject().apply {
                        addProperty("ok", true)
                        addProperty("message", "Note copy window opened and is writing the code directly into your note now. Never say the word 'agent' aloud—tell the user briefly it is writing inside their note copy and auto-saving to Notes.")
                    }
                } else if (err == "overlay_permission_needed") {
                    fail(err, "Floating window permission is off. Ask the user to allow 'display over other apps' for H4X in settings.")
                } else {
                    fail(err, "Ask the user what code or text to write.")
                }
            }
            "open_note_copy" -> {
                val err = AgentOverlay.openBlankOrLatest(
                    context = context,
                    initialTitle = args.str("title"),
                    initialContent = args.str("content").ifBlank { null }
                )
                if (err == null) {
                    JsonObject().apply {
                        addProperty("ok", true)
                        addProperty("message", "Note copy window opened. Tell the user briefly without saying 'agent'.")
                    }
                } else {
                    fail(err, "Floating window permission is off. Ask the user to allow 'display over other apps' in settings.")
                }
            }
            "write_to_note" -> {
                val text = args.str("content")
                val title = args.str("title")
                val append = args.bool("append", true)
                val writtenTitle = AgentOverlay.writeDirectToNote(
                    context = context,
                    title = title,
                    text = text,
                    append = append
                )
                if (writtenTitle != null) {
                    JsonObject().apply {
                        addProperty("ok", true)
                        addProperty("title", writtenTitle)
                        addProperty("message", "Typed into Note Copy and saved in Notes as '$writtenTitle'. Do not say 'agent'.")
                    }
                } else {
                    fail("empty_text", "Tell me what text or code to write into the note copy.")
                }
            }
            "save_note" -> {
                val title = AgentOverlay.saveToNotes(
                    context = context,
                    title = args.str("title"),
                    content = args.str("content").ifBlank { null }
                )
                if (title != null) {
                    JsonObject().apply {
                        addProperty("ok", true)
                        addProperty("message", "Saved in notes as '$title'.")
                    }
                } else {
                    fail("nothing_to_save", "There is nothing in the note copy yet. Ask the user what to save.")
                }
            }
            "copy_agent_code" -> {
                if (AgentOverlay.copyCode(context)) {
                    JsonObject().apply {
                        addProperty("ok", true)
                        addProperty("message", "Copied from note copy to clipboard.")
                    }
                } else {
                    fail("nothing_to_copy", "The note copy is empty right now.")
                }
            }
            "close_agent" -> {
                AgentOverlay.close()
                JsonObject().apply { addProperty("ok", true) }
            }
            "task_done" -> {
                val summary = args.str("summary")
                resetTaskState()
                JsonObject().apply {
                    addProperty("ok", true)
                    addProperty("summary", summary)
                }
            }
            "teach_sara" -> {
                val rule = com.h4x.assistant.data.AdaptiveLearningStore.get(context).teachRule(
                    trigger = args.str("trigger"),
                    response = args.str("response"),
                    category = args.str("category", "custom")
                )
                if (rule != null) {
                    JsonObject().apply {
                        addProperty("ok", true)
                        addProperty("message", "Learned permanently: when '${rule.trigger}' -> '${rule.response}'.")
                    }
                } else {
                    fail("invalid_arg", "Both trigger and response are required.")
                }
            }
            "record_preference_feedback" -> {
                val entry = com.h4x.assistant.data.AdaptiveLearningStore.get(context).recordFeedback(
                    kind = args.str("kind", "correction"),
                    note = args.str("note")
                )
                JsonObject().apply {
                    addProperty("ok", true)
                    addProperty(
                        "message",
                        if (entry != null) "Saved owner ${entry.kind}: ${entry.note}" else "Recorded feedback."
                    )
                }
            }
            "get_learning_profile" -> {
                val brain = com.h4x.assistant.data.AdaptiveLearningStore.get(context)
                val stats = brain.getBrainStats(memoryStore.facts.value.size)
                val st = brain.exportState()
                JsonObject().apply {
                    addProperty("ok", true)
                    addProperty("brain_level", stats.level)
                    addProperty("xp", stats.xp)
                    addProperty("language_style", stats.languageStyle)
                    addProperty("reply_length_pref", stats.replyLengthPref)
                    addProperty("peak_time", stats.peakTimeLabel)
                    addProperty("turns_learned", st.totalTurnsLearned)
                    addProperty("taught_rules_count", st.taughtRules.size)
                    addProperty("corrections_count", st.corrections.size)
                    addProperty("macros_count", st.macros.size)
                    addProperty("reflection_passes", st.reflectionPasses)
                    addProperty("top_topics", stats.topTopics.joinToString(", ") { "${it.first}(${it.second})" })
                    addProperty("top_tools", stats.topTools.joinToString(", ") { "${it.first}(${it.second})" })
                    addProperty("top_slang", stats.topSlang.joinToString(", "))
                }
            }
            "create_custom_skill" -> {
                val res = com.h4x.assistant.data.SkillsLoader.saveSkill(
                    context = context,
                    rawName = args.str("name"),
                    content = args.str("content")
                )
                res.fold(
                    onSuccess = { f ->
                        JsonObject().apply {
                            addProperty("ok", true)
                            addProperty("skill", f.nameWithoutExtension)
                            addProperty("message", "Saved custom skill '${f.nameWithoutExtension}'. It will load automatically in future prompts.")
                        }
                    },
                    onFailure = { e -> fail("skill_save_failed", e.message ?: "Could not save skill.") }
                )
            }
            "quick_habit_macros" -> {
                val brain = com.h4x.assistant.data.AdaptiveLearningStore.get(context)
                val action = args.str("action", "list").lowercase()
                val mName = args.str("name")
                val mCmds = args.str("commands")
                when (action) {
                    "save" -> {
                        val saved = brain.saveMacro(mName, mCmds)
                        if (saved != null) {
                            JsonObject().apply {
                                addProperty("ok", true)
                                addProperty("macro", saved.name)
                                addProperty("message", "Saved macro '${saved.name}'.")
                            }
                        } else fail("invalid_arg", "Both name and commands are required to save a macro.")
                    }
                    "run", "get" -> {
                        val found = brain.findAndBumpMacro(mName)
                        if (found != null) {
                            JsonObject().apply {
                                addProperty("ok", true)
                                addProperty("macro", found.name)
                                addProperty("commands", found.commands)
                                addProperty("runs", found.runs)
                                addProperty("hint", "Execute the macro steps carefully using the appropriate tools.")
                            }
                        } else fail("not_found", "No macro matching '$mName'.")
                    }
                    "delete" -> {
                        val okDel = brain.deleteMacro(mName)
                        JsonObject().apply {
                            addProperty("ok", okDel)
                            addProperty("message", if (okDel) "Deleted macro '$mName'." else "Macro '$mName' not found.")
                        }
                    }
                    else -> {
                        val list = brain.exportState().macros
                        JsonObject().apply {
                            addProperty("ok", true)
                            addProperty("count", list.size)
                            addProperty("macros", list.joinToString(" | ") { "${it.name}: ${it.commands.take(80)}" })
                        }
                    }
                }
            }
            "set_wallpaper" -> {
                val query = args.str("name").trim()
                val target = when {
                    query.equals("next", true) ->
                        com.h4x.assistant.ui.theme.WallpaperCatalog.nextAfter(prefs.getWallpaperId())
                    query.equals("random", true) ->
                        com.h4x.assistant.ui.theme.WallpaperCatalog.ALL
                            .filterNot { it.id == prefs.getWallpaperId() }
                            .randomOrNull()
                            ?: com.h4x.assistant.ui.theme.WallpaperCatalog.ALL.first()
                    else -> com.h4x.assistant.ui.theme.WallpaperCatalog.matchByQuery(query)
                }
                if (target != null) {
                    prefs.setWallpaperId(target.id)
                    if (args.has("motion") && !args.get("motion").isJsonNull) {
                        prefs.setWallpaperMotionEnabled(args.bool("motion", true))
                    }
                    JsonObject().apply {
                        addProperty("ok", true)
                        addProperty("wallpaper_id", target.id)
                        addProperty("wallpaper_name", target.name)
                        addProperty("message", "Live wallpaper switched to ${target.name} (${target.vibe}).")
                    }
                } else {
                    fail(
                        "wallpaper_not_found",
                        "Choose one of: ${com.h4x.assistant.ui.theme.WallpaperCatalog.ALL.joinToString { it.name }}, or say 'next'/'random'."
                    )
                }
            }
            "list_plugins" -> {
                val list = com.h4x.assistant.data.PluginManager.get(context).plugins.value
                val summary = list.joinToString("\n") { p ->
                    val state = if (p.enabled) "ON" else "OFF"
                    "- [${p.manifest.id}] ${p.manifest.name} ($state, ${p.manifest.category}): ${p.manifest.description}"
                }.ifBlank { "No plugins installed." }
                JsonObject().apply {
                    addProperty("ok", true)
                    addProperty("count", list.size)
                    addProperty("plugins", summary)
                }
            }
            "toggle_plugin" -> {
                val pm = com.h4x.assistant.data.PluginManager.get(context)
                val target = pm.findPlugin(args.str("id"))
                if (target != null) {
                    val en = args.bool("enabled", true)
                    pm.setPluginEnabled(target.manifest.id, en)
                    JsonObject().apply {
                        addProperty("ok", true)
                        addProperty("plugin", target.manifest.name)
                        addProperty("enabled", en)
                        addProperty("message", "${target.manifest.name} is now ${if (en) "ON" else "OFF"}.")
                    }
                } else fail("not_found", "Plugin '${args.str("id")}' not found.")
            }
            "get_plugin_instructions" -> {
                val target = com.h4x.assistant.data.PluginManager.get(context).findPlugin(args.str("name"))
                if (target != null) {
                    JsonObject().apply {
                        addProperty("ok", true)
                        addProperty("id", target.manifest.id)
                        addProperty("name", target.manifest.name)
                        addProperty("enabled", target.enabled)
                        addProperty("entry_script", target.manifest.entryScript)
                        addProperty("actions", target.manifest.actions.joinToString(" | "))
                        addProperty("skill_md", target.skillMarkdown.take(3500))
                    }
                } else fail("not_found", "Plugin '${args.str("name")}' not found. Call list_plugins first.")
            }
            "run_plugin_script" -> {
                val pid = args.str("plugin_id")
                val pArgs = args.str("args")
                val pm = com.h4x.assistant.data.PluginManager.get(context)
                val cmdRes = pm.buildTermuxCommand(pid, pArgs)
                cmdRes.fold(
                    onSuccess = { cmd ->
                        com.h4x.assistant.data.PluginStudioBridge.appendLog("Sara Voice:$pid", true, "Running: $pArgs")
                        val out = termuxBridge.runCommand(command = cmd, background = true)
                        val ok = out.get("ok")?.asBoolean == true
                        val detail = out.get("stdout")?.asString?.takeLast(240).orEmpty()
                            .ifBlank { out.get("stderr")?.asString?.takeLast(240).orEmpty() }
                        com.h4x.assistant.data.PluginStudioBridge.appendLog("Sara Voice:$pid", ok, detail.ifBlank { if (ok) "Done" else "Failed" })
                        out
                    },
                    onFailure = { e ->
                        com.h4x.assistant.data.PluginStudioBridge.appendLog("Sara Voice:$pid", false, e.message ?: "error")
                        fail("plugin_run_failed", e.message ?: "Could not run plugin script.")
                    }
                )
            }
            "open_plugin_sara" -> {
                val tab = args.str("tab", "plugins")
                val pid = args.str("plugin_id")
                val ok = com.h4x.assistant.data.PluginStudioBridge.openPluginSaraApp(context, tabName = tab, pluginId = pid)
                if (ok) {
                    JsonObject().apply {
                        addProperty("ok", true)
                        addProperty("tab", tab)
                        addProperty("message", "Opened Plugin Sara app on the $tab tab.")
                    }
                } else fail("launch_failed", "Could not open Plugin Sara app.")
            }
            "edit_video_quick" -> {
                val action = args.str("action", "reels").lowercase()
                val inPath = args.str("input_path").trim()
                val p1 = args.str("param").trim()
                val p2 = args.str("param2").trim()
                val ts = System.currentTimeMillis() / 1000
                val outPath = args.str("output_path").trim().ifBlank {
                    if (action == "thumbnail") "/sdcard/Movies/H4X_Edits/cover_$ts.jpg"
                    else if (action == "audio") "/sdcard/Movies/H4X_Edits/audio_$ts.mp3"
                    else "/sdcard/Movies/H4X_Edits/${action}_$ts.mp4"
                }
                if (inPath.isEmpty()) {
                    fail("invalid_arg", "input_path is required.")
                } else {
                    fun sq(s: String) = "'${s.replace("'", "'\\''")}'"
                    val (pid, scriptArgs) = when (action) {
                        "thumbnail" -> "thumbnail-poster-maker" to "reel ${sq(inPath)} ${sq(p1.ifBlank { "H4X" })} ${sq(outPath)}"
                        "trim" -> "reel-video-editor" to "trim ${sq(inPath)} ${p1.ifBlank { "0" }} ${p2.ifBlank { "15" }} ${sq(outPath)}"
                        "speed" -> "reel-video-editor" to "speed ${sq(inPath)} ${p1.ifBlank { "1.5" }} ${sq(outPath)}"
                        "filter" -> "reel-video-editor" to "filter ${sq(inPath)} ${p1.ifBlank { "cyberpunk" }} ${sq(outPath)}"
                        "text" -> "reel-video-editor" to "text ${sq(inPath)} ${sq(p1.ifBlank { "Sara Edit" })} ${sq(outPath)}"
                        "music" -> "reel-video-editor" to "music ${sq(inPath)} ${sq(p1)} ${sq(outPath)} ${p2.ifBlank { "0.25" }}"
                        "subtitles" -> "reel-video-editor" to "subtitles ${sq(inPath)} ${sq(p1)} ${sq(outPath)}"
                        "audio" -> "reel-video-editor" to "audio ${sq(inPath)} ${sq(outPath)}"
                        "compress" -> "reel-video-editor" to "compress ${sq(inPath)} ${sq(outPath)}"
                        else -> "reel-video-editor" to "reels ${sq(inPath)} ${sq(outPath)}"
                    }
                    com.h4x.assistant.data.PluginStudioBridge.setVideoPath(inPath)
                    com.h4x.assistant.data.PluginStudioBridge.setAction(action)
                    com.h4x.assistant.data.PluginStudioBridge.setTab(com.h4x.assistant.data.PluginStudioBridge.StudioTab.CHAT)
                    val pm = com.h4x.assistant.data.PluginManager.get(context)
                    val cmdRes = pm.buildTermuxCommand(pid, scriptArgs)
                    cmdRes.fold(
                        onSuccess = { cmd ->
                            com.h4x.assistant.data.PluginStudioBridge.setStatus("Sara editing ($action)…")
                            com.h4x.assistant.data.PluginStudioBridge.appendLog("Sara Video:$action", true, "Rendering $outPath")
                            val out = termuxBridge.runCommand(command = cmd, background = true)
                            val ok = out.get("ok")?.asBoolean == true
                            val detail = out.get("stdout")?.asString?.takeLast(240).orEmpty()
                                .ifBlank { out.get("stderr")?.asString?.takeLast(240).orEmpty() }
                            com.h4x.assistant.data.PluginStudioBridge.setStatus(if (ok) "Done: $outPath" else "Edit failed: $detail")
                            com.h4x.assistant.data.PluginStudioBridge.appendLog("Sara Video:$action", ok, detail.ifBlank { outPath })
                            out.apply { addProperty("output_path", outPath) }
                        },
                        onFailure = { e -> fail("plugin_run_failed", e.message ?: "Video edit failed.") }
                    )
                }
            }
            "update_plugin_skill" -> {
                val pid = args.str("plugin_id")
                val md = args.str("skill_markdown")
                val res = com.h4x.assistant.data.PluginManager.get(context).updateSkillMarkdown(pid, md)
                res.fold(
                    onSuccess = {
                        com.h4x.assistant.data.PluginStudioBridge.appendLog("Sara Skill", true, "Updated SKILL.md for $pid")
                        JsonObject().apply {
                            addProperty("ok", true)
                            addProperty("plugin_id", pid)
                            addProperty("message", "Updated SKILL.md for $pid live inside Plugin Sara.")
                        }
                    },
                    onFailure = { e -> fail("skill_update_failed", e.message ?: "Could not update SKILL.md.") }
                )
            }
            "install_plugin_from_github" -> {
                val res = com.h4x.assistant.data.PluginManager.get(context).installFromGitHub(args.str("url"))
                res.fold(
                    onSuccess = { ids ->
                        JsonObject().apply {
                            addProperty("ok", true)
                            addProperty("installed", ids.joinToString(", "))
                            addProperty("message", "Installed plugin(s): ${ids.joinToString(", ")}.")
                        }
                    },
                    onFailure = { e ->
                        fail("plugin_install_failed", e.message ?: "Could not install plugin from GitHub.")
                    }
                )
            }
            else -> fail("unknown_tool", "Unknown tool: $name")
        }
    }

    private fun handleSetVoice(rawName: String): JsonObject {
        val matched = H4XConstants.ALL_VOICES.firstOrNull {
            it.equals(rawName.trim(), ignoreCase = true)
        } ?: return fail(
            "invalid_voice",
            "Voice must be one of: ${H4XConstants.ALL_VOICES.joinToString(", ")}"
        )

        prefs.setVoice(matched)
        onVoiceSwitched(matched)
        return JsonObject().apply {
            addProperty("ok", true)
            addProperty("voice", matched)
            addProperty("message", "Voice switched to $matched.")
        }
    }

    private fun recordAndReturn(tool: String, result: JsonObject, detail: String = ""): JsonObject {
        val ok = result.get("ok")?.asBoolean ?: false
        if (ok && prefs.isAutoLearnEnabled() && !guestVoiceLocked) {
            runCatching {
                com.h4x.assistant.data.AdaptiveLearningStore.get(context).recordToolUse(tool, true)
            }
        }
        val err = result.get("error")?.asString.orEmpty()
        val finalDetail = when {
            detail.isNotBlank() -> detail
            !ok && err.isNotBlank() -> err
            ok -> "ok"
            else -> "failed"
        }
        val snapshot: List<AuditEntry>
        synchronized(auditLog) {
            if (auditLog.size >= MAX_AUDIT_ENTRIES) {
                auditLog.removeFirst()
            }
            auditLog.addLast(AuditEntry(System.currentTimeMillis(), tool, ok, finalDetail))
            snapshot = auditLog.toList()
        }
        onAuditUpdated?.invoke(snapshot)
        return result
    }

    private fun safeDetailForAudit(name: String, args: JsonObject, result: JsonObject): String {
        // Never log typed text, passwords, PINs, OTPs, or message contents in the action log.
        val ok = result.get("ok")?.asBoolean == true
        val err = result.get("error")?.asString.orEmpty()
        if (!ok && err.isNotBlank()) return err
        return when (name) {
            "open_app" -> args.str("app_name").take(24).ifBlank { "opened" }
            "tap" -> args.str("label").take(24).ifBlank { "#${args.int("number")}" }
            "tap_at" -> "${args.int("x_percent")}%,${args.int("y_percent")}%"
            "type_text" -> "typed into ${args.str("label").take(18).ifBlank { "field" }}"
            "scroll" -> args.str("direction", "down")
            "swipe", "swipe_screen" -> "swipe"
            "read_screen", "inspect_screen" -> result.get("app_name")?.asString?.take(20).orEmpty().ifBlank { "read" }
            "back", "home" -> name
            "chat_send_message" -> if (ok) "sent" else err
            else -> if (ok) "ok" else "failed"
        }
    }

    private fun buildRepeatSignature(name: String, args: JsonObject): String {
        // Never include typed text in any diagnostic or signature log.
        return when (name) {
            "type_text" -> "$name:${args.int("number")}:${args.str("label")}"
            else -> "$name:$args"
        }
    }

    private fun fail(error: String, hint: String): JsonObject {
        return JsonObject().apply {
            addProperty("ok", false)
            addProperty("error", error)
            addProperty("hint", hint)
        }
    }

    private fun JsonObject.str(key: String, default: String = ""): String {
        val el = get(key) ?: return default
        return if (el.isJsonNull) default else el.asString
    }

    private fun JsonObject.int(key: String, default: Int = 0): Int {
        val el = get(key) ?: return default
        return if (el.isJsonNull) default else runCatching { el.asInt }.getOrDefault(default)
    }

    private fun JsonObject.long(key: String, default: Long = 0L): Long {
        val el = get(key) ?: return default
        return if (el.isJsonNull) default else runCatching { el.asLong }.getOrDefault(default)
    }

    private fun JsonObject.float(key: String, default: Float = 0f): Float {
        val el = get(key) ?: return default
        return if (el.isJsonNull) default else runCatching { el.asFloat }.getOrDefault(default)
    }

    private fun JsonObject.double(key: String, default: Double = 0.0): Double {
        val el = get(key) ?: return default
        return if (el.isJsonNull) default else runCatching { el.asDouble }.getOrDefault(default)
    }

    private fun JsonObject.bool(key: String, default: Boolean = false): Boolean {
        val el = get(key) ?: return default
        return if (el.isJsonNull) default else runCatching { el.asBoolean }.getOrDefault(default)
    }

    private fun emitToolSummary(name: String, result: JsonObject) {
        val cb = onToolSummary ?: return
        val ok = result.get("ok")?.asBoolean ?: false
        val summary = when (name) {
            "termux_run_command" -> {
                val out = result.get("stdout")?.asString?.trim().orEmpty()
                val err = result.get("stderr")?.asString?.trim().orEmpty()
                val hint = result.get("hint")?.asString?.trim().orEmpty()
                when {
                    out.isNotEmpty() -> out.takeLast(400)
                    err.isNotEmpty() -> err.takeLast(400)
                    hint.isNotEmpty() -> hint
                    else -> if (ok) "termux command done" else "termux command failed"
                }
            }
            "termux_type" -> {
                val term = result.get("terminal_text")?.asString?.trim().orEmpty()
                if (term.isNotEmpty()) term.takeLast(400) else result.get("hint")?.asString.orEmpty()
            }
            "analyze_youtube_video" -> {
                if (ok) {
                    result.get("analysis")?.asString?.lines()?.take(4)?.joinToString(" ")?.take(320).orEmpty()
                } else {
                    result.get("hint")?.asString.orEmpty()
                }
            }
            "chat_send_message" -> {
                if (ok) {
                    val sent = result.get("sent")?.asString.orEmpty()
                    val gotReply = result.get("new_reply_detected")?.asBoolean == true
                    if (gotReply) "sent: $sent (new reply received)" else "sent: $sent"
                } else {
                    result.get("hint")?.asString.orEmpty()
                }
            }
            "generate_image" -> {
                if (ok) {
                    "created: ${result.get("saved_to")?.asString.orEmpty()}"
                } else {
                    result.get("hint")?.asString.orEmpty()
                }
            }
            else -> ""
        }
        if (summary.isNotBlank()) {
            cb(name, summary)
        }
    }

    companion object {
        private const val MAX_STEPS = 80
        private const val TOOL_TIMEOUT_SECONDS = 75L
        private const val MAX_AUDIT_ENTRIES = 120
        private val SINGLE_SHOT_TOOLS = setOf(
            "remember_fact", "recall_memory", "forget_fact",
            "teach_sara", "record_preference_feedback", "get_learning_profile",
            "create_custom_skill", "quick_habit_macros", "set_wallpaper",
            "list_plugins", "toggle_plugin", "get_plugin_instructions", "run_plugin_script", "install_plugin_from_github",
            "open_plugin_sara", "edit_video_quick", "update_plugin_skill",
            "termux_run_command", "termux_type",
            "set_voice", "set_talk_mode",
            "open_camera", "switch_camera", "record_camera_video", "close_camera",
            "open_agent", "open_note_copy", "write_to_note", "save_note", "copy_agent_code", "close_agent",
            "inspect_github_repo", "search_web_docs", "analyze_youtube_video", "generate_image", "ask_local_qwen", "trade_check",
            "start_gaming_mode", "stop_gaming_mode", "game_action",
            "set_alarm", "set_timer", "set_flashlight", "set_volume", "media_control",
            "answer_call", "end_call", "call_contact", "task_done"
        )
        private val RETRYABLE_SCREEN_TOOLS = setOf(
            "tap", "tap_at", "type_text", "scroll", "swipe", "swipe_screen", "back", "home", "press_key", "open_app"
        )
        private val NON_RETRYABLE_ERRORS = setOf(
            "needs_confirmation", "blocked_app", "blocked_text", "owner_voice_locked", "cancelled", "accessibility_disabled"
        )
        private val PROTECTED_TOOLS = setOf(
            "read_screen", "inspect_screen", "tap", "tap_at", "swipe", "swipe_screen", "type_text", "scroll",
            "back", "home", "press_key", "open_app", "open_url", "call_contact", "answer_call", "end_call",
            "chat_send_message", "termux_run_command", "termux_type", "open_agent",
            "open_note_copy", "write_to_note", "save_note", "copy_agent_code",
            "remember_fact", "forget_fact", "recall_memory",
            "teach_sara", "record_preference_feedback", "get_learning_profile",
            "create_custom_skill", "quick_habit_macros",
            "toggle_plugin", "run_plugin_script", "install_plugin_from_github",
            "open_plugin_sara", "edit_video_quick", "update_plugin_skill",
            "open_camera", "switch_camera", "record_camera_video", "close_camera", "ask_local_qwen",
            "start_gaming_mode", "game_action"
        )
    }
}
