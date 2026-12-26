package com.h4x.assistant.live

import com.google.gson.JsonArray
import com.google.gson.JsonObject

/**
 * Builds Gemini Live functionDeclarations for all 16 screen and direct phone-control tools.
 */
object ToolDeclarations {

    fun buildFunctionDeclarations(): JsonArray {
        return JsonArray().apply {
            add(
                decl(
                    "read_screen",
                    "Read the current screen using the accessibility node tree (preferred). Returns labeled elements, screen title, app name, and optional screenshot fallback coordinates."
                )
            )

            add(
                decl(
                    "inspect_screen",
                    "Alias of read_screen: inspect labeled interactive elements from the accessibility node tree plus a screenshot fallback."
                )
            )

            add(
                decl(
                    "tap",
                    "Tap or long-press an element from the latest inspect_screen list.",
                    props = mapOf(
                        "number" to prop("integer", "1-based element number from inspect_screen"),
                        "label" to prop("string", "Exact element label from inspect_screen"),
                        "mode" to prop("string", "tap or long_press", listOf("tap", "long_press")),
                        "user_confirmed" to prop("boolean", "True only after user confirms a risky action")
                    ),
                    required = listOf("number", "label")
                )
            )

            add(
                decl(
                    "tap_at",
                    "Tap or long-press anywhere on screen by percentage coordinates (0..100 left-to-right, top-to-bottom), useful for icons, games, or unlabeled buttons seen in the screenshot.",
                    props = mapOf(
                        "x_percent" to prop("integer", "Horizontal screen position from 0 to 100"),
                        "y_percent" to prop("integer", "Vertical screen position from 0 to 100"),
                        "mode" to prop("string", "tap or long_press", listOf("tap", "long_press")),
                        "user_confirmed" to prop("boolean", "True only after user confirms a risky action")
                    ),
                    required = listOf("x_percent", "y_percent")
                )
            )

            add(
                decl(
                    "swipe_screen",
                    "Swipe or drag between two screen percentage coordinates (0..100).",
                    props = mapOf(
                        "start_x_percent" to prop("integer", "Start X 0..100"),
                        "start_y_percent" to prop("integer", "Start Y 0..100"),
                        "end_x_percent" to prop("integer", "End X 0..100"),
                        "end_y_percent" to prop("integer", "End Y 0..100"),
                        "duration_ms" to prop("integer", "Swipe duration in ms (120..1200)")
                    ),
                    required = listOf("start_x_percent", "start_y_percent", "end_x_percent", "end_y_percent")
                )
            )

            add(
                decl(
                    "swipe",
                    "Swipe between two screen percentage coordinates (0..100).",
                    props = mapOf(
                        "start_x_percent" to prop("integer", "Start X 0..100"),
                        "start_y_percent" to prop("integer", "Start Y 0..100"),
                        "end_x_percent" to prop("integer", "End X 0..100"),
                        "end_y_percent" to prop("integer", "End Y 0..100"),
                        "duration_ms" to prop("integer", "Swipe duration in ms (120..1200)")
                    ),
                    required = listOf("start_x_percent", "start_y_percent", "end_x_percent", "end_y_percent")
                )
            )

            add(
                decl(
                    "back",
                    "Press the Android Back button to return to the previous screen."
                )
            )

            add(
                decl(
                    "home",
                    "Press the Android Home button to go to the launcher screen."
                )
            )

            add(
                decl(
                    "chat_send_message",
                    "Send a reply directly in the open WhatsApp/Instagram chat. MUST pass user_confirmed=true ONLY after reading out the contact name and message and receiving the user's explicit 'yes'.",
                    props = mapOf(
                        "text" to prop("string", "Reply text to send in the open chat"),
                        "wait_for_reply_seconds" to prop("integer", "Seconds to wait for their next reply (0..12, default 0)"),
                        "user_confirmed" to prop("boolean", "True ONLY after the user explicitly says yes to the contact name and message")
                    ),
                    required = listOf("text")
                )
            )

            add(
                decl(
                    "type_text",
                    "Type text into an editable field from the latest inspect_screen list.",
                    props = mapOf(
                        "number" to prop("integer", "1-based element number"),
                        "label" to prop("string", "Exact element label"),
                        "text" to prop("string", "Text to type"),
                        "submit" to prop("boolean", "Whether to submit/enter after typing"),
                        "clear_first" to prop("boolean", "Whether to clear existing text first")
                    ),
                    required = listOf("number", "label", "text")
                )
            )

            add(
                decl(
                    "scroll",
                    "Scroll the current screen.",
                    props = mapOf(
                        "direction" to prop("string", "Scroll direction", listOf("down", "up", "left", "right")),
                        "amount" to prop("string", "step or page", listOf("step", "page"))
                    ),
                    required = listOf("direction")
                )
            )

            add(
                decl(
                    "press_key",
                    "Press a global navigation or IME key.",
                    props = mapOf(
                        "key" to prop("string", "Key name", listOf("back", "home", "recents", "notifications", "enter"))
                    ),
                    required = listOf("key")
                )
            )

            add(
                decl(
                    "wait",
                    "Wait briefly for a loading screen to settle and inspect it again.",
                    props = mapOf(
                        "ms" to prop("integer", "Milliseconds to wait (200..2500)")
                    ),
                    required = listOf("ms")
                )
            )

            add(
                decl(
                    "open_app",
                    "Launch an installed app by name.",
                    props = mapOf("app_name" to prop("string", "Display name of the app")),
                    required = listOf("app_name")
                )
            )

            add(
                decl(
                    "open_url",
                    "Open a web URL directly in the browser or target app.",
                    props = mapOf("url" to prop("string", "HTTP or HTTPS URL")),
                    required = listOf("url")
                )
            )

            add(
                decl(
                    "media_control",
                    "Control active media playback.",
                    props = mapOf(
                        "action" to prop(
                            "string",
                            "Media action",
                            listOf("play", "pause", "play_pause", "next", "previous", "stop")
                        )
                    ),
                    required = listOf("action")
                )
            )

            add(
                decl(
                    "set_volume",
                    "Set or adjust media volume.",
                    props = mapOf(
                        "percent" to prop("integer", "Target volume 0..100"),
                        "direction" to prop("string", "up, down, mute, or unmute")
                    )
                )
            )

            add(
                decl(
                    "set_flashlight",
                    "Turn the device flashlight on or off.",
                    props = mapOf("on" to prop("boolean", "True for on, false for off")),
                    required = listOf("on")
                )
            )

            add(
                decl(
                    "set_alarm",
                    "Set an alarm using the clock app.",
                    props = mapOf(
                        "hour" to prop("integer", "Hour 0..23"),
                        "minute" to prop("integer", "Minute 0..59"),
                        "label" to prop("string", "Optional alarm label")
                    ),
                    required = listOf("hour", "minute")
                )
            )

            add(
                decl(
                    "set_timer",
                    "Start a countdown timer.",
                    props = mapOf(
                        "seconds" to prop("integer", "Duration in seconds"),
                        "label" to prop("string", "Optional timer label")
                    ),
                    required = listOf("seconds")
                )
            )

            add(
                decl(
                    "call_contact",
                    "Call a contact by name or phone number.",
                    props = mapOf(
                        "name" to prop("string", "Contact name or phone number"),
                        "user_confirmed" to prop("boolean", "True after user confirms an uncalled contact")
                    ),
                    required = listOf("name")
                )
            )

            add(
                decl(
                    "answer_call",
                    "Answer an incoming ringing phone call on loudspeaker so Sara can interact while you are near the phone.",
                    props = mapOf(
                        "speakerphone" to prop("boolean", "Enable loudspeaker after answering (default true)")
                    )
                )
            )

            add(
                decl(
                    "end_call",
                    "Hang up the current ringing or active phone call."
                )
            )

            add(
                decl(
                    "remember_fact",
                    "Save an important fact about the user, their friends, projects, or preferences into permanent long-term memory.",
                    props = mapOf(
                        "fact" to prop("string", "Clear, short fact to remember across sessions"),
                        "category" to prop("string", "Category such as personal, project, preference, friend")
                    ),
                    required = listOf("fact")
                )
            )

            add(
                decl(
                    "recall_memory",
                    "Search saved long-term memories and recent past conversation turns.",
                    props = mapOf(
                        "query" to prop("string", "Keyword or topic to recall (leave empty for recent summary)")
                    )
                )
            )

            add(
                decl(
                    "forget_fact",
                    "Delete saved long-term memory matching a keyword when the user asks to forget something.",
                    props = mapOf(
                        "query" to prop("string", "Keyword to forget")
                    ),
                    required = listOf("query")
                )
            )

            add(
                decl(
                    "set_voice",
                    "Switch Sara's voice to one of the 8 built-in voices.",
                    props = mapOf(
                        "name" to prop(
                            "string",
                            "Voice name",
                            listOf("Aoede", "Charon", "Kore", "Fenrir", "Puck", "Leda", "Orus", "Zephyr")
                        )
                    ),
                    required = listOf("name")
                )
            )

            add(
                decl(
                    "set_talk_mode",
                    "Switch Sara talk mode between 'public' (funny buddy, safe around others) and 'personal' (playful GF/BF vibe).",
                    props = mapOf(
                        "mode" to prop("string", "Talk mode", listOf("public", "personal"))
                    ),
                    required = listOf("mode")
                )
            )

            add(
                decl(
                    "open_camera",
                    "Open the draggable floating live camera window so Sara can see front or back camera video and optionally record.",
                    props = mapOf(
                        "facing" to prop("string", "Camera lens", listOf("back", "front")),
                        "record" to prop("boolean", "Start recording MP4 video right away (default false)")
                    )
                )
            )

            add(
                decl(
                    "switch_camera",
                    "Flip the open floating camera between front and back lens.",
                    props = mapOf(
                        "facing" to prop("string", "Target camera", listOf("front", "back"))
                    )
                )
            )

            add(
                decl(
                    "record_camera_video",
                    "Start or stop MP4 video recording on the open floating camera.",
                    props = mapOf(
                        "action" to prop("string", "start or stop", listOf("start", "stop"))
                    ),
                    required = listOf("action")
                )
            )

            add(
                decl(
                    "close_camera",
                    "Close the floating camera preview overlay."
                )
            )

            add(
                decl(
                    "inspect_github_repo",
                    "Fetch GitHub repository metadata, root file list, dependencies, clone URL, and README.md BEFORE cloning or running in Termux.",
                    props = mapOf(
                        "url_or_query" to prop("string", "GitHub URL (https://github.com/owner/repo) or tool name to search")
                    ),
                    required = listOf("url_or_query")
                )
            )

            add(
                decl(
                    "search_web_docs",
                    "Search live web documentation, Termux install steps, CLI flags, or fixes for errors.",
                    props = mapOf(
                        "query" to prop("string", "Technical search query or error message")
                    ),
                    required = listOf("query")
                )
            )

            add(
                decl(
                    "termux_run_command",
                    "Run a shell command directly in Termux and get stdout, stderr, and exit code immediately.",
                    props = mapOf(
                        "command" to prop("string", "Bash shell command to execute in Termux"),
                        "background" to prop("boolean", "True to capture output silently; false to open a visible Termux session")
                    ),
                    required = listOf("command")
                )
            )

            add(
                decl(
                    "termux_type",
                    "Fast-type and optionally submit a command directly into the foreground Termux window and read terminal output.",
                    props = mapOf(
                        "command" to prop("string", "Command text to type into the open Termux terminal"),
                        "submit" to prop("boolean", "Whether to press Enter after typing (default true)"),
                        "wait_ms" to prop("integer", "Milliseconds to wait before reading output (150..1500)")
                    ),
                    required = listOf("command")
                )
            )

            add(
                decl(
                    "analyze_youtube_video",
                    "Analyze a YouTube video link (audio, visuals, or transcript) so you can explain, summarize, and teach its steps.",
                    props = mapOf(
                        "url" to prop("string", "YouTube video URL"),
                        "focus" to prop("string", "Optional specific question or topic focus")
                    ),
                    required = listOf("url")
                )
            )

            add(
                decl(
                    "open_agent",
                    "Open the floating Note Copy notebook and generate/stream code straight into it (saved automatically to Notes).",
                    props = mapOf(
                        "task" to prop("string", "Full description of the code or script to write inside Note Copy"),
                        "agent" to prop("string", "Optional backend engine: gemini, codex, or claude. Leave empty for default")
                    ),
                    required = listOf("task")
                )
            )

            add(
                decl(
                    "open_note_copy",
                    "Open the floating Note Copy window ready for reading, editing, or writing notes and code.",
                    props = mapOf(
                        "title" to prop("string", "Optional heading for the note copy"),
                        "content" to prop("string", "Optional initial text or code to display in Note Copy")
                    )
                )
            )

            add(
                decl(
                    "write_to_note",
                    "Type or append text, explanations, or code directly inside the floating Note Copy window and save it in Notes.",
                    props = mapOf(
                        "content" to prop("string", "Exact text, notes, or code to type inside Note Copy"),
                        "title" to prop("string", "Short note title"),
                        "append" to prop("boolean", "True to append to current Note Copy text, false to replace (default true)")
                    ),
                    required = listOf("content")
                )
            )

            add(
                decl(
                    "save_note",
                    "Save text or code from Note Copy into persistent Notes.",
                    props = mapOf(
                        "title" to prop("string", "Short note title"),
                        "content" to prop("string", "Optional text to save; omit to save the current Note Copy content")
                    )
                )
            )

            add(
                decl(
                    "copy_agent_code",
                    "Copy the text or code from Note Copy to the clipboard."
                )
            )

            add(
                decl(
                    "close_agent",
                    "Close the floating Note Copy window."
                )
            )

            add(
                decl(
                    "generate_image",
                    "Create a new AI image/photo using the user's Gemini API key, save it to Phone Gallery (Pictures/H4X), and show it on screen.",
                    props = mapOf(
                        "prompt" to prop("string", "Detailed description of the image to generate"),
                        "aspect_ratio" to prop("string", "Aspect ratio", listOf("1:1", "3:4", "4:3", "9:16", "16:9"))
                    ),
                    required = listOf("prompt")
                )
            )

            add(
                decl(
                    "ask_local_qwen",
                    "Query the on-device offline Qwen 2.5 Coder GGUF model running in Termux (llama.cpp) for local coding, Termux scripting, or offline assistance.",
                    props = mapOf(
                        "prompt" to prop("string", "Prompt or coding/Termux question for Local Qwen")
                    ),
                    required = listOf("prompt")
                )
            )

            add(
                decl(
                    "trade_check",
                    "Risk-check a planned stock buy: says DO_NOT_TRADE or gives the maximum quantity. Does not predict prices.",
                    props = mapOf(
                        "capital" to prop("number", "Total trading money in rupees"),
                        "entry_price" to prop("number", "Planned buy price per share"),
                        "stop_loss" to prop("number", "Exit price if the trade goes wrong"),
                        "target_price" to prop("number", "Exit price if the trade goes right"),
                        "borrowed_or_needed_money" to prop("boolean", "True if the money is a loan or needed for essentials")
                    ),
                    required = listOf("capital", "entry_price", "stop_loss", "target_price", "borrowed_or_needed_money")
                )
            )

            add(
                decl(
                    "start_gaming_mode",
                    "Start Sara's safe Live AI Game Coach for Free Fire (or any game on screen). Watches live screenshots and gives short Hindi/Hinglish tactical callouts (CS buy picks, cover, heal, gloo wall, zone rotation) with ZERO automated screen tapping.",
                    props = mapOf(
                        "style" to prop("string", "Coach focus: calm, cs, rush, or sniper", listOf("calm", "cs", "rush", "sniper")),
                        "launch_game" to prop("boolean", "Whether to launch Free Fire first (default true)")
                    )
                )
            )

            add(
                decl(
                    "stop_gaming_mode",
                    "Stop Live AI Game Coach immediately."
                )
            )

            add(
                decl(
                    "game_action",
                    "Disabled: automated tapping was replaced by safe Live AI Game Coach voice callouts.",
                    props = mapOf(
                        "action" to prop("string", "Requested tactical action"),
                        "duration_ms" to prop("integer", "Unused")
                    ),
                    required = listOf("action")
                )
            )

            add(
                decl(
                    "teach_sara",
                    "Teach Sara a permanent custom rule, Q&A, shortcut, or personal lesson so when the user mentions the trigger later, Sara replies using what they taught her.",
                    props = mapOf(
                        "trigger" to prop("string", "Phrase, question, or topic trigger taught by the owner"),
                        "response" to prop("string", "How Sara should reply or what she should do/remember"),
                        "category" to prop("string", "Optional category: custom, personal, game_lesson, coding, shortcut")
                    ),
                    required = listOf("trigger", "response")
                )
            )

            add(
                decl(
                    "record_preference_feedback",
                    "Save owner feedback or correction about Sara's reply style or behavior so she adapts permanently and never repeats the mistake.",
                    props = mapOf(
                        "kind" to prop("string", "correction, like, or dislike", listOf("correction", "like", "dislike")),
                        "note" to prop("string", "Exact feedback or correction rule from the owner")
                    ),
                    required = listOf("kind", "note")
                )
            )

            add(
                decl(
                    "get_learning_profile",
                    "Return Sara's self-learning brain stats: Brain Level, XP, language/length preferences, top topics, most used tools, taught rules, and corrections."
                )
            )

            add(
                decl(
                    "create_custom_skill",
                    "Create or update a permanent markdown skill/guide file in Sara's Skills folder so she always remembers multi-step instructions.",
                    props = mapOf(
                        "name" to prop("string", "Short skill name without spaces, e.g. my_termux_setup"),
                        "content" to prop("string", "Markdown notes, commands, or tips for this skill")
                    ),
                    required = listOf("name", "content")
                )
            )

            add(
                decl(
                    "quick_habit_macros",
                    "Create, list, get, or delete saved multi-step routine macros (e.g. 'coding setup', 'gaming prep').",
                    props = mapOf(
                        "action" to prop("string", "save, list, run, or delete", listOf("save", "list", "run", "delete")),
                        "name" to prop("string", "Macro name"),
                        "commands" to prop("string", "Steps or shell commands (required for save)")
                    ),
                    required = listOf("action")
                )
            )

            add(
                decl(
                    "set_wallpaper",
                    "Change the app's live anime girl wallpaper immediately by name, 'next', or 'random'. Available: Sakura Live, Azure Rain, Violet Cyber, Crimson Ember, Golden Dusk, Winter Frost, Neon Tokyo, Emerald Mist, Sakura Night, Starlight, Peach Sunset.",
                    props = mapOf(
                        "name" to prop("string", "Wallpaper name, 'next', or 'random'"),
                        "motion" to prop("boolean", "Optional toggle for live parallax & particle FX")
                    ),
                    required = listOf("name")
                )
            )

            add(
                decl(
                    "list_plugins",
                    "List all installed Claude-style plugins and video editing skill packs with enabled/disabled state, triggers, and runnable actions."
                )
            )

            add(
                decl(
                    "toggle_plugin",
                    "Turn an installed plugin ON or OFF.",
                    props = mapOf(
                        "id" to prop("string", "Plugin id or name, e.g. reel-video-editor"),
                        "enabled" to prop("boolean", "True to enable, false to disable")
                    ),
                    required = listOf("id", "enabled")
                )
            )

            add(
                decl(
                    "get_plugin_instructions",
                    "Load the full SKILL.md rules, actions, and script path for a specific plugin BEFORE executing it.",
                    props = mapOf(
                        "name" to prop("string", "Plugin id or name (e.g. reel-video-editor, auto-subtitle-maker, thumbnail-poster-maker)")
                    ),
                    required = listOf("name")
                )
            )

            add(
                decl(
                    "run_plugin_script",
                    "Run an enabled plugin's script inside Termux (for example FFmpeg video edit, subtitle generation, thumbnail creation, or media tool setup).",
                    props = mapOf(
                        "plugin_id" to prop("string", "Plugin id (e.g. reel-video-editor)"),
                        "args" to prop("string", "Command-line arguments passed to the plugin script (e.g. \"reels /sdcard/DCIM/in.mp4 /sdcard/Movies/H4X_Edits/out.mp4\")")
                    ),
                    required = listOf("plugin_id")
                )
            )

            add(
                decl(
                    "install_plugin_from_github",
                    "Download and install a Claude-style plugin/skill pack directly from a GitHub repository URL or owner/repo.",
                    props = mapOf(
                        "url" to prop("string", "GitHub repo URL or owner/repo")
                    ),
                    required = listOf("url")
                )
            )

            add(
                decl(
                    "open_plugin_sara",
                    "Launch the standalone Plugin Sara 3rd app directly (bundled in this APK) to manage plugins, edit videos, or edit SKILL.md files.",
                    props = mapOf(
                        "tab" to prop("string", "Tab to open: plugins, editor (Video Editor), skills (Skill Editor), or logs", listOf("plugins", "editor", "skills", "logs")),
                        "plugin_id" to prop("string", "Optional plugin id to pre-select (e.g. reel-video-editor)")
                    )
                )
            )

            add(
                decl(
                    "edit_video_quick",
                    "Control Plugin Sara's Video Editor by voice to run FFmpeg actions (reels 9:16, trim, speed, filter, text, music, subtitles, thumbnail, audio, compress) and stream live logs into Plugin Sara.",
                    props = mapOf(
                        "action" to prop("string", "Video action", listOf("reels", "trim", "speed", "filter", "text", "music", "subtitles", "thumbnail", "audio", "compress")),
                        "input_path" to prop("string", "Full input video path on phone (e.g. /sdcard/DCIM/Camera/v.mp4)"),
                        "param" to prop("string", "Optional param (filter style like cyberpunk/cinematic, speed factor 1.5, text overlay, audio .mp3 path, .srt path, or trim start sec)"),
                        "param2" to prop("string", "Optional 2nd param (trim duration sec or music volume 0.25)"),
                        "output_path" to prop("string", "Optional output file path (defaults to /sdcard/Movies/H4X_Edits/)")
                    ),
                    required = listOf("action", "input_path")
                )
            )

            add(
                decl(
                    "update_plugin_skill",
                    "Edit or update a plugin's SKILL.md instructions live directly by voice (no rebuild needed).",
                    props = mapOf(
                        "plugin_id" to prop("string", "Plugin id or name"),
                        "skill_markdown" to prop("string", "Updated SKILL.md content")
                    ),
                    required = listOf("plugin_id", "skill_markdown")
                )
            )

            add(
                decl(
                    "task_done",
                    "Mark the multi-step phone task complete and reset the step budget.",
                    props = mapOf("summary" to prop("string", "Short plain-English summary")),
                    required = listOf("summary")
                )
            )
        }
    }

    private fun decl(
        name: String,
        description: String,
        props: Map<String, JsonObject> = emptyMap(),
        required: List<String> = emptyList()
    ): JsonObject {
        return JsonObject().apply {
            addProperty("name", name)
            addProperty("description", description)
            if (props.isNotEmpty()) {
                val params = JsonObject().apply {
                    addProperty("type", "object")
                    val propObj = JsonObject()
                    for ((k, v) in props) propObj.add(k, v)
                    add("properties", propObj)
                    if (required.isNotEmpty()) {
                        val reqArr = JsonArray()
                        required.forEach { reqArr.add(it) }
                        add("required", reqArr)
                    }
                }
                add("parameters", params)
            }
        }
    }

    private fun prop(
        type: String,
        description: String,
        enumValues: List<String>? = null
    ): JsonObject {
        return JsonObject().apply {
            addProperty("type", type)
            addProperty("description", description)
            if (!enumValues.isNullOrEmpty()) {
                val arr = JsonArray()
                enumValues.forEach { arr.add(it) }
                add("enum", arr)
            }
        }
    }
}
