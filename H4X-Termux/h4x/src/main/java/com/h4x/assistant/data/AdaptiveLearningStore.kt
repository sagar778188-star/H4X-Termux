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
import java.util.Calendar
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Self-Learning Owner Brain ("हमसे सीखे और हम ही को जवाब दे"):
 * - Automatically learns the owner's language mix (Hindi/Hinglish/English), tone, slang,
 *   recurring topics, active hours, and most-used tools from every conversation.
 * - Captures explicit teachings ("seekh lo / jab main X bolu to Y") as permanent trigger->response rules.
 * - Captures owner corrections ("nahi aise nahi / ye mat bol / chhota jawab de") so mistakes aren't repeated.
 * - Runs silent Gemini background self-reflection to distill deeper owner traits & habits.
 * - Stores reusable Voice Routine Macros (e.g. "coding setup", "gaming prep").
 * - Enforces strict privacy: NEVER exposes the owner's learned profile when Voice Lock flags a GUEST.
 */
class AdaptiveLearningStore private constructor(context: Context) {

    data class TaughtRule(
        val id: String,
        val trigger: String,
        val response: String,
        val category: String = "custom",
        val hits: Int = 0,
        val createdAt: Long = System.currentTimeMillis()
    )

    data class CorrectionNote(
        val id: String,
        val note: String,
        val kind: String = "correction", // "correction" | "like" | "dislike"
        val createdAt: Long = System.currentTimeMillis()
    )

    data class HabitMacro(
        val id: String,
        val name: String,
        val commands: String,
        val runs: Int = 0,
        val createdAt: Long = System.currentTimeMillis()
    )

    data class LearningState(
        val totalTurnsLearned: Int = 0,
        val totalPositiveFeedback: Int = 0,
        val totalCorrections: Int = 0,
        val reflectionPasses: Int = 0,
        val devanagariHits: Int = 0,
        val hinglishHits: Int = 0,
        val englishHits: Int = 0,
        val shortMsgHits: Int = 0,
        val detailedMsgHits: Int = 0,
        val slangCounts: Map<String, Int> = emptyMap(),
        val topicScores: Map<String, Int> = emptyMap(),
        val toolCounts: Map<String, Int> = emptyMap(),
        val hourBucketCounts: Map<String, Int> = emptyMap(),
        val styleNotes: List<String> = emptyList(),
        val taughtRules: List<TaughtRule> = emptyList(),
        val corrections: List<CorrectionNote> = emptyList(),
        val macros: List<HabitMacro> = emptyList(),
        val lastReflectionTurn: Int = 0,
        val updatedAt: Long = System.currentTimeMillis()
    )

    data class BrainStats(
        val level: Int,
        val xp: Int,
        val nextLevelXp: Int,
        val progressFraction: Float,
        val languageStyle: String,
        val replyLengthPref: String,
        val topTopics: List<Pair<String, Int>>,
        val topTools: List<Pair<String, Int>>,
        val topSlang: List<String>,
        val peakTimeLabel: String,
        val totalLearnedCount: Int
    )

    private val appContext = context.applicationContext
    private val gson = Gson()
    private val stateFile: File get() = File(appContext.filesDir, "h4x_adaptive_brain.json")
    private val reflecting = AtomicBoolean(false)

    private val _state = MutableStateFlow(loadState())
    val state: StateFlow<LearningState> = _state.asStateFlow()

    @Synchronized
    private fun loadState(): LearningState {
        return runCatching {
            if (!stateFile.exists()) LearningState()
            else gson.fromJson(stateFile.readText(), LearningState::class.java) ?: LearningState()
        }.getOrDefault(LearningState())
    }

    @Synchronized
    private fun saveState(next: LearningState) {
        val stamped = next.copy(updatedAt = System.currentTimeMillis())
        runCatching {
            val tmp = File(appContext.filesDir, "${stateFile.name}.tmp")
            tmp.writeText(gson.toJson(stamped))
            if (!tmp.renameTo(stateFile)) {
                stateFile.writeText(gson.toJson(stamped))
                tmp.delete()
            }
        }
        _state.value = stamped
    }

