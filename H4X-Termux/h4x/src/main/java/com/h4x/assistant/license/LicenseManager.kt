package com.h4x.assistant.license

import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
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
import kotlin.math.ceil

data class Prices(val month: Long, val year: Long, val lifetime: Long)

sealed class LicenseState {
    data object Disabled : LicenseState()
    data object Loading : LicenseState()
    data class Allowed(
        val plan: String,
        val expiresAtMs: Long?,
        val notice: String,
        val isTrial: Boolean = false
    ) : LicenseState()
    data class Blocked(val message: String) : LicenseState()
    data class UpdateRequired(val latest: String, val url: String, val notice: String) : LicenseState()
    data class NeedsPro(
        val prices: Prices,
        val payInfo: String,
        val expired: Boolean,
        val wasTrial: Boolean = false
    ) : LicenseState()
    data class Offline(val message: String) : LicenseState()
}

/**
 * Real-time server-side license & activation control backed by Cloud Firestore.
 * - First launch automatically registers the device with status="active", plan="free".
 * - Admin can activate / deactivate (block) any user in real time from the private Admin APK or Web Panel.
 * - Admin can grant exact day counts (+1d, +7d, +15d, +30d, +90d, +365d, custom X days, Lifetime)
 *   and configure defaultTrialDays globally for all new users.
 * - Works automatically when app/google-services.json is present, OR with dynamic FirebaseOptions saved via configureFirebase().
 */
object LicenseManager {

    private const val PREFS = "h4x_license"
    private const val K_DECISION = "decision"
    private const val K_MESSAGE = "message"
    private const val K_LAST_OK = "last_ok"
    private const val K_OFFSET = "offset"
    private const val K_FB_PROJECT = "fb_project_id"
    private const val K_FB_API_KEY = "fb_api_key"
    private const val K_FB_APP_ID = "fb_app_id"
    private const val DAY_MS = 86_400_000L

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

    /** Human-readable status summary for Settings UI. */
    fun statusSummary(): String = when (val s = _state.value) {
        is LicenseState.Disabled -> "Local mode"
        is LicenseState.Loading -> "Checking…"
        is LicenseState.Blocked -> "Blocked"
        is LicenseState.UpdateRequired -> "Update needed"
        is LicenseState.NeedsPro -> if (s.wasTrial) "Trial expired" else if (s.expired) "Pro expired" else "Pro required"
        is LicenseState.Offline -> "Offline"
        is LicenseState.Allowed -> when {
            s.plan == "lifetime" -> "Lifetime Pro"
            s.expiresAtMs != null -> {
                val days = daysUntil(s.expiresAtMs)
                val tag = if (s.isTrial) "Trial" else "Pro"
                "$tag · ${days}d left"
            }
            s.plan == "cached" -> "Active (cached)"
            else -> "Active · Free"
        }
    }

    /** Remaining days until [expiresAtMs], rounded up cleanly (0 if expired). */
    fun daysUntil(expiresAtMs: Long?): Long {
        if (expiresAtMs == null) return -1L
        val diff = expiresAtMs - nowMs()
        if (diff <= 0L) return 0L
        return ceil(diff.toDouble() / DAY_MS.toDouble()).toLong().coerceAtLeast(1L)
    }

    /** Allows dynamic Firebase config when google-services.json isn't bundled. */
    @Synchronized
    fun configureFirebase(context: Context, projectId: String, apiKey: String, appId: String) {
        val ctx = context.applicationContext
        appCtx = ctx
        val p = prefs() ?: return
        p.edit()
            .putString(K_FB_PROJECT, projectId.trim())
            .putString(K_FB_API_KEY, apiKey.trim())
            .putString(K_FB_APP_ID, appId.trim())
            .apply()
        started = false
        cfgReg?.remove(); userReg?.remove()
        cfg = null; user = null
        db = null
        start(ctx)
    }

