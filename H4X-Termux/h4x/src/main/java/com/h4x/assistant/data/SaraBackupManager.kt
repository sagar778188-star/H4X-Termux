package com.h4x.assistant.data

import android.content.Context
import android.os.Environment
import com.google.gson.GsonBuilder
import com.h4x.assistant.agent.Note
import com.h4x.assistant.agent.NotesStore
import java.io.File

/**
 * 1-Tap local Backup & Restore for Sara's memory, rolling summary, UI chat history, and notes.
 * Intentionally excludes API keys, OAuth tokens, and passwords for security.
 */
object SaraBackupManager {

    data class BackupPayload(
        val format: String = "sara-backup-v1",
        val exportedAtMs: Long = System.currentTimeMillis(),
        val facts: List<ConversationMemoryStore.MemoryFact> = emptyList(),
        val turns: List<ConversationMemoryStore.RecentTurn> = emptyList(),
        val rollingSummary: String = "",
        val uiChat: List<ConversationMemoryStore.PersistedChatItem> = emptyList(),
        val notes: List<Note> = emptyList()
    )

    data class BackupResult(
        val ok: Boolean,
        val message: String,
        val filePath: String = ""
    )

    private val gson = GsonBuilder().setPrettyPrinting().create()

    fun primaryBackupFile(): File =
        File(Environment.getExternalStorageDirectory(), "JK/sara_backup.json")

    fun fallbackBackupFile(context: Context): File =
        File(context.getExternalFilesDir("backup") ?: context.filesDir, "sara_backup.json")

    fun exportBackup(context: Context): BackupResult {
        val app = context.applicationContext
        val mem = ConversationMemoryStore.get(app)
        val notesStore = NotesStore.get(app)
        val payload = BackupPayload(
            exportedAtMs = System.currentTimeMillis(),
            facts = mem.facts.value,
            turns = mem.turns.value,
            rollingSummary = mem.getRollingSummary(),
            uiChat = mem.loadUiChat(),
            notes = notesStore.notes.value
        )
        val json = gson.toJson(payload)

        val primary = primaryBackupFile()
        val primaryOk = runCatching {
            primary.parentFile?.mkdirs()
            val tmp = File(primary.parentFile, "${primary.name}.tmp")
            tmp.writeText(json)
            if (!tmp.renameTo(primary)) {
                primary.writeText(json)
                tmp.delete()
            }
            primary.exists() && primary.length() > 0L
        }.getOrDefault(false)

        if (primaryOk) {
            return BackupResult(
                ok = true,
                message = "Saved ${payload.facts.size} facts, ${payload.turns.size} turns, ${payload.notes.size} notes -> /sdcard/JK/sara_backup.json",
                filePath = primary.absolutePath
            )
        }

        val fallback = fallbackBackupFile(app)
        return runCatching {
            fallback.parentFile?.mkdirs()
            fallback.writeText(json)
            BackupResult(
                ok = true,
                message = "Saved (app storage) ${payload.facts.size} facts, ${payload.turns.size} turns, ${payload.notes.size} notes -> ${fallback.name}",
                filePath = fallback.absolutePath
            )
        }.getOrElse { e ->
            BackupResult(false, "Backup failed: ${(e.message ?: "storage error").take(60)}")
        }
    }

    fun restoreBackup(context: Context): BackupResult {
        val app = context.applicationContext
        val primary = primaryBackupFile()
        val fallback = fallbackBackupFile(app)
        val source = listOf(primary, fallback).firstOrNull { it.exists() && it.canRead() && it.length() > 0L }
            ?: return BackupResult(false, "No backup found at /sdcard/JK/sara_backup.json")

        return runCatching {
            val payload = gson.fromJson(source.readText(), BackupPayload::class.java)
                ?: return BackupResult(false, "Invalid backup file")
            val mem = ConversationMemoryStore.get(app)
            val notesStore = NotesStore.get(app)
            val restoredFacts = mem.importSnapshot(
                facts = payload.facts,
                turns = payload.turns,
                summary = payload.rollingSummary,
                uiChat = payload.uiChat
            )
            val restoredNotes = notesStore.mergeNotes(payload.notes)
            BackupResult(
                ok = true,
                message = "Restored $restoredFacts facts, ${payload.turns.size} turns, $restoredNotes notes",
                filePath = source.absolutePath
            )
        }.getOrElse { e ->
            BackupResult(false, "Restore failed: ${(e.message ?: "parse error").take(60)}")
        }
    }
}
