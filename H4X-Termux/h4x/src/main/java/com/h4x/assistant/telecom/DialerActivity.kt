package com.h4x.assistant.telecom

import android.Manifest
import android.annotation.SuppressLint
import android.app.role.RoleManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.telecom.TelecomManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.h4x.assistant.service.H4XController
import com.h4x.assistant.ui.theme.H4XIcons
import com.h4x.assistant.ui.theme.H4XTheme
import com.h4x.assistant.ui.theme.LiveWallpaperBackground
import com.h4x.assistant.ui.theme.TextDropShadow

/**
 * Minimal Default Phone / SIM Dialer Activity so Android allows setting the app
 * as ROLE_DIALER (required for H4XInCallService to manage real cellular calls).
 */
class DialerActivity : ComponentActivity() {

    private var digits by mutableStateOf("")
    private var isDefaultDialer by mutableStateOf(false)
    private var statusMessage by mutableStateOf<String?>(null)

    private val roleLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        isDefaultDialer = checkIsDefaultDialer()
    }

    private val callPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        val granted = ContextCompat.checkSelfPermission(this, Manifest.permission.CALL_PHONE) ==
            PackageManager.PERMISSION_GRANTED
        if (granted && digits.isNotBlank()) {
            placeSimCall(digits)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        isDefaultDialer = checkIsDefaultDialer()
        readIncomingTel(intent)

        val controller = H4XController.getInstance(applicationContext)

        setContent {
            H4XTheme(isDark = controller.prefs.isDarkTheme()) {
                Box(modifier = Modifier.fillMaxSize()) {
                    LiveWallpaperBackground(scrimAlpha = 0.56f)
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(
                                Brush.verticalGradient(
                                    listOf(
                                        Color(0xB304070E),
                                        Color(0x8804070E),
                                        Color(0xD904070E)
                                    )
                                )
                            )
                    )

                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .safeDrawingPadding()
                            .padding(horizontal = 24.dp, vertical = 20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(40.dp)
                                        .clip(CircleShape)
                                        .clickable { finish() },
                                    contentAlignment = Alignment.Center
                                ) {
                                    H4XIcons.Back(Color.White, 20.dp)
                                }
                                Text(
                                    text = "SIM Dialer",
                                    style = TextStyle(
                                        fontSize = 18.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = Color.White,
                                        shadow = TextDropShadow
                                    )
                                )
                                Spacer(modifier = Modifier.size(40.dp))
                            }

                            Spacer(modifier = Modifier.height(10.dp))

                            if (!isDefaultDialer) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(Color(0x334CF0FF))
                                        .clickable { requestDefaultDialerRole() }
                                        .padding(horizontal = 14.dp, vertical = 10.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally
                                ) {
                                    Text(
                                        text = "Tap to set as Default Phone App",
                                        style = TextStyle(
                                            fontSize = 14.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = Color(0xFF4CF0FF)
                                        )
                                    )
                                    Text(
                                        text = "Required by Android to handle real SIM calls",
                                        style = TextStyle(
                                            fontSize = 11.5.sp,
                                            color = Color(0xD9FFFFFF)
                                        ),
                                        textAlign = TextAlign.Center
                                    )
                                }
                            } else {
                                Text(
                                    text = "Default Phone App active · AI Assist via loudspeaker",
                                    style = TextStyle(
                                        fontSize = 12.sp,
                                        color = Color(0xFF4DFFB8),
                                        shadow = TextDropShadow
                                    ),
                                    textAlign = TextAlign.Center
                                )
                            }

                            if (!statusMessage.isNullOrBlank()) {
                                Spacer(modifier = Modifier.height(6.dp))
                                Text(
                                    text = statusMessage!!,
                                    style = TextStyle(fontSize = 12.sp, color = Color(0xFFFFD166))
                                )
                            }
                        }

                        // Entered number
                        Text(
                            text = digits.ifBlank { "Enter number" },
                            style = TextStyle(
                                fontFamily = FontFamily.Monospace,
                                fontSize = if (digits.isBlank()) 22.sp else 32.sp,
                                fontWeight = FontWeight.Medium,
                                color = if (digits.isBlank()) Color(0x88FFFFFF) else Color.White,
                                shadow = TextDropShadow
                            ),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth()
                        )

                        // Dialpad
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(14.dp),
                            modifier = Modifier.padding(bottom = 12.dp)
                        ) {
                            val rows = listOf(
                                listOf("1", "2", "3"),
                                listOf("4", "5", "6"),
                                listOf("7", "8", "9"),
                                listOf("*", "0", "#")
                            )
                            rows.forEach { row ->
                                Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                                    row.forEach { key ->
                                        Box(
                                            modifier = Modifier
                                                .size(72.dp)
                                                .clip(CircleShape)
                                                .background(Color(0x2EFFFFFF))
                                                .clickable {
                                                    digits = (digits + key).take(24)
                                                },
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Text(
                                                text = key,
                                                style = TextStyle(
                                                    fontSize = 28.sp,
                                                    fontWeight = FontWeight.Medium,
                                                    color = Color.White
                                                )
                                            )
                                        }
                                    }
                                }
                            }

                            Spacer(modifier = Modifier.height(6.dp))

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceEvenly,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(58.dp)
                                        .clip(CircleShape)
                                        .background(Color(0x24FFFFFF))
                                        .clickable { digits = (digits + "+").take(24) },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = "+",
                                        style = TextStyle(fontSize = 24.sp, color = Color.White)
                                    )
                                }

                                Box(
                                    modifier = Modifier
                                        .size(74.dp)
                                        .clip(CircleShape)
                                        .background(Color(0xFF22C55E))
                                        .clickable { onCallTapped() },
                                    contentAlignment = Alignment.Center
                                ) {
                                    H4XIcons.PhoneAnswer(Color.White, 32.dp)
                                }

                                Box(
                                    modifier = Modifier
                                        .size(58.dp)
                                        .clip(CircleShape)
                                        .background(Color(0x24FFFFFF))
                                        .clickable {
                                            if (digits.isNotEmpty()) digits = digits.dropLast(1)
                                        },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = "⌫",
                                        style = TextStyle(fontSize = 22.sp, color = Color.White)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        readIncomingTel(intent)
    }

    override fun onResume() {
        super.onResume()
        isDefaultDialer = checkIsDefaultDialer()
    }

    private fun readIncomingTel(intent: Intent?) {
        val data = intent?.data ?: return
        if (data.scheme.equals("tel", ignoreCase = true)) {
            val number = data.schemeSpecificPart.orEmpty().trim()
            if (number.isNotEmpty()) digits = number
        }
    }

    private fun onCallTapped() {
        val cleaned = digits.trim()
        if (cleaned.isEmpty()) {
            statusMessage = "Enter a phone number"
            return
        }
        statusMessage = null
        val hasCall = ContextCompat.checkSelfPermission(this, Manifest.permission.CALL_PHONE) ==
            PackageManager.PERMISSION_GRANTED
        if (hasCall) {
            placeSimCall(cleaned)
        } else {
            callPermLauncher.launch(
                arrayOf(
                    Manifest.permission.CALL_PHONE,
                    Manifest.permission.READ_PHONE_STATE,
                    Manifest.permission.READ_CONTACTS
                )
            )
        }
    }

    @SuppressLint("MissingPermission")
    private fun placeSimCall(number: String) {
        val uri = Uri.fromParts("tel", number, null)
        val placed = runCatching {
            val tm = getSystemService(Context.TELECOM_SERVICE) as TelecomManager
            tm.placeCall(uri, Bundle())
            true
        }.getOrDefault(false)
        if (!placed) {
            runCatching {
                startActivity(Intent(Intent.ACTION_CALL, uri))
            }.onFailure {
                statusMessage = "Could not place call"
            }
        }
    }

    private fun checkIsDefaultDialer(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val rm = getSystemService(RoleManager::class.java)
            rm?.isRoleHeld(RoleManager.ROLE_DIALER) == true
        } else {
            val tm = getSystemService(Context.TELECOM_SERVICE) as? TelecomManager
            tm?.defaultDialerPackage == packageName
        }
    }

    private fun requestDefaultDialerRole() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val rm = getSystemService(RoleManager::class.java)
            if (rm != null && rm.isRoleAvailable(RoleManager.ROLE_DIALER) && !rm.isRoleHeld(RoleManager.ROLE_DIALER)) {
                roleLauncher.launch(rm.createRequestRoleIntent(RoleManager.ROLE_DIALER))
                return
            }
        }
        runCatching {
            val intent = Intent(TelecomManager.ACTION_CHANGE_DEFAULT_DIALER).apply {
                putExtra(TelecomManager.EXTRA_CHANGE_DEFAULT_DIALER_PACKAGE_NAME, packageName)
            }
            roleLauncher.launch(intent)
        }.onFailure {
            statusMessage = "Open Android Settings → Default apps → Phone app"
        }
    }

    companion object {
        fun isDefaultDialer(context: Context): Boolean {
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val rm = context.getSystemService(RoleManager::class.java)
                rm?.isRoleHeld(RoleManager.ROLE_DIALER) == true
            } else {
                val tm = context.getSystemService(Context.TELECOM_SERVICE) as? TelecomManager
                tm?.defaultDialerPackage == context.packageName
            }
        }

        fun createIntent(context: Context): Intent {
            return Intent(context, DialerActivity::class.java)
        }
    }
}
