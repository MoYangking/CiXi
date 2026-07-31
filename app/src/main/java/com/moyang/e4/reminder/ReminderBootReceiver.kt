package com.moyang.e4.reminder

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.moyang.e4.appContainer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** Restores an enabled reminder after boot or an application package update. */
class ReminderBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (!ReminderKeepAlivePolicy.acceptsRestoreAction(intent.action)) return

        val pendingResult = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            runCatching {
                context.appContainer().reminderController.ensureRunningIfEnabled()
            }
            pendingResult.finish()
        }
    }
}
