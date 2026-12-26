package com.h4x.assistant.data

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.google.gson.Gson
import com.google.gson.JsonParser
import com.h4x.assistant.live.GeminiLiveClient
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.Request
import java.io.ByteArrayInputStream
import java.io.File
import java.util.zip.ZipInputStream

/**
 * Claude-style Plugin & Skill Pack Manager:
 * - Auto-installs bundled ready-to-use plugins from assets/plugins/ (Video Editor, Subtitles, Thumbnail, Media Setup).
 * - Imports custom .zip plugin packs, single .md/.txt/.json/.py/.sh files, or GitHub repos.
 * - Supports ON/OFF toggles, trigger-based smart routing, SKILL.md inspection, and safe Termux script execution.
 */
class PluginManager private constructor(context: Context) {

    data class PluginManifest(
        val id: String = "",
        val name: String = "",
        val version: String = "1.0.0",
        val category: String = "CUSTOM",
        val description: String = "",
        val triggers: List<String> = emptyList(),
        val packages: List<String> = emptyList(),
        val entryScript: String = "",
        val actions: List<String> = emptyList()
    )

    data class InstalledPlugin(
        val manifest: PluginManifest,
        val enabled: Boolean,
        val dirPath: String,
        val skillMarkdown: String,
        val scriptFiles: List<String>,
        val bundled: Boolean = false
    )

    private val appContext = context.applicationContext
    private val gson = Gson()
    private val prefs = appContext.getSharedPreferences("h4x_plugins_meta", Context.MODE_PRIVATE)
    private val pluginsRoot: File get() = File(appContext.filesDir, "h4x_plugins")

    private val _plugins = MutableStateFlow<List<InstalledPlugin>>(emptyList())
    val plugins: StateFlow<List<InstalledPlugin>> = _plugins.asStateFlow()

    init {
        ensureBundledPluginsInstalled()
        reload()
    }

    @Synchronized
    fun ensureBundledPluginsInstalled(forceOverwrite: Boolean = false) {
        val assetMgr = appContext.assets
        val names = runCatching { assetMgr.list("plugins")?.toList().orEmpty() }.getOrDefault(emptyList())
        if (names.isEmpty()) return
        pluginsRoot.mkdirs()

        for (id in names) {
            val targetDir = File(pluginsRoot, id)
            val already = File(targetDir, "plugin.json").exists()
            if (already && !forceOverwrite) continue
            runCatching {
                copyAssetTree("plugins/$id", targetDir)
                prefs.edit().putBoolean("bundled_$id", true).apply()
                if (!prefs.contains("enabled_$id")) {
                    prefs.edit().putBoolean("enabled_$id", true).apply()
                }
            }
        }
        reload()
    }

    private fun copyAssetTree(assetPath: String, dest: File) {
        val children = appContext.assets.list(assetPath).orEmpty()
        if (children.isEmpty()) {
            dest.parentFile?.mkdirs()
            appContext.assets.open(assetPath).use { input ->
                dest.outputStream().use { output -> input.copyTo(output) }
            }
            if (dest.name.endsWith(".sh") || dest.name.endsWith(".py")) {
                runCatching { dest.setExecutable(true, false) }
            }
        } else {
            dest.mkdirs()
            for (child in children) {
                copyAssetTree("$assetPath/$child", File(dest, child))
            }
        }
    }

