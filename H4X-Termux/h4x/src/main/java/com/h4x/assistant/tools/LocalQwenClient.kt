package com.h4x.assistant.tools

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.h4x.assistant.data.H4XPreferences
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit

/**
 * Manages the on-device Qwen GGUF model (qwen2.5-coder-1.5b-instruct-q5_0.gguf) inside Termux
 * via llama.cpp (`llama-server` on 127.0.0.1:8080 OpenAI-compatible HTTP API).
 */
class LocalQwenClient(context: Context, private val prefs: H4XPreferences) {

    private val appContext = context.applicationContext
    private val http = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()

    fun findModelFile(): File? {
        val configured = File(prefs.getLocalModelPath())
        if (configured.exists() && configured.isFile && configured.length() > 1_000_000L) {
            return configured
        }
        val candidates = listOf(
            File("/data/data/com.termux/files/home/models"),
            File("/sdcard/Download"),
            File("/sdcard/Downloads"),
            File("/storage/emulated/0/Download")
        )
        for (dir in candidates) {
            if (!dir.exists() || !dir.isDirectory) continue
            val ggufs = dir.listFiles()?.filter {
                it.isFile && it.name.endsWith(".gguf", ignoreCase = true) && it.length() > 1_000_000L
            }.orEmpty()
            val preferred = ggufs.firstOrNull { it.name.contains("qwen", ignoreCase = true) }
                ?: ggufs.firstOrNull()
            if (preferred != null) {
                prefs.setLocalModelPath(preferred.absolutePath)
                return preferred
            }
        }
        return null
    }

    fun findLlamaServerBinary(): File? {
        val paths = listOf(
            "/data/data/com.termux/files/usr/bin/llama-server",
            "/data/data/com.termux/files/home/llama.cpp/build/bin/llama-server",
            "/data/data/com.termux/files/home/llama.cpp/llama-server"
        )
        return paths.map(::File).firstOrNull { it.exists() && it.canExecute() }
    }

    fun checkServerStatus(): Int {
        val port = prefs.getLocalModelPort()
        val req = Request.Builder().url("http://127.0.0.1:$port/health").build()
        return runCatching {
            http.newCall(req).execute().use { it.code }
        }.getOrDefault(-1)
    }

    fun isServerHealthy(): Boolean = checkServerStatus() == 200

    fun readServerLogTail(maxLines: Int = 10): String {
        val logFile = File("/data/data/com.termux/files/home/llama_server.log")
        if (!logFile.exists() || !logFile.canRead()) return ""
        return runCatching {
            logFile.readLines().takeLast(maxLines).joinToString("\n").trim()
        }.getOrDefault("")
    }

    fun importFromUri(uri: Uri, onProgress: (String) -> Unit): Result<File> {
        return runCatching {
            val fileName = resolveDisplayName(uri)?.takeIf { it.endsWith(".gguf", ignoreCase = true) }
                ?: "qwen2.5-coder-1.5b-instruct-q5_0.gguf"
            val targetDir = File("/data/data/com.termux/files/home/models").apply { mkdirs() }
            val dest = File(targetDir, fileName)
            val tmp = File(targetDir, "$fileName.part")

            appContext.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(tmp).use { out ->
                    val buf = ByteArray(256 * 1024)
                    var total = 0L
                    var lastReport = 0L
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        out.write(buf, 0, n)
                        total += n
                        if (total - lastReport >= 32L * 1024L * 1024L) {
                            lastReport = total
                            val mb = total / (1024L * 1024L)
                            onProgress("copying model: ${mb} MB...")
                        }
                    }
                    out.flush()
                }
            } ?: throw IllegalStateException("Could not open selected file.")

