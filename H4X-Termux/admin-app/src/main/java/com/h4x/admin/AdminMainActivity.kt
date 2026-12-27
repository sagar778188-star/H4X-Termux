package com.h4x.admin

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthUserCollisionException
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.FirebaseDatabase
import com.google.firebase.database.ValueEventListener
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.ceil

private val BgDark = Color(0xFF070B12)
private val SurfaceCard = Color(0xFF101826)
private val SurfaceElevated = Color(0xFF172235)
private val BorderSubtle = Color(0xFF26354D)
private val AccentCyan = Color(0xFF22C3E6)
private val AccentGreen = Color(0xFF2FBF71)
private val AccentRed = Color(0xFFE5484D)
private val AccentAmber = Color(0xFFF5A524)
private val TextPrimary = Color(0xFFF0F4FA)
private val TextMuted = Color(0xFF8FA0B5)
private const val DAY_MS = 86_400_000L
private const val RTDB_RULES_URL =
    "https://console.firebase.google.com/u/2/project/gen-lang-client-0598976757/database/gen-lang-client-0598976757-default-rtdb/rules"
private val RTDB_RULES_JSON = """{
  "rules": {
    "config": {
      "app": {
        ".read": "auth != null",
        ".write": "auth != null && auth.token.email_verified === true && auth.token.email === 'sagar76673268@gmail.com'"
      }
    },
    "users": {
      ".read": "auth != null && auth.token.email_verified === true && auth.token.email === 'sagar76673268@gmail.com'",
      "${'$'}deviceId": {
        ".read": "auth != null",
        ".write": "auth != null && ((auth.token.email_verified === true && auth.token.email === 'sagar76673268@gmail.com') || (!data.exists() && ${'$'}deviceId.matches(/^[0-9a-f]{64}${'$'}/) && newData.child('plan').val() === 'free' && newData.child('status').val() === 'active' && newData.child('createdAt').isNumber() && newData.child('lastSeen').isNumber() && newData.child('appVersion').isString() && newData.child('appVersion').val().length < 41 && newData.child('deviceName').isString() && newData.child('deviceName').val().length < 61) || (data.exists() && newData.child('plan').val() === data.child('plan').val() && newData.child('status').val() === data.child('status').val() && newData.child('expiresAt').val() === data.child('expiresAt').val() && newData.child('createdAt').val() === data.child('createdAt').val() && newData.child('appVersion').isString() && newData.child('appVersion').val().length < 41 && newData.child('deviceName').isString() && newData.child('deviceName').val().length < 61))"
      }
    },
    "adminNotes": {
      ".read": "auth != null && auth.token.email_verified === true && auth.token.email === 'sagar76673268@gmail.com'",
      ".write": "auth != null && auth.token.email_verified === true && auth.token.email === 'sagar76673268@gmail.com'"
    }
  }
}"""

private data class ManagedUser(
    val id: String,
    val deviceName: String,
    val appVersion: String,
    val status: String,
    val plan: String,
    val createdAtMs: Long?,
    val lastSeenMs: Long?,
    val expiresAtMs: Long?
) {
    val isBlocked: Boolean get() = status == "blocked"
    val isLifetime: Boolean get() = plan == "lifetime"
    val isProActive: Boolean
        get() = isLifetime || (plan.startsWith("pro") && (expiresAtMs ?: 0L) > System.currentTimeMillis())
    val daysLeft: Long?
        get() {
            val exp = expiresAtMs ?: return null
            val diff = exp - System.currentTimeMillis()
            if (diff <= 0L) return 0L
            return ceil(diff.toDouble() / DAY_MS.toDouble()).toLong().coerceAtLeast(1L)
        }
}

private data class GlobalAppConfig(
    val requirePro: Boolean = false,
    val defaultTrialDays: Long = 0L,
    val priceMonth: Long = 0L,
    val priceYear: Long = 0L,
    val priceLifetime: Long = 0L,
    val minVersionCode: Long = 0L,
    val latestVersionName: String = "",
    val apkUrl: String = "",
    val notice: String = "",
    val blockedMessage: String = "",
    val payInfo: String = "",
    val graceHours: Long = 72L
)

private enum class AdminScreen { SETUP, LOGIN, VERIFY_EMAIL, DASHBOARD }

private fun DataSnapshot.asLongOrNull(key: String): Long? =
    (child(key).value as? Number)?.toLong()

class AdminMainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            AdminTheme {
                Surface(modifier = Modifier.fillMaxSize(), color = BgDark) {
                    AdminRoot()
                }
            }
        }
    }
}

@Composable
private fun AdminTheme(content: @Composable () -> Unit) {
    val base = Typography()
    val cleanTypo = Typography(
        displayLarge = base.displayLarge.copy(fontFamily = FontFamily.SansSerif),
        headlineLarge = base.headlineLarge.copy(fontFamily = FontFamily.SansSerif),
        headlineMedium = base.headlineMedium.copy(fontFamily = FontFamily.SansSerif),
        titleLarge = base.titleLarge.copy(fontFamily = FontFamily.SansSerif),
        titleMedium = base.titleMedium.copy(fontFamily = FontFamily.SansSerif),
        bodyLarge = base.bodyLarge.copy(fontFamily = FontFamily.SansSerif),
        bodyMedium = base.bodyMedium.copy(fontFamily = FontFamily.SansSerif),
        bodySmall = base.bodySmall.copy(fontFamily = FontFamily.SansSerif),
        labelLarge = base.labelLarge.copy(fontFamily = FontFamily.SansSerif),
        labelMedium = base.labelMedium.copy(fontFamily = FontFamily.SansSerif),
        labelSmall = base.labelSmall.copy(fontFamily = FontFamily.SansSerif)
    )
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = AccentCyan,
            onPrimary = Color(0xFF04222B),
            background = BgDark,
            onBackground = TextPrimary,
            surface = SurfaceCard,
            onSurface = TextPrimary,
            error = AccentRed
        ),
        typography = cleanTypo,
        content = content
    )
}