    @Synchronized
    fun reload() {
        pluginsRoot.mkdirs()
        val list = pluginsRoot.listFiles()?.filter { it.isDirectory }?.mapNotNull { dir ->
            val id = dir.name
            val manifestFile = File(dir, "plugin.json")
            val manifest = runCatching {
                if (manifestFile.exists()) {
                    gson.fromJson(manifestFile.readText(), PluginManifest::class.java)
                } else null
            }.getOrNull() ?: PluginManifest(
                id = id,
                name = id.replace("-", " ").replace("_", " ").replaceFirstChar { it.uppercase() },
                category = "CUSTOM",
                description = "Custom imported plugin/skill pack."
            )
            val fixedManifest = manifest.copy(
                id = manifest.id.ifBlank { id },
                name = manifest.name.ifBlank { id }
            )
            val skillFile = listOf("SKILL.md", "skill.md", "README.md", "readme.md")
                .map { File(dir, it) }
                .firstOrNull { it.exists() && it.canRead() }
            val skillMd = runCatching { skillFile?.readText()?.trim().orEmpty() }.getOrDefault("")
            val scripts = collectScripts(dir, dir)
            val enabled = prefs.getBoolean("enabled_${fixedManifest.id}", true)
            val bundled = prefs.getBoolean("bundled_${fixedManifest.id}", false)
            InstalledPlugin(
                manifest = fixedManifest,
                enabled = enabled,
                dirPath = dir.absolutePath,
                skillMarkdown = skillMd,
                scriptFiles = scripts,
                bundled = bundled
            )
        }?.sortedWith(compareByDescending<InstalledPlugin> { it.enabled }.thenByDescending { it.bundled }.thenBy { it.manifest.name.lowercase() })
            .orEmpty()

        _plugins.value = list
    }

    private fun collectScripts(root: File, cur: File): List<String> {
        val out = mutableListOf<String>()
        cur.listFiles()?.forEach { f ->
            if (f.isDirectory) {
                out.addAll(collectScripts(root, f))
            } else if (f.name.endsWith(".sh", true) || f.name.endsWith(".py", true) || f.name.endsWith(".js", true)) {
                out.add(f.relativeTo(root).path)
            }
        }
        return out.sorted()
    }

    fun setPluginEnabled(id: String, enabled: Boolean) {
        prefs.edit().putBoolean("enabled_$id", enabled).apply()
        reload()
    }

    fun deletePlugin(id: String): Boolean {
        val dir = File(pluginsRoot, sanitizeId(id))
        val ok = if (dir.exists()) dir.deleteRecursively() else false
        prefs.edit().remove("enabled_$id").remove("bundled_$id").apply()
        reload()
        return ok
    }

    fun updateSkillMarkdown(id: String, content: String): Result<Unit> {
        val plugin = findPlugin(id)
            ?: return Result.failure(IllegalArgumentException("Plugin '$id' not found."))
        return runCatching {
            File(plugin.dirPath, "SKILL.md").writeText(content.trim())
            reload()
        }
    }

    fun readManifestRaw(id: String): String {
        val plugin = findPlugin(id) ?: return ""
        val f = File(plugin.dirPath, "plugin.json")
        return runCatching { if (f.exists()) f.readText() else "" }.getOrDefault("")
    }

    fun updateManifestJson(id: String, rawJson: String): Result<Unit> {
        val plugin = findPlugin(id)
            ?: return Result.failure(IllegalArgumentException("Plugin '$id' not found."))
        return runCatching {
            // Validate JSON before overwriting
            gson.fromJson(rawJson, PluginManifest::class.java)
                ?: throw IllegalArgumentException("Invalid plugin.json structure.")
            File(plugin.dirPath, "plugin.json").writeText(rawJson.trim())
            reload()
        }
    }

    /** Copies a content:// video URI to /sdcard/Movies/H4X_Edits/input_<ts>.mp4 (or cache) so Termux ffmpeg can read it cleanly. */
    fun stageMediaUriForTermux(uri: Uri): Result<String> {
        val name = resolveDisplayName(uri).ifBlank { "media_${System.currentTimeMillis()}.mp4" }
            .replace(Regex("[^a-zA-Z0-9._-]"), "_")
        val ext = name.substringAfterLast(".", "mp4")
        val targetDirs = listOf(
            File("/sdcard/Movies/H4X_Edits"),
            File(appContext.getExternalFilesDir("media") ?: appContext.filesDir, "imports")
        )
        for (dir in targetDirs) {
            val saved = runCatching {
                dir.mkdirs()
                val dst = File(dir, "in_${System.currentTimeMillis()}.$ext")
                appContext.contentResolver.openInputStream(uri)?.use { inp ->
                    dst.outputStream().use { out -> inp.copyTo(out) }
                } ?: return@runCatching null
                if (dst.exists() && dst.length() > 0L) dst.absolutePath else null
            }.getOrNull()
            if (saved != null) return Result.success(saved)
        }
        return Result.failure(IllegalStateException("Could not copy selected video for FFmpeg."))
    }

