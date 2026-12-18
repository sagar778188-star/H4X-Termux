package com.h4x.assistant.tools

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import kotlinx.coroutines.CompletableDeferred
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * Receives PendingIntent result callbacks from Termux's RunCommandService.
 */
class TermuxResultReceiver : BroadcastReceiver() {

    data class TermuxExecResult(
        val stdout: String,
        val stderr: String,
        val exitCode: Int,
        val errCode: Int,
        val errMsg: String
    )

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_TERMUX_RESULT) return
        val execId = intent.getIntExtra(EXTRA_EXEC_ID, -1)
        if (execId < 0) return

        val resultBundle = intent.getBundleExtra("result")
        val parsed = if (resultBundle != null) {
            TermuxExecResult(
                stdout = resultBundle.getString("stdout").orEmpty(),
                stderr = resultBundle.getString("stderr").orEmpty(),
                exitCode = resultBundle.getInt("exitCode", -1),
                errCode = resultBundle.getInt("err", 0),
                errMsg = resultBundle.getString("errmsg").orEmpty()
            )
        } else {
            TermuxExecResult(
                stdout = "",
                stderr = "",
                exitCode = -1,
                errCode = -1,
                errMsg = "No result bundle returned by Termux."
            )
        }

        pendingResults.remove(execId)?.complete(parsed)
    }

    companion object {
        const val ACTION_TERMUX_RESULT = "com.h4x.assistant.ACTION_TERMUX_RESULT"
        const val EXTRA_EXEC_ID = "exec_id"

        private val nextId = AtomicInteger(100)
        private val pendingResults = ConcurrentHashMap<Int, CompletableDeferred<TermuxExecResult>>()

        fun registerPending(): Pair<Int, CompletableDeferred<TermuxExecResult>> {
            val id = nextId.incrementAndGet()
            val deferred = CompletableDeferred<TermuxExecResult>()
            pendingResults[id] = deferred
            return id to deferred
        }

        fun cancelPending(id: Int) {
            pendingResults.remove(id)?.cancel()
        }
    }
}