@Composable
private fun AdminRoot() {
    val ctx = LocalContext.current
    var screen by remember { mutableStateOf(AdminScreen.LOGIN) }
    var currentUser by remember { mutableStateOf<FirebaseUser?>(null) }
    var initError by remember { mutableStateOf<String?>(null) }
    var savedCfg by remember { mutableStateOf(AdminConfigStore.load(ctx)) }

    LaunchedEffect(Unit) {
        val ready = AdminConfigStore.ensureFirebaseInitialized(ctx)
        if (ready.isSuccess) {
            val user = runCatching { FirebaseAuth.getInstance().currentUser }.getOrNull()
            currentUser = user
            screen = when {
                user == null -> AdminScreen.LOGIN
                !user.isEmailVerified -> AdminScreen.VERIFY_EMAIL
                else -> AdminScreen.DASHBOARD
            }
        } else {
            screen = AdminScreen.SETUP
        }
    }

    when (screen) {
        AdminScreen.SETUP -> SetupScreen(
            initial = savedCfg,
            initialError = initError,
            onSaved = { cfg ->
                val res = AdminConfigStore.reinitializeFirebase(ctx, cfg)
                if (res.isSuccess) {
                    savedCfg = cfg
                    initError = null
                    val user = runCatching { FirebaseAuth.getInstance().currentUser }.getOrNull()
                    currentUser = user
                    screen = when {
                        user == null -> AdminScreen.LOGIN
                        !user.isEmailVerified -> AdminScreen.VERIFY_EMAIL
                        else -> AdminScreen.DASHBOARD
                    }
                } else {
                    initError = res.exceptionOrNull()?.message ?: "Could not initialize Firebase."
                }
            }
        )

        AdminScreen.LOGIN -> LoginScreen(
            defaultEmail = savedCfg.adminEmail,
            onEditConfig = { screen = AdminScreen.SETUP },
            onAuthenticated = { user ->
                currentUser = user
                screen = if (user.isEmailVerified) AdminScreen.DASHBOARD else AdminScreen.VERIFY_EMAIL
            }
        )

        AdminScreen.VERIFY_EMAIL -> VerifyEmailScreen(
            user = currentUser,
            onVerified = { screen = AdminScreen.DASHBOARD },
            onLogout = {
                runCatching { FirebaseAuth.getInstance().signOut() }
                currentUser = null
                screen = AdminScreen.LOGIN
            }
        )

        AdminScreen.DASHBOARD -> DashboardScreen(
            adminEmail = currentUser?.email.orEmpty(),
            onEditConfig = { screen = AdminScreen.SETUP },
            onLogout = {
                runCatching { FirebaseAuth.getInstance().signOut() }
                currentUser = null
                screen = AdminScreen.LOGIN
            }
        )
    }
}

@Composable
private fun SetupScreen(
    initial: AdminFirebaseConfig,
    initialError: String?,
    onSaved: (AdminFirebaseConfig) -> Unit
) {
    var projectId by remember { mutableStateOf(initial.projectId) }
    var apiKey by remember { mutableStateOf(initial.apiKey) }
    var appId by remember { mutableStateOf(initial.appId) }
    var dbUrl by remember { mutableStateOf(initial.databaseUrl) }
    var adminEmail by remember { mutableStateOf(initial.adminEmail) }
    var localErr by remember { mutableStateOf(initialError) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Spacer(Modifier.height(10.dp))
        Text("Sara Admin — Firebase Setup", color = TextPrimary, fontSize = 23.sp, fontWeight = FontWeight.Bold)
        Text(
            "PRIVATE OWNER APP • Connect your Firebase Realtime Database.",
            color = TextMuted,
            fontSize = 13.sp
        )
        if (!localErr.isNullOrBlank()) {
            BannerMsg(localErr.orEmpty(), isError = true)
        }
        AdminTextField(projectId, { projectId = it }, "Firebase Project ID")
        AdminTextField(apiKey, { apiKey = it }, "Firebase API Key")
        AdminTextField(appId, { appId = it }, "Firebase App ID")
        AdminTextField(dbUrl, { dbUrl = it }, "Realtime Database URL (https://...-default-rtdb.firebaseio.com)")
        AdminTextField(adminEmail, { adminEmail = it }, "Admin Email", keyboardType = KeyboardType.Email)
        Button(
            onClick = {
                val cfg = AdminFirebaseConfig(projectId, apiKey, appId, dbUrl, adminEmail)
                if (!cfg.isValid) {
                    localErr = "Project ID, API Key, and App ID are required."
                } else {
                    localErr = null
                    onSaved(cfg)
                }
            },
            modifier = Modifier.fillMaxWidth().height(50.dp),
            shape = RoundedCornerShape(12.dp),
            colors = ButtonDefaults.buttonColors(containerColor = AccentCyan, contentColor = Color(0xFF04222B))
        ) {
            Text("Connect Firebase", fontWeight = FontWeight.Bold, fontSize = 15.sp)
        }
    }
}