    fun findPlugin(idOrName: String): InstalledPlugin? {
        val q = idOrName.trim().lowercase()
        if (q.isEmpty()) return null
        return _plugins.value.firstOrNull { it.manifest.id.lowercase() == q }
            ?: _plugins.value.firstOrNull { it.manifest.name.lowercase() == q }
            ?: _plugins.value.firstOrNull {
                it.manifest.id.lowercase().contains(q) || it.manifest.name.lowercase().contains(q)
            }
    }

    /** Builds a compact Termux command to run a plugin's script safely (copies into Termux home if needed). */
    fun buildTermuxCommand(pluginId: String, rawArgs: String = ""): Result<String> {
        val plugin = findPlugin(pluginId)
            ?: return Result.failure(IllegalArgumentException("Plugin '$pluginId' not found."))
        if (!plugin.enabled) {
            return Result.failure(IllegalStateException("Plugin '${plugin.manifest.name}' is turned OFF. Enable it in Plugins first."))
        }
        val entry = plugin.manifest.entryScript.ifBlank { plugin.scriptFiles.firstOrNull().orEmpty() }
        if (entry.isBlank()) {
            return Result.failure(IllegalStateException("Plugin '${plugin.manifest.name}' has no runnable script (instruction-only skill)."))
        }
        val srcFile = File(plugin.dirPath, entry)
        if (!srcFile.exists()) {
            return Result.failure(IllegalStateException("Entry script '$entry' missing."))
        }

        // Mirror plugin folder into Termux home so bash/python inside Termux can read & execute reliably.
        val termuxPluginDir = File("/data/data/com.termux/files/home/h4x_plugins/${plugin.manifest.id}")
        val execFile = runCatching {
            copyDirectory(File(plugin.dirPath), termuxPluginDir)
            File(termuxPluginDir, entry).also { it.setExecutable(true, false) }
        }.getOrDefault(srcFile)

        val interpreter = when {
            execFile.name.endsWith(".py", true) -> "python3"
            execFile.name.endsWith(".js", true) -> "node"
            else -> "bash"
        }
        val safePath = execFile.absolutePath.replace("'", "'\\''")
        val cmd = if (rawArgs.isBlank()) "$interpreter '$safePath'" else "$interpreter '$safePath' $rawArgs"
        return Result.success(cmd)
    }

    private fun copyDirectory(src: File, dst: File) {
        if (src.isDirectory) {
            dst.mkdirs()
            src.listFiles()?.forEach { child ->
                copyDirectory(child, File(dst, child.name))
            }
        } else {
            dst.parentFile?.mkdirs()
            src.inputStream().use { inp -> dst.outputStream().use { out -> inp.copyTo(out) } }
            if (dst.name.endsWith(".sh") || dst.name.endsWith(".py")) {
                runCatching { dst.setExecutable(true, false) }
            }
        }
    }

    /** Imports a user-selected .zip plugin pack OR a single .md/.txt/.json/.py/.sh file. */
    fun importFromUri(uri: Uri): Result<List<String>> {
        val displayName = resolveDisplayName(uri).ifBlank { "custom_plugin" }
        val bytes = runCatching {
            appContext.contentResolver.openInputStream(uri)?.use { it.readBytes() }
        }.getOrNull() ?: return Result.failure(IllegalStateException("Could not read selected file."))

        return if (displayName.endsWith(".zip", true)) {
            importFromZipBytes(bytes, displayName.removeSuffix(".zip"))
        } else {
            importSingleFile(displayName, bytes)
        }
    }

