package com.h4x.assistant.data

import android.content.Context
import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.h4x.assistant.live.GeminiLiveClient
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Upgraded persistent long-term memory across voice sessions and reconnects:
 * - Saves complete user + assistant turns (never drops user turns on speaker switch).
 * - Maintains a rolling Gemini-generated summary of older turns so 15–60+ min chats are remembered.
 * - Persists Gemini Live sessionResumption handles (95-min TTL) for seamless reconnect continuity.
 * - Deduplicates important facts and builds a rich memory block for PromptBuilder.
 */
class ConversationMemoryStore private constructor(context: Context) {

    data class MemoryFact(
        val id: String,
        val category: String,
        val fact: String,
        val createdAt: Long
    )

    data class RecentTurn(
        val role: String,
        val text: String,
        val atMs: Long
    )

    data class PersistedChatItem(
        val id: Long,
        val role: String,
        val text: String
    )

    private data class ResumptionRecord(
        val handle: String,
        val savedAtMs: Long
    )

    private val appContext = context.applicationContext
    private val gson = Gson()
    private val factsFile: File get() = File(appContext.filesDir, "h4x_memory_facts.json")
    private val turnsFile: File get() = File(appContext.filesDir, "h4x_memory_turns.json")
    private val summaryFile: File get() = File(appContext.filesDir, "h4x_memory_summary.txt")
    private val resumeFile: File get() = File(appContext.filesDir, "h4x_live_resume.json")
    private val uiChatFile: File get() = File(appContext.filesDir, "h4x_ui_chat.json")

    private val prefs = appContext.getSharedPreferences("h4x_memory_meta", Context.MODE_PRIVATE)
    private val summarizing = AtomicBoolean(false)

    private val _facts: MutableStateFlow<List<MemoryFact>> = MutableStateFlow(loadFacts())
    val facts: StateFlow<List<MemoryFact>> = _facts.asStateFlow()

    private val _turns: MutableStateFlow<List<RecentTurn>> = MutableStateFlow(loadTurns())
    val turns: StateFlow<List<RecentTurn>> = _turns.asStateFlow()

    @Volatile
    private var rollingSummary: String = loadSummary()

    @Synchronized
    private fun loadFacts(): List<MemoryFact> = runCatching {
        if (!factsFile.exists()) emptyList()
        else gson.fromJson(factsFile.readText(), Array<MemoryFact>::class.java)?.toList().orEmpty()
    }.getOrDefault(emptyList())

    @Synchronized
    private fun loadTurns(): List<RecentTurn> = runCatching {
        if (!turnsFile.exists()) emptyList()
        else gson.fromJson(turnsFile.readText(), Array<RecentTurn>::class.java)?.toList().orEmpty()
    }.getOrDefault(emptyList())

    @Synchronized
    private fun loadSummary(): String = runCatching {
        if (!summaryFile.exists()) "" else summaryFile.readText().trim()
    }.getOrDefault("")

    private fun atomicWrite(target: File, content: String) {
        runCatching {
            val tmp = File(appContext.filesDir, "${target.name}.tmp")
            tmp.writeText(content)
            if (!tmp.renameTo(target)) {
                target.writeText(content)
                tmp.delete()
            }
        }
    }

    @Synchronized
    private fun persistFacts(list: List<MemoryFact>) {
        atomicWrite(factsFile, gson.toJson(list))
    }

    @Synchronized
    private fun persistTurns(list: List<RecentTurn>) {
        atomicWrite(turnsFile, gson.toJson(list))
    }

    @Synchronized
    private fun persistSummary(text: String) {
        rollingSummary = text.trim().take(MAX_SUMMARY_CHARS)
        atomicWrite(summaryFile, rollingSummary)
    }

    fun saveResumptionHandle(handle: String) {
        val clean = handle.trim()
        if (clean.isEmpty()) return
        atomicWrite(resumeFile, gson.toJson(ResumptionRecord(clean, System.currentTimeMillis())))
    }