@Composable
private fun LoginScreen(
    defaultEmail: String,
    onEditConfig: () -> Unit,
    onAuthenticated: (FirebaseUser) -> Unit
) {
    val ctx = LocalContext.current
    var email by remember { mutableStateOf(defaultEmail) }
    var password by remember { mutableStateOf("") }
    var createMode by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var info by remember { mutableStateOf<String?>(null) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .verticalScroll(rememberScrollState())
            .padding(22.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text("Sara Admin", color = TextPrimary, fontSize = 28.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(6.dp))
        StatusBadge("✓ CONNECTED: gen-lang-client-0598976757", AccentGreen)
        Spacer(Modifier.height(8.dp))
        Text(
            if (createMode) "Create Owner Admin Account" else "Sign In with your Owner Password",
            color = TextMuted,
            fontSize = 13.sp
        )
        Spacer(Modifier.height(22.dp))
        if (!error.isNullOrBlank()) {
            BannerMsg(error.orEmpty(), isError = true)
            Spacer(Modifier.height(10.dp))
        }
        if (!info.isNullOrBlank()) {
            BannerMsg(info.orEmpty(), isError = false)
            Spacer(Modifier.height(10.dp))
        }
        AdminTextField(email, { email = it }, "Admin Email", keyboardType = KeyboardType.Email)
        Spacer(Modifier.height(10.dp))
        AdminTextField(
            password,
            { password = it },
            "Password (min 6 chars)",
            keyboardType = KeyboardType.Password,
            isPassword = true
        )
        Spacer(Modifier.height(16.dp))
        Button(
            onClick = {
                val e = email.trim().lowercase()
                if (e.isBlank() || password.length < 6) {
                    error = "Enter a valid email and password (at least 6 characters)."
                    return@Button
                }
                loading = true
                error = null
                info = null
                val auth = FirebaseAuth.getInstance()
                if (createMode) {
                    auth.createUserWithEmailAndPassword(e, password)
                        .addOnSuccessListener { res ->
                            loading = false
                            val u = res.user
                            if (u != null) {
                                if (!u.isEmailVerified) u.sendEmailVerification()
                                onAuthenticated(u)
                            }
                        }
                        .addOnFailureListener { ex ->
                            if (ex is FirebaseAuthUserCollisionException) {
                                // Account already exists — try signing in automatically with this password!
                                auth.signInWithEmailAndPassword(e, password)
                                    .addOnSuccessListener { res ->
                                        loading = false
                                        val u = res.user
                                        if (u != null) {
                                            if (!u.isEmailVerified) u.sendEmailVerification()
                                            onAuthenticated(u)
                                        }
                                    }
                                    .addOnFailureListener {
                                        loading = false
                                        createMode = false
                                        error = "This account already exists. Enter your password or tap 'Forgot Password?' below to reset it in Gmail."
                                    }
                            } else {
                                loading = false
                                error = ex.localizedMessage ?: "Account creation failed."
                            }
                        }
                } else {
                    auth.signInWithEmailAndPassword(e, password)
                        .addOnSuccessListener { res ->
                            loading = false
                            val u = res.user
                            if (u != null) {
                                if (!u.isEmailVerified) u.sendEmailVerification()
                                onAuthenticated(u)
                            }
                        }
                        .addOnFailureListener { ex ->
                            loading = false
                            error = ex.localizedMessage ?: "Sign in failed. Tap 'Forgot Password?' to reset."
                        }
                }
            },
            enabled = !loading,
            modifier = Modifier.fillMaxWidth().height(50.dp),
            shape = RoundedCornerShape(12.dp),
            colors = ButtonDefaults.buttonColors(containerColor = AccentCyan, contentColor = Color(0xFF04222B))
        ) {
            if (loading) {
                CircularProgressIndicator(color = Color(0xFF04222B), strokeWidth = 2.dp, modifier = Modifier.height(22.dp).width(22.dp))
            } else {
                Text(if (createMode) "Create Admin Account & Send Verify" else "Sign In as Admin", fontWeight = FontWeight.Bold)
            }
        }
        Spacer(Modifier.height(10.dp))
        TextButton(
            onClick = {
                val e = email.trim().lowercase()
                if (e.isBlank()) {
                    error = "Enter your email first."
                    return@TextButton
                }
                error = null
                FirebaseAuth.getInstance().sendPasswordResetEmail(e)
                    .addOnSuccessListener {
                        info = "Password reset link sent to $e! Open Gmail, set a new password, then Sign In here."
                        Toast.makeText(ctx, "Reset email sent!", Toast.LENGTH_SHORT).show()
                    }
                    .addOnFailureListener { ex ->
                        error = ex.localizedMessage ?: "Could not send reset email."
                    }
            }
        ) {
            Text("Forgot Password? Send Reset Email", color = AccentAmber, fontWeight = FontWeight.SemiBold)
        }
        TextButton(onClick = { createMode = !createMode; error = null; info = null }) {
            Text(
                if (createMode) "Already have an account? Sign In" else "First time? Create Admin Account",
                color = AccentCyan
            )
        }
    }
}

@Composable
private fun VerifyEmailScreen(
    user: FirebaseUser?,
    onVerified: () -> Unit,
    onLogout: () -> Unit
) {
    val ctx = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var msg by remember { mutableStateOf("We sent a verification link to your Gmail. Tap the link once and come right back — this screen will unlock automatically!") }
    var busy by remember { mutableStateOf(false) }

    fun checkVerified(silent: Boolean = false) {
        val u = user ?: return
        if (!silent) busy = true
        u.reload().addOnSuccessListener {
            u.getIdToken(true).addOnSuccessListener {
                busy = false
                if (u.isEmailVerified) {
                    onVerified()
                } else if (!silent) {
                    msg = "Still not verified yet. Open Gmail and tap the link first."
                }
            }.addOnFailureListener {
                busy = false
                if (!silent) msg = it.localizedMessage ?: "Token refresh failed."
            }
        }.addOnFailureListener {
            busy = false
            if (!silent) msg = it.localizedMessage ?: "Reload failed."
        }
    }

    DisposableEffect(lifecycleOwner, user) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) checkVerified(silent = true)
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text("Verify Admin Email", color = TextPrimary, fontSize = 24.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(8.dp))
        Text(user?.email.orEmpty(), color = AccentCyan, fontSize = 14.sp)
        Spacer(Modifier.height(14.dp))
        BannerMsg(msg, isError = false)
        Spacer(Modifier.height(18.dp))
        Button(
            onClick = { checkVerified(silent = false) },
            enabled = !busy,
            modifier = Modifier.fillMaxWidth().height(48.dp),
            shape = RoundedCornerShape(12.dp),
            colors = ButtonDefaults.buttonColors(containerColor = AccentGreen, contentColor = Color(0xFF042214))
        ) {
            Text("I Verified — Continue", fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.height(8.dp))
        OutlinedButton(
            onClick = {
                user?.sendEmailVerification()
                    ?.addOnSuccessListener { Toast.makeText(ctx, "Verification email sent!", Toast.LENGTH_SHORT).show() }
                    ?.addOnFailureListener { Toast.makeText(ctx, it.localizedMessage ?: "Failed", Toast.LENGTH_SHORT).show() }
            },
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp),
            border = BorderStroke(1.dp, BorderSubtle)
        ) {
            Text("Resend Verification Email", color = TextPrimary)
        }
        Spacer(Modifier.height(8.dp))
        TextButton(onClick = onLogout) { Text("Sign Out", color = TextMuted) }
    }
}

