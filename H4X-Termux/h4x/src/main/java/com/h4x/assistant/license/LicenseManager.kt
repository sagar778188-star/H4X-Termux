package com.h4x.assistant.license

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class Prices(val month: Long, val year: Long, val lifetime: Long)

sealed class LicenseState {
    data object Disabled : LicenseState()
}

/**
 * Admin panel and Firebase license locking are completely removed.
 * Sara runs directly in standalone local mode with zero activation checks.
 */
object LicenseManager {

    private val _state = MutableStateFlow<LicenseState>(LicenseState.Disabled)
    val state: StateFlow<LicenseState> = _state.asStateFlow()

    val deviceId: String = ""

    fun start(context: Context) {
        // No-op: admin / license gate removed.
    }

    fun touch() {
        // No-op.
    }

    fun retry() {
        // No-op.
    }

    fun isAllowed(): Boolean = true

    fun statusSummary(): String = "Personal"
}
