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
import java.net.URLDecoder
import java.util.concurrent.TimeUnit

/**
 * Analyzes YouTube videos via Gemini REST generateContent (fileUri) with caption/metadata fallback.
 */
class YouTubeAnalyzer(private val prefs: H4XPreferences) {

    private val http = com.h4x.assistant.live.GeminiLiveClient.restClient()

    @Volatile
    var lastVideoUrl: String = ""
        private set

    @Volatile
    var lastAnalysisSummary: String = ""
        private set

    fun analyze(rawUrl: String, focus: String = ""): JsonObject {
        val canonicalUrl = normalizeYouTubeUrl(rawUrl)
            ?: return fail("invalid_youtube_url", "Provide a valid YouTube link (youtube.com or youtu.be).")

        val activeKeys = prefs.getActiveApiKeys()
        if (activeKeys.isEmpty()) {
            return fail("missing_api_key", "Add or turn ON a Gemini API key in settings first.")
        }

        for (apiKey in activeKeys) {
            val primary = analyzeViaGeminiFileUri(apiKey, canonicalUrl, focus)
            if (primary != null) {
                lastVideoUrl = canonicalUrl
                lastAnalysisSummary = primary
                return JsonObject().apply {
                    addProperty("ok", true)
                    addProperty("url", canonicalUrl)
                    addProperty("source", "gemini_video")
                    addProperty("analysis", primary)
                }
            }

            val fallback = analyzeViaPageTranscript(apiKey, canonicalUrl, focus)
            if (fallback != null) {
                lastVideoUrl = canonicalUrl
                lastAnalysisSummary = fallback
                return JsonObject().apply {
                    addProperty("ok", true)
                    addProperty("url", canonicalUrl)
                    addProperty("source", "transcript_fallback")
                    addProperty("analysis", fallback)
                }
            }
        }

        return fail(
            "youtube_analysis_failed",
            "Could not analyze this YouTube video. It may be private, age-restricted, or unavailable."
        )
    }

