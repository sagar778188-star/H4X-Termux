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
 * Generates images using the user's Gemini API key via official Gemini REST image models
 * (gemini-2.5-flash-image, gemini-2.0-flash-preview-image-generation, imagen-3.0-generate-002 fallback),
 * saves to Phone Gallery (Pictures/H4X), and opens preview card.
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
        val apiKey = prefs.getApiKey()
            ?: return fail("missing_api_key", "Add your Gemini API key in Settings first.")

        var lastError = "image generation failed"

        // 1. Try Gemini native image generation models (generateContent)
        val geminiModels = listOf(
            "gemini-2.5-flash-image",
            "gemini-2.0-flash-preview-image-generation",
            "gemini-2.0-flash-exp-image-generation"
        )
        for (model in geminiModels) {
            val res = tryGeminiGenerateContent(apiKey, model, prompt)
            if (res.first != null) {
                val (bytes, mime) = res.first!!
                return finalizeAndReturn(prompt, bytes, mime, model)
            }
            lastError = res.second ?: lastError
            // Only fall back when model is unavailable (404) or unsupported; quota errors apply across models
            if (!lastError.contains("404") && !lastError.contains("not found", ignoreCase = true) &&
                !lastError.contains("not supported", ignoreCase = true)
            ) {
                // Still try next model once in case only one preview model is restricted
            }
        }

        // 2. Fallback to Imagen 3 predict endpoint
        val imagenRes = tryImagenPredict(apiKey, prompt, aspectRatio)
        if (imagenRes.first != null) {
            val (bytes, mime) = imagenRes.first!!
            return finalizeAndReturn(prompt, bytes, mime, "imagen-3.0-generate-002")
        }
        lastError = imagenRes.second ?: lastError

        return fail("image_generation_failed", lastError)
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
        prompt: String
    ): Pair<Pair<ByteArray, String>?, String?> {
        val payload = JsonObject().apply {
            add("contents", JsonArray().apply {
                add(JsonObject().apply {
                    add("parts", JsonArray().apply {
                        add(JsonObject().apply { addProperty("text", prompt) })
                    })
                })
            })
            add("generationConfig", JsonObject().apply {
                add("responseModalities", JsonArray().apply {
                    add("TEXT")
                    add("IMAGE")
                })
            })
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
                    return@use null to "($model) $errMsg"
                }
                val root = JsonParser.parseString(raw).asJsonObject
                val parts = root.getAsJsonArray("candidates")?.firstOrNull()?.asJsonObject
                    ?.getAsJsonObject("content")?.getAsJsonArray("parts")
                    ?: return@use null to "($model) no content returned"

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
                null to "($model) returned text without image"
            }
        }.getOrElse { null to (it.message ?: "network error") }
    }

    private fun tryImagenPredict(
        apiKey: String,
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

        val url = "${H4XConstants.GEMINI_REST_BASE}/imagen-3.0-generate-002:predict?key=$apiKey"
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
                    return@use null to "(imagen-3) $errMsg"
                }
                val root = JsonParser.parseString(raw).asJsonObject
                val pred = root.getAsJsonArray("predictions")?.firstOrNull()?.asJsonObject
                    ?: return@use null to "(imagen-3) empty predictions"
                val b64 = pred.get("bytesBase64Encoded")?.asString.orEmpty()
                val mime = pred.get("mimeType")?.asString ?: "image/png"
                if (b64.isNotBlank()) {
                    (Base64.decode(b64, Base64.DEFAULT) to mime) to null
                } else {
                    null to "(imagen-3) missing image bytes"
                }
            }
        }.getOrElse { null to (it.message ?: "network error") }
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
