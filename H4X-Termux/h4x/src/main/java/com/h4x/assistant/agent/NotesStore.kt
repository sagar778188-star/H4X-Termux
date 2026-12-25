package com.h4x.assistant.agent

import android.content.Context
import com.google.gson.Gson
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.util.UUID

data class Note(
    val id: String,
    val title: String,
    val content: String,
    val source: String,
    val createdAt: Long
)

/**
 * Tiny JSON-file notes store inside the app's private storage.
 * Used by the voice tool `save_note` and the Agent window's "save note" button.
 */
class NotesStore private constructor(context: Context) {

    private val appContext = context.applicationContext
    private val gson = Gson()
    private val file: File get() = File(appContext.filesDir, "h4x_notes.json")

    private val _notes = MutableStateFlow(load())
    val notes: StateFlow<List<Note>> = _notes.asStateFlow()

    @Synchronized
    private fun load(): List<Note> = runCatching {
        if (!file.exists()) emptyList()
        else gson.fromJson(file.readText(), Array<Note>::class.java)?.toList().orEmpty()
    }.getOrDefault(emptyList())

    @Synchronized
    private fun persist(list: List<Note>) {
        runCatching {
            val tmp = File(appContext.filesDir, "h4x_notes.json.tmp")
            tmp.writeText(gson.toJson(list))
            if (!tmp.renameTo(file)) {
                file.writeText(gson.toJson(list))
                tmp.delete()
            }
        }
    }

    @Synchronized
    fun add(title: String, content: String, source: String): Note {
        val cleanTitle = title.trim().ifBlank { content.trim().lineSequence().firstOrNull().orEmpty().take(40) }
            .ifBlank { "note" }
        val note = Note(
            id = UUID.randomUUID().toString(),
            title = cleanTitle,
            content = content,
            source = source,
            createdAt = System.currentTimeMillis()
        )
        val next = listOf(note) + _notes.value
        persist(next)
        _notes.value = next
        return note
    }

    @Synchronized
    fun delete(id: String) {
        val next = _notes.value.filterNot { it.id == id }
        persist(next)
        _notes.value = next
    }

    @Synchronized
    fun mergeNotes(incoming: List<Note>): Int {
        val merged = (incoming + _notes.value)
            .distinctBy { it.id.ifBlank { "${it.title}|${it.createdAt}" } }
            .sortedByDescending { it.createdAt }
        persist(merged)
        _notes.value = merged
        return merged.size
    }

    companion object {
        @Volatile
        private var instance: NotesStore? = null

        fun get(context: Context): NotesStore {
            return instance ?: synchronized(this) {
                instance ?: NotesStore(context.applicationContext).also { instance = it }
            }
        }
    }
}
