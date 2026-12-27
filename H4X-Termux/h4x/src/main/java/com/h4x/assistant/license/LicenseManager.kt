package com.h4x.assistant.license

import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.DatabaseReference
import com.google.firebase.database.FirebaseDatabase
import com.google.firebase.database.ServerValue
import com.google.firebase.database.ValueEventListener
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
 * Real-time server-side license & activation control backed by Firebase Realtime Database.
 * - First launch automatically registers the device under /users/{deviceId} with status="active", plan="free".
 * - Admin can activate / deactivate (block) any user in real time from the private Sara Admin APK.
 * - Admin can grant exact day counts (+1d, +7d, +15d, +30d, +90d, +365d, custom X days, Lifetime)
 *   and configure defaultTrialDays globally under /config/app.
 * - Uses /.info/serverTimeOffset so users cannot bypass expiry by changing phone date/time.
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
    private const val K_FB_DB_URL = "fb_db_url"
    private const val DAY_MS = 86_400_000L

    private val _state = MutableStateFlow<LicenseState>(LicenseState.Loading)
    val state: StateFlow<LicenseState> = _state.asStateFlow()

    @Volatile private var started = false
    private var appCtx: Context? = null
    private var rootRef: DatabaseReference? = null
    private var cfgSnap: DataSnapshot? = null
    private var userSnap: DataSnapshot? = null
    private var cfgListener: ValueEventListener? = null
    private var userListener: ValueEventListener? = null
    private var offsetListener: ValueEventListener? = null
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

    fun daysUntil(expiresAtMs: Long?): Long {
        if (expiresAtMs == null) return -1L
        val diff = expiresAtMs - nowMs()
        if (diff <= 0L) return 0L
        return ceil(diff.toDouble() / DAY_MS.toDouble()).toLong().coerceAtLeast(1L)
    }

    @Synchronized
    fun configureFirebase(
        context: Context,
        projectId: String,
        apiKey: String,
        appId: String,
        databaseUrl: String = ""
    ) {
        val ctx = context.applicationContext
        appCtx = ctx
        prefs()?.edit()
            ?.putString(K_FB_PROJECT, projectId.trim())
            ?.putString(K_FB_API_KEY, apiKey.trim())
            ?.putString(K_FB_APP_ID, appId.trim())
            ?.putString(K_FB_DB_URL, databaseUrl.trim())
            ?.apply()
        detach()
        started = false
        cfgSnap = null; userSnap = null
        rootRef = null
        start(ctx)
    }

    @Synchronized
    fun start(context: Context) {
        if (started) return
        started = true
        val ctx = context.applicationContext
        appCtx = ctx
        if (!ensureFirebaseInitialized(ctx)) {
            _state.value = LicenseState.Disabled
            return
        }
        deviceId = computeDeviceId(ctx)
        rootRef = runCatching { FirebaseDatabase.getInstance().reference }.getOrNull()
        if (rootRef == null) {
            _state.value = LicenseState.Disabled
            return
        }
        runCatching { FirebaseDatabase.getInstance().setPersistenceEnabled(true) }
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
        val dbUrl = p.getString(K_FB_DB_URL, "").orEmpty().trim()
        if (projectId.isEmpty() || apiKey.isEmpty() || appId.isEmpty()) return false
        return runCatching {
            val builder = FirebaseOptions.Builder()
                .setProjectId(projectId)
                .setApiKey(apiKey)
                .setApplicationId(appId)
            if (dbUrl.isNotEmpty()) builder.setDatabaseUrl(dbUrl)
            FirebaseApp.initializeApp(ctx, builder.build()) != null
        }.getOrDefault(false)
    }

    fun retry() {
        if (rootRef == null) {
            appCtx?.let {
                started = false
                start(it)
            }
            return
        }
        detach()
        cfgSnap = null; userSnap = null
        if (_state.value !is LicenseState.Blocked) _state.value = LicenseState.Loading
        connect()
    }

    fun touch() {
        val root = rootRef ?: return
        if (deviceId.isEmpty() || FirebaseAuth.getInstance().currentUser == null) return
        val existing = userSnap
        if (existing != null && existing.exists()) {
            root.child("users").child(deviceId).updateChildren(
                mapOf(
                    "lastSeen" to ServerValue.TIMESTAMP,
                    "appVersion" to versionName(),
                    "deviceName" to deviceName()
                )
            )
        }
    }

    private fun detach() {
        val root = rootRef ?: return
        cfgListener?.let { root.child("config").child("app").removeEventListener(it) }
        userListener?.let { root.child("users").child(deviceId).removeEventListener(it) }
        offsetListener?.let { root.child(".info").child("serverTimeOffset").removeEventListener(it) }
        cfgListener = null
        userListener = null
        offsetListener = null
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
        val root = rootRef ?: return
        detach()

        offsetListener = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                val offset = (snapshot.value as? Number)?.toLong() ?: 0L
                prefs()?.edit()?.putLong(K_OFFSET, offset)?.apply()
                recompute()
            }
            override fun onCancelled(error: DatabaseError) {}
        }
        root.child(".info").child("serverTimeOffset").addValueEventListener(offsetListener!!)

        cfgListener = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                cfgSnap = snapshot
                recompute()
            }
            override fun onCancelled(error: DatabaseError) {
                if (error.code == DatabaseError.PERMISSION_DENIED) {
                    _state.value = LicenseState.Offline("Database denied access. Please contact Admin.")
                }
            }
        }
        root.child("config").child("app").addValueEventListener(cfgListener!!)

        userListener = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                userSnap = snapshot
                if (!snapshot.exists()) {
                    createUser()
                } else {
                    prefs()?.edit()?.putLong(K_LAST_OK, nowMs())?.apply()
                }
                recompute()
            }
            override fun onCancelled(error: DatabaseError) {
                if (error.code == DatabaseError.PERMISSION_DENIED) {
                    _state.value = LicenseState.Offline("Server denied access. Please contact Admin.")
                }
            }
        }
        root.child("users").child(deviceId).addValueEventListener(userListener!!)
    }

    private fun createUser() {
        if (creating) return
        val root = rootRef ?: return
        creating = true
        val data = mapOf<String, Any>(
            "plan" to "free",
            "status" to "active",
            "createdAt" to ServerValue.TIMESTAMP,
            "lastSeen" to ServerValue.TIMESTAMP,
            "appVersion" to versionName(),
            "deviceName" to deviceName()
        )
        root.child("users").child(deviceId).setValue(data)
            .addOnCompleteListener { creating = false }
    }

    @Synchronized
    private fun recompute() {
        val c = cfgSnap ?: return
        val u = userSnap ?: return
        if (!u.exists()) return

        val now = nowMs()
        val status = u.child("status").getValue(String::class.java) ?: "active"
        val plan = u.child("plan").getValue(String::class.java) ?: "free"
        val createdAtMs = u.asLongOrNull("createdAt")
        val exp = u.asLongOrNull("expiresAt")

        val isPaidPlan = plan == "lifetime" || plan.startsWith("pro")
        val isPro = plan == "lifetime" || (isPaidPlan && exp != null && exp > now)
        val paidExpired = !isPro && isPaidPlan

        val defaultTrialDays = (c.asLongOrNull("defaultTrialDays") ?: 0L).coerceAtLeast(0L)
        val trialEndMs: Long? = if (!isPaidPlan && defaultTrialDays > 0L && createdAtMs != null) {
            createdAtMs + defaultTrialDays * DAY_MS
        } else null
        val trialExpired = trialEndMs != null && now >= trialEndMs
        val effectiveExp = if (isPro) exp else trialEndMs
        val inTrial = !isPro && trialEndMs != null && !trialExpired

        val notice = c.child("notice").getValue(String::class.java).orEmpty()
        val minVersion = c.asLongOrNull("minVersionCode") ?: 0L
        val requirePro = c.child("requirePro").getValue(Boolean::class.java) == true
        val blockMsg = c.child("blockedMessage").getValue(String::class.java).orEmpty().ifBlank { DEFAULT_BLOCK }
        val prices = Prices(
            c.asLongOrNull("priceMonth") ?: 0L,
            c.asLongOrNull("priceYear") ?: 0L,
            c.asLongOrNull("priceLifetime") ?: 0L
        )
        val payInfo = c.child("payInfo").getValue(String::class.java).orEmpty()

        val next: LicenseState = when {
            status == "blocked" -> LicenseState.Blocked(blockMsg)
            minVersion > versionCode() -> LicenseState.UpdateRequired(
                c.child("latestVersionName").getValue(String::class.java).orEmpty(),
                c.child("apkUrl").getValue(String::class.java).orEmpty(),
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
        prefs()?.edit()
            ?.putString(K_DECISION, decision)
            ?.putString(K_MESSAGE, (next as? LicenseState.Blocked)?.message.orEmpty())
            ?.putLong(K_LAST_OK, now)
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

    private fun DataSnapshot.asLongOrNull(key: String): Long? =
        (child(key).value as? Number)?.toLong()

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