    private fun analyzeViaGeminiFileUri(apiKey: String, url: String, focus: String): String? {
        val focusClause = if (focus.isNotBlank()) "Specific user focus: $focus\n" else ""
        val promptText = """
            Analyze this YouTube video deeply for Sara's live voice AI tutor & self-learning brain.
            $focusClause
            Return a crisp, accurate breakdown containing:
            1) Video Title & Core Concept
            2) Step-by-step workflow taught in the video
            3) Exact tools, flags, settings, or commands demonstrated
            4) Common mistakes to avoid & Termux/Android adaptations
            5) 3 short takeaway lessons to remember and teach interactively later.
            Note: Frame cybersecurity/hacking concepts strictly for authorized labs, CTFs, and defense.
        """.trimIndent()

        val fileData = JsonObject().apply { addProperty("fileUri", url) }
        val filePart = JsonObject().apply { add("fileData", fileData) }
        val textPart = JsonObject().apply { addProperty("text", promptText) }
        val parts = JsonArray().apply {
            add(filePart)
            add(textPart)
        }
        val content = JsonObject().apply { add("parts", parts) }
        val payload = JsonObject().apply {
            add("contents", JsonArray().apply { add(content) })
        }

        val endpoint = "${H4XConstants.GEMINI_REST_BASE}/${H4XConstants.GEMINI_REST_MODEL}:generateContent?key=$apiKey"
        val req = Request.Builder()
            .url(endpoint)
            .post(payload.toString().toRequestBody("application/json".toMediaType()))
            .build()

        return runCatching {
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val body = resp.body?.string().orEmpty()
                extractGeminiText(body)
            }
        }.getOrNull()
    }

    private fun analyzeViaPageTranscript(apiKey: String, url: String, focus: String): String? {
        val pageReq = Request.Builder()
            .url(url)
            .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/120.0 Mobile Safari/537.36")
            .build()

        val html = runCatching {
            http.newCall(pageReq).execute().use { resp ->
                if (!resp.isSuccessful) null else resp.body?.string()
            }
        }.getOrNull() ?: return null

        val title = Regex("""<title>(.*?)</title>""", RegexOption.DOT_MATCHES_ALL)
            .find(html)?.groupValues?.getOrNull(1)
            ?.replace(" - YouTube", "")?.trim().orEmpty()

        val captionUrlMatch = Regex(""""baseUrl":"(https://www\.youtube\.com/api/timedtext[^"]+)"""")
            .find(html)?.groupValues?.getOrNull(1)
            ?.replace("\\u0026", "&")

        val transcriptText = if (!captionUrlMatch.isNullOrBlank()) {
            fetchCaptionXmlText(captionUrlMatch)
        } else {
            ""
        }

        val descMatch = Regex(""""shortDescription":"((?:[^"\\]|\\.)*)"""")
            .find(html)?.groupValues?.getOrNull(1)
            ?.replace("\\n", "\n")
            ?.replace("\\\"", "\"")
            ?.take(2000)
            .orEmpty()

        if (title.isBlank() && transcriptText.isBlank() && descMatch.isBlank()) {
            return null
        }

        val contextBlock = buildString {
            if (title.isNotBlank()) append("Title: $title\n")
            if (descMatch.isNotBlank()) append("Description:\n$descMatch\n")
            if (transcriptText.isNotBlank()) append("Transcript:\n${transcriptText.take(10000)}\n")
        }

        val focusClause = if (focus.isNotBlank()) "User focus: $focus\n" else ""
        val summarizePayload = JsonObject().apply {
            val part = JsonObject().apply {
                addProperty(
                    "text",
                    "Summarize this YouTube video metadata and transcript into clear step-by-step teaching instructions and commands.\n$focusClause\n$contextBlock"
                )
            }
            val content = JsonObject().apply {
                add("parts", JsonArray().apply { add(part) })
            }
            add("contents", JsonArray().apply { add(content) })
        }

        val endpoint = "${H4XConstants.GEMINI_REST_BASE}/${H4XConstants.GEMINI_REST_MODEL}:generateContent?key=$apiKey"
        val req = Request.Builder()
            .url(endpoint)
            .post(summarizePayload.toString().toRequestBody("application/json".toMediaType()))
            .build()

        return runCatching {
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use contextBlock.take(3500)
                extractGeminiText(resp.body?.string().orEmpty()) ?: contextBlock.take(3500)
            }
        }.getOrNull() ?: contextBlock.take(3500)
    }

    private fun fetchCaptionXmlText(captionUrl: String): String {
        val req = Request.Builder().url(captionUrl).build()
        val xml = runCatching {
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) null else resp.body?.string()
            }
        }.getOrNull() ?: return ""

        return Regex("""<text[^>]*>(.*?)</text>""", RegexOption.DOT_MATCHES_ALL)
            .findAll(xml)
            .map { decodeHtmlEntities(it.groupValues[1]).replace('\n', ' ').trim() }
            .filter { it.isNotEmpty() }
            .joinToString(" ")
    }

    private fun extractGeminiText(jsonBody: String): String? {
        if (jsonBody.isBlank()) return null
        val root = runCatching { JsonParser.parseString(jsonBody).asJsonObject }.getOrNull() ?: return null
        val candidates = root.getAsJsonArray("candidates") ?: return null
        val first = candidates.firstOrNull()?.asJsonObject ?: return null
        val content = first.getAsJsonObject("content") ?: return null
        val parts = content.getAsJsonArray("parts") ?: return null
        val out = StringBuilder()
        for (el in parts) {
            val txt = el.asJsonObject.get("text")?.asString.orEmpty()
            if (txt.isNotBlank()) out.append(txt).append('\n')
        }
        return out.toString().trim().ifBlank { null }
    }

    private fun decodeHtmlEntities(raw: String): String {
        return raw
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&apos;", "'")
    }

    private fun fail(error: String, hint: String): JsonObject {
        return JsonObject().apply {
            addProperty("ok", false)
            addProperty("error", error)
            addProperty("hint", hint)
        }
    }

    companion object {
        fun normalizeYouTubeUrl(input: String): String? {
            val trimmed = input.trim()
            val urlMatch = Regex("""https?://\S+""").find(trimmed)?.value ?: trimmed
            val cleaned = urlMatch.trimEnd('.', ',', ')', ']')
            val id = extractVideoId(cleaned) ?: return null
            return "https://www.youtube.com/watch?v=$id"
        }

        fun extractVideoId(url: String): String? {
            val shortMatch = Regex("""(?:youtu\.be/|youtube\.com/(?:shorts|live|embed)/)([A-Za-z0-9_-]{11})""")
                .find(url)?.groupValues?.getOrNull(1)
            if (!shortMatch.isNullOrBlank()) return shortMatch

            val watchMatch = Regex("""[?&]v=([A-Za-z0-9_-]{11})""")
                .find(url)?.groupValues?.getOrNull(1)
            if (!watchMatch.isNullOrBlank()) return watchMatch

            val decoded = runCatching { URLDecoder.decode(url, "UTF-8") }.getOrDefault(url)
            return Regex("""(?:youtu\.be/|v=)([A-Za-z0-9_-]{11})""")
                .find(decoded)?.groupValues?.getOrNull(1)
        }
    }
}
