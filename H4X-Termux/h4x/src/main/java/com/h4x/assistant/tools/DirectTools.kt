package com.h4x.assistant.tools

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.AlarmClock
import android.provider.ContactsContract
import android.telecom.TelecomManager
import android.view.KeyEvent
import androidx.core.content.ContextCompat
import com.google.gson.JsonObject
import kotlinx.coroutines.runBlocking

/**
 * Direct system/app tools that bypass UI tapping whenever possible.
 */
class DirectTools(private val context: Context) {

    private val calledContacts = HashSet<String>()

    fun openApp(appName: String): JsonObject {
        val rawQuery = appName.trim()
        if (rawQuery.isEmpty()) return fail("invalid_arg", "app_name is required.")
        if (BlockedApps.isBlockedAppOrPackage(null, rawQuery)) {
            return fail("blocked_app", "Opening banking, payment, wallet, or password apps is blocked.")
        }

        val pm = context.packageManager
        val mainIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val candidates = pm.queryIntentActivities(mainIntent, PackageManager.MATCH_ALL)

        fun norm(s: String): String = s.lowercase().replace(Regex("""[^a-z0-9]"""), "")
        val queryNorm = norm(rawQuery)

        // Common spoken aliases & Realme/Android stock app names
        val aliasCandidates = LinkedHashSet<String>().apply {
            add(rawQuery.lowercase())
            add(queryNorm)
            when (queryNorm) {
                "insta", "ig" -> add("instagram")
                "wa", "watsapp", "whatapp", "whatsup" -> add("whatsapp")
                "yt", "utube" -> add("youtube")
                "fb" -> add("facebook")
                "tg" -> add("telegram")
                "gallery", "photos", "album" -> { add("photos"); add("gallery"); add("google photos") }
                "files", "filemanager", "myfiles" -> { add("files"); add("file manager"); add("my files") }
                "dialer", "phone", "call" -> { add("phone"); add("contacts") }
                "msg", "messages", "sms" -> { add("messages") }
                "browser", "net" -> { add("chrome"); add("browser") }
                "playstore", "store" -> { add("google play store"); add("play store") }
                "setting", "settings" -> { add("settings") }
                "calc", "calculator" -> { add("calculator") }
                "cam", "camera" -> { add("camera") }
                "clock", "alarm" -> { add("clock") }
                "terminal", "termux" -> { add("termux") }
            }
        }

        data class AppTarget(val pkg: String, val label: String)
        val launcherTargets = candidates.map { ri ->
            AppTarget(
                pkg = ri.activityInfo.packageName,
                label = ri.loadLabel(pm)?.toString().orEmpty()
            )
        }

        fun matchInList(list: List<AppTarget>): AppTarget? {
            return list.firstOrNull { a ->
                val lNorm = norm(a.label)
                aliasCandidates.any { it.equals(a.label, ignoreCase = true) || norm(it) == lNorm }
            } ?: list.firstOrNull { a ->
                val lNorm = norm(a.label)
                aliasCandidates.any {
                    val an = norm(it)
                    an.length >= 2 && (lNorm.startsWith(an) || a.label.contains(it, ignoreCase = true))
                }
            } ?: list.firstOrNull { a ->
                val pLower = a.pkg.lowercase()
                aliasCandidates.any {
                    val an = norm(it)
                    an.length >= 3 && pLower.contains(an)
                }
            }
        }

        var matched = matchInList(launcherTargets)

        // Fallback: query installed applications if OEM launcher query hid any app
        if (matched == null) {
            val allApps = runCatching {
                pm.getInstalledApplications(PackageManager.MATCH_META_DATA)
            }.getOrDefault(emptyList()).mapNotNull { info ->
                if (pm.getLaunchIntentForPackage(info.packageName) == null) return@mapNotNull null
                AppTarget(info.packageName, pm.getApplicationLabel(info)?.toString().orEmpty())
            }
            matched = matchInList(allApps)
        }

        if (matched == null) {
            if (queryNorm == "setting" || queryNorm == "settings") {
                return runCatching {
                    context.startActivity(
                        Intent(android.provider.Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                    ok("Opened Settings")
                }.getOrElse { fail("launch_failed", it.message ?: "Failed to open Settings.") }
            }
            return fail("app_not_found", "No installed app matching '$rawQuery'.")
        }

        if (BlockedApps.isBlockedAppOrPackage(matched.pkg, matched.label)) {
            return fail("blocked_app", "Sensitive financial or credential app is blocked.")
        }

        val launch = pm.getLaunchIntentForPackage(matched.pkg)?.apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        } ?: return fail("launch_failed", "App '${matched.label}' cannot be launched directly.")

        return runCatching {
            context.startActivity(launch)
            ok("Opened ${matched.label.ifBlank { rawQuery }}", mapOf("package" to matched.pkg))
        }.getOrElse {
            fail("launch_failed", it.message ?: "Failed to launch app.")
        }
    }

    fun openUrl(url: String): JsonObject {
        val trimmed = url.trim()
        if (trimmed.isEmpty()) return fail("invalid_arg", "url is required.")
        val normalized = if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) {
            trimmed
        } else {
            "https://$trimmed"
        }
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(normalized)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching {
            context.startActivity(intent)
            ok("Opened URL", mapOf("url" to normalized))
        }.getOrElse {
            fail("open_url_failed", it.message ?: "Could not open URL.")
        }
    }

