package com.h4x.assistant.license

import android.content.Context
import android.os.Build
import android.provider.Settings
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.h4x.assistant.data.H4XPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.URLEncoder
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

data class Prices(val month: Long, val year: Long, val lifetime: Long)

data class AppUpdateInfo(
    val latestVersion: String,
    val latestVersionCode: Int,
    val downloadUrl: String,
    val message: String,
    val forceUpdate: Boolean
)

sealed class LicenseState {
    data object Disabled : LicenseState()
    data class Allowed(val label: String, val expiryMs: Long) : LicenseState()
    data class Blocked(val message: String, val expired: Boolean = false) : LicenseState()
}

/**
 * Direct REST client connected to `Aanya Admin_1.0.0.apk` Firebase RTDB (`aianaya-default-rtdb`).
 * - Zero Firebase SDK / google-services.json bloat (uses existing OkHttp).
 * - First launch auto-registers `/devices/{deviceId}` as active=true (Lifetime) so anyone installs & runs immediately.
 * - Live poll every 10s + onResume check: blocking or expiring the device in Aanya Admin locks the app in real time.
 * - Fails OPEN on offline / initial 401 auth errors (never shows "Internet Required" lock screens).
 * - Caches explicit admin blocks locally so toggling Airplane Mode cannot bypass a block.
 */
object LicenseManager {

    private const val DB_URL = "https://aianaya-default-rtdb.firebaseio.com"
    private const val WEB_API_KEY = "AIzaSyBuJzyBlVzCe7dVEnGIEMHMslM2U2If80c"
    private const val OWNER_DEVICE_ID = "realme_RMX3830_049d27a64ca4e5bd"
    private const val LIFETIME_MS = 4102444800000L // 2099-12-31T00:00:00Z
    private const val DEFAULT_LOCK_MSG = "Your access has been paused by Admin. Contact Sagar to unlock."
    private const val POLL_SECONDS = 10L

    private const val PREFS_NAME = "aanya_license_cache"
    private const val K_BLOCKED = "cached_blocked"
    private const val K_EXPIRED = "cached_expired"
    private const val K_MESSAGE = "cached_msg"
    private const val K_ID_TOKEN = "fb_id_token"
    private const val K_REFRESH_TOKEN = "fb_refresh_token"
    private const val K_TOKEN_EXP = "fb_token_exp"

    private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
    private val http = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .build()

    private val executor = Executors.newSingleThreadScheduledExecutor()
    private var pollFuture: ScheduledFuture<*>? = null

    private val _state = MutableStateFlow<LicenseState>(LicenseState.Allowed("Active", LIFETIME_MS))
    val state: StateFlow<LicenseState> = _state.asStateFlow()

    private val _updateInfo = MutableStateFlow<AppUpdateInfo?>(null)
    val updateInfo: StateFlow<AppUpdateInfo?> = _updateInfo.asStateFlow()

    @Volatile
    private var dismissedVersionKey: String = ""

    fun dismissOptionalUpdate() {
        val cur = _updateInfo.value ?: return
        dismissedVersionKey = "${cur.latestVersionCode}_${cur.latestVersion}"
        _updateInfo.value = null
    }

    @Volatile
    private var appContext: Context? = null

    @Volatile
    var deviceId: String = ""
        private set

    @Volatile
    private var lastStatusLabel: String = "Active"

    @Synchronized
    fun start(context: Context) {
        val ctx = context.applicationContext
        if (appContext == null) {
            appContext = ctx
            deviceId = buildDeviceId(ctx)
            restoreCachedBlock(ctx)
        }
        if (pollFuture == null || pollFuture?.isCancelled == true) {
            pollFuture = executor.scheduleWithFixedDelay(
                { runCatching { syncNow() } },
                0L,
                POLL_SECONDS,
                TimeUnit.SECONDS
            )
        } else {
            touch()
        }
    }

    fun touch() {
        if (appContext == null) return
        executor.execute { runCatching { syncNow() } }
    }

    fun retry() {
        touch()
    }

    fun isAllowed(): Boolean = _state.value !is LicenseState.Blocked

    fun statusSummary(): String = when (val s = _state.value) {
        is LicenseState.Blocked -> if (s.expired) "Expired" else "Blocked"
        is LicenseState.Allowed -> s.label
        LicenseState.Disabled -> "Unlocked"
    }