@Composable
private fun DashboardScreen(
    adminEmail: String,
    onEditConfig: () -> Unit,
    onLogout: () -> Unit
) {
    val ctx = LocalContext.current
    val root = remember { FirebaseDatabase.getInstance().reference }
    var tab by remember { mutableStateOf(0) } // 0 = Users, 1 = Settings
    var users by remember { mutableStateOf<List<ManagedUser>>(emptyList()) }
    var notes by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var globalCfg by remember { mutableStateOf(GlobalAppConfig()) }
    var search by remember { mutableStateOf("") }
    var noticeDraft by remember { mutableStateOf("") }
    var liveError by remember { mutableStateOf<String?>(null) }
    var customDaysTarget by remember { mutableStateOf<ManagedUser?>(null) }
    var deleteTarget by remember { mutableStateOf<ManagedUser?>(null) }

    DisposableEffect(root) {
        val usersL = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                liveError = null
                users = snapshot.children.mapNotNull { d ->
                    val id = d.key ?: return@mapNotNull null
                    ManagedUser(
                        id = id,
                        deviceName = d.child("deviceName").getValue(String::class.java).orEmpty().ifBlank { "(unknown device)" },
                        appVersion = d.child("appVersion").getValue(String::class.java).orEmpty().ifBlank { "-" },
                        status = d.child("status").getValue(String::class.java) ?: "active",
                        plan = d.child("plan").getValue(String::class.java) ?: "free",
                        createdAtMs = d.asLongOrNull("createdAt"),
                        lastSeenMs = d.asLongOrNull("lastSeen"),
                        expiresAtMs = d.asLongOrNull("expiresAt")
                    )
                }.sortedByDescending { it.lastSeenMs ?: 0L }
            }
            override fun onCancelled(error: DatabaseError) {
                liveError = "RTDB error: ${error.message}"
            }
        }
        val notesL = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                val map = mutableMapOf<String, String>()
                snapshot.children.forEach { c ->
                    val k = c.key ?: return@forEach
                    val v = c.child("text").getValue(String::class.java)
                        ?: c.getValue(String::class.java)
                        ?: ""
                    map[k] = v
                }
                notes = map
            }
            override fun onCancelled(error: DatabaseError) {}
        }
        val cfgL = object : ValueEventListener {
            override fun onDataChange(d: DataSnapshot) {
                if (d.exists()) {
                    globalCfg = GlobalAppConfig(
                        requirePro = d.child("requirePro").getValue(Boolean::class.java) == true,
                        defaultTrialDays = d.asLongOrNull("defaultTrialDays") ?: 0L,
                        priceMonth = d.asLongOrNull("priceMonth") ?: 0L,
                        priceYear = d.asLongOrNull("priceYear") ?: 0L,
                        priceLifetime = d.asLongOrNull("priceLifetime") ?: 0L,
                        minVersionCode = d.asLongOrNull("minVersionCode") ?: 0L,
                        latestVersionName = d.child("latestVersionName").getValue(String::class.java).orEmpty(),
                        apkUrl = d.child("apkUrl").getValue(String::class.java).orEmpty(),
                        notice = d.child("notice").getValue(String::class.java).orEmpty(),
                        blockedMessage = d.child("blockedMessage").getValue(String::class.java).orEmpty(),
                        payInfo = d.child("payInfo").getValue(String::class.java).orEmpty(),
                        graceHours = d.asLongOrNull("graceHours") ?: 72L
                    )
                }
            }
            override fun onCancelled(error: DatabaseError) {}
        }

        root.child("users").addValueEventListener(usersL)
        root.child("adminNotes").addValueEventListener(notesL)
        root.child("config").child("app").addValueEventListener(cfgL)

        onDispose {
            root.child("users").removeEventListener(usersL)
            root.child("adminNotes").removeEventListener(notesL)
            root.child("config").child("app").removeEventListener(cfgL)
        }
    }

    fun toast(msg: String) = Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).show()

    fun setStatus(user: ManagedUser, status: String) {
        root.child("users").child(user.id).child("status").setValue(status)
            .addOnSuccessListener { toast(if (status == "active") "Activated ${user.deviceName}" else "Deactivated ${user.deviceName}") }
            .addOnFailureListener { toast("Error: ${it.message}") }
    }

    fun grantDays(
        user: ManagedUser,
        days: Long,
        planName: String = if (days == 30L) "pro_month" else if (days == 365L) "pro_year" else "pro_custom"
    ) {
        val now = System.currentTimeMillis()
        val base = if (!user.isLifetime && (user.expiresAtMs ?: 0L) > now) user.expiresAtMs!! else now
        val newExp = base + days * DAY_MS
        root.child("users").child(user.id).updateChildren(
            mapOf(
                "status" to "active",
                "plan" to planName,
                "expiresAt" to newExp
            )
        )
            .addOnSuccessListener { toast("Added +${days}d Pro to ${user.deviceName}") }
            .addOnFailureListener { toast("Error: ${it.message}") }
    }

    fun grantLifetime(user: ManagedUser) {
        root.child("users").child(user.id).updateChildren(
            mapOf<String, Any?>(
                "status" to "active",
                "plan" to "lifetime",
                "expiresAt" to null
            )
        )
            .addOnSuccessListener { toast("Lifetime Pro granted to ${user.deviceName}") }
            .addOnFailureListener { toast("Error: ${it.message}") }
    }

    fun resetFree(user: ManagedUser) {
        root.child("users").child(user.id).updateChildren(
            mapOf<String, Any?>(
                "plan" to "free",
                "expiresAt" to null
            )
        )
            .addOnSuccessListener { toast("Reset ${user.deviceName} to Free") }
            .addOnFailureListener { toast("Error: ${it.message}") }
    }

    fun saveNote(userId: String, text: String) {
        root.child("adminNotes").child(userId).child("text").setValue(text.take(200))
            .addOnSuccessListener { toast("Note saved") }
            .addOnFailureListener { toast("Error: ${it.message}") }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .padding(horizontal = 14.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text("Sara Admin (RTDB Live)", color = TextPrimary, fontSize = 19.sp, fontWeight = FontWeight.Bold)
                Text(adminEmail, color = AccentCyan, fontSize = 11.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                SmallChipBtn("Config", SurfaceElevated, TextPrimary) { onEditConfig() }
                SmallChipBtn("Logout", Color(0xFF2B181C), Color(0xFFFF8C90)) { onLogout() }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            TabPill("Users (${users.size})", selected = tab == 0, modifier = Modifier.weight(1f)) { tab = 0 }
            TabPill("Global Controls", selected = tab == 1, modifier = Modifier.weight(1f)) { tab = 1 }
        }

        if (!liveError.isNullOrBlank()) {
            val clip = LocalClipboardManager.current
            Surface(
                modifier = Modifier.fillMaxWidth(),
                color = AccentRed.copy(alpha = 0.14f),
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(1.dp, AccentRed.copy(alpha = 0.4f))
            ) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(liveError.orEmpty(), color = TextPrimary, fontSize = 12.5.sp)
                    if (liveError.orEmpty().contains("permission", ignoreCase = true)) {
                        Text(
                            "One-time fix: Tap 'Copy Rules', open Firebase Rules, paste & click Publish.",
                            color = AccentAmber,
                            fontSize = 12.sp
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            SmallChipBtn("Copy Rules JSON", AccentCyan, Color(0xFF04222B)) {
                                clip.setText(AnnotatedString(RTDB_RULES_JSON))
                                toast("Rules JSON copied!")
                            }
                            SmallChipBtn("Open Rules Console", SurfaceElevated, TextPrimary) {
                                runCatching {
                                    ctx.startActivity(
                                        Intent(Intent.ACTION_VIEW, Uri.parse(RTDB_RULES_URL))
                                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                    )
                                }
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
        }

        if (tab == 0) {
            val total = users.size
            val activeCount = users.count { !it.isBlocked }
            val proCount = users.count { it.isProActive }
            val blockedCount = users.count { it.isBlocked }
            val activeToday = users.count { System.currentTimeMillis() - (it.lastSeenMs ?: 0L) < DAY_MS }

            val filtered = remember(users, notes, search) {
                val q = search.trim().lowercase()
                if (q.isEmpty()) users else users.filter { u ->
                    val n = notes[u.id].orEmpty().lowercase()
                    u.deviceName.lowercase().contains(q) || u.id.contains(q) || n.contains(q)
                }
            }

            LazyColumn(
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                item {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        StatCard("Total", total, AccentCyan, Modifier.weight(1f))
                        StatCard("Active", activeCount, AccentGreen, Modifier.weight(1f))
                        StatCard("Pro", proCount, AccentAmber, Modifier.weight(1f))
                        StatCard("Off", blockedCount, AccentRed, Modifier.weight(1f))
                        StatCard("24h", activeToday, Color(0xFFB388FF), Modifier.weight(1f))
                    }
                }

                item {
                    Surface(
                        color = SurfaceCard,
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, BorderSubtle)
                    ) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Broadcast Live Notice", color = TextPrimary, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
                            AdminTextField(noticeDraft, { noticeDraft = it }, "Message shown to all users…")
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                SmallChipBtn("Send Notice", AccentCyan, Color(0xFF04222B)) {
                                    root.child("config").child("app").child("notice")
                                        .setValue(noticeDraft.trim().take(600))
                                        .addOnSuccessListener { toast("Notice pushed live!") }
                                        .addOnFailureListener { toast("Error: ${it.message}") }
                                }
                                SmallChipBtn("Clear Notice", SurfaceElevated, TextMuted) {
                                    noticeDraft = ""
                                    root.child("config").child("app").child("notice")
                                        .setValue("")
                                        .addOnSuccessListener { toast("Notice cleared") }
                                }
                            }
                        }
                    }
                }

                item {
                    AdminTextField(search, { search = it }, "Search by device name, ID, or note…")
                }

                if (filtered.isEmpty()) {
                    item {
                        Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                            Text("No users yet. As soon as anyone opens H4X-Termux v0.162.0+, they appear here live!", color = TextMuted, fontSize = 13.sp)
                        }
                    }
                } else {
                    items(filtered, key = { it.id }) { u ->
                        UserCard(
                            user = u,
                            note = notes[u.id].orEmpty(),
                            onToggleStatus = { setStatus(u, if (u.isBlocked) "active" else "blocked") },
                            onGrantDays = { days -> grantDays(u, days) },
                            onCustomDays = { customDaysTarget = u },
                            onLifetime = { grantLifetime(u) },
                            onSetFree = { resetFree(u) },
                            onSaveNote = { text -> saveNote(u.id, text) },
                            onDelete = { deleteTarget = u }
                        )
                    }
                }
            }
        } else {
            GlobalSettingsTab(
                cfg = globalCfg,
                modifier = Modifier.weight(1f),
                onSave = { next ->
                    if (next.apkUrl.isNotBlank() && !next.apkUrl.startsWith("https://")) {
                        toast("APK URL must start with https://")
                        return@GlobalSettingsTab
                    }
                    val map = mapOf(
                        "requirePro" to next.requirePro,
                        "defaultTrialDays" to next.defaultTrialDays.coerceAtLeast(0L),
                        "priceMonth" to next.priceMonth.coerceAtLeast(0L),
                        "priceYear" to next.priceYear.coerceAtLeast(0L),
                        "priceLifetime" to next.priceLifetime.coerceAtLeast(0L),
                        "minVersionCode" to next.minVersionCode.coerceAtLeast(0L),
                        "latestVersionName" to next.latestVersionName.trim().take(40),
                        "apkUrl" to next.apkUrl.trim().take(600),
                        "notice" to next.notice.trim().take(600),
                        "blockedMessage" to next.blockedMessage.trim().take(600),
                        "payInfo" to next.payInfo.trim().take(600),
                        "graceHours" to next.graceHours.coerceAtLeast(1L)
                    )
                    root.child("config").child("app").updateChildren(map)
                        .addOnSuccessListener { toast("Global controls saved live ✓") }
                        .addOnFailureListener { toast("Error: ${it.message}") }
                }
            )
        }
    }

    customDaysTarget?.let { u ->
        var daysText by remember(u.id) { mutableStateOf("10") }
        AlertDialog(
            onDismissRequest = { customDaysTarget = null },
            containerColor = SurfaceCard,
            title = { Text("Add Custom Days", color = TextPrimary, fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Device: ${u.deviceName}", color = TextMuted, fontSize = 13.sp)
                    AdminTextField(daysText, { daysText = it.filter(Char::isDigit) }, "Number of days (e.g. 14)", keyboardType = KeyboardType.Number)
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val d = daysText.toLongOrNull() ?: 0L
                        if (d > 0L) grantDays(u, d, "pro_custom")
                        customDaysTarget = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = AccentCyan, contentColor = Color(0xFF04222B))
                ) { Text("Grant Days", fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                TextButton(onClick = { customDaysTarget = null }) { Text("Cancel", color = TextMuted) }
            }
        )
    }

    deleteTarget?.let { u ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            containerColor = SurfaceCard,
            title = { Text("Delete User Record?", color = TextPrimary, fontWeight = FontWeight.Bold) },
            text = { Text("This removes ${u.deviceName} (${u.id.take(12)}) from Realtime Database.", color = TextMuted) },
            confirmButton = {
                Button(
                    onClick = {
                        root.child("users").child(u.id).removeValue()
                            .addOnSuccessListener { toast("Deleted record") }
                            .addOnFailureListener { toast("Error: ${it.message}") }
                        deleteTarget = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = AccentRed, contentColor = Color.White)
                ) { Text("Delete") }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) { Text("Cancel", color = TextMuted) }
            }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun UserCard(
    user: ManagedUser,
    note: String,
    onToggleStatus: () -> Unit,
    onGrantDays: (Long) -> Unit,
    onCustomDays: () -> Unit,
    onLifetime: () -> Unit,
    onSetFree: () -> Unit,
    onSaveNote: (String) -> Unit,
    onDelete: () -> Unit
) {
    val ctx = LocalContext.current
    val clipboard = LocalClipboardManager.current
    var noteDraft by remember(user.id, note) { mutableStateOf(note) }

    val planLabel = when {
        user.isLifetime -> "LIFETIME PRO"
        user.isProActive -> "PRO · ${user.daysLeft ?: 0}d left"
        user.plan.startsWith("pro") -> "PRO EXPIRED"
        else -> "FREE"
    }
    val planColor = when {
        user.isProActive -> AccentAmber
        user.plan.startsWith("pro") -> AccentRed
        else -> TextMuted
    }

    Surface(
        color = SurfaceCard,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, if (user.isBlocked) AccentRed.copy(alpha = 0.55f) else BorderSubtle)
    ) {
        Column(Modifier.padding(13.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top
            ) {
                Column(Modifier.weight(1f)) {
                    Text(user.deviceName, color = TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    Text(
                        "${user.id.take(16)}… (tap to copy)",
                        color = TextMuted,
                        fontSize = 11.5.sp,
                        fontFamily = FontFamily.Monospace,
                        modifier = Modifier.clickable {
                            clipboard.setText(AnnotatedString(user.id))
                            Toast.makeText(ctx, "Device ID copied", Toast.LENGTH_SHORT).show()
                        }
                    )
                }
                StatusBadge(
                    if (user.isBlocked) "DEACTIVATED" else "ACTIVE",
                    if (user.isBlocked) AccentRed else AccentGreen
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                StatusBadge(planLabel, planColor)
                Text("v${user.appVersion} • ${formatAgo(user.lastSeenMs)}", color = TextMuted, fontSize = 11.5.sp)
            }

            if (user.expiresAtMs != null && !user.isLifetime) {
                Text("Expires: ${formatDate(user.expiresAtMs)}", color = TextMuted, fontSize = 11.5.sp)
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (user.isBlocked) {
                    SmallChipBtn("Activate", AccentGreen, Color(0xFF042214), onToggleStatus)
                } else {
                    SmallChipBtn("Deactivate", AccentRed, Color.White, onToggleStatus)
                }
                SmallChipBtn("+1D", SurfaceElevated, AccentCyan) { onGrantDays(1) }
                SmallChipBtn("+7D", SurfaceElevated, AccentCyan) { onGrantDays(7) }
                SmallChipBtn("+15D", SurfaceElevated, AccentCyan) { onGrantDays(15) }
                SmallChipBtn("+30D", SurfaceElevated, AccentAmber) { onGrantDays(30) }
                SmallChipBtn("+90D", SurfaceElevated, AccentAmber) { onGrantDays(90) }
                SmallChipBtn("+365D", SurfaceElevated, AccentAmber) { onGrantDays(365) }
                SmallChipBtn("Custom", SurfaceElevated, TextPrimary, onCustomDays)
                SmallChipBtn("Lifetime", Color(0xFF282040), Color(0xFFCBB2FF), onLifetime)
                SmallChipBtn("Set Free", SurfaceElevated, TextMuted, onSetFree)
                SmallChipBtn("Delete", Color(0xFF2B181C), Color(0xFFFF8C90), onDelete)
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                OutlinedTextField(
                    value = noteDraft,
                    onValueChange = { noteDraft = it },
                    placeholder = { Text("Private admin note…", fontSize = 12.sp, color = TextMuted) },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(10.dp),
                    colors = adminFieldColors()
                )
                SmallChipBtn("Save", SurfaceElevated, AccentCyan) { onSaveNote(noteDraft.trim()) }
            }
        }
    }
}

@Composable
private fun GlobalSettingsTab(
    cfg: GlobalAppConfig,
    modifier: Modifier = Modifier,
    onSave: (GlobalAppConfig) -> Unit
) {
    var requirePro by remember(cfg) { mutableStateOf(cfg.requirePro) }
    var trialDays by remember(cfg) { mutableStateOf(cfg.defaultTrialDays.toString()) }
    var priceMonth by remember(cfg) { mutableStateOf(cfg.priceMonth.toString()) }
    var priceYear by remember(cfg) { mutableStateOf(cfg.priceYear.toString()) }
    var priceLife by remember(cfg) { mutableStateOf(cfg.priceLifetime.toString()) }
    var minVer by remember(cfg) { mutableStateOf(cfg.minVersionCode.toString()) }
    var latestVer by remember(cfg) { mutableStateOf(cfg.latestVersionName) }
    var apkUrl by remember(cfg) { mutableStateOf(cfg.apkUrl) }
    var notice by remember(cfg) { mutableStateOf(cfg.notice) }
    var blockedMsg by remember(cfg) { mutableStateOf(cfg.blockedMessage) }
    var payInfo by remember(cfg) { mutableStateOf(cfg.payInfo) }
    var graceHours by remember(cfg) { mutableStateOf(cfg.graceHours.toString()) }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Surface(
            color = SurfaceCard,
            shape = RoundedCornerShape(14.dp),
            border = BorderStroke(1.dp, BorderSubtle)
        ) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Require Pro Plan", color = TextPrimary, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                        Text("When ON, only Pro or active-trial users can open the app.", color = TextMuted, fontSize = 12.sp)
                    }
                    Switch(
                        checked = requirePro,
                        onCheckedChange = { requirePro = it },
                        colors = SwitchDefaults.colors(checkedTrackColor = AccentCyan)
                    )
                }

                AdminTextField(
                    trialDays,
                    { trialDays = it.filter(Char::isDigit) },
                    "Default Free Trial Days for new users (0 = unlimited)",
                    keyboardType = KeyboardType.Number
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(Modifier.weight(1f)) { AdminTextField(priceMonth, { priceMonth = it.filter(Char::isDigit) }, "1M ₹", keyboardType = KeyboardType.Number) }
                    Box(Modifier.weight(1f)) { AdminTextField(priceYear, { priceYear = it.filter(Char::isDigit) }, "1Y ₹", keyboardType = KeyboardType.Number) }
                    Box(Modifier.weight(1f)) { AdminTextField(priceLife, { priceLife = it.filter(Char::isDigit) }, "Life ₹", keyboardType = KeyboardType.Number) }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(Modifier.weight(1f)) { AdminTextField(minVer, { minVer = it.filter(Char::isDigit) }, "Min Version Code", keyboardType = KeyboardType.Number) }
                    Box(Modifier.weight(1f)) { AdminTextField(graceHours, { graceHours = it.filter(Char::isDigit) }, "Grace Hours", keyboardType = KeyboardType.Number) }
                }
                AdminTextField(latestVer, { latestVer = it }, "Latest Version Name (e.g. 0.162.0)")
                AdminTextField(apkUrl, { apkUrl = it }, "APK Download URL (https://...)")
                AdminTextField(notice, { notice = it }, "Global Notice Banner (empty = hidden)")
                AdminTextField(blockedMsg, { blockedMsg = it }, "Deactivated / Blocked User Message")
                AdminTextField(payInfo, { payInfo = it }, "Payment / Contact Info (UPI, WhatsApp, etc.)")

                Button(
                    onClick = {
                        onSave(
                            GlobalAppConfig(
                                requirePro = requirePro,
                                defaultTrialDays = trialDays.toLongOrNull() ?: 0L,
                                priceMonth = priceMonth.toLongOrNull() ?: 0L,
                                priceYear = priceYear.toLongOrNull() ?: 0L,
                                priceLifetime = priceLife.toLongOrNull() ?: 0L,
                                minVersionCode = minVer.toLongOrNull() ?: 0L,
                                latestVersionName = latestVer,
                                apkUrl = apkUrl,
                                notice = notice,
                                blockedMessage = blockedMsg,
                                payInfo = payInfo,
                                graceHours = (graceHours.toLongOrNull() ?: 72L).coerceAtLeast(1L)
                            )
                        )
                    },
                    modifier = Modifier.fillMaxWidth().height(50.dp),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = AccentCyan, contentColor = Color(0xFF04222B))
                ) {
                    Text("Save Global Settings Live", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                }
            }
        }
    }
}

