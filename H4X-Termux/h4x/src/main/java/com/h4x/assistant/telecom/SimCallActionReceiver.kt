package com.h4x.assistant.telecom

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Handles Answer / Decline / Hang up actions from the real SIM call notification.
 */
class SimCallActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        when (intent?.action) {
            H4XInCallService.ACTION_SIM_ANSWER -> {
                H4XInCallService.answerCall()
                runCatching { context.startActivity(SimCallActivity.createIntent(context)) }
            }
            H4XInCallService.ACTION_SIM_DECLINE,
            H4XInCallService.ACTION_SIM_HANGUP -> {
                H4XInCallService.declineOrHangupCall()
            }
        }
    }
}
