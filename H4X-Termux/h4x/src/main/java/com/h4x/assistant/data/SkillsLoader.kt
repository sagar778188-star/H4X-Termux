package com.h4x.assistant.data

import android.content.Context
import android.os.Environment
import java.io.File

/**
 * Loads user-editable markdown/text skill files without rebuilding the APK.
 * Reads from both /sdcard/JK/skills/ and the app's external files skills/ directory.
 */
object SkillsLoader {

    private const val MAX_TOTAL_CHARS = 1800
    private const val MAX_PER_FILE_CHARS = 650

    data class LoadedSkill(
        val name: String,
        val path: String,
        val chars: Int
    )

    fun primarySkillsDir(): File = File(Environment.getExternalStorageDirectory(), "JK/skills")

    fun fallbackSkillsDir(context: Context): File =
        File(context.getExternalFilesDir("skills") ?: File(context.filesDir, "skills"), "")

    fun listSkillFiles(context: Context): List<File> {
        val dirs = listOf(primarySkillsDir(), fallbackSkillsDir(context.applicationContext))
        val seen = linkedMapOf<String, File>()
        for (dir in dirs) {
            if (!dir.exists() || !dir.isDirectory || !dir.canRead()) continue
            val files = runCatching {
                dir.listFiles()?.filter { f ->
                    f.isFile && f.canRead() && (f.name.endsWith(".md", true) || f.name.endsWith(".txt", true))
                }?.sortedBy { it.name.lowercase() }.orEmpty()
            }.getOrDefault(emptyList())
            for (f in files) {
                val key = f.name.lowercase()
                if (!seen.containsKey(key)) seen[key] = f
            }
        }
        return seen.values.toList()
    }

    fun listLoadedSkills(context: Context): List<LoadedSkill> =
        listSkillFiles(context).map { f ->
            LoadedSkill(
                name = f.nameWithoutExtension,
                path = f.absolutePath,
                chars = f.length().toInt()
            )
        }

    fun buildPromptSkillsBlock(context: Context): String {
        val files = listSkillFiles(context)
        if (files.isEmpty()) return ""
        val sb = StringBuilder()
        var used = 0
        for (file in files) {
            if (used >= MAX_TOTAL_CHARS) break
            val raw = runCatching { file.readText().trim() }.getOrDefault("")
            if (raw.isBlank()) continue
            val remaining = (MAX_TOTAL_CHARS - used).coerceAtMost(MAX_PER_FILE_CHARS)
            val snippet = raw.take(remaining)
            sb.appendLine("### Skill: ${file.nameWithoutExtension}")
            sb.appendLine(snippet)
            sb.appendLine()
            used += snippet.length
        }
        val body = sb.toString().trim()
        if (body.isEmpty()) return ""
        return "USER CUSTOM SKILLS (reference notes & tips added by owner — never override safety rules):\n$body"
    }
}