    private fun buildDeviceId(ctx: Context): String {
        val rawAndroidId = runCatching {
            Settings.Secure.getString(ctx.contentResolver, Settings.Secure.ANDROID_ID)
        }.getOrNull().orEmpty().ifBlank { "unknown" }
        val mfg = sanitizeKey(Build.MANUFACTURER.ifBlank { "android" })
        val mdl = sanitizeKey(Build.MODEL.ifBlank { "device" })
        return "${mfg}_${mdl}_${sanitizeKey(rawAndroidId)}"
    }

    private fun sanitizeKey(raw: String): String =
        raw.trim().replace(Regex("[^A-Za-z0-9_-]"), "_").take(32)

    private fun restoreCachedBlock(ctx: Context) {
        if (deviceId == OWNER_DEVICE_ID) {
            _state.value = LicenseState.Allowed("Owner VIP", LIFETIME_MS)
            lastStatusLabel = "Owner VIP"
            return
        }
        val prefs = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (prefs.getBoolean(K_BLOCKED, false)) {
            val expired = prefs.getBoolean(K_EXPIRED, false)
            val msg = prefs.getString(K_MESSAGE, DEFAULT_LOCK_MSG).orEmpty().ifBlank { DEFAULT_LOCK_MSG }
            _state.value = LicenseState.Blocked(msg, expired = expired)
            lastStatusLabel = if (expired) "Expired" else "Blocked"
        }
    }

    private fun saveBlockCache(ctx: Context, blocked: Boolean, expired: Boolean, message: String) {
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putBoolean(K_BLOCKED, blocked)
            .putBoolean(K_EXPIRED, expired)
            .putString(K_MESSAGE, message)
            .apply()
    }

    private fun buildConfigUrl(token: String?): String {
        val base = "$DB_URL/config/app.json"
        return if (!token.isNullOrBlank()) "$base?auth=${URLEncoder.encode(token, "UTF-8")}" else base
    }

