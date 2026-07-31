package com.moyang.e4.reminder

import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.content.ContextCompat
import com.moyang.e4.data.ReviewBookType
import com.moyang.e4.data.SettingsRepository
import kotlinx.coroutines.flow.StateFlow

/** UI-facing facade for reminder lifecycle and manual review session commands. */
class ReminderController(
    context: Context,
    settingsRepository: SettingsRepository,
) {
    private val appContext = context.applicationContext
    private val keepAliveManager by lazy {
        ReminderKeepAliveManager(appContext, settingsRepository)
    }

    val serviceRunning: StateFlow<Boolean> get() = ReminderService.isRunning

    fun ensureNotificationChannel() = keepAliveManager.ensureNotificationChannel()

    fun snapshotKeepAlivePermissions(): ReminderKeepAlivePermissions =
        keepAliveManager.snapshotPermissions()

    fun resolveKeepAliveStatus(
        reminderEnabled: Boolean,
        permissions: ReminderKeepAlivePermissions = snapshotKeepAlivePermissions(),
        serviceRunning: Boolean = ReminderService.isRunning.value,
    ): ReminderKeepAliveStatus = keepAliveManager.resolveStatus(
        reminderEnabled = reminderEnabled,
        permissions = permissions,
        serviceRunning = serviceRunning,
    )

    fun start(permissions: ReminderKeepAlivePermissions) = keepAliveManager.start(permissions)

    suspend fun ensureRunningIfEnabled() = keepAliveManager.ensureRunningIfEnabled()

    suspend fun ensureRunningIfEnabled(permissions: ReminderKeepAlivePermissions) =
        keepAliveManager.ensureRunningIfEnabled(permissions)

    fun startReviewSession(
        type: ReviewBookType,
        allowedWordIds: Set<Long>,
        roundKey: String,
        questionCount: Int,
    ) {
        if (allowedWordIds.isEmpty()) return
        keepAliveManager.ensureNotificationChannel()
        runCatching {
            ContextCompat.startForegroundService(
                appContext,
                Intent(appContext, ReminderService::class.java).apply {
                    action = ReminderIntentContract.ACTION_START_REVIEW_SESSION
                    putExtra(ReminderIntentContract.EXTRA_ENABLE_PERSISTENT_RECOVERY, false)
                    putExtra(ReminderIntentContract.EXTRA_REVIEW_TYPE, type.name)
                    putExtra(ReminderIntentContract.EXTRA_REVIEW_WORD_IDS, allowedWordIds.toLongArray())
                    putExtra(ReminderIntentContract.EXTRA_REVIEW_ROUND_KEY, roundKey)
                    putExtra(ReminderIntentContract.EXTRA_REVIEW_QUESTION_COUNT, questionCount)
                },
            )
        }.onFailure { error ->
            Log.e(REMINDER_LOG_TAG, "Failed to start review session", error)
        }
    }

    fun stop() = keepAliveManager.stop()
}
