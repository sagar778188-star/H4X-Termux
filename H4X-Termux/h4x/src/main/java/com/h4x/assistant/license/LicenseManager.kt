package com.h4x.assistant.license

import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.Source
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.security.MessageDigest

data class Prices(val month: Long, val year: Long, val lifetime: Long)

sealed class LicenseState {
    data object Disabled : LicenseState()
    data object Loading : LicenseState()
    data class Allowed(val plan: String, val expiresAtMs: Long?, val notice: String) : LicenseState()
    data class Blocked(val message: String) : LicenseState()
    data class UpdateRequired(val latest: String, val url: String, val notice: String) : LicenseState()
    data class NeedsPro(val prices: Prices, val payInfo: String, val expired: Boolean) : LicenseState()
    data class Offline(val message: String) : LicenseState()
}

/**
 * Server-side controlled access (block / plan / forced update) backed by Firestore.
 * If Firebase is not configured (no google-services.json) the gate is Disabled and the app works normally.
 * All decisions (plan, status, expiry) live on the server; the app can only read them.
 */
object LicenseManager {

    private const val PREFS = "h4x_license"
    private const val K_DECISION = "decision"
    private const val K_MESSAGE = "message"
    private const val K_LAST_OK = "last_ok"
    private const val K_OFFSET = "offset"

    private val _state = MutableStateFlow<LicenseState>(LicenseState.Loading)
    val state: StateFlow<LicenseState> = _state.asStateFlow()

    @Volatile private var started = false
    private var appCtx: Context? = null
    private var db: FirebaseFirestore? = null
    private var cfg: DocumentSnapshot? = null
    private var user: DocumentSnapshot? = null
    private var cfgReg: ListenerRegistration? = null
    private var userReg: ListenerRegistration? = null
    private var creating = false
    private val main = Handler(Looper.getMainLooper())

    @Volatile var deviceId: String = ""
        private set

    fun isAllowed(): Boolean = when (_state.value) {
        is LicenseState.Disabled, is LicenseState.Allowed -> true
        is LicenseState.Loading -> prefs()?.getString(K_DECISION, "") == "allowed"
        else -> false
    }

    @Synchronized
    fun start(context: Context) {
        if (started) return
        started = true
        val ctx = context.applicationContext
        appCtx = ctx
        if (runCatching { FirebaseApp.getApps(ctx).isEmpty() }.getOrDefault(true)) {
            _state.value = LicenseState.Disabled
            return
        }
        deviceId = computeDeviceId(ctx)
        db = FirebaseFirestore.getInstance()
        val p = prefs()
        if (p?.getString(K_DECISION, "") == "blocked") {
            _state.value = LicenseState.Blocked(p.getString(K_MESSAGE, "").orEmpty().ifBlank { DEFAULT_BLOCK })
        }
        connect()
    }

    fun retry() {
        if (db == null) return
        cfgReg?.remove(); userReg?.remove()
        cfg = null; user = null
        if (_state.value !is LicenseState.Blocked) _state.value = LicenseState.Loading
        connect()
    }

    fun touch() {
        val d = db ?: return
        if (deviceId.isEmpty() || FirebaseAuth.getInstance().currentUser == null) return
        val ref = d.collection("users").document(deviceId)
        ref.update(
            mapOf(
                "lastSeen" to FieldValue.serverTimestamp(),
                "appVersion" to versionName(),
                "deviceName" to deviceName()
            )
        ).addOnSuccessListener {
            ref.get(Source.SERVER).addOnSuccessListener { s ->
                val ts = s.getTimestamp("lastSeen")
                if (ts != null) {
                    prefs()?.edit()
                        ?.putLong(K_OFFSET, ts.toDate().time - System.currentTimeMillis())
                        ?.putLong(K_LAST_OK, ts.toDate().time)
                        ?.apply()
                    recompute()
                }
            }
        }
    }

    private fun connect() {
        val auth = FirebaseAuth.getInstance()
        if (auth.currentUser != null) {
            attach()
        } else {
            auth.signInAnonymously()
                .addOnSuccessListener { attach() }
                .addOnFailureListener { fallbackOffline() }
        }
        main.postDelayed({ if (_state.value is LicenseState.Loading) fallbackOffline() }, 10_000L)
    }

    private fun attach() {
        val d = db ?: return
        cfgReg = d.collection("config").document("app").addSnapshotListener { s, _ ->
            cfg = s
            recompute()
        }
        userReg = d.collection("users").document(deviceId).addSnapshotListener { s, e ->
            if (e != null) {
                if (e.code == FirebaseFirestoreException.Code.PERMISSION_DENIED) {
                    _state.value = LicenseState.Offline("Server denied access. Please contact the admin.")
                }
                return@addSnapshotListener
            }
            user = s
            if (s != null && !s.exists() && !s.metadata.isFromCache) createUser()
            recompute()
        }
        touch()
    }

