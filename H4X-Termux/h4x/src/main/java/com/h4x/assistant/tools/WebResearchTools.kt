package com.h4x.assistant.tools

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.h4x.assistant.data.H4XConstants
import com.h4x.assistant.data.H4XPreferences
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * Gives H4X deep technical research before installing or running tools in Termux:
 * - Reads GitHub repository metadata, file list, dependency manifests, and README.md.
 * - Searches live web docs / fixes via Gemini Google Search grounding + GitHub Search fallback.
 */
class WebResearchTools(private val prefs: H4XPreferences) {

    private val http = com.h4x.assistant.live.GeminiLiveClient.restClient()

    fun inspectGitHubRepo(urlOrQuery: String): JsonObject {
        val raw = urlOrQuery.trim()
        if (raw.isEmpty()) {
            return fail("invalid_arg", "Provide a GitHub repo URL or tool name.")
        }

        val parsed = extractOwnerRepo(raw) ?: searchTopGitHubRepo(raw)
            ?: return fail("repo_not_found", "Could not find a matching GitHub repository for '$raw'.")

        val (owner, repo) = parsed
        val metaReq = Request.Builder()
            .url("https://api.github.com/repos/$owner/$repo")
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "H4X-Termux")
            .build()

        var defaultBranch = "main"
        var description = ""
        var language = ""
        var cloneUrl = "https://github.com/$owner/$repo.git"
        var stars = 0
        var forks = 0
        var licenseName = ""
        var updatedAt = ""

        runCatching {
            http.newCall(metaReq).execute().use { resp ->
                if (resp.isSuccessful) {
                    val obj = JsonParser.parseString(resp.body?.string().orEmpty()).asJsonObject
                    defaultBranch = obj.get("default_branch")?.takeIf { !it.isJsonNull }?.asString ?: "main"
                    description = obj.get("description")?.takeIf { !it.isJsonNull }?.asString.orEmpty()
                    language = obj.get("language")?.takeIf { !it.isJsonNull }?.asString.orEmpty()
                    cloneUrl = obj.get("clone_url")?.takeIf { !it.isJsonNull }?.asString ?: cloneUrl
                    stars = obj.get("stargazers_count")?.takeIf { !it.isJsonNull }?.asInt ?: 0
                    forks = obj.get("forks_count")?.takeIf { !it.isJsonNull }?.asInt ?: 0
                    updatedAt = obj.get("pushed_at")?.takeIf { !it.isJsonNull }?.asString?.take(10).orEmpty()
                    licenseName = obj.get("license")?.takeIf { !it.isJsonNull }?.asJsonObject
                        ?.get("spdx_id")?.takeIf { !it.isJsonNull }?.asString.orEmpty()
                }
            }
        }

        val files = fetchRepoRootFiles(owner, repo)
        val termuxRecipe = inferTermuxInstallRecipe(files, language)
        val readme = fetchRawFile(owner, repo, defaultBranch, "README.md")
            ?: fetchRawFile(owner, repo, defaultBranch, "readme.md")
            ?: ""

