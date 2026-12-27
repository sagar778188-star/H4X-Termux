package com.h4x.assistant.data

import android.content.Context
import android.os.Environment
import java.io.File

/**
 * Dynamic user-editable markdown/text skill loader (2x budget in v0.157.0).
 * Reads and writes custom skills without rebuilding the APK.
 */
object SkillsLoader {

    private const val MAX_TOTAL_CHARS = 4000
    private const val MAX_PER_FILE_CHARS = 1400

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

    fun readSkill(context: Context, name: String): String {
        val clean = name.trim().lowercase()
        val file = listSkillFiles(context).firstOrNull {
            it.nameWithoutExtension.lowercase() == clean || it.name.lowercase() == clean
        } ?: return ""
        return runCatching { file.readText().trim() }.getOrDefault("")
    }

    fun saveSkill(context: Context, rawName: String, content: String): Result<File> {
        val safeName = rawName.trim()
            .lowercase()
            .replace(Regex("[^a-z0-9_-]+"), "_")
            .trim('_')
            .take(40)
            .ifBlank { "skill_${System.currentTimeMillis()}" }
        val cleanBody = content.trim()
        if (cleanBody.isEmpty()) {
            return Result.failure(IllegalArgumentException("Skill content cannot be empty."))
        }
        val fileName = if (safeName.endsWith(".md")) safeName else "$safeName.md"

        // Try external JK/skills first, then fallback app-private skills dir
        val targets = listOf(
            File(primarySkillsDir(), fileName),
            File(fallbackSkillsDir(context.applicationContext), fileName)
        )
        for (target in targets) {
            val wrote = runCatching {
                target.parentFile?.mkdirs()
                target.writeText(cleanBody)
                target.exists() && target.length() > 0L
            }.getOrDefault(false)
            if (wrote) return Result.success(target)
        }
        return Result.failure(IllegalStateException("Could not write skill file."))
    }

    fun deleteSkill(context: Context, name: String): Boolean {
        val clean = name.trim().lowercase()
        var deleted = false
        for (file in listSkillFiles(context)) {
            if (file.nameWithoutExtension.lowercase() == clean || file.name.lowercase() == clean) {
                if (runCatching { file.delete() }.getOrDefault(false)) deleted = true
            }
        }
        return deleted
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
