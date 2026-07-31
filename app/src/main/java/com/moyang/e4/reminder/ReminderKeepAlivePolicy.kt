package com.moyang.e4.reminder

@Suppress("EnumEntryName")
enum class ReminderKeepAliveReadyLevel(val key: String) {
    ready("ready"),
    degraded("degraded"),
    blocked("blocked"),
}

data class ReminderKeepAlivePermissions(
    val overlayGranted: Boolean,
    val notificationGranted: Boolean,
    val foregroundServiceAllowed: Boolean,
    val batteryOptimizationIgnored: Boolean,
)

data class ReminderKeepAliveStatus(
    val reminderEnabled: Boolean,
    val overlayGranted: Boolean,
    val notificationGranted: Boolean,
    val foregroundServiceAllowed: Boolean,
    val batteryOptimizationIgnored: Boolean,
    val serviceRunning: Boolean,
    val readyLevel: ReminderKeepAliveReadyLevel,
)

object ReminderKeepAlivePolicy {
    private val restoreActions = setOf(
        "android.intent.action.BOOT_COMPLETED",
        "android.intent.action.LOCKED_BOOT_COMPLETED",
        "android.intent.action.MY_PACKAGE_REPLACED",
    )

    fun resolveStatus(
        reminderEnabled: Boolean,
        overlayGranted: Boolean,
        notificationGranted: Boolean,
        foregroundServiceAllowed: Boolean,
        batteryOptimizationIgnored: Boolean,
        serviceRunning: Boolean,
    ): ReminderKeepAliveStatus {
        val readyLevel = when {
            !overlayGranted || !notificationGranted -> ReminderKeepAliveReadyLevel.blocked
            !foregroundServiceAllowed -> ReminderKeepAliveReadyLevel.degraded
            !batteryOptimizationIgnored -> ReminderKeepAliveReadyLevel.degraded
            reminderEnabled && !serviceRunning -> ReminderKeepAliveReadyLevel.degraded
            !reminderEnabled && serviceRunning -> ReminderKeepAliveReadyLevel.degraded
            else -> ReminderKeepAliveReadyLevel.ready
        }
        return ReminderKeepAliveStatus(
            reminderEnabled = reminderEnabled,
            overlayGranted = overlayGranted,
            notificationGranted = notificationGranted,
            foregroundServiceAllowed = foregroundServiceAllowed,
            batteryOptimizationIgnored = batteryOptimizationIgnored,
            serviceRunning = serviceRunning,
            readyLevel = readyLevel,
        )
    }

    fun resolveStatus(
        reminderEnabled: Boolean,
        permissions: ReminderKeepAlivePermissions,
        serviceRunning: Boolean,
    ): ReminderKeepAliveStatus {
        return resolveStatus(
            reminderEnabled = reminderEnabled,
            overlayGranted = permissions.overlayGranted,
            notificationGranted = permissions.notificationGranted,
            foregroundServiceAllowed = permissions.foregroundServiceAllowed,
            batteryOptimizationIgnored = permissions.batteryOptimizationIgnored,
            serviceRunning = serviceRunning,
        )
    }

    fun shouldStartService(status: ReminderKeepAliveStatus): Boolean {
        return status.reminderEnabled &&
            status.overlayGranted &&
            status.notificationGranted &&
            !status.serviceRunning
    }

    fun shouldStopService(status: ReminderKeepAliveStatus): Boolean {
        return status.serviceRunning &&
            (!status.reminderEnabled || !status.overlayGranted || !status.notificationGranted)
    }

    fun acceptsRestoreAction(action: String?): Boolean = action != null && action in restoreActions
}