            if (dest.exists()) dest.delete()
            if (!tmp.renameTo(dest)) {
                tmp.copyTo(dest, overwrite = true)
                tmp.delete()
            }
            prefs.setLocalModelPath(dest.absolutePath)
            dest
        }
    }

    fun copyFromDownloadsToTermux(onProgress: (String) -> Unit): Result<File> {
        return runCatching {
            val dirs = listOf(File("/sdcard/Download"), File("/storage/emulated/0/Download"))
            val src = dirs.flatMap { d ->
                d.listFiles()?.filter { it.isFile && it.name.endsWith(".gguf", ignoreCase = true) }.orEmpty()
            }.firstOrNull() ?: throw IllegalStateException("No .gguf file found in /sdcard/Download")

            val targetDir = File("/data/data/com.termux/files/home/models").apply { mkdirs() }
            val dest = File(targetDir, src.name)
            if (src.absolutePath != dest.absolutePath) {
                onProgress("copying ${src.name} (${src.length() / (1024 * 1024)} MB)...")
                src.copyTo(dest, overwrite = true)
            }
            prefs.setLocalModelPath(dest.absolutePath)
            dest
        }
    }

    fun installLlamaCppInTermux(): JsonObject {
        val bridge = TermuxBridge(appContext)
        if (!bridge.diagnoseStatus().bootstrapReady) {
            return JsonObject().apply {
                addProperty("ok", false)
                addProperty("hint", "Open Termux icon once first so Termux packages finish installing.")
            }
        }
        val cmd = """
            if command -v llama-server >/dev/null 2>&1 || [ -x "${'$'}HOME/llama.cpp/build/bin/llama-server" ]; then
              echo "llama-server already installed"
            else
              pkg update -y && (pkg install -y llama-cpp || {
                pkg install -y git cmake clang ninja make && \
                rm -rf "${'$'}HOME/llama.cpp" && \
                git clone --depth 1 https://github.com/ggml-org/llama.cpp "${'$'}HOME/llama.cpp" && \
                cmake -B "${'$'}HOME/llama.cpp/build" "${'$'}HOME/llama.cpp" -DGGML_OPENMP=OFF -DLLAMA_CURL=OFF -DBUILD_SHARED_LIBS=OFF && \
                cmake --build "${'$'}HOME/llama.cpp/build" --target llama-server -j4;
              })
            fi
        """.trimIndent()
        return bridge.runCommand(command = cmd, background = false)
    }

    fun startServer(onProgress: (String) -> Unit = {}): Result<String> {
        if (isServerHealthy()) return Result.success("Local Qwen server already running")
        val model = findModelFile()
            ?: return Result.failure(IllegalStateException("GGUF model not found. Place qwen2.5-coder-1.5b-instruct-q5_0.gguf in Downloads or pick it in Settings -> offline qwen model."))
        val bin = findLlamaServerBinary()
            ?: return Result.failure(IllegalStateException("llama-server not installed in Termux yet. Tap 'install llama.cpp' first."))

        val port = prefs.getLocalModelPort()
        val homeDir = File("/data/data/com.termux/files/home").apply { mkdirs() }
        val logFile = File(homeDir, "llama_server.log")
        runCatching {
            activeProcess?.destroyForcibly()
            activeProcess = null
            if (logFile.exists()) logFile.writeText("")
        }

        if (appContext.packageName == "com.termux") {
            val prefix = "/data/data/com.termux/files/usr"
            val tmpDir = File("$prefix/tmp").apply { mkdirs() }
            val launchResult = runCatching {
                runCatching {
                    ProcessBuilder("$prefix/bin/pkill", "-x", "llama-server")
                        .redirectErrorStream(true)
                        .start()
                        .waitFor(1500, TimeUnit.MILLISECONDS)
                }
                val pb = ProcessBuilder(
                    bin.absolutePath,
                    "-m", model.absolutePath,
                    "--host", "127.0.0.1",
                    "--port", port.toString(),
                    "-c", "2048",
                    "-t", "4"
                ).apply {
                    directory(homeDir)
                    redirectInput(ProcessBuilder.Redirect.from(File("/dev/null")))
                    redirectErrorStream(true)
                    redirectOutput(logFile)
                    val env = environment()
                    env["HOME"] = homeDir.absolutePath
                    env["PREFIX"] = prefix
                    env["TMPDIR"] = tmpDir.absolutePath
                    env["PATH"] = "$prefix/bin:$prefix/bin/applets:${env["PATH"].orEmpty()}"
                    val binDir = bin.parentFile?.absolutePath.orEmpty()
                    val libs = listOfNotNull(
                        "$prefix/lib",
                        binDir.takeIf { it.isNotBlank() },
                        "${homeDir.absolutePath}/llama.cpp/build/bin",
                        "${homeDir.absolutePath}/llama.cpp/build/src"
                    ).distinct().joinToString(":")
                    val oldLd = env["LD_LIBRARY_PATH"].orEmpty()
                    env["LD_LIBRARY_PATH"] = if (oldLd.isNotBlank()) "$libs:$oldLd" else libs
                }
                activeProcess = pb.start()
            }
            if (launchResult.isFailure) {
                return Result.failure(
                    IllegalStateException("Failed to launch llama-server: ${launchResult.exceptionOrNull()?.message}")
                )
            }
        } else {
            val safeModel = model.absolutePath.replace("\"", "\\\"")
            val safeBin = bin.absolutePath.replace("\"", "\\\"")
            val cmd = "export LD_LIBRARY_PATH=/data/data/com.termux/files/usr/lib:\${LD_LIBRARY_PATH:-}; " +
                "pkill -f '[l]lama-server.*--port $port' >/dev/null 2>&1 || true; " +
                "nohup \"$safeBin\" -m \"$safeModel\" --host 127.0.0.1 --port $port -c 2048 -t 4 </dev/null > \"${'$'}HOME/llama_server.log\" 2>&1 &"
            TermuxBridge(appContext).runCommand(command = cmd, background = true, silent = true)
        }

        val startAt = System.currentTimeMillis()
        var deadline = startAt + 45_000L
        var extendedForLoad = false
        while (System.currentTimeMillis() < deadline) {
            val proc = activeProcess
            if (proc != null && !proc.isAlive) {
                val exitCode = runCatching { proc.exitValue() }.getOrDefault(-1)
                activeProcess = null
                val tail = readServerLogTail(10).ifBlank { "no log output" }
                return Result.failure(IllegalStateException("llama-server exited ($exitCode): $tail"))
            }
            when (checkServerStatus()) {
                200 -> return Result.success("Local Qwen running on 127.0.0.1:$port")
                503 -> {
                    onProgress("loading model weights into RAM...")
                    if (!extendedForLoad) {
                        extendedForLoad = true
                        deadline = startAt + 75_000L
                    }
                }
            }
            runCatching { Thread.sleep(500L) }
        }
        val tail = readServerLogTail(10)
        val detail = if (tail.isNotBlank()) "\n$tail" else " Check ~/llama_server.log in Termux."
        return Result.failure(IllegalStateException("llama-server did not respond on port $port.$detail"))
    }

    fun stopServer() {
        val port = prefs.getLocalModelPort()
        runCatching {
            activeProcess?.destroy()
            activeProcess = null
        }
        TermuxBridge(appContext).runCommand(
            command = "pkill -f '[l]lama-server.*--port $port' >/dev/null 2>&1 || pkill -x llama-server >/dev/null 2>&1 || true",
            background = true,
            silent = true
        )
    }

    fun chatOnce(systemPrompt: String, userPrompt: String): Result<String> {
        val sb = StringBuilder()
        val res = streamChatCompletion(systemPrompt, userPrompt) { delta -> sb.append(delta) }
        return res.map { sb.toString().trim().ifBlank { it } }
    }

    fun streamChatCompletion(
        systemPrompt: String,
        userPrompt: String,
        onDelta: (String) -> Unit
    ): Result<String> {
        if (!isServerHealthy()) {
            val started = startServer()
            if (started.isFailure) return Result.failure(started.exceptionOrNull()!!)
        }
        val port = prefs.getLocalModelPort()
        val msgs = JsonArray().apply {
            if (systemPrompt.isNotBlank()) {
                add(JsonObject().apply {
                    addProperty("role", "system")
                    addProperty("content", systemPrompt)
                })
            }
            add(JsonObject().apply {
                addProperty("role", "user")
                addProperty("content", userPrompt)
            })
        }
        val body = JsonObject().apply {
            addProperty("model", "qwen2.5-coder")
            addProperty("stream", true)
            addProperty("temperature", 0.6)
            addProperty("max_tokens", 1024)
            add("messages", msgs)
        }.toString().toRequestBody(JSON)

        val req = Request.Builder()
            .url("http://127.0.0.1:$port/v1/chat/completions")
            .post(body)
            .build()

        val full = StringBuilder()
        return runCatching {
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    throw IllegalStateException("local qwen http ${resp.code}")
                }
                val source = resp.body?.source() ?: throw IllegalStateException("empty local qwen response")
                while (true) {
                    val line = source.readUtf8Line() ?: break
                    if (!line.startsWith("data:")) continue
                    val data = line.removePrefix("data:").trim()
                    if (data.isEmpty() || data == "[DONE]") continue
                    val root = runCatching { JsonParser.parseString(data).asJsonObject }.getOrNull() ?: continue
                    val delta = root.getAsJsonArray("choices")?.firstOrNull()?.asJsonObject
                        ?.getAsJsonObject("delta")?.get("content")
                    if (delta != null && !delta.isJsonNull) {
                        val piece = delta.asString
                        if (piece.isNotEmpty()) {
                            full.append(piece)
                            onDelta(piece)
                        }
                    }
                }
                full.toString()
            }
        }
    }

    private fun resolveDisplayName(uri: Uri): String? {
        return runCatching {
            appContext.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { c ->
                    if (c.moveToFirst()) c.getString(0) else null
                }
        }.getOrNull()
    }

    companion object {
        private val JSON = "application/json; charset=utf-8".toMediaType()

        @Volatile
        private var activeProcess: Process? = null
    }
}
