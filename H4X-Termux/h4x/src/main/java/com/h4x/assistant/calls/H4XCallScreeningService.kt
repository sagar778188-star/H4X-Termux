package com.h4x.assistant.calls

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.ContactsContract
import android.telecom.Call
import android.telecom.CallScreeningService
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import com.h4x.assistant.service.H4XController

/**
 * Equal AI-style Android CallScreeningService (ROLE_CALL_SCREENING).
 * Does NOT replace your phone dialer — instead screens incoming calls:
 * - "notify_only": lets it ring normally, logs caller & alerts active voice session.
 * - "unknown": rejects non-contact callers cleanly so carrier conditional forwarding
 *   (*67*<AI_NUMBER>#) sends them to your Gemini Live Twilio/Exotel backend.
 * - "all": rejects all incoming calls so carrier forwards them to your AI backend.
 */
@RequiresApi(Build.VERSION_CODES.N)
class H4XCallScreeningService : CallScreeningService() {

    override fun onScreenCall(callDetails: Call.Details) {
        // Only screen incoming calls — never interfere with outgoing calls.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
            callDetails.callDirection != Call.Details.DIRECTION_INCOMING
        ) {
            respondToCall(callDetails, allowResponse())
            return
        }

        val number = callDetails.handle?.schemeSpecificPart.orEmpty().trim()
        val contactName = resolveContactName(number)
        val isSavedContact = contactName.isNotBlank()
        val mode = CallHandlingPrefs.getMode(this)

        val shouldForwardToAi = when (mode) {
            CallHandlingPrefs.MODE_ALL -> true
            CallHandlingPrefs.MODE_UNKNOWN -> !isSavedContact && number.isNotBlank()
            else -> false
        }

        val displayName = contactName.ifBlank {
            callDetails.callerDisplayName.orEmpty().ifBlank {
                number.ifBlank { "Unknown caller" }
            }
        }

        if (mode != CallHandlingPrefs.MODE_OFF) {
            val status = if (shouldForwardToAi) "screened" else "notify"
            val summary = if (shouldForwardToAi) {
                if (CallHandlingPrefs.getForwardingNumber(this).isNotBlank()) {
                    "Forwarded to AI number via carrier busy-forwarding."
                } else {
                    "Call rejected by rule (set Forwarding Number & *67# to reach AI)."
                }
            } else {
                "Incoming call allowed to ring normally."
            }

            CallSummaryStore.upsertRecord(
                context = this,
                record = CallSummaryStore.CallRecord(
                    id = "scr_${System.currentTimeMillis()}_${number.hashCode()}",
                    callerNumber = number,
                    callerName = displayName,
                    timestampMs = System.currentTimeMillis(),
                    status = status,
                    summary = summary,
                    transcript = ""
                ),
                notifyUser = shouldForwardToAi
            )

            runCatching {
                H4XController.getInstance(applicationContext).onIncomingCallRinging()
            }
        }

        val response = if (shouldForwardToAi) {
            CallResponse.Builder()
                .setDisallowCall(true)
                .setRejectCall(true)
                .setSilenceCall(true)
                .setSkipCallLog(false)
                .setSkipNotification(false)
                .build()
        } else {
            allowResponse()
        }

        respondToCall(callDetails, response)
    }

    private fun allowResponse(): CallResponse = CallResponse.Builder()
        .setDisallowCall(false)
        .setRejectCall(false)
        .setSilenceCall(false)
        .setSkipCallLog(false)
        .setSkipNotification(false)
        .build()

    private fun resolveContactName(number: String): String {
        if (number.isBlank()) return ""
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_CONTACTS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            return ""
        }
        return runCatching {
            val uri = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number))
            contentResolver.query(
                uri,
                arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0).orEmpty() else ""
            }.orEmpty()
        }.getOrDefault("")
    }
}