        return JsonObject().apply {
            addProperty("ok", true)
            addProperty("repo", "$owner/$repo")
            addProperty("clone_url", cloneUrl)
            addProperty("default_branch", defaultBranch)
            addProperty("language", language)
            addProperty("stars", stars)
            addProperty("forks", forks)
            addProperty("license", licenseName)
            addProperty("last_updated", updatedAt)
            addProperty("description", description)
            addProperty("root_files", files.joinToString(", "))
            addProperty("termux_recipe", termuxRecipe)
            addProperty("readme_excerpt", readme.take(10500))
            addProperty(
                "hint",
                "Use clone_url with git clone, run termux_recipe to install deps cleanly, and verify README instructions before executing."
            )
        }
    }

    private fun inferTermuxInstallRecipe(files: List<String>, language: String): String {
        val f = files.map { it.lowercase() }.toSet()
        val cmds = mutableListOf<String>()
        when {
            "requirements.txt" in f -> cmds.add("pkg install -y python git && pip install -r requirements.txt")
            "pyproject.toml" in f || "setup.py" in f -> cmds.add("pkg install -y python git && pip install .")
            "package.json" in f -> cmds.add("pkg install -y nodejs-lts git && npm install")
            "go.mod" in f -> cmds.add("pkg install -y golang git && go build ./...")
            "cargo.toml" in f -> cmds.add("pkg install -y rust git && cargo build --release")
            "makefile" in f || "cmakelists.txt" in f -> cmds.add("pkg install -y clang make cmake git")
            language.equals("Python", true) -> cmds.add("pkg install -y python git")
            language.equals("JavaScript", true) || language.equals("TypeScript", true) -> cmds.add("pkg install -y nodejs-lts git")
            language.equals("Shell", true) -> cmds.add("pkg install -y bash git curl")
            else -> cmds.add("pkg install -y git")
        }
        if ("dockerfile" in f) cmds.add("(Note: Repo also has Dockerfile; check README for non-Docker Termux flags.)")
        return cmds.joinToString(" | ")
    }

    fun searchWebDocs(query: String): JsonObject {
        val q = query.trim()
        if (q.isEmpty()) return fail("invalid_arg", "Query is required.")

        val apiKey = prefs.getApiKey()
        if (!apiKey.isNullOrBlank()) {
            val grounded = queryGeminiSearch(apiKey, q)
            if (grounded != null) {
                return JsonObject().apply {
                    addProperty("ok", true)
                    addProperty("source", "google_search_grounding")
                    addProperty("answer", grounded.take(8500))
                }
            }
        }

        // Fallback: GitHub search for open-source CLI/Termux tools & documentation
        val encoded = URLEncoder.encode(q, "UTF-8")
        val req = Request.Builder()
            .url("https://api.github.com/search/repositories?q=$encoded&per_page=5")
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "H4X-Termux")
            .build()

        val summary = runCatching {
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val obj = JsonParser.parseString(resp.body?.string().orEmpty()).asJsonObject
                val items = obj.getAsJsonArray("items") ?: return@use null
                buildString {
                    for (el in items) {
                        val item = el.asJsonObject
                        val name = item.get("full_name")?.asString.orEmpty()
                        val url = item.get("html_url")?.asString.orEmpty()
                        val desc = item.get("description")?.takeIf { !it.isJsonNull }?.asString.orEmpty()
                        appendLine("- $name ($url): $desc")
                    }
                }.trim()
            }
        }.getOrNull()

        return if (!summary.isNullOrBlank()) {
            JsonObject().apply {
                addProperty("ok", true)
                addProperty("source", "github_search")
                addProperty("answer", summary)
            }
        } else {
            fail("search_failed", "Could not retrieve web docs right now.")
        }
    }

    private fun queryGeminiSearch(apiKey: String, query: String): String? {
        val prompt = """
            Research this technical / Termux / cybersecurity lab question deeply and concisely:
            $query
            Include exact CLI flags, Termux packages (`pkg install ...` / `pip install ...`), common pitfalls on Android Termux, and next advanced diagnostic checks.
        """.trimIndent()

        val payload = JsonObject().apply {
            add("contents", JsonArray().apply {
                add(JsonObject().apply {
                    add("parts", JsonArray().apply {
                        add(JsonObject().apply { addProperty("text", prompt) })
                    })
                })
            })
            add("tools", JsonArray().apply {
                add(JsonObject().apply { add("google_search", JsonObject()) })
            })
        }

        val url = "${H4XConstants.GEMINI_REST_BASE}/${H4XConstants.GEMINI_REST_MODEL}:generateContent?key=$apiKey"
        val req = Request.Builder()
            .url(url)
            .post(payload.toString().toRequestBody("application/json".toMediaType()))
            .build()

        return runCatching {
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val root = JsonParser.parseString(resp.body?.string().orEmpty()).asJsonObject
                val parts = root.getAsJsonArray("candidates")?.firstOrNull()?.asJsonObject
                    ?.getAsJsonObject("content")?.getAsJsonArray("parts") ?: return@use null
                buildString {
                    for (p in parts) {
                        val t = p.asJsonObject.get("text")
                        if (t != null && !t.isJsonNull) append(t.asString)
                    }
                }.trim().ifBlank { null }
            }
        }.getOrNull()
    }

    private fun extractOwnerRepo(raw: String): Pair<String, String>? {
        val match = Regex("""(?:https?://)?github\.com/([A-Za-z0-9_.-]+)/([A-Za-z0-9_.-]+?)(?:\.git|/.*|\?.*|$)""")
            .find(raw)
        if (match != null) {
            return match.groupValues[1] to match.groupValues[2]
        }
        val slug = Regex("""^([A-Za-z0-9_.-]+)/([A-Za-z0-9_.-]+)$""").find(raw)
        if (slug != null) {
            return slug.groupValues[1] to slug.groupValues[2]
        }
        return null
    }

    private fun searchTopGitHubRepo(query: String): Pair<String, String>? {
        val encoded = URLEncoder.encode(query, "UTF-8")
        val req = Request.Builder()
            .url("https://api.github.com/search/repositories?q=$encoded&per_page=1")
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "H4X-Termux")
            .build()
        return runCatching {
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val obj = JsonParser.parseString(resp.body?.string().orEmpty()).asJsonObject
                val fullName = obj.getAsJsonArray("items")?.firstOrNull()?.asJsonObject
                    ?.get("full_name")?.asString ?: return@use null
                val parts = fullName.split('/')
                if (parts.size == 2) parts[0] to parts[1] else null
            }
        }.getOrNull()
    }

    private fun fetchRepoRootFiles(owner: String, repo: String): List<String> {
        val req = Request.Builder()
            .url("https://api.github.com/repos/$owner/$repo/contents")
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "H4X-Termux")
            .build()
        return runCatching {
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use emptyList()
                val arr = JsonParser.parseString(resp.body?.string().orEmpty()).asJsonArray
                arr.mapNotNull { it.asJsonObject.get("name")?.asString }.take(35)
            }
        }.getOrDefault(emptyList())
    }

    private fun fetchRawFile(owner: String, repo: String, branch: String, name: String): String? {
        val req = Request.Builder()
            .url("https://raw.githubusercontent.com/$owner/$repo/$branch/$name")
            .header("User-Agent", "H4X-Termux")
            .build()
        return runCatching {
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) null else resp.body?.string()
            }
        }.getOrNull()
    }

    private fun fail(error: String, hint: String): JsonObject {
        return JsonObject().apply {
            addProperty("ok", false)
            addProperty("error", error)
            addProperty("hint", hint)
        }
    }
}
