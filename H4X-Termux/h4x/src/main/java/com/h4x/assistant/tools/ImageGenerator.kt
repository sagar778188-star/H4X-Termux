package com.h4x.assistant.tools

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Base64
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.h4x.assistant.data.H4XConstants
import com.h4x.assistant.data.H4XPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Generates images using the user's Gemini API key via current Gemini REST image models
 * (gemini-2.5-flash-image, gemini-3.1-flash-image-preview, gemini-3-pro-image-preview,
 * dynamic /v1beta/models discovery, and imagen-4.0 predict fallbacks), saves to
 * Phone Gallery (Pictures/H4X), and opens a preview card.
 */
class ImageGenerator(private val context: Context, private val prefs: H4XPreferences) {

    data class GeneratedImage(
        val id: Long,
        val prompt: String,
        val bytes: ByteArray,
        val mimeType: String,
        val savedLabel: String,
        val shareUri: Uri?
    )

    private val appContext = context.applicationContext
    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .build()

    fun generate(rawPrompt: String, aspectRatio: String = "1:1"): JsonObject {
        val prompt = rawPrompt.trim()
        if (prompt.isEmpty()) return fail("invalid_arg", "Image prompt is required.")
        val activeKeys = prefs.getActiveApiKeys()
        if (activeKeys.isEmpty()) {
            return fail("missing_api_key", "Add or turn ON a Gemini API key in Settings first.")
        }

        val errors = ArrayList<String>()

        // 1. Newest native Gemini 3.x image generation models first (auto-fallback across enabled keys)
        // Note: gemini-3.8-flash is text-output only; native images use 3.1-flash-image / 3-pro-image / Nano Banana / dynamic discovery.
        val staticGeminiModels = linkedSetOf(
            "gemini-3.1-flash-image-preview",
            "gemini-3.1-flash-image",
            "gemini-3-pro-image-preview",
            "gemini-nano-banana-3",
            "gemini-2.5-flash-image"
        )

        for ((idx, apiKey) in activeKeys.withIndex()) {
            val keyTag = "K${idx + 1}"
            for (model in staticGeminiModels) {
                val res = tryGeminiGenerateContent(apiKey, model, prompt, aspectRatio)
                if (res.first != null) {
                    val (bytes, mime) = res.first!!
                    return finalizeAndReturn(prompt, bytes, mime, model)
                }
                res.second?.let { errors.add("$keyTag:$it") }
            }

            // 2. Discover any active image models dynamically on this API key
            val (discoveredGen, discoveredPredict) = discoverImageModels(apiKey)
            for (model in discoveredGen) {
                if (model in staticGeminiModels) continue
                val res = tryGeminiGenerateContent(apiKey, model, prompt, aspectRatio)
                if (res.first != null) {
                    val (bytes, mime) = res.first!!
                    return finalizeAndReturn(prompt, bytes, mime, model)
                }
                res.second?.let { errors.add("$keyTag:$it") }
            }

            // 3. Imagen 4 / discovered Imagen predict fallback
            val imagenModels = linkedSetOf(
                "imagen-4.0-fast-generate-001",
                "imagen-4.0-generate-001"
            ).apply { addAll(discoveredPredict) }

            for (model in imagenModels) {
                val res = tryImagenPredict(apiKey, model, prompt, aspectRatio)
                if (res.first != null) {
                    val (bytes, mime) = res.first!!
                    return finalizeAndReturn(prompt, bytes, mime, model)
                }
                res.second?.let { errors.add("$keyTag:$it") }
            }
        }

        val combined = errors.joinToString(" | ").take(240)
        val friendlyHint = if (combined.contains("quota", ignoreCase = true) ||
            combined.contains("429") ||
            combined.contains("billing", ignoreCase = true) ||
            combined.contains("RESOURCE_EXHAUSTED", ignoreCase = true)
        ) {
            "Image quota limit (429) on active API key(s). Gemini 3.1 / 2.5 image models need billing or free quota reset in Google AI Studio. (Tip: gemini-3.8-flash is text-only; image generation uses Gemini 3.1 Flash Image / Nano Banana.)"
        } else {
            combined.ifBlank { "No supported image generation model succeeded for this API key." }
        }
        return fail("image_generation_failed", friendlyHint)
    }

