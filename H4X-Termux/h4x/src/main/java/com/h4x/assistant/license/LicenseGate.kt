package com.h4x.assistant.license

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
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
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Simple Aanya Admin gate:
 * - Shows content immediately for active / unlocked / first-launch / offline devices.
 * - Shows lock screen ONLY when explicitly blocked or expired in Aanya Admin.
 */
@Composable
fun LicenseGate(content: @Composable () -> Unit) {
    val state by LicenseManager.state.collectAsState()
    when (val s = state) {
        is LicenseState.Blocked -> BlockedScreen(
            title = if (s.expired) "Plan Expired" else "Access Blocked",
            body = s.message
        )
        else -> content()
    }
}

@Composable
private fun BlockedScreen(title: String, body: String) {
    val clipboard = LocalClipboardManager.current
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF090B10))
            .padding(28.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = title,
            color = Color.White,
            fontSize = 24.sp,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(14.dp))
        Text(
            text = body,
            color = Color(0xFFB8C4CE),
            fontSize = 15.5.sp,
            textAlign = TextAlign.Center
        )
        if (LicenseManager.deviceId.isNotEmpty()) {
            Spacer(Modifier.height(22.dp))
            Text("Device ID:", color = Color(0xFF7F8C97), fontSize = 12.sp)
            Spacer(Modifier.height(4.dp))
            Text(
                text = LicenseManager.deviceId,
                color = Color(0xFFA8C7FA),
                fontSize = 13.sp,
                textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(10.dp))
            Button(
                onClick = { clipboard.setText(AnnotatedString(LicenseManager.deviceId)) },
                shape = RoundedCornerShape(99.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color(0xFF1D2230),
                    contentColor = Color.White
                )
            ) {
                Text("Copy Device ID")
            }
        }
        Spacer(Modifier.height(14.dp))
        Button(
            onClick = { LicenseManager.retry() },
            shape = RoundedCornerShape(99.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = Color(0xFF22C3E6),
                contentColor = Color(0xFF04222B)
            )
        ) {
            Text("Recheck Access", fontWeight = FontWeight.SemiBold)
        }
    }
}