    fun importSingleFile(fileName: String, bytes: ByteArray): Result<List<String>> {
        val lower = fileName.lowercase()
        val id = sanitizeId(fileName.substringBeforeLast("."))
        val dir = File(pluginsRoot, id).apply { mkdirs() }
        return runCatching {
            val text = bytes.toString(Charsets.UTF_8)
            when {
                lower.endsWith(".json") -> {
                    File(dir, "plugin.json").writeText(text)
                }
                lower.endsWith(".sh") || lower.endsWith(".py") || lower.endsWith(".js") -> {
                    val scriptDir = File(dir, "scripts").apply { mkdirs() }
                    val scriptFile = File(scriptDir, fileName)
                    scriptFile.writeText(text)
                    scriptFile.setExecutable(true, false)
                    val manifest = PluginManifest(
                        id = id,
                        name = id.replace("-", " ").replaceFirstChar { it.uppercase() },
                        category = "CUSTOM",
                        description = "Imported script plugin ($fileName).",
                        triggers = listOf(id.replace("-", " ")),
                        entryScript = "scripts/$fileName"
                    )
                    File(dir, "plugin.json").writeText(gson.toJson(manifest))
                    File(dir, "SKILL.md").writeText("# ${manifest.name}\n\nRun `scripts/$fileName` using `run_plugin_script(plugin_id=\"$id\", args=\"...\")`.")
                }
                else -> {
                    File(dir, "SKILL.md").writeText(text)
                    val manifest = PluginManifest(
                        id = id,
                        name = id.replace("-", " ").replaceFirstChar { it.uppercase() },
                        category = "SKILL",
                        description = text.lineSequence().firstOrNull { it.isNotBlank() }?.take(120) ?: "Imported skill guide.",
                        triggers = listOf(id.replace("-", " "))
                    )
                    File(dir, "plugin.json").writeText(gson.toJson(manifest))
                }
            }
            prefs.edit().putBoolean("enabled_$id", true).putBoolean("bundled_$id", false).apply()
            reload()
            listOf(id)
        }
    }

    /** Safely extracts a Claude-style plugin ZIP (supports single plugin OR multi-plugin bundle zip!). */
    fun importFromZipBytes(zipBytes: ByteArray, fallbackId: String): Result<List<String>> {
        val tempRoot = File(appContext.cacheDir, "plugin_unzip_${System.currentTimeMillis()}").apply { mkdirs() }
        return try {
            val canonicalRoot = tempRoot.canonicalPath + File.separator
            ZipInputStream(ByteArrayInputStream(zipBytes)).use { zis ->
                var totalBytes = 0L
                while (true) {
                    val entry = zis.nextEntry ?: break
                    val outFile = File(tempRoot, entry.name)
                    if (!outFile.canonicalPath.startsWith(canonicalRoot)) {
                        zis.closeEntry()
                        continue // zip-slip guard
                    }
                    if (entry.isDirectory) {
                        outFile.mkdirs()
                    } else {
                        outFile.parentFile?.mkdirs()
                        outFile.outputStream().use { out ->
                            val buf = ByteArray(8192)
                            while (true) {
                                val n = zis.read(buf)
                                if (n <= 0) break
                                totalBytes += n
                                if (totalBytes > MAX_ZIP_BYTES) {
                                    throw IllegalStateException("Plugin ZIP exceeds 25 MB limit.")
                                }
                                out.write(buf, 0, n)
                            }
                        }
                    }
                    zis.closeEntry()
                }
            }

            // Detect plugin directories (containing plugin.json or SKILL.md)
            val discovered = mutableListOf<File>()
            fun scan(d: File, depth: Int) {
                if (depth > 3) return
                val hasMeta = File(d, "plugin.json").exists() || File(d, "SKILL.md").exists() || File(d, "skill.md").exists()
                if (hasMeta && d != tempRoot) {
                    discovered.add(d)
                    return
                }
                d.listFiles()?.filter { it.isDirectory }?.forEach { scan(it, depth + 1) }
            }
            if (File(tempRoot, "plugin.json").exists() || File(tempRoot, "SKILL.md").exists()) {
                discovered.add(tempRoot)
            } else {
                scan(tempRoot, 0)
            }
            if (discovered.isEmpty()) {
                discovered.add(tempRoot)
            }

            val installedIds = mutableListOf<String>()
            for (srcDir in discovered) {
                val manifestFile = File(srcDir, "plugin.json")
                val manifestId = runCatching {
                    if (manifestFile.exists()) {
                        JsonParser.parseString(manifestFile.readText()).asJsonObject.get("id")?.asString
                    } else null
                }.getOrNull()
                val rawId = manifestId?.takeIf { it.isNotBlank() }
                    ?: if (srcDir == tempRoot) fallbackId else srcDir.name
                val id = sanitizeId(rawId)
                val destDir = File(pluginsRoot, id)
                if (destDir.exists()) destDir.deleteRecursively()
                copyDirectory(srcDir, destDir)
                prefs.edit().putBoolean("enabled_$id", true).putBoolean("bundled_$id", false).apply()
                installedIds.add(id)
            }
            reload()
            Result.success(installedIds)
        } catch (t: Throwable) {
            Result.failure(t)
        } finally {
            runCatching { tempRoot.deleteRecursively() }
        }
    }