@Composable
private fun StatCard(label: String, value: Int, color: Color, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        color = SurfaceCard,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, BorderSubtle)
    ) {
        Column(
            modifier = Modifier.padding(vertical = 9.dp, horizontal = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(value.toString(), color = color, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Text(label, color = TextMuted, fontSize = 11.sp)
        }
    }
}

@Composable
private fun TabPill(label: String, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Surface(
        modifier = modifier.clickable(onClick = onClick),
        color = if (selected) AccentCyan else SurfaceCard,
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, if (selected) AccentCyan else BorderSubtle)
    ) {
        Box(Modifier.padding(vertical = 10.dp), contentAlignment = Alignment.Center) {
            Text(
                label,
                color = if (selected) Color(0xFF04222B) else TextPrimary,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                fontSize = 13.5.sp
            )
        }
    }
}

@Composable
private fun StatusBadge(text: String, color: Color) {
    Surface(
        color = color.copy(alpha = 0.16f),
        shape = RoundedCornerShape(99.dp),
        border = BorderStroke(1.dp, color.copy(alpha = 0.45f))
    ) {
        Text(
            text = text,
            color = color,
            fontSize = 10.5.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
        )
    }
}

@Composable
private fun SmallChipBtn(text: String, bg: Color, fg: Color, onClick: () -> Unit) {
    Surface(
        color = bg,
        shape = RoundedCornerShape(8.dp),
        modifier = Modifier.clickable(onClick = onClick)
    ) {
        Text(
            text = text,
            color = fg,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp)
        )
    }
}

