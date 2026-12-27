package com.h4x.assistant.license

import androidx.compose.runtime.Composable

/**
 * Admin / license gate removed — renders content directly with zero lock screens.
 */
@Composable
fun LicenseGate(content: @Composable () -> Unit) {
    content()
}