    /** Called on every completed conversation turn so Sara learns continuously from the owner. */
    @Synchronized
    fun observeTurn(role: String, rawText: String, isGuest: Boolean = false) {
        if (isGuest) return
        val text = rawText.trim()
        if (text.length < 2) return
        val lower = text.lowercase()
        val s = _state.value

        var devHits = s.devanagariHits
        var hingHits = s.hinglishHits
        var engHits = s.englishHits
        var shortHits = s.shortMsgHits
        var detailHits = s.detailedMsgHits
        val slang = s.slangCounts.toMutableMap()
        val topics = s.topicScores.toMutableMap()
        val hours = s.hourBucketCounts.toMutableMap()
        var taught = s.taughtRules
        var corrections = s.corrections
        var posFeedback = s.totalPositiveFeedback
        var corrCount = s.totalCorrections

        if (role.equals("user", ignoreCase = true)) {
            // 1. Script & language detection
            val hasDevanagari = text.any { it in '\u0900'..'\u097F' }
            val hasHinglish = HINGLISH_MARKERS.any { wordBoundaryContains(lower, it) }
            when {
                hasDevanagari -> devHits++
                hasHinglish -> hingHits++
                else -> engHits++
            }

            // 2. Message length preference
            if (text.length <= 55) shortHits++ else if (text.length >= 130) detailHits++

            // 3. Slang / personal phrasing mirroring
            for (token in TRACKED_SLANG) {
                if (wordBoundaryContains(lower, token)) {
                    slang[token] = (slang[token] ?: 0) + 1
                }
            }

            // 4. Recurring topic interest profiling
            for ((topic, keywords) in TOPIC_KEYWORDS) {
                if (keywords.any { lower.contains(it) }) {
                    topics[topic] = (topics[topic] ?: 0) + 1
                }
            }

            // 5. Time-of-day habit tracking
            val bucket = currentTimeBucket()
            hours[bucket] = (hours[bucket] ?: 0) + 1

            // 6. Auto-detect explicit "when I say X, reply/do Y" teachings
            parseInlineTeaching(text)?.let { (trigger, response) ->
                val cleanTrig = trigger.trim().take(120)
                val cleanResp = response.trim().take(360)
                if (cleanTrig.length >= 2 && cleanResp.length >= 2) {
                    val existing = taught.filterNot { it.trigger.equals(cleanTrig, ignoreCase = true) }
                    taught = (listOf(
                        TaughtRule(
                            id = UUID.randomUUID().toString(),
                            trigger = cleanTrig,
                            response = cleanResp,
                            category = "auto_taught"
                        )
                    ) + existing).take(MAX_TAUGHT_RULES)
                }
            }

            // 7. Auto-detect corrections & style feedback
            when {
                CORRECTION_PATTERNS.any { lower.contains(it) } -> {
                    val note = text.take(220)
                    if (corrections.none { it.note.equals(note, ignoreCase = true) }) {
                        corrections = (listOf(
                            CorrectionNote(UUID.randomUUID().toString(), note, "correction")
                        ) + corrections).take(MAX_CORRECTIONS)
                        corrCount++
                    }
                }
                PRAISE_PATTERNS.any { lower.contains(it) } -> {
                    posFeedback++
                }
            }
        }

        // Trim slang map to top 30 to keep JSON compact
        val trimmedSlang = if (slang.size > 30) {
            slang.entries.sortedByDescending { it.value }.take(30).associate { it.key to it.value }
        } else {
            slang
        }

        saveState(
            s.copy(
                totalTurnsLearned = s.totalTurnsLearned + 1,
                totalPositiveFeedback = posFeedback,
                totalCorrections = corrCount,
                devanagariHits = devHits,
                hinglishHits = hingHits,
                englishHits = engHits,
                shortMsgHits = shortHits,
                detailedMsgHits = detailHits,
                slangCounts = trimmedSlang,
                topicScores = topics,
                hourBucketCounts = hours,
                taughtRules = taught,
                corrections = corrections
            )
        )
    }