    fun mediaControl(action: String): JsonObject {
        val keyCode = when (action.lowercase().trim()) {
            "play" -> KeyEvent.KEYCODE_MEDIA_PLAY
            "pause" -> KeyEvent.KEYCODE_MEDIA_PAUSE
            "play_pause", "toggle" -> KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
            "next", "skip" -> KeyEvent.KEYCODE_MEDIA_NEXT
            "previous", "prev", "back" -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
            "stop" -> KeyEvent.KEYCODE_MEDIA_STOP
            else -> return fail("invalid_action", "Unknown media action: $action")
        }
        val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val eventTime = SystemClock.uptimeMillis()
        audioManager.dispatchMediaKeyEvent(KeyEvent(eventTime, eventTime, KeyEvent.ACTION_DOWN, keyCode, 0))
        audioManager.dispatchMediaKeyEvent(KeyEvent(eventTime, eventTime, KeyEvent.ACTION_UP, keyCode, 0))
        return ok("Media $action sent")
    }

    fun setVolume(percent: Int?, direction: String?): JsonObject {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val stream = AudioManager.STREAM_MUSIC
        val max = am.getStreamMaxVolume(stream).coerceAtLeast(1)

        when {
            percent != null -> {
                val clamped = percent.coerceIn(0, 100)
                val target = ((clamped / 100f) * max).toInt().coerceIn(0, max)
                am.setStreamVolume(stream, target, 0)
            }
            direction.equals("up", ignoreCase = true) -> {
                am.adjustStreamVolume(stream, AudioManager.ADJUST_RAISE, 0)
            }
            direction.equals("down", ignoreCase = true) -> {
                am.adjustStreamVolume(stream, AudioManager.ADJUST_LOWER, 0)
            }
            direction.equals("mute", ignoreCase = true) -> {
                am.adjustStreamVolume(stream, AudioManager.ADJUST_MUTE, 0)
            }
            direction.equals("unmute", ignoreCase = true) -> {
                am.adjustStreamVolume(stream, AudioManager.ADJUST_UNMUTE, 0)
            }
            else -> return fail("invalid_arg", "Provide percent or direction (up/down/mute/unmute).")
        }
        val nowPct = ((am.getStreamVolume(stream).toFloat() / max) * 100).toInt()
        return ok("Media volume is $nowPct%", mapOf("percent" to nowPct.toString()))
    }

    fun setFlashlight(on: Boolean): JsonObject {
        val cm = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        return runCatching {
            val cameraId = cm.cameraIdList.firstOrNull { id ->
                val chars = cm.getCameraCharacteristics(id)
                chars.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            } ?: return fail("no_flash", "No flashlight hardware available.")
            cm.setTorchMode(cameraId, on)
            ok(if (on) "Flashlight on" else "Flashlight off")
        }.getOrElse {
            fail("flashlight_failed", it.message ?: "Could not toggle flashlight.")
        }
    }