    /** Downloads and installs a plugin/skill pack directly from a GitHub repo URL (owner/repo). */
    fun installFromGitHub(urlOrSlug: String): Result<List<String>> {
        val match = Regex("""(?:https?://)?github\.com/([A-Za-z0-9_.-]+)/([A-Za-z0-9_.-]+?)(?:\.git|/.*|\?.*|$)""")
            .find(urlOrSlug.trim())
            ?: Regex("""^([A-Za-z0-9_.-]+)/([A-Za-z0-9_.-]+)$""").find(urlOrSlug.trim())
            ?: return Result.failure(IllegalArgumentException("Enter a valid GitHub repo URL or owner/repo."))
        val owner = match.groupValues[1]
        val repo = match.groupValues[2]
        val req = Request.Builder()
            .url("https://api.github.com/repos/$owner/$repo/zipball")
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "H4X-Termux")
            .build()
        return runCatching {
            GeminiLiveClient.restClient().newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    throw IllegalStateException("GitHub download failed (HTTP ${resp.code}).")
                }
                val bytes = resp.body?.bytes() ?: throw IllegalStateException("Empty download.")
                importFromZipBytes(bytes, repo).getOrThrow()
            }
        }
    }

    /** Compact catalog injected into PromptBuilder so Sara knows every enabled plugin & trigger. */
    fun buildPromptPluginsBlock(): String {
        val active = _plugins.value.filter { it.enabled }
        if (active.isEmpty()) return ""
        return buildString {
            appendLine("ACTIVE PLUGINS & SKILL PACKS (Claude-style dynamic plugins installed on phone):")
            active.forEach { p ->
                val trig = if (p.manifest.triggers.isNotEmpty()) " | triggers: ${p.manifest.triggers.take(6).joinToString(", ")}" else ""
                val acts = if (p.manifest.actions.isNotEmpty()) " | runnable: yes" else " | runnable: skill-only"
                appendLine("- [${p.manifest.id}] ${p.manifest.name} (${p.manifest.category}): ${p.manifest.description}$trig$acts")
            }
            appendLine("Before using a plugin, call `get_plugin_instructions(name)` to read its exact SKILL.md rules & script args, then call `run_plugin_script(plugin_id, args)` to execute it in Termux!")
        }.trim()
    }

    private fun resolveDisplayName(uri: Uri): String = runCatching {
        appContext.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }.orEmpty()
    }.getOrDefault("")

    private fun sanitizeId(raw: String): String =
        raw.trim().lowercase().replace(Regex("[^a-z0-9_-]+"), "-").trim('-', '_').take(44)
            .ifBlank { "plugin-${System.currentTimeMillis()}" }

    companion object {
        private const val MAX_ZIP_BYTES = 25L * 1024L * 1024L

        @Volatile
        private var instance: PluginManager? = null

        fun get(context: Context): PluginManager {
            return instance ?: synchronized(this) {
                instance ?: PluginManager(context.applicationContext).also { instance = it }
            }
        }
    }
}