    fun loadValidResumptionHandle(): String? {
        return runCatching {
            if (!resumeFile.exists()) return null
            val rec = gson.fromJson(resumeFile.readText(), ResumptionRecord::class.java) ?: return null
            val ageMs = System.currentTimeMillis() - rec.savedAtMs
            if (rec.handle.isBlank() || ageMs < 0L || ageMs > RESUME_HANDLE_TTL_MS) {
                clearResumptionHandle()
                null
            } else {
                rec.handle
            }
        }.getOrNull()
    }

    fun clearResumptionHandle() {
        runCatching { if (resumeFile.exists()) resumeFile.delete() }
    }

    @Synchronized
    fun rememberFact(fact: String, category: String = "general"): MemoryFact? {
        val clean = fact.trim().replace(Regex("\\s+"), " ").take(320)
        if (clean.isBlank()) return null
        val cat = category.trim().ifBlank { "general" }.lowercase()

        val existing = _facts.value.filterNot {
            it.fact.equals(clean, ignoreCase = true) ||
                (it.fact.length > 18 && clean.contains(it.fact, ignoreCase = true))
        }
        val entry = MemoryFact(
            id = UUID.randomUUID().toString(),
            category = cat,
            fact = clean,
            createdAt = System.currentTimeMillis()
        )
        val next = (listOf(entry) + existing).take(MAX_FACTS)
        persistFacts(next)
        _facts.value = next
        return entry
    }

    @Synchronized
    fun forgetFactById(id: String) {
        val next = _facts.value.filterNot { it.id == id }
        persistFacts(next)
        _facts.value = next
    }

    @Synchronized
    fun forgetMatching(query: String): Int {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return 0
        val before = _facts.value.size
        val next = _facts.value.filterNot {
            it.fact.lowercase().contains(q) || it.category.lowercase().contains(q)
        }
        persistFacts(next)
        _facts.value = next
        return before - next.size
    }

    @Synchronized
    fun clearAll() {
        persistFacts(emptyList())
        persistTurns(emptyList())
        persistSummary("")
        clearResumptionHandle()
        prefs.edit().putInt(KEY_TOTAL_TURNS, 0).putInt(KEY_LAST_SUMMARIZED_AT, 0).apply()
        _facts.value = emptyList()
        _turns.value = emptyList()
    }

    @Synchronized
    fun recordTurn(role: String, rawText: String) {
        val clean = rawText.trim().replace(Regex("\\s+"), " ").take(MAX_TURN_CHARS)
        if (clean.length < 2) return
        val now = System.currentTimeMillis()
        val current = _turns.value
        val last = current.lastOrNull()
        if (last != null && last.role == role && last.text.equals(clean, ignoreCase = true) && (now - last.atMs) < 8_000L) {
            // Avoid saving exact duplicate if flushed from both speaker switch and turnComplete.
            return
        }
        val next: List<RecentTurn> = if (last != null && last.role == role && (now - last.atMs) < 1_500L) {
            current.dropLast(1) + last.copy(text = (last.text + " " + clean).take(MAX_TURN_CHARS), atMs = now)
        } else {
            (current + RecentTurn(role = role, text = clean, atMs = now)).takeLast(MAX_TURNS)
        }
        persistTurns(next)
        _turns.value = next
        val total = prefs.getInt(KEY_TOTAL_TURNS, 0) + 1
        prefs.edit().putInt(KEY_TOTAL_TURNS, total).apply()
    }