    private fun createUser() {
        if (creating) return
        creating = true
        val data = hashMapOf<String, Any>(
            "plan" to "free",
            "status" to "active",
            "createdAt" to FieldValue.serverTimestamp(),
            "lastSeen" to FieldValue.serverTimestamp(),
            "appVersion" to versionName(),
            "deviceName" to deviceName()
        )
        db?.collection("users")?.document(deviceId)?.set(data)
            ?.addOnCompleteListener { creating = false }
    }

    @Synchronized
    private fun recompute() {
        val c = cfg ?: return
        val u = user ?: return
        if (!u.exists()) return

        val fromServer = !u.metadata.isFromCache
        val p = prefs()
        if (fromServer) p?.edit()?.putLong(K_LAST_OK, nowMs())?.apply()

        val status = u.getString("status") ?: "active"
        val plan = u.getString("plan") ?: "free"
        val exp = u.getTimestamp("expiresAt")?.toDate()?.time
        val now = nowMs()
        val isPro = plan == "lifetime" ||
            ((plan == "pro_month" || plan == "pro_year") && exp != null && exp > now)
        val expired = !isPro && (plan == "pro_month" || plan == "pro_year")

        val graceMs = (c.getLong("graceHours") ?: 72L) * 3_600_000L
        val lastOk = p?.getLong(K_LAST_OK, 0L) ?: 0L
        val notice = c.getString("notice").orEmpty()
        val minVersion = c.getLong("minVersionCode") ?: 0L
        val requirePro = c.getBoolean("requirePro") == true
        val blockMsg = c.getString("blockedMessage").orEmpty().ifBlank { DEFAULT_BLOCK }

        val next: LicenseState = when {
            status == "blocked" -> LicenseState.Blocked(blockMsg)
            !fromServer && now - lastOk > graceMs ->
                LicenseState.Offline("No internet connection recently. Please turn on internet and try again.")
            minVersion > versionCode() -> LicenseState.UpdateRequired(
                c.getString("latestVersionName").orEmpty(),
                c.getString("apkUrl").orEmpty(),
                notice
            )
            requirePro && !isPro -> LicenseState.NeedsPro(
                Prices(
                    c.getLong("priceMonth") ?: 0L,
                    c.getLong("priceYear") ?: 0L,
                    c.getLong("priceLifetime") ?: 0L
                ),
                c.getString("payInfo").orEmpty(),
                expired
            )
            else -> LicenseState.Allowed(plan, exp, notice)
        }
        _state.value = next

        val decision = when (next) {
            is LicenseState.Blocked -> "blocked"
            is LicenseState.Allowed -> "allowed"
            else -> "other"
        }
        p?.edit()?.putString(K_DECISION, decision)
            ?.putString(K_MESSAGE, (next as? LicenseState.Blocked)?.message.orEmpty())
            ?.apply()
    }

    private fun fallbackOffline() {
        val p = prefs()
        val now = nowMs()
        val lastOk = p?.getLong(K_LAST_OK, 0L) ?: 0L
        val graceMs = 72L * 3_600_000L
        _state.value = if (p?.getString(K_DECISION, "") == "allowed" && now - lastOk < graceMs) {
            LicenseState.Allowed("cached", null, "")
        } else {
            LicenseState.Offline("Internet is required on first launch or after an extended offline period. Turn on internet and try again.")
        }
    }

    private fun prefs() = appCtx?.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun nowMs(): Long = System.currentTimeMillis() + (prefs()?.getLong(K_OFFSET, 0L) ?: 0L)

    private fun computeDeviceId(ctx: Context): String {
        val aid = Settings.Secure.getString(ctx.contentResolver, Settings.Secure.ANDROID_ID).orEmpty()
            .ifBlank { "unknown" }
        val bytes = MessageDigest.getInstance("SHA-256").digest("h4x|$aid|v1".toByteArray())
        return bytes.joinToString("") { "%02x".format(it) }
    }

    private fun versionCode(): Long {
        val ctx = appCtx ?: return 0L
        return runCatching {
            val pi = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
            if (Build.VERSION.SDK_INT >= 28) pi.longVersionCode else @Suppress("DEPRECATION") pi.versionCode.toLong()
        }.getOrDefault(0L)
    }

    private fun versionName(): String {
        val ctx = appCtx ?: return ""
        return runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName.orEmpty() }
            .getOrDefault("").take(40)
    }

    private fun deviceName(): String = (Build.MANUFACTURER + " " + Build.MODEL).trim().take(50)

    private const val DEFAULT_BLOCK = "Your access has been blocked."
}