    private fun discoverImageModels(apiKey: String): Pair<List<String>, List<String>> {
        val genModels = ArrayList<String>()
        val predictModels = ArrayList<String>()
        val req = Request.Builder()
            .url("${H4XConstants.GEMINI_REST_BASE}?key=$apiKey&pageSize=100")
            .build()
        runCatching {
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use
                val root = JsonParser.parseString(resp.body?.string().orEmpty()).asJsonObject
                val arr = root.getAsJsonArray("models") ?: return@use
                for (el in arr) {
                    val obj = el.asJsonObject
                    val rawName = obj.get("name")?.asString?.removePrefix("models/").orEmpty()
                    if (rawName.isBlank()) continue
                    val methods = obj.getAsJsonArray("supportedGenerationMethods")
                        ?.mapNotNull { runCatching { it.asString }.getOrNull() }
                        .orEmpty()
                    if ("generateContent" in methods &&
                        (rawName.contains("image", ignoreCase = true) || rawName.contains("banana", ignoreCase = true))
                    ) {
                        genModels.add(rawName)
                    } else if ("predict" in methods && rawName.contains("imagen", ignoreCase = true)) {
                        predictModels.add(rawName)
                    }
                }
            }
        }
        // Prefer newest models first (e.g. 3.8 / 3.1 / 3.0 ahead of 2.5)
        genModels.sortDescending()
        predictModels.sortDescending()
        return genModels to predictModels
    }

    private fun finalizeAndReturn(
        prompt: String,
        bytes: ByteArray,
        mime: String,
        model: String
    ): JsonObject {
        val (savedLabel, uri) = saveToGallery(bytes, mime)
        val item = GeneratedImage(
            id = System.currentTimeMillis(),
            prompt = prompt,
            bytes = bytes,
            mimeType = mime,
            savedLabel = savedLabel,
            shareUri = uri
        )
        _latestImage.value = item
        GeneratedImageOverlay.show(appContext, prompt, bytes, uri)

        return JsonObject().apply {
            addProperty("ok", true)
            addProperty("model", model)
            addProperty("saved_to", savedLabel)
            addProperty("message", "Generated image and saved to $savedLabel.")
        }
    }

    private fun tryGeminiGenerateContent(
        apiKey: String,
        model: String,
        prompt: String,
        aspectRatio: String
    ): Pair<Pair<ByteArray, String>?, String?> {
        val genCfg = JsonObject().apply {
            add("responseModalities", JsonArray().apply {
                add("TEXT")
                add("IMAGE")
            })
            val ratio = if (aspectRatio in setOf("1:1", "3:4", "4:3", "9:16", "16:9")) aspectRatio else "1:1"
            if (ratio != "1:1") {
                add("imageConfig", JsonObject().apply { addProperty("aspectRatio", ratio) })
            }
        }

        val payload = JsonObject().apply {
            add("contents", JsonArray().apply {
                add(JsonObject().apply {
                    addProperty("role", "user")
                    add("parts", JsonArray().apply {
                        add(JsonObject().apply { addProperty("text", prompt) })
                    })
                })
            })
            add("generationConfig", genCfg)
        }

        val url = "${H4XConstants.GEMINI_REST_BASE}/$model:generateContent?key=$apiKey"
        val req = Request.Builder()
            .url(url)
            .post(payload.toString().toRequestBody("application/json".toMediaType()))
            .build()

        return runCatching {
            http.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    val errMsg = runCatching {
                        JsonParser.parseString(raw).asJsonObject
                            .getAsJsonObject("error")?.get("message")?.asString
                    }.getOrNull() ?: "HTTP ${resp.code}"
                    return@use null to "$model (${resp.code}): ${errMsg.take(120)}"
                }
                val root = JsonParser.parseString(raw).asJsonObject
                val parts = root.getAsJsonArray("candidates")?.firstOrNull()?.asJsonObject
                    ?.getAsJsonObject("content")?.getAsJsonArray("parts")
                    ?: return@use null to "$model: empty candidate"

                for (p in parts) {
                    val obj = p.asJsonObject
                    val inline = obj.getAsJsonObject("inlineData") ?: obj.getAsJsonObject("inline_data")
                    if (inline != null) {
                        val mime = inline.get("mimeType")?.asString
                            ?: inline.get("mime_type")?.asString
                            ?: "image/png"
                        val b64 = inline.get("data")?.asString.orEmpty()
                        if (b64.isNotBlank() && mime.startsWith("image/")) {
                            return@use (Base64.decode(b64, Base64.DEFAULT) to mime) to null
                        }
                    }
                }
                null to "$model: returned text only"
            }
        }.getOrElse { null to "$model: ${(it.message ?: "network error").take(80)}" }
    }

    private fun tryImagenPredict(
        apiKey: String,
        model: String,
        prompt: String,
        aspectRatio: String
    ): Pair<Pair<ByteArray, String>?, String?> {
        val ratio = if (aspectRatio in setOf("1:1", "3:4", "4:3", "9:16", "16:9")) aspectRatio else "1:1"
        val payload = JsonObject().apply {
            add("instances", JsonArray().apply {
                add(JsonObject().apply { addProperty("prompt", prompt) })
            })
            add("parameters", JsonObject().apply {
                addProperty("sampleCount", 1)
                addProperty("aspectRatio", ratio)
            })
        }

        val url = "${H4XConstants.GEMINI_REST_BASE}/$model:predict?key=$apiKey"
        val req = Request.Builder()
            .url(url)
            .post(payload.toString().toRequestBody("application/json".toMediaType()))
            .build()

        return runCatching {
            http.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    val errMsg = runCatching {
                        JsonParser.parseString(raw).asJsonObject
                            .getAsJsonObject("error")?.get("message")?.asString
                    }.getOrNull() ?: "HTTP ${resp.code}"
                    return@use null to "$model (${resp.code}): ${errMsg.take(120)}"
                }
                val root = JsonParser.parseString(raw).asJsonObject
                val pred = root.getAsJsonArray("predictions")?.firstOrNull()?.asJsonObject
                    ?: return@use null to "$model: empty predictions"
                val b64 = pred.get("bytesBase64Encoded")?.asString.orEmpty()
                val mime = pred.get("mimeType")?.asString ?: "image/png"
                if (b64.isNotBlank()) {
                    (Base64.decode(b64, Base64.DEFAULT) to mime) to null
                } else {
                    null to "$model: missing image bytes"
                }
            }
        }.getOrElse { null to "$model: ${(it.message ?: "network error").take(80)}" }
    }

    private fun saveToGallery(bytes: ByteArray, mime: String): Pair<String, Uri?> {
        val ext = if (mime.contains("jpeg") || mime.contains("jpg")) "jpg" else "png"
        val name = "H4X_${SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())}.$ext"

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val savedUri = runCatching {
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, name)
                    put(MediaStore.Images.Media.MIME_TYPE, mime)
                    put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/H4X")
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
                val uri = appContext.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                if (uri != null) {
                    appContext.contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
                    val done = ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }
                    appContext.contentResolver.update(uri, done, null, null)
                }
                uri
            }.getOrNull()
            if (savedUri != null) {
                return "Pictures/H4X/$name" to savedUri
            }
        }

        val dir = File(appContext.getExternalFilesDir(Environment.DIRECTORY_PICTURES) ?: appContext.filesDir, "H4X").apply {
            mkdirs()
        }
        val out = File(dir, name)
        runCatching { out.writeBytes(bytes) }
        return out.absolutePath to null
    }

    private fun fail(error: String, hint: String): JsonObject {
        return JsonObject().apply {
            addProperty("ok", false)
            addProperty("error", error)
            addProperty("hint", hint)
        }
    }

    companion object {
        private val _latestImage = MutableStateFlow<GeneratedImage?>(null)
        val latestImage: StateFlow<GeneratedImage?> = _latestImage.asStateFlow()

        fun dismissLatest() {
            _latestImage.value = null
        }
    }
}