    /**
     * Silently summarizes older conversation segments using Gemini Flash REST in the background
     * so Sara keeps full context across 15–60+ minute conversations and fresh reconnects.
     */
    fun maybeSummarizeInBackground(apiKey: String?) {
        val key = apiKey?.trim().orEmpty()
        if (key.isEmpty()) return
        val totalTurns = prefs.getInt(KEY_TOTAL_TURNS, 0)
        val lastSummarizedAt = prefs.getInt(KEY_LAST_SUMMARIZED_AT, 0)
        val turnsSnapshot = _turns.value
        if (turnsSnapshot.size < 14 || (totalTurns - lastSummarizedAt) < SUMMARY_EVERY_TURNS) return
        if (!summarizing.compareAndSet(false, true)) return

        Thread({
            try {
                val olderSlice = turnsSnapshot.dropLast(12).takeLast(36)
                if (olderSlice.size < 6) return@Thread
                val prevSum = rollingSummary
                val transcript = buildString {
                    if (prevSum.isNotBlank()) {
                        appendLine("Existing summary:")
                        appendLine(prevSum)
                        appendLine()
                    }
                    appendLine("New conversation turns to fold in:")
                    olderSlice.forEach { t -> appendLine("${t.role}: ${t.text}") }
                }.take(7500)

                val prompt = "Update the concise bullet-point memory summary of this conversation between the user and Sara. " +
                    "Preserve concrete details: names, plans, promises, topics discussed, preferences, numbers, ongoing tasks, and unresolved questions. " +
                    "Keep it strictly factual and under 1200 characters (Hindi/Hinglish/English matching the chat).\n\n$transcript"

                val payload = JsonObject().apply {
                    add("contents", JsonArray().apply {
                        add(JsonObject().apply {
                            add("parts", JsonArray().apply {
                                add(JsonObject().apply { addProperty("text", prompt) })
                            })
                        })
                    })
                }
                val endpoint = "${H4XConstants.GEMINI_REST_BASE}/${H4XConstants.GEMINI_REST_MODEL}:generateContent?key=$key"
                val req = Request.Builder()
                    .url(endpoint)
                    .post(payload.toString().toRequestBody("application/json".toMediaType()))
                    .build()

                GeminiLiveClient.restClient().newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@Thread
                    val body = resp.body?.string().orEmpty()
                    val obj = JsonParser.parseString(body).asJsonObject
                    val summary = obj.getAsJsonArray("candidates")
                        ?.firstOrNull()?.asJsonObject
                        ?.getAsJsonObject("content")
                        ?.getAsJsonArray("parts")
                        ?.firstOrNull()?.asJsonObject
                        ?.get("text")?.asString?.trim().orEmpty()
                    if (summary.length >= 16) {
                        persistSummary(summary)
                        prefs.edit().putInt(KEY_LAST_SUMMARIZED_AT, totalTurns).apply()
                    }
                }
            } catch (_: Throwable) {
            } finally {
                summarizing.set(false)
            }
        }, "SaraMemorySummarize").apply { isDaemon = true }.start()
    }

    fun recall(query: String): String {
        val q = query.trim().lowercase()
        val qTokens = q.split(Regex("""[^a-z0-9\u0900-\u097F]+""")).filter { it.length >= 2 }.toSet()
        val matchedFacts = if (qTokens.isEmpty()) {
            _facts.value.take(28)
        } else {
            _facts.value.map { item ->
                val text = "${item.category} ${item.fact}".lowercase()
                val score = qTokens.count { text.contains(it) } * 3 + if (text.contains(q)) 5 else 0
                score to item
            }.filter { it.first > 0 }
                .sortedByDescending { it.first }
                .take(24)
                .map { it.second }
                .ifEmpty { _facts.value.take(16) }
        }
        val matchedTurns = if (qTokens.isEmpty()) {
            _turns.value.takeLast(24)
        } else {
            _turns.value.map { t ->
                val lower = t.text.lowercase()
                val score = qTokens.count { lower.contains(it) } * 2 + if (lower.contains(q)) 4 else 0
                score to t
            }.filter { it.first > 0 }
                .sortedByDescending { it.first }
                .take(20)
                .map { it.second }
                .ifEmpty { _turns.value.takeLast(14) }
        }
        val taughtMatches = runCatching {
            AdaptiveLearningStore.get(appContext).searchKnowledge(q, limit = 10)
        }.getOrDefault(emptyList())

        return buildString {
            if (rollingSummary.isNotBlank()) {
                appendLine("Earlier conversation summary:")
                appendLine(rollingSummary)
            }
            if (taughtMatches.isNotEmpty()) {
                appendLine("Self-learned rules & owner feedback:")
                taughtMatches.forEach { appendLine("- $it") }
            }
            if (matchedFacts.isNotEmpty()) {
                appendLine("Saved facts:")
                matchedFacts.forEach { appendLine("- [${it.category}] ${it.fact}") }
            }
            if (matchedTurns.isNotEmpty()) {
                appendLine("Recent conversation:")
                matchedTurns.forEach { appendLine("- ${it.role}: ${it.text}") }
            }
            if (isEmpty()) append("No saved memories yet.")
        }.trim()
    }

    fun loadUiChat(): List<PersistedChatItem> = runCatching {
        if (!uiChatFile.exists()) emptyList()
        else gson.fromJson(uiChatFile.readText(), Array<PersistedChatItem>::class.java)?.toList().orEmpty()
    }.getOrDefault(emptyList())

    @Synchronized
    fun persistUiChat(items: List<PersistedChatItem>) {
        val trimmed = items.takeLast(240)
        atomicWrite(uiChatFile, gson.toJson(trimmed))
    }

    fun getRollingSummary(): String = rollingSummary

    @Synchronized
    fun importSnapshot(
        facts: List<MemoryFact>,
        turns: List<RecentTurn>,
        summary: String,
        uiChat: List<PersistedChatItem>
    ): Int {
        val mergedFacts = (facts + _facts.value)
            .distinctBy { it.fact.trim().lowercase() }
            .sortedByDescending { it.createdAt }
            .take(MAX_FACTS)
        persistFacts(mergedFacts)
        _facts.value = mergedFacts

        val mergedTurns = (_turns.value + turns)
            .distinctBy { "${it.role}|${it.atMs}|${it.text.take(80)}" }
            .sortedBy { it.atMs }
            .takeLast(MAX_TURNS)
        persistTurns(mergedTurns)
        _turns.value = mergedTurns

        if (summary.isNotBlank() && (rollingSummary.isBlank() || summary.length >= rollingSummary.length)) {
            persistSummary(summary)
        }
        if (uiChat.isNotEmpty()) {
            persistUiChat(uiChat)
        }
        return mergedFacts.size
    }

    fun buildPromptMemoryBlock(): String {
        val f = _facts.value.take(80)
        val t = _turns.value.takeLast(60)
        val sum = rollingSummary
        if (f.isEmpty() && t.isEmpty() && sum.isBlank()) return ""
        val fmt = SimpleDateFormat("dd MMM HH:mm", Locale.US)
        return buildString {
            if (f.isNotEmpty()) {
                appendLine("SAVED LONG-TERM FACTS ABOUT {{USER_NAME}}:")
                f.forEach { appendLine("- (${it.category}) ${it.fact}") }
            }
            if (sum.isNotBlank()) {
                appendLine("ROLLING SUMMARY OF EARLIER CONVERSATIONS (do NOT forget this after reconnects or 15+ min chats):")
                appendLine(sum)
            }
            if (t.isNotEmpty()) {
                appendLine("RECENT CONVERSATION HISTORY (both user & assistant turns — continue seamlessly):")
                t.forEach {
                    appendLine("- [${fmt.format(Date(it.atMs))}] ${it.role}: ${it.text}")
                }
            }
        }.trim()
    }

    companion object {
        private const val MAX_FACTS = 400
        private const val MAX_TURNS = 500
        private const val MAX_TURN_CHARS = 1200
        private const val MAX_SUMMARY_CHARS = 3600
        private const val SUMMARY_EVERY_TURNS = 10
        private const val RESUME_HANDLE_TTL_MS = 180L * 60L * 1000L // 3 hr safe TTL
        private const val KEY_TOTAL_TURNS = "total_turns_recorded"
        private const val KEY_LAST_SUMMARIZED_AT = "last_summarized_at"

        @Volatile
        private var instance: ConversationMemoryStore? = null

        fun get(context: Context): ConversationMemoryStore {
            return instance ?: synchronized(this) {
                instance ?: ConversationMemoryStore(context.applicationContext).also { instance = it }
            }
        }
    }
}
