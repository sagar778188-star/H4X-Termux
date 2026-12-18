package com.h4x.assistant.agent

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.h4x.assistant.tools.TermuxBridge
import kotlinx.coroutines.delay
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit
import java.util.zip.ZipInputStream

/**
 * Triggers GitHub Actions Android builds from Termux projects, polls workflow runs,
 * downloads the resulting APK artifact, and opens the Android package installer.
 */
class GitHubCloudBuilder(
    private val context: Context,
    private val authStore: AgentAuthStore,
    private val termuxBridge: TermuxBridge
) {

    data class BuildProgress(
        val phase: Phase,
        val statusText: String,
        val runUrl: String? = null,
        val apkFile: File? = null,
        val errorMessage: String? = null
    ) {
        enum class Phase { PUSHING, QUEUED, BUILDING, DOWNLOADING, READY, FAILED }
    }

    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    suspend fun runBuild(
        commitMessage: String = "Build update via H4X Agent",
        onProgress: (BuildProgress) -> Unit
    ) {
        val cfg = authStore.getGitHubConfig()
        val token = authStore.getGitHubToken()
        if (cfg.repo.isBlank() || !cfg.repo.contains('/')) {
            onProgress(
                BuildProgress(
                    phase = BuildProgress.Phase.FAILED,
                    statusText = "GitHub repository not configured",
                    errorMessage = "Open AI Account & Login -> set GitHub repo (owner/repo) and token."
                )
            )
            return
        }
        if (token.isBlank()) {
            onProgress(
                BuildProgress(
                    phase = BuildProgress.Phase.FAILED,
                    statusText = "GitHub token required",
                    errorMessage = "Add a GitHub Personal Access Token (repo + workflow scope) in AI Account & Login."
                )
            )
            return
        }

        // Step 1: Commit and push Termux project if a git repo exists there
        val projectDir = File(cfg.projectDir)
        if (File(projectDir, ".git").exists() && termuxBridge.diagnoseStatus().bootstrapReady) {
            onProgress(BuildProgress(BuildProgress.Phase.PUSHING, "Committing & pushing ${cfg.projectDir}..."))
            val safeMsg = commitMessage.replace("'", "'\\''")
            val safeBranch = cfg.branch.replace("'", "'\\''")
            val pushCmd = "git add -A && (git diff --cached --quiet || git commit -m '$safeMsg') && git push origin '$safeBranch'"
            val pushRes = termuxBridge.runCommand(pushCmd, background = true, workdir = cfg.projectDir)
            if (pushRes.get("ok")?.asBoolean != true) {
                val hint = pushRes.get("hint")?.asString.orEmpty()
                onProgress(
                    BuildProgress(
                        phase = BuildProgress.Phase.FAILED,
                        statusText = "Git push failed",
                        errorMessage = hint.ifBlank { "Check git remote/credentials in ${cfg.projectDir}." }
                    )
                )
                return
            }
        }

        // Step 2: Dispatch workflow run (works even if there were no new commits)
        onProgress(BuildProgress(BuildProgress.Phase.QUEUED, "Triggering GitHub Actions (${cfg.workflowFile})..."))
        val startedAfterMs = System.currentTimeMillis() - 10_000L
        val dispatchUrl = "https://api.github.com/repos/${cfg.repo}/actions/workflows/${cfg.workflowFile}/dispatches"
        val bodyJson = JsonObject().apply { addProperty("ref", cfg.branch) }.toString()
        val dispatchReq = Request.Builder()
            .url(dispatchUrl)
            .header("Authorization", "Bearer $token")
            .header("Accept", "application/vnd.github+json")
            .header("X-GitHub-Api-Version", "2022-11-28")
            .post(bodyJson.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()

        val dispatchOk = runCatching {
            client.newCall(dispatchReq).execute().use { resp -> resp.isSuccessful || resp.code == 204 }
        }.getOrDefault(false)

        if (!dispatchOk) {
            onProgress(
                BuildProgress(
                    phase = BuildProgress.Phase.FAILED,
                    statusText = "Could not trigger workflow ${cfg.workflowFile}",
                    errorMessage = "Verify repo '${cfg.repo}', workflow '${cfg.workflowFile}', and token permissions."
                )
            )
            return
        }

        // Step 3: Poll latest workflow run until completion
        var latestRunId: Long? = null
        var latestRunUrl: String? = null
        var finalConclusion = ""

        val deadline = System.currentTimeMillis() + 15 * 60 * 1000L
        while (System.currentTimeMillis() < deadline) {
            delay(4_500L)
            val runInfo = fetchLatestRun(cfg.repo, cfg.branch, token) ?: continue
            latestRunId = runInfo.first
            val status = runInfo.second
            finalConclusion = runInfo.third
            latestRunUrl = runInfo.fourth

            if (status == "completed") {
                break
            } else {
                val phase = if (status == "in_progress") BuildProgress.Phase.BUILDING else BuildProgress.Phase.QUEUED
                onProgress(
                    BuildProgress(
                        phase = phase,
                        statusText = "Cloud build $status (run #$latestRunId)...",
                        runUrl = latestRunUrl
                    )
                )
            }
        }

        if (latestRunId == null || finalConclusion != "success") {
            val reason = when {
                latestRunId == null -> "Timed out waiting for GitHub Actions run (started_after=$startedAfterMs)."
                finalConclusion.isNotBlank() -> "Workflow finished with status: $finalConclusion"
                else -> "Build timed out after 15 minutes."
            }
            onProgress(
                BuildProgress(
                    phase = BuildProgress.Phase.FAILED,
                    statusText = "Cloud build failed",
                    runUrl = latestRunUrl,
                    errorMessage = reason
                )
            )
            return
        }

        // Step 4: Download & extract APK artifact
        onProgress(
            BuildProgress(
                phase = BuildProgress.Phase.DOWNLOADING,
                statusText = "Downloading APK artifact...",
                runUrl = latestRunUrl
            )
        )
        val apkFile = downloadAndExtractApk(cfg.repo, latestRunId, token)
        if (apkFile == null) {
            onProgress(
                BuildProgress(
                    phase = BuildProgress.Phase.FAILED,
                    statusText = "No APK found in workflow artifacts",
                    runUrl = latestRunUrl,
                    errorMessage = "Build succeeded, but no .apk file was found in run #$latestRunId artifacts."
                )
            )
            return
        }

        onProgress(
            BuildProgress(
                phase = BuildProgress.Phase.READY,
                statusText = "APK ready (${apkFile.length() / (1024 * 1024)} MB)",
                runUrl = latestRunUrl,
                apkFile = apkFile
            )
        )
    }

    private data class RunQuad(val first: Long, val second: String, val third: String, val fourth: String)

    private fun fetchLatestRun(repo: String, branch: String, token: String): RunQuad? {
        val url = "https://api.github.com/repos/$repo/actions/runs?branch=$branch&per_page=1"
        val req = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $token")
            .header("Accept", "application/vnd.github+json")
            .build()
        return runCatching {
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val body = resp.body?.string().orEmpty()
                val arr = JsonParser.parseString(body).asJsonObject.getAsJsonArray("workflow_runs")
                if (arr == null || arr.size() == 0) return null
                val r = arr[0].asJsonObject
                RunQuad(
                    first = r.get("id").asLong,
                    second = r.get("status")?.asString.orEmpty(),
                    third = r.get("conclusion")?.takeIf { !it.isJsonNull }?.asString.orEmpty(),
                    fourth = r.get("html_url")?.asString.orEmpty()
                )
            }
        }.getOrNull()
    }

    private fun downloadAndExtractApk(repo: String, runId: Long, token: String): File? {
        val artUrl = "https://api.github.com/repos/$repo/actions/runs/$runId/artifacts"
        val listReq = Request.Builder()
            .url(artUrl)
            .header("Authorization", "Bearer $token")
            .header("Accept", "application/vnd.github+json")
            .build()

        val downloadUrl = runCatching {
            client.newCall(listReq).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val body = resp.body?.string().orEmpty()
                val artifacts = JsonParser.parseString(body).asJsonObject.getAsJsonArray("artifacts")
                if (artifacts == null || artifacts.size() == 0) return null
                val picked = artifacts.firstOrNull {
                    it.asJsonObject.get("name")?.asString?.contains("apk", ignoreCase = true) == true ||
                        it.asJsonObject.get("name")?.asString?.contains("universal", ignoreCase = true) == true
                } ?: artifacts[0]
                picked.asJsonObject.get("archive_download_url")?.asString
            }
        }.getOrNull() ?: return null

        val buildsDir = File(context.cacheDir, "builds").apply { mkdirs() }
        buildsDir.listFiles()?.forEach { it.delete() }

        val dlReq = Request.Builder()
            .url(downloadUrl)
            .header("Authorization", "Bearer $token")
            .build()

        return runCatching {
            client.newCall(dlReq).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val stream = resp.body?.byteStream() ?: return null
                var extractedApk: File? = null
                ZipInputStream(stream).use { zis ->
                    var entry = zis.nextEntry
                    while (entry != null) {
                        if (!entry.isDirectory && entry.name.endsWith(".apk", ignoreCase = true)) {
                            val cleanName = File(entry.name).name
                            val outFile = File(buildsDir, cleanName)
                            FileOutputStream(outFile).use { fos ->
                                zis.copyTo(fos)
                            }
                            extractedApk = outFile
                            break
                        }
                        entry = zis.nextEntry
                    }
                }
                extractedApk
            }
        }.getOrNull()
    }

    companion object {
        fun installApk(context: Context, apkFile: File): Boolean {
            if (!apkFile.exists()) return false
            return runCatching {
                val uri = FileProvider.getUriForFile(
                    context,
                    "${context.packageName}.h4x.fileprovider",
                    apkFile
                )
                val intent = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(uri, "application/vnd.android.package-archive")
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                context.startActivity(intent)
                true
            }.getOrDefault(false)
        }
    }
}