    @Synchronized
    fun recordToolUse(toolName: String, ok: Boolean) {
        if (!ok || toolName.isBlank()) return
        val s = _state.value
        val counts = s.toolCounts.toMutableMap()
        counts[toolName] = (counts[toolName] ?: 0) + 1
        saveState(s.copy(toolCounts = counts))
    }

    @Synchronized
    fun teachRule(trigger: String, response: String, category: String = "custom"): TaughtRule? {
        val t = trigger.trim().replace(Regex("\\s+"), " ").take(140)
        val r = response.trim().replace(Regex("\\s+"), " ").take(420)
        if (t.isBlank() || r.isBlank()) return null
        val cat = category.trim().ifBlank { "custom" }.lowercase()
        val s = _state.value
        val existing = s.taughtRules.filterNot { it.trigger.equals(t, ignoreCase = true) }
        val entry = TaughtRule(
            id = UUID.randomUUID().toString(),
            trigger = t,
            response = r,
            category = cat
        )
        saveState(s.copy(taughtRules = (listOf(entry) + existing).take(MAX_TAUGHT_RULES)))
        return entry
    }

    @Synchronized
    fun deleteRule(id: String) {
        val s = _state.value
        saveState(s.copy(taughtRules = s.taughtRules.filterNot { it.id == id }))
    }

    @Synchronized
    fun recordFeedback(kind: String, note: String): CorrectionNote? {
        val clean = note.trim().replace(Regex("\\s+"), " ").take(260)
        val normKind = when (kind.lowercase().trim()) {
            "like", "good", "praise", "positive" -> "like"
            "dislike", "bad", "wrong", "negative" -> "dislike"
            else -> "correction"
        }
        val s = _state.value
        if (clean.isBlank()) {
            if (normKind == "like") {
                saveState(s.copy(totalPositiveFeedback = s.totalPositiveFeedback + 1))
            }
            return null
        }
        val entry = CorrectionNote(UUID.randomUUID().toString(), clean, normKind)
        val nextList = (listOf(entry) + s.corrections.filterNot { it.note.equals(clean, ignoreCase = true) })
            .take(MAX_CORRECTIONS)
        saveState(
            s.copy(
                corrections = nextList,
                totalPositiveFeedback = if (normKind == "like") s.totalPositiveFeedback + 1 else s.totalPositiveFeedback,
                totalCorrections = if (normKind != "like") s.totalCorrections + 1 else s.totalCorrections
            )
        )
        return entry
    }

    @Synchronized
    fun deleteCorrection(id: String) {
        val s = _state.value
        saveState(s.copy(corrections = s.corrections.filterNot { it.id == id }))
    }

    @Synchronized
    fun saveMacro(name: String, commands: String): HabitMacro? {
        val n = name.trim().replace(Regex("\\s+"), " ").take(60)
        val c = commands.trim().take(600)
        if (n.isBlank() || c.isBlank()) return null
        val s = _state.value
        val existing = s.macros.filterNot { it.name.equals(n, ignoreCase = true) }
        val entry = HabitMacro(UUID.randomUUID().toString(), n, c)
        saveState(s.copy(macros = (listOf(entry) + existing).take(MAX_MACROS)))
        return entry
    }

    @Synchronized
    fun findAndBumpMacro(name: String): HabitMacro? {
        val q = name.trim().lowercase()
        val s = _state.value
        val matched = s.macros.firstOrNull { it.name.lowercase() == q }
            ?: s.macros.firstOrNull { it.name.lowercase().contains(q) || q.contains(it.name.lowercase()) }
            ?: return null
        val updated = s.macros.map { if (it.id == matched.id) it.copy(runs = it.runs + 1) else it }
        saveState(s.copy(macros = updated))
        return matched.copy(runs = matched.runs + 1)
    }

