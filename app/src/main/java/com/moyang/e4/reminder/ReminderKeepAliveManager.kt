package com.moyang.e4.reminder

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.util.Log
import com.moyang.e4.R
import com.moyang.e4.data.SettingsRepository

internal const val REMINDER_CHANNEL_ID = "word_reminder_channel"
internal const val REMINDER_NOTIFICATION_ID = 1001
internal const val REMINDER_LOG_TAG = "ReminderService"

class ReminderKeepAliveManager(
    context: Context,
    private val settingsRepository: SettingsRepository,
) {
    private val appContext = context.applicationContext

    fun ensureNotificationChannel() {
        val manager = appContext.getSystemService(NotificationManager::class.java) ?: return
        val channel = NotificationChannel(
            REMINDER_CHANNEL_ID,
            appContext.getString(R.string.reminder_channel_name),
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = appContext.getString(R.string.reminder_channel_description)
        }
        manager.createNotificationChannel(channel)
    }

    fun snapshotPermissions(): ReminderKeepAlivePermissions {
        return ReminderKeepAlivePermissions(
            overlayGranted = appContext.canDrawOverlaysCompat(),
            notificationGranted = appContext.hasNotificationPermissionCompat(),
            foregroundServiceAllowed = appContext.canUseSpecialUseForegroundServiceCompat(),
            batteryOptimizationIgnored = appContext.isIgnoringBatteryOptimizationsCompat(),
        )
    }

    fun resolveStatus(
        reminderEnabled: Boolean,
        permissions: ReminderKeepAlivePermissions = snapshotPermissions(),
        serviceRunning: Boolean = ReminderService.isRunning.value,
    ): ReminderKeepAliveStatus {
        return ReminderKeepAlivePolicy.resolveStatus(
            reminderEnabled = reminderEnabled,
            permissions = permissions,
            serviceRunning = serviceRunning,
        )
    }

    fun start(
        permissions: ReminderKeepAlivePermissions = snapshotPermissions(),
    ) {
        val status = resolveStatus(
            reminderEnabled = true,
            permissions = permissions,
        )
        Log.i(
            REMINDER_LOG_TAG,
            "KeepAlive start: overlay=${permissions.overlayGranted}, notification=${permissions.notificationGranted}, fgsAllowed=${permissions.foregroundServiceAllowed}, running=${status.serviceRunning}",
        )
        if (ReminderKeepAlivePolicy.shouldStartService(status)) {
            ensureNotificationChannel()
            ReminderService.start(appContext)
        }
        ReminderTileService.requestListening(appContext)
    }

    suspend fun ensureRunningIfEnabled(
        permissions: ReminderKeepAlivePermissions = snapshotPermissions(),
    ) {
        if (ReminderService.manualSessionActive.value &&
            permissions.overlayGranted &&
            permissions.notificationGranted
        ) {
            ReminderTileService.requestListening(appContext)
            return
        }
        val reminderEnabled = settingsRepository.snapshot().reminderEnabled
        val status = resolveStatus(
            reminderEnabled = reminderEnabled,
            permissions = permissions,
        )
        Log.i(
            REMINDER_LOG_TAG,
            "KeepAlive ensure: enabled=$reminderEnabled, overlay=${permissions.overlayGranted}, notification=${permissions.notificationGranted}, fgsAllowed=${permissions.foregroundServiceAllowed}, running=${status.serviceRunning}",
        )
        when {
            ReminderKeepAlivePolicy.shouldStopService(status) -> ReminderService.stop(appContext)
            ReminderKeepAlivePolicy.shouldStartService(status) -> {
                ensureNotificationChannel()
                ReminderService.start(appContext)
            }
        }
        ReminderTileService.requestListening(appContext)
    }

    fun stop() {
        ReminderService.stop(appContext)
        ReminderTileService.requestListening(appContext)
    }
}
