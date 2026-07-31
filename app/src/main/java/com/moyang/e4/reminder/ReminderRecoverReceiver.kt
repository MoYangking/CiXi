package com.moyang.e4.reminder

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.moyang.e4.appContainer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** Handles the service's short-delay self-recovery alarm. */
class ReminderRecoverReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ReminderIntentContract.ACTION_RECOVER_REMINDER_SERVICE) return

        Log.i(REMINDER_LOG_TAG, "ReminderRecoverReceiver onReceive")
        val pendingResult = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            runCatching {
                context.appContainer().reminderController.ensureRunningIfEnabled()
            }.onFailure { error ->
                Log.e(REMINDER_LOG_TAG, "Failed to recover reminder service", error)
            }
            pendingResult.finish()
        }
    }
}