    @Synchronized
    fun start(context: Context) {
        if (started) return
        started = true
        val ctx = context.applicationContext
        appCtx = ctx
        val ready = ensureFirebaseInitialized(ctx)
        if (!ready) {
            _state.value = LicenseState.Disabled
            return
        }
        deviceId = computeDeviceId(ctx)
        db = runCatching { FirebaseFirestore.getInstance() }.getOrNull()
        if (db == null) {
            _state.value = LicenseState.Disabled
            return
        }
        val p = prefs()
        if (p?.getString(K_DECISION, "") == "blocked") {
            _state.value = LicenseState.Blocked(p.getString(K_MESSAGE, "").orEmpty().ifBlank { DEFAULT_BLOCK })
        }
        connect()
    }

    private fun ensureFirebaseInitialized(ctx: Context): Boolean {
        if (runCatching { FirebaseApp.getApps(ctx).isNotEmpty() }.getOrDefault(false)) {
            return true
        }
        val p = prefs() ?: return false
        val projectId = p.getString(K_FB_PROJECT, "").orEmpty().trim()
        val apiKey = p.getString(K_FB_API_KEY, "").orEmpty().trim()
        val appId = p.getString(K_FB_APP_ID, "").orEmpty().trim()
        if (projectId.isEmpty() || apiKey.isEmpty() || appId.isEmpty()) return false
        return runCatching {
            val opts = FirebaseOptions.Builder()
                .setProjectId(projectId)
                .setApiKey(apiKey)
                .setApplicationId(appId)
                .setAuthDomain("$projectId.firebaseapp.com")
                .build()
            FirebaseApp.initializeApp(ctx, opts) != null
        }.getOrDefault(false)
    }

    fun retry() {
        if (db == null) {
            appCtx?.let {
                started = false
                start(it)
            }
            return
        }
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
        val createdAtMs = u.getTimestamp("createdAt")?.toDate()?.time
        val exp = u.getTimestamp("expiresAt")?.toDate()?.time
        val now = nowMs()

        val isPaidPlan = plan == "lifetime" || plan.startsWith("pro")
        val isPro = plan == "lifetime" || (isPaidPlan && exp != null && exp > now)
        val paidExpired = !isPro && isPaidPlan

        // Optional global free trial duration configured by Admin in config/app.defaultTrialDays
        val defaultTrialDays = (c.getLong("defaultTrialDays") ?: 0L).coerceAtLeast(0L)
        val trialEndMs: Long? = if (!isPaidPlan && defaultTrialDays > 0L && createdAtMs != null) {
            createdAtMs + defaultTrialDays * DAY_MS
        } else null
        val trialExpired = trialEndMs != null && now >= trialEndMs
        val effectiveExp = if (isPro) exp else trialEndMs
        val inTrial = !isPro && trialEndMs != null && !trialExpired

        val graceMs = (c.getLong("graceHours") ?: 72L) * 3_600_000L
        val lastOk = p?.getLong(K_LAST_OK, 0L) ?: 0L
        val notice = c.getString("notice").orEmpty()
        val minVersion = c.getLong("minVersionCode") ?: 0L
        val requirePro = c.getBoolean("requirePro") == true
        val blockMsg = c.getString("blockedMessage").orEmpty().ifBlank { DEFAULT_BLOCK }
        val prices = Prices(
            c.getLong("priceMonth") ?: 0L,
            c.getLong("priceYear") ?: 0L,
            c.getLong("priceLifetime") ?: 0L
        )
        val payInfo = c.getString("payInfo").orEmpty()

        val next: LicenseState = when {
            status == "blocked" -> LicenseState.Blocked(blockMsg)
            !fromServer && now - lastOk > graceMs ->
                LicenseState.Offline("No internet connection recently. Please turn on internet and try again.")
            minVersion > versionCode() -> LicenseState.UpdateRequired(
                c.getString("latestVersionName").orEmpty(),
                c.getString("apkUrl").orEmpty(),
                notice
            )
            paidExpired -> LicenseState.NeedsPro(prices, payInfo, expired = true, wasTrial = false)
            trialExpired -> LicenseState.NeedsPro(prices, payInfo, expired = true, wasTrial = true)
            requirePro && !isPro && !inTrial -> LicenseState.NeedsPro(prices, payInfo, expired = false, wasTrial = false)
            else -> LicenseState.Allowed(plan, effectiveExp, notice, isTrial = inTrial)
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

    private const val DEFAULT_BLOCK = "Your access has been deactivated by Admin."
}