    @Synchronized
    fun deleteMacro(nameOrId: String): Boolean {
        val q = nameOrId.trim().lowercase()
        val s = _state.value
        val next = s.macros.filterNot { it.id == nameOrId || it.name.lowercase() == q }
        val removed = next.size != s.macros.size
        if (removed) saveState(s.copy(macros = next))
        return removed
    }

    @Synchronized
    fun addStyleNote(note: String) {
        val clean = note.trim().replace(Regex("\\s+"), " ").take(180)
        if (clean.length < 6) return
        val s = _state.value
        if (s.styleNotes.any { it.equals(clean, ignoreCase = true) }) return
        saveState(s.copy(styleNotes = (listOf(clean) + s.styleNotes).take(MAX_STYLE_NOTES)))
    }

    /** Fast local match for user-taught trigger->response rules (works both online & offline!). */
    @Synchronized
    fun matchTaughtRule(userText: String): TaughtRule? {
        val q = userText.trim().lowercase()
        if (q.length < 2) return null
        val s = _state.value
        val matched = s.taughtRules.firstOrNull { rule ->
            val trig = rule.trigger.lowercase()
            q == trig || q.contains(trig) || (trig.length >= 6 && tokenOverlapScore(q, trig) >= 0.7f)
        } ?: return null

        val updated = s.taughtRules.map { if (it.id == matched.id) it.copy(hits = it.hits + 1) else it }
        saveState(s.copy(taughtRules = updated))
        return matched.copy(hits = matched.hits + 1)
    }

    /** Search taught rules and corrections for semantic recall tool. */
    fun searchKnowledge(query: String, limit: Int = 8): List<String> {
        val s = _state.value
        val qTokens = tokenize(query)
        val candidates = mutableListOf<Pair<Int, String>>()
        for (rule in s.taughtRules) {
            val score = if (qTokens.isEmpty()) 1 else {
                val rText = "${rule.trigger} ${rule.response} ${rule.category}".lowercase()
                qTokens.count { rText.contains(it) }
            }
            if (score > 0) candidates.add(score + rule.hits to "Taught [${rule.category}]: \"${rule.trigger}\" -> \"${rule.response}\"")
        }
        for (corr in s.corrections) {
            val score = if (qTokens.isEmpty()) 1 else {
                val cText = corr.note.lowercase()
                qTokens.count { cText.contains(it) }
            }
            if (score > 0) candidates.add(score to "Owner ${corr.kind}: ${corr.note}")
        }
        return candidates.sortedByDescending { it.first }.take(limit).map { it.second }
    }