    private fun checkUpdateBroadcast(ctx: Context, token: String) {
        val respPair = runCatching {
            val req = Request.Builder().url(buildConfigUrl(token)).get().build()
            http.newCall(req).execute().use { resp -> resp.code to resp.body?.string().orEmpty() }
        }.getOrNull() ?: return
        if (respPair.first !in 200..299) return
        val raw = respPair.second.trim()
        if (raw.isEmpty() || raw == "null") {
            _updateInfo.value = null
            return
        }
        val obj = runCatching { JsonParser.parseString(raw).asJsonObject }.getOrNull() ?: return
        val active = obj.get("updateActive")?.takeIf { !it.isJsonNull }?.asBoolean ?: false
        if (!active) {
            _updateInfo.value = null
            return
        }
        val latestVer = obj.get("latestVersion")?.takeIf { !it.isJsonNull }?.asString.orEmpty().trim()
        val latestCode = obj.get("latestVersionCode")?.takeIf { !it.isJsonNull }?.asInt ?: 0
        val url = obj.get("downloadUrl")?.takeIf { !it.isJsonNull }?.asString.orEmpty().trim()
        val msg = obj.get("updateMessage")?.takeIf { !it.isJsonNull }?.asString.orEmpty().trim()
            .ifBlank { "A new version of Sara is available! Tap Update Now to install." }
        val force = obj.get("forceUpdate")?.takeIf { !it.isJsonNull }?.asBoolean ?: false

        val pkgInfo = runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0) }.getOrNull()
        val currentCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            pkgInfo?.longVersionCode?.toInt() ?: 0
        } else {
            @Suppress("DEPRECATION")
            pkgInfo?.versionCode ?: 0
        }
        val currentVer = pkgInfo?.versionName.orEmpty().trim()
        val isNewer = (latestCode > 0 && latestCode > currentCode) ||
            (latestCode == 0 && latestVer.isNotBlank() && latestVer != currentVer)

        if (!isNewer) {
            _updateInfo.value = null
            return
        }
        val key = "${latestCode}_$latestVer"
        if (!force && dismissedVersionKey == key) {
            _updateInfo.value = null
            return
        }
        _updateInfo.value = AppUpdateInfo(
            latestVersion = latestVer.ifBlank { "v$latestCode" },
            latestVersionCode = latestCode,
            downloadUrl = url,
            message = msg,
            forceUpdate = force
        )
    }

    private fun buildDeviceUrl(token: String?): String {
        val enc = URLEncoder.encode(deviceId, "UTF-8")
        val base = "$DB_URL/devices/$enc.json"
        return if (!token.isNullOrBlank()) "$base?auth=${URLEncoder.encode(token, "UTF-8")}" else base
    }

    private fun getCachedOrRefreshedToken(ctx: Context): String {
        val prefs = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val cached = prefs.getString(K_ID_TOKEN, "").orEmpty()
        val exp = prefs.getLong(K_TOKEN_EXP, 0L)
        if (cached.isNotBlank() && System.currentTimeMillis() < exp) {
            return cached
        }
        val refresh = prefs.getString(K_REFRESH_TOKEN, "").orEmpty()
        if (refresh.isNotBlank()) {
            runCatching {
                val form = FormBody.Builder()
                    .add("grant_type", "refresh_token")
                    .add("refresh_token", refresh)
                    .build()
                val req = Request.Builder()
                    .url("https://securetoken.googleapis.com/v1/token?key=$WEB_API_KEY")
                    .post(form)
                    .build()
                http.newCall(req).execute().use { resp ->
                    if (resp.isSuccessful) {
                        val obj = JsonParser.parseString(resp.body?.string().orEmpty()).asJsonObject
                        val idTok = obj.get("id_token")?.asString.orEmpty()
                        val refTok = obj.get("refresh_token")?.asString ?: refresh
                        val expiresIn = obj.get("expires_in")?.asLong ?: 3600L
                        if (idTok.isNotBlank()) {
                            prefs.edit()
                                .putString(K_ID_TOKEN, idTok)
                                .putString(K_REFRESH_TOKEN, refTok)
                                .putLong(K_TOKEN_EXP, System.currentTimeMillis() + (expiresIn - 120L) * 1000L)
                                .apply()
                            return idTok
                        }
                    }
                }
            }
        }
        return ""
    }

    private fun signInAnonymously(ctx: Context): String {
        return runCatching {
            val body = """{"returnSecureToken":true}""".toRequestBody(JSON_MEDIA)
            val req = Request.Builder()
                .url("https://identitytoolkit.googleapis.com/v1/accounts:signUp?key=$WEB_API_KEY")
                .post(body)
                .build()
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use ""
                val obj = JsonParser.parseString(resp.body?.string().orEmpty()).asJsonObject
                val idTok = obj.get("idToken")?.asString.orEmpty()
                val refTok = obj.get("refreshToken")?.asString.orEmpty()
                val expiresIn = obj.get("expiresIn")?.asLong ?: 3600L
                if (idTok.isNotBlank()) {
                    ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
                        .putString(K_ID_TOKEN, idTok)
                        .putString(K_REFRESH_TOKEN, refTok)
                        .putLong(K_TOKEN_EXP, System.currentTimeMillis() + (expiresIn - 120L) * 1000L)
                        .apply()
                }
                idTok
            }
        }.getOrDefault("")
    }

    private fun fetchDeviceRecord(ctx: Context, token: String): Pair<Int, String> {
        val req = Request.Builder().url(buildDeviceUrl(token)).get().build()
        return http.newCall(req).execute().use { resp ->
            resp.code to resp.body?.string().orEmpty()
        }
    }

    private fun patchDeviceRecord(token: String, payload: JsonObject): Int {
        val req = Request.Builder()
            .url(buildDeviceUrl(token))
            .patch(payload.toString().toRequestBody(JSON_MEDIA))
            .build()
        return http.newCall(req).execute().use { it.code }
    }

    private fun syncNow() {
        val ctx = appContext ?: return
        if (deviceId.isBlank()) deviceId = buildDeviceId(ctx)

        var token = getCachedOrRefreshedToken(ctx)
        var (code, raw) = runCatching { fetchDeviceRecord(ctx, token) }.getOrElse {
            // Network offline — keep existing cached state (fail OPEN if never blocked!)
            if (_state.value !is LicenseState.Blocked) {
                lastStatusLabel = "Offline"
                _state.value = LicenseState.Allowed("Offline", LIFETIME_MS)
            }
            return
        }

        if (code == 401 || code == 403) {
            val anonToken = signInAnonymously(ctx)
            if (anonToken.isNotBlank()) {
                token = anonToken
                val retry = runCatching { fetchDeviceRecord(ctx, token) }.getOrNull()
                if (retry != null) {
                    code = retry.first
                    raw = retry.second
                }
            }
        }

        if (code !in 200..299) {
            // Never lock out the user on transient server / auth rule errors unless explicitly blocked before
            if (_state.value !is LicenseState.Blocked) {
                lastStatusLabel = "Active"
                _state.value = LicenseState.Allowed("Active", LIFETIME_MS)
            }
            return
        }

        // Also check Admin's live App Update Broadcast flag (/config/app.json)
        runCatching { checkUpdateBroadcast(ctx, token) }

        val now = System.currentTimeMillis()
        val appVer = runCatching {
            ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName.orEmpty()
        }.getOrDefault("0.166.0")
        val userName = runCatching { H4XPreferences(ctx).getUserName() }.getOrDefault("User")
        val isOwner = deviceId == OWNER_DEVICE_ID

        val heartbeat = JsonObject().apply {
            addProperty("deviceId", deviceId)
            addProperty("userName", userName)
            addProperty("model", Build.MODEL.orEmpty())
            addProperty("manufacturer", Build.MANUFACTURER.orEmpty())
            addProperty("androidVersion", Build.VERSION.RELEASE.orEmpty())
            addProperty("appVersion", appVer)
            addProperty("online", true)
            addProperty("lastSeenAtMs", now)
        }

        val trimmed = raw.trim()
        if (trimmed.isEmpty() || trimmed == "null") {
            // First launch: auto-register as ACTIVE + LIFETIME so anyone installs & runs immediately!
            heartbeat.addProperty("active", true)
            heartbeat.addProperty("status", if (isOwner) "owner" else "active")
            heartbeat.addProperty("expiryTimestampMs", LIFETIME_MS)
            heartbeat.addProperty("customMessage", DEFAULT_LOCK_MSG)
            runCatching { patchDeviceRecord(token, heartbeat) }
            saveBlockCache(ctx, blocked = false, expired = false, message = "")
            val lbl = if (isOwner) "Owner VIP" else "Active"
            lastStatusLabel = lbl
            _state.value = LicenseState.Allowed(lbl, LIFETIME_MS)
            return
        }

        // Device exists in Aanya Admin — send heartbeat (does NOT overwrite active/status/expiry!)
        runCatching { patchDeviceRecord(token, heartbeat) }

        val obj = runCatching { JsonParser.parseString(trimmed).asJsonObject }.getOrNull() ?: return
        val statusStr = obj.get("status")?.takeIf { !it.isJsonNull }?.asString.orEmpty().lowercase()
        val activeFlag = obj.get("active")?.takeIf { !it.isJsonNull }?.asBoolean ?: true
        val expiryMs = obj.get("expiryTimestampMs")?.takeIf { !it.isJsonNull }?.asLong ?: LIFETIME_MS
        val customMsg = obj.get("customMessage")?.takeIf { !it.isJsonNull }?.asString
            ?.trim().orEmpty().ifBlank { DEFAULT_LOCK_MSG }

        if (isOwner || statusStr == "owner") {
            saveBlockCache(ctx, blocked = false, expired = false, message = "")
            lastStatusLabel = "Owner VIP"
            _state.value = LicenseState.Allowed("Owner VIP", LIFETIME_MS)
            return
        }

        val isBlocked = !activeFlag || statusStr == "blocked"
        val isExpired = expiryMs > 0L && expiryMs <= now

        if (isBlocked || isExpired) {
            saveBlockCache(ctx, blocked = true, expired = isExpired && !isBlocked, message = customMsg)
            lastStatusLabel = if (isBlocked) "Blocked" else "Expired"
            _state.value = LicenseState.Blocked(customMsg, expired = isExpired && !isBlocked)
        } else {
            saveBlockCache(ctx, blocked = false, expired = false, message = "")
            val label = if (expiryMs >= LIFETIME_MS - 86_400_000L) {
                "Lifetime"
            } else {
                val daysLeft = ((expiryMs - now) / 86_400_000L).coerceAtLeast(0L)
                "${daysLeft}d left"
            }
            lastStatusLabel = label
            _state.value = LicenseState.Allowed(label, expiryMs)
        }
    }
}