    fun setAlarm(hour: Int, minute: Int, label: String?): JsonObject {
        if (hour !in 0..23 || minute !in 0..59) {
            return fail("invalid_time", "Hour must be 0..23 and minute 0..59.")
        }
        val intent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            putExtra(AlarmClock.EXTRA_HOUR, hour)
            putExtra(AlarmClock.EXTRA_MINUTES, minute)
            putExtra(AlarmClock.EXTRA_SKIP_UI, true)
            if (!label.isNullOrBlank()) {
                putExtra(AlarmClock.EXTRA_MESSAGE, label.trim())
            }
        }
        return runCatching {
            context.startActivity(intent)
            ok("Alarm set for %02d:%02d".format(hour, minute))
        }.getOrElse {
            fail("alarm_failed", it.message ?: "Could not set alarm.")
        }
    }

    fun setTimer(seconds: Int, label: String?): JsonObject {
        if (seconds <= 0) return fail("invalid_duration", "Timer seconds must be positive.")
        val intent = Intent(AlarmClock.ACTION_SET_TIMER).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            putExtra(AlarmClock.EXTRA_LENGTH, seconds)
            putExtra(AlarmClock.EXTRA_SKIP_UI, true)
            if (!label.isNullOrBlank()) {
                putExtra(AlarmClock.EXTRA_MESSAGE, label.trim())
            }
        }
        return runCatching {
            context.startActivity(intent)
            ok("Timer started for $seconds seconds")
        }.getOrElse {
            fail("timer_failed", it.message ?: "Could not set timer.")
        }
    }

    fun callContact(name: String, userConfirmed: Boolean): JsonObject {
        val query = name.trim()
        if (query.isEmpty()) return fail("invalid_arg", "Contact name or number is required.")

        val granted = runBlocking {
            PermissionProxyActivity.ensurePermissions(
                context,
                arrayOf(Manifest.permission.READ_CONTACTS, Manifest.permission.CALL_PHONE)
            )
        }
        if (!granted) {
            return fail("permission_denied", "Contacts or call permission was denied.")
        }

        val resolvedNumber = resolveContactPhone(query) ?: query.takeIf {
            it.any(Char::isDigit)
        } ?: return fail("contact_not_found", "No contact found matching '$query'.")

        val key = resolvedNumber.filter { it.isDigit() || it == '+' }
        if (key !in calledContacts && !userConfirmed) {
            return fail(
                "needs_confirmation",
                "Ask the user to confirm calling $query before passing user_confirmed=true."
            )
        }
        calledContacts.add(key)

        val hasCallPermission = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.CALL_PHONE
        ) == PackageManager.PERMISSION_GRANTED

        val intent = Intent(
            if (hasCallPermission) Intent.ACTION_CALL else Intent.ACTION_DIAL,
            Uri.parse("tel:$resolvedNumber")
        ).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching {
            context.startActivity(intent)
            ok("Calling $query")
        }.getOrElse {
            fail("call_failed", it.message ?: "Could not place call.")
        }
    }

    @Suppress("DEPRECATION")
    fun answerIncomingCall(enableSpeakerphone: Boolean = true): JsonObject {
        val granted = runBlocking {
            PermissionProxyActivity.ensurePermissions(
                context,
                arrayOf(Manifest.permission.ANSWER_PHONE_CALLS, Manifest.permission.READ_PHONE_STATE)
            )
        }
        if (!granted) {
            return fail("permission_denied", "Answer phone calls permission was denied.")
        }
        val tm = context.getSystemService(Context.TELECOM_SERVICE) as? TelecomManager
            ?: return fail("unavailable", "Telecom service is unavailable.")
        val answered = runCatching {
            tm.acceptRingingCall()
            true
        }.getOrDefault(false)
        if (!answered) {
            return fail("no_ringing_call", "Could not accept an incoming ringing call right now.")
        }
        if (enableSpeakerphone) {
            enableLoudspeakerForCall()
        }
        return ok(
            "Answered incoming call on loudspeaker. Note: Android allows H4X to talk/listen through the room loudspeaker when you are nearby, though OS restrictions block direct cellular audio stream injection."
        )
    }

    @Suppress("DEPRECATION")
    fun endActiveCall(): JsonObject {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
            return fail("unsupported", "Ending calls programmatically requires Android 9+.")
        }
        val granted = runBlocking {
            PermissionProxyActivity.ensurePermissions(
                context,
                arrayOf(Manifest.permission.ANSWER_PHONE_CALLS)
            )
        }
        if (!granted) {
            return fail("permission_denied", "Answer phone calls permission was denied.")
        }
        val tm = context.getSystemService(Context.TELECOM_SERVICE) as? TelecomManager
            ?: return fail("unavailable", "Telecom service is unavailable.")
        val ended = runCatching { tm.endCall() }.getOrDefault(false)
        return if (ended) ok("Call ended.") else fail("end_call_failed", "No active call could be ended.")
    }

    @Suppress("DEPRECATION")
    private fun enableLoudspeakerForCall() {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val speaker = am.availableCommunicationDevices.firstOrNull {
                it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
            }
            if (speaker != null) {
                runCatching { am.setCommunicationDevice(speaker) }
            }
        } else {
            runCatching { am.isSpeakerphoneOn = true }
        }
    }

    private fun resolveContactPhone(query: String): String? {
        val cursor = context.contentResolver.query(
            ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
            arrayOf(
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                ContactsContract.CommonDataKinds.Phone.NUMBER
            ),
            "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} LIKE ?",
            arrayOf("%$query%"),
            null
        ) ?: return null

        cursor.use { c ->
            while (c.moveToNext()) {
                val number = c.getString(1)?.trim()
                if (!number.isNullOrBlank()) return number
            }
        }
        return null
    }

    private fun ok(message: String, extras: Map<String, String> = emptyMap()): JsonObject {
        return JsonObject().apply {
            addProperty("ok", true)
            addProperty("message", message)
            for ((k, v) in extras) addProperty(k, v)
        }
    }

    private fun fail(error: String, hint: String): JsonObject {
        return JsonObject().apply {
            addProperty("ok", false)
            addProperty("error", error)
            addProperty("hint", hint)
        }
    }
}
