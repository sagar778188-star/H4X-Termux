package com.h4x.assistant.data

import android.content.Context
import com.google.gson.Gson
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

/**
 * Persistent long-term memory + rolling recent conversation turns across voice sessions.
 * Keeps important user facts, friend names, ongoing projects, and the last ~24 turns so
 * H4X never forgets after 10-12 messages or across reconnects/restarts.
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

    private val appContext = context.applicationContext
    private val gson = Gson()
    private val factsFile: File get() = File(appContext.filesDir, "h4x_memory_facts.json")
    private val turnsFile: File get() = File(appContext.filesDir, "h4x_memory_turns.json")
    private val uiChatFile: File get() = File(appContext.filesDir, "h4x_ui_chat.json")

    data class PersistedChatItem(
        val id: Long,
        val role: String,
        val text: String
    )

    private val _facts = MutableStateFlow(loadFacts())
    val facts: StateFlow<List<MemoryFact>> = _facts.asStateFlow()

    private val _turns = MutableStateFlow(loadTurns())
    val turns: StateFlow<List<RecentTurn>> = _turns.asStateFlow()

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
    private fun persistFacts(list: List<MemoryFact>) {
        runCatching {
            val tmp = File(appContext.filesDir, "h4x_memory_facts.json.tmp")
            tmp.writeText(gson.toJson(list))
            if (!tmp.renameTo(factsFile)) {
                factsFile.writeText(gson.toJson(list))
                tmp.delete()
            }
        }
    }

    @Synchronized
    private fun persistTurns(list: List<RecentTurn>) {
        runCatching {
            val tmp = File(appContext.filesDir, "h4x_memory_turns.json.tmp")
            tmp.writeText(gson.toJson(list))
            if (!tmp.renameTo(turnsFile)) {
                turnsFile.writeText(gson.toJson(list))
                tmp.delete()
            }
        }
    }

    @Synchronized
    fun rememberFact(fact: String, category: String = "general"): MemoryFact? {
        val clean = fact.trim().replace(Regex("\\s+"), " ").take(280)
        if (clean.isBlank()) return null
        val cat = category.trim().ifBlank { "general" }.lowercase()

        // Deduplicate near-identical facts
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
        _facts.value = emptyList()
        _turns.value = emptyList()
    }

    @Synchronized
    fun recordTurn(role: String, rawText: String) {
        val clean = rawText.trim().replace(Regex("\\s+"), " ").take(320)
        if (clean.length < 2) return
        val current = _turns.value
        val last = current.lastOrNull()
        val next = if (last != null && last.role == role && (System.currentTimeMillis() - last.atMs) < 1200L) {
            current.dropLast(1) + last.copy(text = (last.text + " " + clean).take(360), atMs = System.currentTimeMillis())
        } else {
            (current + RecentTurn(role = role, text = clean, atMs = System.currentTimeMillis())).takeLast(MAX_TURNS)
        }
        persistTurns(next)
        _turns.value = next
    }

    fun recall(query: String): String {
        val q = query.trim().lowercase()
        val matchedFacts = if (q.isBlank()) {
            _facts.value.take(12)
        } else {
            _facts.value.filter {
                it.fact.lowercase().contains(q) || it.category.lowercase().contains(q)
            }.ifEmpty { _facts.value.take(8) }
        }
        val matchedTurns = if (q.isBlank()) {
            _turns.value.takeLast(8)
        } else {
            _turns.value.filter { it.text.lowercase().contains(q) }.ifEmpty { _turns.value.takeLast(6) }
        }
        return buildString {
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
        runCatching {
            val trimmed = items.takeLast(80)
            val tmp = File(appContext.filesDir, "h4x_ui_chat.json.tmp")
            tmp.writeText(gson.toJson(trimmed))
            if (!tmp.renameTo(uiChatFile)) {
                uiChatFile.writeText(gson.toJson(trimmed))
                tmp.delete()
            }
        }
    }

    fun buildPromptMemoryBlock(): String {
        val f = _facts.value.take(25)
        val t = _turns.value.takeLast(28)
        if (f.isEmpty() && t.isEmpty()) return ""
        val fmt = SimpleDateFormat("dd MMM HH:mm", Locale.US)
        return buildString {
            if (f.isNotEmpty()) {
                appendLine("SAVED LONG-TERM FACTS ABOUT {{USER_NAME}}:")
                f.forEach { appendLine("- (${it.category}) ${it.fact}") }
            }
            if (t.isNotEmpty()) {
                appendLine("PREVIOUS CONVERSATION HISTORY (remember past sessions & details):")
                t.forEach {
                    appendLine("- [${fmt.format(Date(it.atMs))}] ${it.role}: ${it.text}")
                }
            }
        }.trim()
    }

    companion object {
        private const val MAX_FACTS = 100
        private const val MAX_TURNS = 120

        @Volatile
        private var instance: ConversationMemoryStore? = null

        fun get(context: Context): ConversationMemoryStore {
            return instance ?: synchronized(this) {
                instance ?: ConversationMemoryStore(context.applicationContext).also { instance = it }
            }
        }
    }
}
