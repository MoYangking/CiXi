package com.moyang.e4.reminder

import com.moyang.e4.data.AppSettings
import com.moyang.e4.data.ReminderQuestionAvailability
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReminderTimingPolicyTest {
    @Test
    fun `due reminder should show cooling state when questions are not yet eligible`() {
        val now = 5 * 60 * 1000L + 1_000L
        val settings = AppSettings(
            reminderEnabled = true,
            reminderIntervalMinutes = 5,
            lastReminderAt = 0L,
        )

        val decision = ReminderTimingPolicy.createNotificationDecision(
            settings = settings,
            now = now,
            questionAvailability = ReminderQuestionAvailability(
                hasWords = true,
                availableNow = false,
                nextEligibleAt = now + 2 * 60 * 1000L,
            ),
            pendingUnlockedReminder = false,
        )

        assertEquals(ReminderNotificationKind.COOLING_DOWN, decision.kind)
        assertEquals(now + 2 * 60 * 1000L, decision.nextReminderAt)
        assertTrue(decision.useCountdown)
    }

    @Test
    fun `active session should show waiting state when next question is cooling down`() {
        val now = 10_000L
        val settings = AppSettings(
            reminderEnabled = true,
            reminderIntervalMinutes = 5,
            lastReminderAt = now,
            sessionRemainingCount = 3,
        )

        val decision = ReminderTimingPolicy.createNotificationDecision(
            settings = settings,
            now = now,
            questionAvailability = ReminderQuestionAvailability(
                hasWords = true,
                availableNow = false,
                nextEligibleAt = now + 90_000L,
            ),
            pendingUnlockedReminder = false,
        )

        assertEquals(ReminderNotificationKind.SESSION_WAITING_QUESTION, decision.kind)
        assertEquals(now + 90_000L, decision.nextReminderAt)
        assertTrue(decision.useCountdown)
    }

    @Test
    fun `pending unlocked reminder should stay in waiting unlock state`() {
        val now = 5 * 60 * 1000L + 1_000L
        val settings = AppSettings(
            reminderEnabled = true,
            reminderIntervalMinutes = 5,
            lastReminderAt = 0L,
        )

        val decision = ReminderTimingPolicy.createNotificationDecision(
            settings = settings,
            now = now,
            questionAvailability = ReminderQuestionAvailability(
                hasWords = true,
                availableNow = true,
                nextEligibleAt = now,
            ),
            pendingUnlockedReminder = true,
        )

        assertEquals(ReminderNotificationKind.WAITING_UNLOCK, decision.kind)
        assertFalse(decision.useCountdown)
    }

    @Test
    fun `loop delay should align closely with the next eligible question`() {
        val now = 100_000L
        val settings = AppSettings(
            reminderEnabled = true,
            reminderIntervalMinutes = 5,
            lastReminderAt = now,
            sessionRemainingCount = 2,
        )

        val delayMs = ReminderTimingPolicy.computeLoopDelayMs(
            settings = settings,
            now = now,
            questionAvailability = ReminderQuestionAvailability(
                hasWords = true,
                availableNow = false,
                nextEligibleAt = now + 4_000L,
            ),
            pendingUnlockedReminder = false,
        )

        assertEquals(4_000L, delayMs)
    }
}
