package com.h4x.assistant.auth

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Base64
import com.google.gson.JsonParser
import com.h4x.assistant.MainActivity
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.URLDecoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.TimeUnit

/**
 * "Sign in with Google" the same way desktop apps do it:
 * the system browser opens Google's account chooser, and once the user picks an account
 * the browser lands on a local "successfully authenticated" page and the app comes back.
 *
 * Needs an OAuth client of type "Desktop app" made by the user in Google Cloud Console
 * (client id + secret are entered in Accounts). Uses PKCE and a 127.0.0.1 loopback redirect.
 */
object GoogleAuth {

    // Scopes can be adjusted here if your Google Cloud project needs different ones.
    const val SCOPES = "openid email profile " +
        "https://www.googleapis.com/auth/generative-language.retriever " +
        "https://www.googleapis.com/auth/cloud-platform"

    private const val AUTH_URL = "https://accounts.google.com/o/oauth2/v2/auth"
    private const val TOKEN_URL = "https://oauth2.googleapis.com/token"
    private const val LOGIN_TIMEOUT_MS = 180_000

    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    @Volatile
    private var pendingServer: ServerSocket? = null

    fun cancelPending() {
        runCatching { pendingServer?.close() }
        pendingServer = null
    }

    fun hasClientConfigured(context: Context): Boolean =
        AccountStore.get(context.applicationContext).clientId().isNotBlank()

    fun signIn(context: Context, onResult: (Result<GoogleAccount>) -> Unit) {
        val app = context.applicationContext
        val store = AccountStore.get(app)
        val clientId = store.clientId()
        val clientSecret = store.clientSecret()
        val main = Handler(Looper.getMainLooper())

        fun finish(r: Result<GoogleAccount>) {
            main.post { onResult(r) }
        }

        if (clientId.isBlank()) {
            finish(Result.failure(IllegalStateException("add your Google OAuth client id first")))
            return
        }

        Thread {
            cancelPending()
            var server: ServerSocket? = null
            try {
                val srv = ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))
                server = srv
                srv.soTimeout = LOGIN_TIMEOUT_MS
                pendingServer = srv
                val port = srv.localPort
                val redirect = "http://127.0.0.1:$port"

                val verifier = randomUrlSafe(64)
                val challenge = base64Url(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray()))
                val state = randomUrlSafe(16)

                val authUri = Uri.parse(AUTH_URL).buildUpon()
                    .appendQueryParameter("client_id", clientId)
                    .appendQueryParameter("redirect_uri", redirect)
                    .appendQueryParameter("response_type", "code")
                    .appendQueryParameter("scope", SCOPES)
                    .appendQueryParameter("code_challenge", challenge)
                    .appendQueryParameter("code_challenge_method", "S256")
                    .appendQueryParameter("state", state)
                    .appendQueryParameter("access_type", "offline")
                    .appendQueryParameter("prompt", "select_account consent")
                    .build()

