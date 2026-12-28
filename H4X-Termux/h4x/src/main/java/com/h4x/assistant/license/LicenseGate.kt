package com.h4x.assistant.license

import android.content.Intent
import android.net.Uri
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Simple Aanya & Sara Admin gate + live App Update Broadcast banner/screen:
 * - Shows content immediately for active / unlocked / first-launch / offline devices.
 * - Shows lock screen ONLY when explicitly blocked or expired in Aanya & Sara Admin.
 * - Shows Update Required screen (forceUpdate=true) or dismissable top Update banner (forceUpdate=false)
 *   whenever Admin pushes an update from `/config/app.json`.
 */
@Composable
fun LicenseGate(content: @Composable () -> Unit) {
    val state by LicenseManager.state.collectAsState()
    val update by LicenseManager.updateInfo.collectAsState()
    val context = LocalContext.current

    when {
        state is LicenseState.Blocked -> {
            val s = state as LicenseState.Blocked
            BlockedScreen(
                title = if (s.expired) "Plan Expired" else "Access Blocked",
                body = s.message
            )
        }
        update != null && update!!.forceUpdate -> {
            val u = update!!
            UpdateRequiredScreen(
                version = u.latestVersion,
                body = u.message,
                downloadUrl = u.downloadUrl,
                onUpdateClick = {
                    if (u.downloadUrl.startsWith("http")) {
                        runCatching {
                            context.startActivity(
                                Intent(Intent.ACTION_VIEW, Uri.parse(u.downloadUrl))
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            )
                        }
                    }
                }
            )
        }
        else -> {
            Box(modifier = Modifier.fillMaxSize()) {
                content()
                if (update != null) {
                    val u = update!!
                    Row(
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .safeDrawingPadding()
                            .padding(horizontal = 14.dp, vertical = 56.dp)
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(18.dp))
                            .background(Color(0xE0132544))
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Update Available · v${u.latestVersion}",
                                color = Color.White,
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = u.message,
                                color = Color(0xFFD5E2F7),
                                fontSize = 11.5.sp,
                                maxLines = 2
                            )
                        }
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Later",
                                color = Color(0xFF9EB4D8),
                                fontSize = 12.sp,
                                modifier = Modifier
                                    .clickable { LicenseManager.dismissOptionalUpdate() }
                                    .padding(horizontal = 6.dp, vertical = 4.dp)
                            )
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(99.dp))
                                    .background(Color(0xFF22C3E6))
                                    .clickable {
                                        if (u.downloadUrl.startsWith("http")) {
                                            runCatching {
                                                context.startActivity(
                                                    Intent(Intent.ACTION_VIEW, Uri.parse(u.downloadUrl))
                                                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                                )
                                            }
                                        }
                                    }
                                    .padding(horizontal = 12.dp, vertical = 6.dp)
                            ) {
                                Text(
                                    text = "Update",
                                    color = Color(0xFF04222B),
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun UpdateRequiredScreen(
    version: String,
    body: String,
    downloadUrl: String,
    onUpdateClick: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF090B10))
            .padding(28.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = "New Update Available",
            color = Color.White,
            fontSize = 24.sp,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = "Version $version",
            color = Color(0xFF22C3E6),
            fontSize = 15.sp,
            fontWeight = FontWeight.Medium
        )
        Spacer(Modifier.height(14.dp))
        Text(
            text = body,
            color = Color(0xFFB8C4CE),
            fontSize = 15.5.sp,
            textAlign = TextAlign.Center
        )
        if (downloadUrl.startsWith("http")) {
            Spacer(Modifier.height(22.dp))
            Button(
                onClick = onUpdateClick,
                shape = RoundedCornerShape(99.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color(0xFF22C3E6),
                    contentColor = Color(0xFF04222B)
                )
            ) {
                Text("Update Now", fontWeight = FontWeight.Bold)
            }
        }
        Spacer(Modifier.height(12.dp))
        Button(
            onClick = { LicenseManager.retry() },
            shape = RoundedCornerShape(99.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = Color(0xFF1D2230),
                contentColor = Color.White
            )
        ) {
            Text("Recheck")
        }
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
