package com.moyang.e4.reminder

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReminderKeepAlivePolicyTest {
    @Test
    fun `enabled reminder with all prerequisites should be ready`() {
        val status = ReminderKeepAlivePolicy.resolveStatus(
            reminderEnabled = true,
            overlayGranted = true,
            notificationGranted = true,
            foregroundServiceAllowed = true,
            batteryOptimizationIgnored = true,
            serviceRunning = true,
        )

        assertEquals(ReminderKeepAliveReadyLevel.ready, status.readyLevel)
        assertFalse(ReminderKeepAlivePolicy.shouldStartService(status))
        assertFalse(ReminderKeepAlivePolicy.shouldStopService(status))
    }

    @Test
    fun `missing overlay should block reminder service`() {
        val status = ReminderKeepAlivePolicy.resolveStatus(
            reminderEnabled = true,
            overlayGranted = false,
            notificationGranted = true,
            foregroundServiceAllowed = true,
            batteryOptimizationIgnored = true,
            serviceRunning = false,
        )

        assertEquals(ReminderKeepAliveReadyLevel.blocked, status.readyLevel)
        assertFalse(ReminderKeepAlivePolicy.shouldStartService(status))
    }

    @Test
    fun `missing notification should block reminder service`() {
        val status = ReminderKeepAlivePolicy.resolveStatus(
            reminderEnabled = true,
            overlayGranted = true,
            notificationGranted = false,
            foregroundServiceAllowed = true,
            batteryOptimizationIgnored = true,
            serviceRunning = false,
        )

        assertEquals(ReminderKeepAliveReadyLevel.blocked, status.readyLevel)
        assertFalse(ReminderKeepAlivePolicy.shouldStartService(status))
    }

    @Test
    fun `missing battery whitelist should degrade but still allow start`() {
        val status = ReminderKeepAlivePolicy.resolveStatus(
            reminderEnabled = true,
            overlayGranted = true,
            notificationGranted = true,
            foregroundServiceAllowed = true,
            batteryOptimizationIgnored = false,
            serviceRunning = false,
        )

        assertEquals(ReminderKeepAliveReadyLevel.degraded, status.readyLevel)
        assertTrue(ReminderKeepAlivePolicy.shouldStartService(status))
    }

    @Test
    fun `disabled reminder with residual service should degrade and stop`() {
        val status = ReminderKeepAlivePolicy.resolveStatus(
            reminderEnabled = false,
            overlayGranted = true,
            notificationGranted = true,
            foregroundServiceAllowed = true,
            batteryOptimizationIgnored = true,
            serviceRunning = true,
        )

        assertEquals(ReminderKeepAliveReadyLevel.degraded, status.readyLevel)
        assertTrue(ReminderKeepAlivePolicy.shouldStopService(status))
    }

    @Test
    fun `restricted special use foreground service should block reminder start`() {
        val status = ReminderKeepAlivePolicy.resolveStatus(
            reminderEnabled = true,
            overlayGranted = true,
            notificationGranted = true,
            foregroundServiceAllowed = false,
            batteryOptimizationIgnored = true,
            serviceRunning = false,
        )

        assertEquals(ReminderKeepAliveReadyLevel.blocked, status.readyLevel)
        assertFalse(ReminderKeepAlivePolicy.shouldStartService(status))
    }

    @Test
    fun `boot and package replaced actions should be accepted`() {
        assertTrue(ReminderKeepAlivePolicy.acceptsRestoreAction("android.intent.action.BOOT_COMPLETED"))
        assertTrue(ReminderKeepAlivePolicy.acceptsRestoreAction("android.intent.action.LOCKED_BOOT_COMPLETED"))
        assertTrue(ReminderKeepAlivePolicy.acceptsRestoreAction("android.intent.action.MY_PACKAGE_REPLACED"))
        assertFalse(ReminderKeepAlivePolicy.acceptsRestoreAction("android.intent.action.SCREEN_ON"))
        assertFalse(ReminderKeepAlivePolicy.acceptsRestoreAction(null))
    }
}
