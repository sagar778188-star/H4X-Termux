package com.h4x.assistant.calls

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import com.google.gson.Gson
import com.google.gson.JsonParser
import com.google.gson.reflect.TypeToken
import com.h4x.assistant.MainActivity
import com.h4x.assistant.R
import com.h4x.assistant.live.GeminiLiveClient
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.Request

/**
 * Local store + backend sync for incoming screened & AI-handled call summaries.
 * Syncs with the user's self-hosted Twilio/Exotel <-> Gemini Live backend via GET /api/calls.
 */
object CallSummaryStore {

    data class CallRecord(
        val id: String,
        val callerNumber: String,
        val callerName: String,
        val timestampMs: Long,
        val status: String,
        val summary: String,
        val transcript: String
    )

    private const val PREFS_NAME = "h4x_call_summaries"
    private const val KEY_LIST = "records_json"
    private const val MAX_RECORDS = 80
    private const val CHANNEL_ID = "h4x_call_summary_channel"
    private const val NOTIF_BASE_ID = 3100

    private val gson = Gson()
    private val listType = object : TypeToken<List<CallRecord>>() {}.type
    private val lock = Any()

    private val _recordsFlow = MutableStateFlow<List<CallRecord>>(emptyList())
    val recordsFlow: StateFlow<List<CallRecord>> = _recordsFlow.asStateFlow()

    @Volatile
    private var loaded = false

    fun ensureLoaded(context: Context) {
        if (loaded) return
        synchronized(lock) {
            if (loaded) return
            val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val raw = prefs.getString(KEY_LIST, null)
            val parsed: List<CallRecord> = if (!raw.isNullOrBlank()) {
                runCatching { gson.fromJson<List<CallRecord>>(raw, listType) }.getOrNull().orEmpty()
            } else {
                emptyList()
            }
            _recordsFlow.value = parsed.sortedByDescending { it.timestampMs }
            loaded = true
        }
    }

    fun upsertRecord(context: Context, record: CallRecord, notifyUser: Boolean = false) {
        ensureLoaded(context)
        val merged: List<CallRecord>
        val isNewOrUpdated: Boolean
        synchronized(lock) {
            val current = _recordsFlow.value.toMutableList()
            val idx = current.indexOfFirst { it.id == record.id }
            if (idx >= 0) {
                isNewOrUpdated = current[idx].summary != record.summary && record.summary.isNotBlank()
                current[idx] = record
            } else {
                isNewOrUpdated = true
                current.add(0, record)
            }
            merged = current.sortedByDescending { it.timestampMs }.take(MAX_RECORDS)
            _recordsFlow.value = merged
            context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_LIST, gson.toJson(merged))
                .apply()
        }
        if (notifyUser && isNewOrUpdated) {
            postSummaryNotification(context.applicationContext, record)
        }
    }

    fun clearAll(context: Context) {
        synchronized(lock) {
            _recordsFlow.value = emptyList()
            context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .remove(KEY_LIST)
                .apply()
        }
    }

    /**
     * Fetches new AI-handled call summaries from the user's configured backend server.
     * Returns Pair(ok, statusMessage).
     */
    fun syncFromBackend(context: Context, notifyNew: Boolean = true): Pair<Boolean, String> {
        ensureLoaded(context)
        val baseUrl = CallHandlingPrefs.getBackendUrl(context)
        if (baseUrl.isBlank()) {
            return false to "Backend URL not configured"
        }
        val since = CallHandlingPrefs.getLastSyncMs(context)
        val url = "$baseUrl/api/calls?since=$since"
        val reqBuilder = Request.Builder().url(url).get()
        val token = CallHandlingPrefs.getBackendToken(context)
        if (token.isNotBlank()) {
            reqBuilder.header("Authorization", "Bearer $token")
        }

        return runCatching {
            GeminiLiveClient.restClient().newCall(reqBuilder.build()).execute().use { resp ->
                if (!resp.isSuccessful) {
                    return@runCatching false to "Server returned HTTP ${resp.code}"
                }
                val body = resp.body?.string().orEmpty()
                val root = JsonParser.parseString(body).asJsonObject
                val arr = root.getAsJsonArray("calls")
                var added = 0
                var maxTs = since
                if (arr != null) {
                    for (el in arr) {
                        val o = el.asJsonObject
                        val id = o.get("id")?.takeIf { !it.isJsonNull }?.asString.orEmpty()
                        if (id.isBlank()) continue
                        val callerNumber = o.get("callerNumber")?.takeIf { !it.isJsonNull }?.asString.orEmpty()
                        val callerName = o.get("callerName")?.takeIf { !it.isJsonNull }?.asString
                            .orEmpty()
                            .ifBlank { callerNumber.ifBlank { "Unknown caller" } }
                        val ts = o.get("timestampMs")?.takeIf { !it.isJsonNull }?.asLong
                            ?: System.currentTimeMillis()
                        val status = o.get("status")?.takeIf { !it.isJsonNull }?.asString ?: "completed"
                        val summary = o.get("summary")?.takeIf { !it.isJsonNull }?.asString.orEmpty()
                        val transcript = o.get("transcript")?.takeIf { !it.isJsonNull }?.asString.orEmpty()

                        if (ts > maxTs) maxTs = ts
                        upsertRecord(
                            context = context,
                            record = CallRecord(
                                id = id,
                                callerNumber = callerNumber,
                                callerName = callerName,
                                timestampMs = ts,
                                status = status,
                                summary = summary,
                                transcript = transcript
                            ),
                            notifyUser = notifyNew && summary.isNotBlank()
                        )
                        added++
                    }
                }
                if (maxTs > since) {
                    CallHandlingPrefs.setLastSyncMs(context, maxTs)
                }
                true to if (added > 0) "Synced $added call(s)" else "Up to date"
            }
        }.getOrElse { err ->
            false to (err.message?.take(60) ?: "Network error")
        }
    }

    private fun postSummaryNotification(context: Context, record: CallRecord) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            val ch = NotificationChannel(
                CHANNEL_ID,
                "AI Call Summaries",
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = "Summaries from calls handled by your AI assistant"
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }
            nm.createNotificationChannel(ch)
        }
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pi = PendingIntent.getActivity(
            context,
            NOTIF_BASE_ID,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val title = "AI Call · ${record.callerName.ifBlank { record.callerNumber }}"
        val body = record.summary.ifBlank {
            when (record.status) {
                "screened" -> "Screened & forwarded to your AI number"
                else -> "Incoming call detected"
            }
        }
        val notif = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_h4x_notif)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setContentIntent(pi)
            .setAutoCancel(true)
            .build()
        runCatching { nm.notify(NOTIF_BASE_ID + (record.id.hashCode() and 0xFF), notif) }
    }
}