                main.post {
                    runCatching {
                        app.startActivity(
                            Intent(Intent.ACTION_VIEW, authUri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        )
                    }.onFailure { finish(Result.failure(IllegalStateException("no browser found"))) }
                }

                var code: String? = null
                var error: String? = null
                var attempts = 0
                while (code == null && error == null && attempts < 8) {
                    attempts++
                    val socket = srv.accept()
                    socket.use { s ->
                        s.soTimeout = 5_000
                        val reader = s.getInputStream().bufferedReader()
                        val requestLine = reader.readLine().orEmpty()
                        // Drain headers.
                        while (true) {
                            val line = reader.readLine() ?: break
                            if (line.isEmpty()) break
                        }
                        val path = requestLine.split(" ").getOrNull(1).orEmpty()
                        val query = path.substringAfter('?', "")
                        val params = parseQuery(query)
                        val out = s.getOutputStream()
                        if (params["state"] == state && (params.containsKey("code") || params.containsKey("error"))) {
                            code = params["code"]
                            error = params["error"]
                            val ok = code != null
                            writeHtml(out, 200, successPage(app, ok))
                        } else {
                            writeHtml(out, 404, "<html><body>Not found</body></html>")
                        }
                    }
                }

                if (error != null) throw IllegalStateException("google: $error")
                val authCode = code ?: throw IllegalStateException("login timed out")

                // Bring H4X back to the front (allowed because H4X holds the overlay permission).
                main.post {
                    runCatching {
                        app.startActivity(
                            Intent(app, MainActivity::class.java).addFlags(
                                Intent.FLAG_ACTIVITY_NEW_TASK or
                                    Intent.FLAG_ACTIVITY_SINGLE_TOP or
                                    Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
                            )
                        )
                    }
                }

                val body = FormBody.Builder()
                    .add("code", authCode)
                    .add("client_id", clientId)
                    .add("client_secret", clientSecret)
                    .add("code_verifier", verifier)
                    .add("redirect_uri", redirect)
                    .add("grant_type", "authorization_code")
                    .build()
                val json = postToken(body)
                val access = json.get("access_token")?.asString.orEmpty()
                val refresh = json.get("refresh_token")?.takeIf { !it.isJsonNull }?.asString.orEmpty()
                val expiresIn = json.get("expires_in")?.takeIf { !it.isJsonNull }?.asLong ?: 3600L
                val idToken = json.get("id_token")?.takeIf { !it.isJsonNull }?.asString.orEmpty()
                if (access.isBlank()) throw IllegalStateException("no access token")

                val claims = decodeJwt(idToken)
                val email = claims?.get("email")?.asString.orEmpty()
                val name = claims?.get("name")?.takeIf { !it.isJsonNull }?.asString.orEmpty()
                if (email.isBlank()) throw IllegalStateException("could not read account email")

                val account = GoogleAccount(
                    email = email,
                    name = name.ifBlank { email.substringBefore('@') },
                    refreshToken = refresh,
                    accessToken = access,
                    expiresAtMs = System.currentTimeMillis() + expiresIn * 1000L
                )
                store.upsert(account, makeActive = true)
                finish(Result.success(account))
            } catch (t: Throwable) {
                finish(Result.failure(t))
            } finally {
                runCatching { server?.close() }
                if (pendingServer === server) pendingServer = null
            }
        }.start()
    }

    /** Returns a valid access token for the account (refreshing when needed), or null. Blocking call. */
    fun freshAccessToken(context: Context, account: GoogleAccount): String? {
        if (account.accessToken.isNotBlank() && System.currentTimeMillis() < account.expiresAtMs - 60_000L) {
            return account.accessToken
        }
        if (account.refreshToken.isBlank()) return null
        val store = AccountStore.get(context)
        return runCatching {
            val body = FormBody.Builder()
                .add("client_id", store.clientId())
                .add("client_secret", store.clientSecret())
                .add("refresh_token", account.refreshToken)
                .add("grant_type", "refresh_token")
                .build()
            val json = postToken(body)
            val access = json.get("access_token")?.asString.orEmpty()
            val expiresIn = json.get("expires_in")?.takeIf { !it.isJsonNull }?.asLong ?: 3600L
            if (access.isBlank()) return@runCatching null
            store.upsert(
                account.copy(accessToken = access, expiresAtMs = System.currentTimeMillis() + expiresIn * 1000L),
                makeActive = false
            )
            access
        }.getOrNull()
    }

    private fun postToken(body: FormBody): com.google.gson.JsonObject {
        val req = Request.Builder().url(TOKEN_URL).post(body).build()
        http.newCall(req).execute().use { resp ->
            val text = resp.body?.string().orEmpty()
            val json = runCatching { JsonParser.parseString(text).asJsonObject }.getOrNull()
                ?: throw IllegalStateException("token http ${resp.code}")
            if (!resp.isSuccessful) {
                val err = json.get("error_description")?.asString ?: json.get("error")?.asString ?: "http ${resp.code}"
                throw IllegalStateException(err)
            }
            return json
        }
    }

    private fun decodeJwt(token: String): com.google.gson.JsonObject? {
        val part = token.split('.').getOrNull(1) ?: return null
        return runCatching {
            val bytes = Base64.decode(part, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
            JsonParser.parseString(String(bytes, Charsets.UTF_8)).asJsonObject
        }.getOrNull()
    }

    private fun parseQuery(query: String): Map<String, String> {
        if (query.isBlank()) return emptyMap()
        return query.split('&').mapNotNull { pair ->
            val i = pair.indexOf('=')
            if (i <= 0) null else {
                runCatching {
                    URLDecoder.decode(pair.substring(0, i), "UTF-8") to
                        URLDecoder.decode(pair.substring(i + 1), "UTF-8")
                }.getOrNull()
            }
        }.toMap()
    }

    private fun randomUrlSafe(bytes: Int): String {
        val b = ByteArray(bytes)
        SecureRandom().nextBytes(b)
        return base64Url(b)
    }

    private fun base64Url(bytes: ByteArray): String =
        Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)

    private fun writeHtml(out: java.io.OutputStream, status: Int, html: String) {
        val body = html.toByteArray(Charsets.UTF_8)
        val head = "HTTP/1.1 $status ${if (status == 200) "OK" else "Not Found"}\r\n" +
            "Content-Type: text/html; charset=utf-8\r\n" +
            "Content-Length: ${body.size}\r\n" +
            "Connection: close\r\n\r\n"
        val buf = ByteArrayOutputStream()
        buf.write(head.toByteArray(Charsets.UTF_8))
        buf.write(body)
        out.write(buf.toByteArray())
        out.flush()
    }

    private fun successPage(context: Context, ok: Boolean): String {
        val pkg = context.packageName
        val backLink = "intent:#Intent;component=$pkg/com.h4x.assistant.MainActivity;end"
        val title = if (ok) "You have successfully authenticated." else "Sign-in was cancelled."
        val sub = if (ok) "You can close this tab and return to Sara." else "Go back to Sara and try again."
        return """
            <!doctype html><html><head><meta charset="utf-8">
            <meta name="viewport" content="width=device-width, initial-scale=1">
            <title>Sara</title>
            <style>
              body{margin:0;min-height:100vh;display:flex;align-items:center;justify-content:center;
                   background:#070c14;color:#fff;font-family:sans-serif;text-align:center;padding:24px}
              h1{font-size:22px;font-weight:600;margin:12px 0}
              p{color:#9aa0a6;font-size:14px}
              a{display:inline-block;margin-top:18px;padding:10px 18px;border-radius:99px;
                background:#38bdf8;color:#051018;font-weight:700;text-decoration:none;font-size:14px}
            </style></head><body><div>
              <div style="font-size:40px;font-weight:700;letter-spacing:2px;color:#38bdf8">Sara</div>
              <h1>$title</h1><p>$sub</p>
              <a href="$backLink">Return to Sara</a>
            </div></body></html>
        """.trimIndent()
    }
}