@Composable
private fun BannerMsg(text: String, isError: Boolean) {
    val c = if (isError) AccentRed else AccentCyan
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = c.copy(alpha = 0.14f),
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, c.copy(alpha = 0.4f))
    ) {
        Text(text, color = TextPrimary, fontSize = 12.5.sp, modifier = Modifier.padding(12.dp))
    }
}

@Composable
private fun AdminTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    keyboardType: KeyboardType = KeyboardType.Text,
    isPassword: Boolean = false
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label, fontSize = 12.sp, color = TextMuted) },
        singleLine = true,
        visualTransformation = if (isPassword) PasswordVisualTransformation() else VisualTransformation.None,
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(10.dp),
        colors = adminFieldColors()
    )
}

@Composable
private fun adminFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = AccentCyan,
    unfocusedBorderColor = BorderSubtle,
    focusedTextColor = TextPrimary,
    unfocusedTextColor = TextPrimary,
    focusedContainerColor = SurfaceElevated,
    unfocusedContainerColor = SurfaceElevated,
    cursorColor = AccentCyan
)

private fun formatAgo(ms: Long?): String {
    if (ms == null) return "-"
    val sec = ((System.currentTimeMillis() - ms) / 1000L).coerceAtLeast(0L)
    return when {
        sec < 90L -> "just now"
        sec < 3600L -> "${sec / 60L}m ago"
        sec < 86400L -> "${sec / 3600L}h ago"
        else -> "${sec / 86400L}d ago"
    }
}

private fun formatDate(ms: Long): String {
    return runCatching {
        SimpleDateFormat("dd MMM yyyy", Locale.US).format(Date(ms))
    }.getOrDefault("")
}
