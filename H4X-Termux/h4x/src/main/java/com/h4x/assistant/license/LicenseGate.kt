package com.h4x.assistant.license

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun LicenseGate(content: @Composable () -> Unit) {
    val state by LicenseManager.state.collectAsState()
    when (val s = state) {
        is LicenseState.Disabled -> content()

        is LicenseState.Allowed -> Column(Modifier.fillMaxSize()) {
            if (s.notice.isNotBlank()) {
                Text(
                    text = s.notice,
                    color = Color.White,
                    fontSize = 13.sp,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Color(0xFF14506B))
                        .padding(horizontal = 12.dp, vertical = 6.dp)
                )
            }
            Box(Modifier.weight(1f)) { content() }
        }

        is LicenseState.Loading -> GateScreen(
            title = "Checking access…",
            body = "Please wait a moment."
        )

        is LicenseState.Blocked -> GateScreen(
            title = "Access Deactivated",
            body = s.message,
            showId = true,
            buttonText = "Recheck Access",
            onButton = { LicenseManager.retry() }
        )

        is LicenseState.UpdateRequired -> {
            val ctx = LocalContext.current
            GateScreen(
                title = "Update Required",
                body = (if (s.latest.isNotBlank()) "Version ${s.latest} is available. " else "") +
                    "Please update to continue using the app." +
                    (if (s.notice.isNotBlank()) "\n\n${s.notice}" else ""),
                buttonText = if (s.url.startsWith("https://")) "Download Update" else null,
                onButton = {
                    ctx.startActivity(
                        Intent(Intent.ACTION_VIEW, Uri.parse(s.url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                }
            )
        }

        is LicenseState.NeedsPro -> GateScreen(
            title = when {
                s.wasTrial -> "Free Trial Expired"
                s.expired -> "Pro Plan Expired"
                else -> "Pro Plan Required"
            },
            body = buildString {
                if (s.wasTrial) append("Your free trial period has ended. Ask Admin to extend your access.\n\n")
                else if (s.expired) append("Your Pro plan duration has ended. Renew to continue.\n\n")
                if (s.prices.month > 0L || s.prices.year > 0L || s.prices.lifetime > 0L) {
                    append("1 Month: ₹${s.prices.month}\n1 Year: ₹${s.prices.year}\nLifetime: ₹${s.prices.lifetime}")
                }
                if (s.payInfo.isNotBlank()) {
                    if (isNotEmpty()) append("\n\n")
                    append(s.payInfo)
                }
            }.ifBlank { "Please contact Admin to activate more days on your Device ID." },
            showId = true,
            buttonText = "Recheck Access",
            onButton = { LicenseManager.retry() }
        )

        is LicenseState.Offline -> GateScreen(
            title = "Internet Required",
            body = s.message,
            buttonText = "Try Again",
            onButton = { LicenseManager.retry() }
        )
    }
}

@Composable
private fun GateScreen(
    title: String,
    body: String,
    showId: Boolean = false,
    buttonText: String? = null,
    onButton: () -> Unit = {}
) {
    val clipboard = LocalClipboardManager.current
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF0B0F14))
            .padding(28.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(title, color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.Medium, textAlign = TextAlign.Center)
        Spacer(Modifier.height(16.dp))
        Text(body, color = Color(0xFFB8C4CE), fontSize = 16.sp, textAlign = TextAlign.Center)
        if (showId && LicenseManager.deviceId.isNotEmpty()) {
            Spacer(Modifier.height(20.dp))
            Text("Your Device ID (share with Admin):", color = Color(0xFF7F8C97), fontSize = 13.sp)
            Text(LicenseManager.deviceId.take(16), color = Color.White, fontSize = 16.sp)
            Spacer(Modifier.height(8.dp))
            Button(
                onClick = { clipboard.setText(AnnotatedString(LicenseManager.deviceId)) },
                shape = RoundedCornerShape(99.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color(0xFF1B2836),
                    contentColor = Color(0xFFE8EEF4)
                )
            ) {
                Text("Copy ID")
            }
        }
        if (buttonText != null) {
            Spacer(Modifier.height(16.dp))
            Button(
                onClick = onButton,
                shape = RoundedCornerShape(99.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color(0xFF22C3E6),
                    contentColor = Color(0xFF04222B)
                )
            ) { Text(buttonText, fontWeight = FontWeight.SemiBold) }
        }
    }
}