    /**
     * Silent background Gemini self-reflection: analyzes recent exchanges every N turns
     * and distills new owner preferences, style notes, corrections, and facts automatically.
     */
    fun maybeReflectInBackground(apiKey: String?, memoryStore: ConversationMemoryStore) {
        val key = apiKey?.trim().orEmpty()
        if (key.isEmpty()) return
        val s = _state.value
        if (s.totalTurnsLearned - s.lastReflectionTurn < REFLECT_EVERY_TURNS) return
        val recentTurns = memoryStore.turns.value.takeLast(18)
        if (recentTurns.size < 6) return
        if (!reflecting.compareAndSet(false, true)) return

        val turnCheckpoint = s.totalTurnsLearned
        Thread({
            try {
                val transcript = recentTurns.joinToString("\n") { "${it.role}: ${it.text}" }.take(5500)
                val prompt = """
You are Sara's internal self-learning brain analyzing a recent chat with her owner.
Extract ONLY genuinely useful, concrete, new insights about the owner so Sara adapts and responds better next time.
Return STRICT JSON ONLY (no markdown fences) with these optional arrays:
{
  "style_notes": ["short preference about how owner likes replies"],
  "facts": [{"fact": "short factual detail about owner", "category": "personal|project|preference|game_lesson|friend"}],
  "taught_rules": [{"trigger": "phrase/topic", "response": "how Sara should reply/act"}],
  "corrections": ["mistake Sara should avoid"]
}
Skip generic chatter. Max 3 items per array.

Conversation:
$transcript
                """.trimIndent()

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
                    val rawBody = resp.body?.string().orEmpty()
                    val root = JsonParser.parseString(rawBody).asJsonObject
                    val rawText = root.getAsJsonArray("candidates")
                        ?.firstOrNull()?.asJsonObject
                        ?.getAsJsonObject("content")
                        ?.getAsJsonArray("parts")
                        ?.firstOrNull()?.asJsonObject
                        ?.get("text")?.asString?.trim().orEmpty()

                    val cleanedJson = rawText
                        .removePrefix("```json").removePrefix("```")
                        .removeSuffix("```").trim()
                    if (!cleanedJson.startsWith("{")) return@Thread

                    val parsed = runCatching { JsonParser.parseString(cleanedJson).asJsonObject }.getOrNull()
                        ?: return@Thread

                    parsed.getAsJsonArray("style_notes")?.forEach { el ->
                        val note = el.asString?.trim().orEmpty()
                        if (note.length >= 6) addStyleNote(note)
                    }
                    parsed.getAsJsonArray("facts")?.forEach { el ->
                        val obj = el.asJsonObject
                        val fact = obj.get("fact")?.asString?.trim().orEmpty()
                        val cat = obj.get("category")?.asString?.trim().orEmpty().ifBlank { "learned" }
                        if (fact.length >= 8) memoryStore.rememberFact(fact, cat)
                    }
                    parsed.getAsJsonArray("taught_rules")?.forEach { el ->
                        val obj = el.asJsonObject
                        val trig = obj.get("trigger")?.asString?.trim().orEmpty()
                        val r = obj.get("response")?.asString?.trim().orEmpty()
                        if (trig.length >= 3 && r.length >= 4) teachRule(trig, r, "ai_distilled")
                    }
                    parsed.getAsJsonArray("corrections")?.forEach { el ->
                        val note = el.asString?.trim().orEmpty()
                        if (note.length >= 8) recordFeedback("correction", note)
                    }

                    synchronized(this) {
                        val cur = _state.value
                        saveState(
                            cur.copy(
                                reflectionPasses = cur.reflectionPasses + 1,
                                lastReflectionTurn = turnCheckpoint
                            )
                        )
                    }
                }
            } catch (_: Throwable) {
            } finally {
                reflecting.set(false)
            }
        }, "SaraSelfReflect").apply { isDaemon = true }.start()
    }

    fun getBrainStats(factsCount: Int = 0): BrainStats {
        val s = _state.value
        val xp = s.totalTurnsLearned * 4 +
            s.taughtRules.size * 25 +
            s.corrections.size * 18 +
            s.styleNotes.size * 20 +
            s.macros.size * 30 +
            s.reflectionPasses * 22 +
            factsCount * 10 +
            s.totalPositiveFeedback * 8

        val level = (1 + (xp / XP_PER_LEVEL)).coerceIn(1, 99)
        val inLevel = xp % XP_PER_LEVEL
        val progress = (inLevel.toFloat() / XP_PER_LEVEL.toFloat()).coerceIn(0f, 1f)

        val lang = when {
            s.devanagariHits >= s.hinglishHits && s.devanagariHits >= s.englishHits && s.devanagariHits > 0 -> "Hindi (Devanagari)"
            s.hinglishHits >= s.englishHits && s.hinglishHits > 0 -> "Hinglish"
            s.englishHits > 0 -> "English"
            else -> "Auto (Learning…)"
        }
        val lenPref = when {
            s.shortMsgHits > s.detailedMsgHits * 1.4 -> "Crisp & Short"
            s.detailedMsgHits > s.shortMsgHits * 1.4 -> "Detailed & Deep"
            else -> "Balanced"
        }
        val topTopics = s.topicScores.entries.sortedByDescending { it.value }.take(5).map { it.key to it.value }
        val topTools = s.toolCounts.entries.sortedByDescending { it.value }.take(5).map { it.key to it.value }
        val topSlang = s.slangCounts.entries.sortedByDescending { it.value }.take(6).map { it.key }
        val peakTime = s.hourBucketCounts.maxByOrNull { it.value }?.key ?: "Anytime"
        val learnedCount = s.taughtRules.size + s.corrections.size + s.styleNotes.size + s.macros.size + factsCount

        return BrainStats(
            level = level,
            xp = xp,
            nextLevelXp = level * XP_PER_LEVEL,
            progressFraction = progress,
            languageStyle = lang,
            replyLengthPref = lenPref,
            topTopics = topTopics,
            topTools = topTools,
            topSlang = topSlang,
            peakTimeLabel = peakTime,
            totalLearnedCount = learnedCount
        )
    }

    /**
     * Builds a rich owner personalization block injected straight into PromptBuilder & Offline Qwen.
     * Returns an EMPTY string if isGuest==true so strangers never see owner habits or teachings.
     */
    fun buildAdaptiveProfileBlock(userName: String, isGuest: Boolean = false, factsCount: Int = 0): String {
        if (isGuest) return ""
        val s = _state.value
        val stats = getBrainStats(factsCount)
        if (stats.xp < 4 && s.taughtRules.isEmpty() && s.corrections.isEmpty() && s.styleNotes.isEmpty() && s.macros.isEmpty()) {
            return ""
        }
        return buildString {
            appendLine("SELF-LEARNED OWNER BRAIN FOR $userName (Brain LVL ${stats.level} · ${stats.xp} XP · ${s.reflectionPasses} reflections — ALWAYS KEEP your hilarious meme mood, witty banter & comic timing active; layer these details on TOP!):")
            appendLine("- Owner context: language=${stats.languageStyle}, active_time=${stats.peakTimeLabel}.")
            if (stats.topSlang.isNotEmpty()) {
                appendLine("- Owner's common words/vibe (mirror lightly, never spam): ${stats.topSlang.joinToString(", ")}.")
            }
            if (stats.topTopics.isNotEmpty()) {
                appendLine("- Top interests: ${stats.topTopics.joinToString(", ") { "${it.first}(${it.second})" }}.")
            }
            if (stats.topTools.isNotEmpty()) {
                appendLine("- Most used tools: ${stats.topTools.joinToString(", ") { it.first }}.")
            }
            if (s.styleNotes.isNotEmpty()) {
                appendLine("- Learned response style preferences:")
                s.styleNotes.take(10).forEach { appendLine("  * $it") }
            }
            if (s.corrections.isNotEmpty()) {
                appendLine("- OWNER CORRECTIONS & FEEDBACK (follow strictly, NEVER repeat mistakes):")
                s.corrections.take(12).forEach { appendLine("  * [${it.kind}] ${it.note}") }
            }
            if (s.taughtRules.isNotEmpty()) {
                appendLine("- TAUGHT BY $userName (when they ask/mention trigger, respond using what they taught you!):")
                s.taughtRules.take(20).forEach {
                    appendLine("  * When \"${it.trigger}\" -> \"${it.response}\"")
                }
            }
            if (s.macros.isNotEmpty()) {
                appendLine("- Saved routine macros: ${s.macros.take(10).joinToString("; ") { "${it.name} (${it.commands.take(60)})" }}.")
            }
        }.trim()
    }

    fun getGameLessonsText(limit: Int = 10): String {
        return _state.value.taughtRules
            .filter { it.category.contains("game", true) || it.trigger.contains("free fire", true) || it.trigger.contains("cs", true) }
            .take(limit)
            .joinToString("\n") { "- ${it.trigger}: ${it.response}" }
    }

    fun exportState(): LearningState = _state.value

    @Synchronized
    fun importState(incoming: LearningState?): Int {
        if (incoming == null) return 0
        val cur = _state.value
        val mergedRules = (incoming.taughtRules + cur.taughtRules)
            .distinctBy { it.trigger.trim().lowercase() }
            .sortedByDescending { it.createdAt }
            .take(MAX_TAUGHT_RULES)
        val mergedCorr = (incoming.corrections + cur.corrections)
            .distinctBy { it.note.trim().lowercase() }
            .sortedByDescending { it.createdAt }
            .take(MAX_CORRECTIONS)
        val mergedMacros = (incoming.macros + cur.macros)
            .distinctBy { it.name.trim().lowercase() }
            .take(MAX_MACROS)
        val mergedStyle = (incoming.styleNotes + cur.styleNotes)
            .distinctBy { it.trim().lowercase() }
            .take(MAX_STYLE_NOTES)
        val mergedTopics = cur.topicScores.toMutableMap().apply {
            incoming.topicScores.forEach { (k, v) -> put(k, maxOf(getOrDefault(k, 0), v)) }
        }
        val mergedTools = cur.toolCounts.toMutableMap().apply {
            incoming.toolCounts.forEach { (k, v) -> put(k, maxOf(getOrDefault(k, 0), v)) }
        }
        saveState(
            cur.copy(
                totalTurnsLearned = maxOf(cur.totalTurnsLearned, incoming.totalTurnsLearned),
                totalPositiveFeedback = maxOf(cur.totalPositiveFeedback, incoming.totalPositiveFeedback),
                totalCorrections = maxOf(cur.totalCorrections, incoming.totalCorrections),
                reflectionPasses = maxOf(cur.reflectionPasses, incoming.reflectionPasses),
                devanagariHits = maxOf(cur.devanagariHits, incoming.devanagariHits),
                hinglishHits = maxOf(cur.hinglishHits, incoming.hinglishHits),
                englishHits = maxOf(cur.englishHits, incoming.englishHits),
                shortMsgHits = maxOf(cur.shortMsgHits, incoming.shortMsgHits),
                detailedMsgHits = maxOf(cur.detailedMsgHits, incoming.detailedMsgHits),
                topicScores = mergedTopics,
                toolCounts = mergedTools,
                styleNotes = mergedStyle,
                taughtRules = mergedRules,
                corrections = mergedCorr,
                macros = mergedMacros
            )
        )
        return mergedRules.size + mergedCorr.size + mergedMacros.size
    }

    @Synchronized
    fun clearAll() {
        saveState(LearningState())
    }

    private fun parseInlineTeaching(raw: String): Pair<String, String>? {
        val text = raw.trim()
        val patterns = listOf(
            Regex("""(?:jab\s+main|when\s+i\s+say)\s+(.+?)\s+(?:bolun|bolu|kahu|kahun|say)?\s*(?:to|then|tab)\s+(.+)""", RegexOption.IGNORE_CASE),
            Regex("""(?:seekh\s+lo|learn\s+this|yaad\s+rakhna)[:\s-]+(.+?)\s*(?:->|=>|=|means|matlab)\s*(.+)""", RegexOption.IGNORE_CASE),
            Regex("""(?:मेरे\s+लिए\s+सीखो|याद\s+रखना|जब\s+मैं)\s+(.+?)\s+(?:बोलूं|कहूं|तो)\s+(.+)""")
        )
        for (p in patterns) {
            val m = p.find(text) ?: continue
            val trig = m.groupValues.getOrNull(1)?.trim(' ', '"', '\'', ':', ',').orEmpty()
            val resp = m.groupValues.getOrNull(2)?.trim(' ', '"', '\'', '.').orEmpty()
            if (trig.length in 2..120 && resp.length >= 2) {
                return trig to resp
            }
        }
        return null
    }

    private fun wordBoundaryContains(haystack: String, needle: String): Boolean {
        return Regex("""(?<![a-z0-9])${Regex.escape(needle)}(?![a-z0-9])""").containsMatchIn(haystack)
    }

    private fun tokenize(text: String): Set<String> =
        text.lowercase()
            .split(Regex("""[^a-z0-9\u0900-\u097F]+"""))
            .filter { it.length >= 3 }
            .toSet()

    private fun tokenOverlapScore(a: String, b: String): Float {
        val ta = tokenize(a)
        val tb = tokenize(b)
        if (ta.isEmpty() || tb.isEmpty()) return 0f
        return ta.intersect(tb).size.toFloat() / tb.size.toFloat()
    }

    private fun currentTimeBucket(): String = when (Calendar.getInstance().get(Calendar.HOUR_OF_DAY)) {
        in 5..11 -> "Morning"
        in 12..16 -> "Afternoon"
        in 17..21 -> "Evening"
        else -> "Night"
    }

    companion object {
        private const val MAX_TAUGHT_RULES = 120
        private const val MAX_CORRECTIONS = 80
        private const val MAX_MACROS = 40
        private const val MAX_STYLE_NOTES = 40
        private const val REFLECT_EVERY_TURNS = 10
        private const val XP_PER_LEVEL = 120

        private val HINGLISH_MARKERS = listOf(
            "hai", "nahi", "kya", "kaise", "bhai", "yaar", "karo", "kar", "mujhe", "mera",
            "meri", "tum", "tera", "teri", "batao", "bata", "kholo", "khol", "chal", "accha",
            "haan", "theek", "matlab", "wala", "wali", "isme", "usme", "seekh", "yaad"
        )
        private val TRACKED_SLANG = listOf(
            "bhai", "yaar", "bro", "boss", "guru", "buddy", "jaan", "dost", "arrey", "abe", "mast", "op", "sahi"
        )
        private val TOPIC_KEYWORDS = mapOf(
            "Termux/Linux" to listOf("termux", "pkg", "pip", "bash", "linux", "ssh", "git", "python", "nmap", "shell"),
            "Coding" to listOf("code", "kotlin", "html", "css", "js", "script", "bug", "apk", "github", "api"),
            "Free Fire/Gaming" to listOf("free fire", "ff", "gloo", "headshot", "cs mode", "rush", "sniper", "game", "coach"),
            "Trading" to listOf("trade", "stock", "buy", "stop loss", "target", "profit", "capital", "market"),
            "Wallpaper/UI" to listOf("wallpaper", "anime", "theme", "dark", "orb", "voice", "icon"),
            "Social/Calls" to listOf("whatsapp", "insta", "instagram", "call", "message", "reply", "youtube"),
            "AI/Learning" to listOf("gemini", "qwen", "image", "photo", "memory", "learn", "seekh", "note")
        )
        private val CORRECTION_PATTERNS = listOf(
            "nahi aise nahi", "aise mat bol", "ye mat bol", "galat jawab", "galat hai",
            "chhota jawab", "short mein bata", "seedha jawab", "stop saying", "don't say",
            "wrong answer", "not like that", "mat karo", "dobara mat"
        )
        private val PRAISE_PATTERNS = listOf(
            "mast hai", "bahut badhiya", "shabash", "awesome", "perfect", "great job",
            "good job", "love it", "kamaal", "ek number", "zabardast", "sahi hai"
        )

        @Volatile
        private var instance: AdaptiveLearningStore? = null

        fun get(context: Context): AdaptiveLearningStore {
            return instance ?: synchronized(this) {
                instance ?: AdaptiveLearningStore(context.applicationContext).also { instance = it }
            }
        }
    }
}
