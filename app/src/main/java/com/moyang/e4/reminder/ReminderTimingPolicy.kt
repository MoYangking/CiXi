package com.moyang.e4.reminder

import com.moyang.e4.data.AppSettings
import com.moyang.e4.data.ReminderQuestionAvailability
import kotlin.math.max
import kotlin.math.min

private const val DEFAULT_POLL_INTERVAL_MS = 30 * 1000L
private const val TARGET_ALIGNMENT_WINDOW_MS = 5 * 1000L
private const val MEDIUM_COUNTDOWN_WINDOW_MS = 5 * 60 * 1000L
private const val SHORT_COUNTDOWN_WINDOW_MS = 60 * 1000L
private const val MEDIUM_COUNTDOWN_REFRESH_MS = 5 * 1000L
private const val SHORT_COUNTDOWN_REFRESH_MS = 1_000L
private const val MIN_POLL_INTERVAL_MS = 1_000L
private const val LONG_COOLDOWN_MIN_MS = 60 * 60 * 1000L
private const val LONG_COOLDOWN_INTERVAL_MULTIPLIER = 3L

internal enum class ReminderNotificationKind {
    EMPTY_DECK,
    SESSION_ACTIVE,
    SESSION_WAITING_QUESTION,
    WAITING_UNLOCK,
    DUE_NOW,
    COOLING_DOWN,
    LONG_COOLING_DOWN,
    COUNTDOWN,
}

internal data class ReminderNotificationDecision(
    val kind: ReminderNotificationKind,
    val nextReminderAt: Long,
    val useCountdown: Boolean,
)

internal object ReminderTimingPolicy {
    fun createNotificationDecision(
        settings: AppSettings,
        now: Long,
        questionAvailability: ReminderQuestionAvailability,
        pendingUnlockedReminder: Boolean,
    ): ReminderNotificationDecision {
        if (!questionAvailability.hasWords) {
            return ReminderNotificationDecision(
                kind = ReminderNotificationKind.EMPTY_DECK,
                nextReminderAt = now,
                useCountdown = false,
            )
        }

        if (pendingUnlockedReminder && questionAvailability.availableNow) {
            return ReminderNotificationDecision(
                kind = ReminderNotificationKind.WAITING_UNLOCK,
                nextReminderAt = now,
                useCountdown = false,
            )
        }

        val sessionActive = settings.sessionRemainingCount > 0
        val intervalDueAt = settings.lastReminderAt + reminderIntervalMs(settings)
        val nextQuestionAt = questionAvailability.nextEligibleAt ?: intervalDueAt
        val effectiveReminderAt = max(intervalDueAt, nextQuestionAt)
        val remainingMs = (effectiveReminderAt - now).coerceAtLeast(0L)

        if (sessionActive) {
            return if (questionAvailability.availableNow) {
                ReminderNotificationDecision(
                    kind = ReminderNotificationKind.SESSION_ACTIVE,
                    nextReminderAt = now,
                    useCountdown = false,
                )
            } else {
                ReminderNotificationDecision(
                    kind = ReminderNotificationKind.SESSION_WAITING_QUESTION,
                    nextReminderAt = nextQuestionAt,
                    useCountdown = nextQuestionAt > now,
                )
            }
        }

        val dueByInterval = now >= intervalDueAt
        return when {
            dueByInterval && questionAvailability.availableNow -> ReminderNotificationDecision(
                kind = ReminderNotificationKind.DUE_NOW,
                nextReminderAt = now,
                useCountdown = false,
            )

            dueByInterval -> ReminderNotificationDecision(
                kind = ReminderNotificationKind.COOLING_DOWN,
                nextReminderAt = effectiveReminderAt,
                useCountdown = effectiveReminderAt > now,
            )

            isLongCooldownWait(settings, remainingMs) -> ReminderNotificationDecision(
                kind = ReminderNotificationKind.LONG_COOLING_DOWN,
                nextReminderAt = effectiveReminderAt,
                useCountdown = false,
            )

            else -> ReminderNotificationDecision(
                kind = ReminderNotificationKind.COUNTDOWN,
                nextReminderAt = effectiveReminderAt,
                useCountdown = effectiveReminderAt > now,
            )
        }
    }

    fun computeLoopDelayMs(
        settings: AppSettings,
        now: Long,
        questionAvailability: ReminderQuestionAvailability,
        pendingUnlockedReminder: Boolean,
    ): Long {
        if (pendingUnlockedReminder || !questionAvailability.hasWords) {
            return DEFAULT_POLL_INTERVAL_MS
        }

        val sessionActive = settings.sessionRemainingCount > 0
        val intervalDueAt = settings.lastReminderAt + reminderIntervalMs(settings)
        val targetAt = when {
            sessionActive && !questionAvailability.availableNow -> questionAvailability.nextEligibleAt
            sessionActive -> null
            else -> max(intervalDueAt, questionAvailability.nextEligibleAt ?: intervalDueAt)
        }
        return alignDelay(now, targetAt)
    }

    private fun alignDelay(now: Long, targetAt: Long?): Long {
        if (targetAt == null) return DEFAULT_POLL_INTERVAL_MS
        val remainingMs = targetAt - now
        if (remainingMs <= 0L) return DEFAULT_POLL_INTERVAL_MS
        if (remainingMs <= SHORT_COUNTDOWN_WINDOW_MS) {
            return min(SHORT_COUNTDOWN_REFRESH_MS, remainingMs).coerceAtLeast(MIN_POLL_INTERVAL_MS)
        }
        if (remainingMs <= MEDIUM_COUNTDOWN_WINDOW_MS) {
            return min(MEDIUM_COUNTDOWN_REFRESH_MS, remainingMs).coerceAtLeast(MIN_POLL_INTERVAL_MS)
        }
        if (remainingMs <= TARGET_ALIGNMENT_WINDOW_MS) {
            return max(remainingMs, MIN_POLL_INTERVAL_MS)
        }
        return max(
            MIN_POLL_INTERVAL_MS,
            min(DEFAULT_POLL_INTERVAL_MS, remainingMs - TARGET_ALIGNMENT_WINDOW_MS),
        )
    }

    private fun reminderIntervalMs(settings: AppSettings): Long {
        return settings.reminderIntervalMinutes.coerceAtLeast(1) * 60_000L
    }

    private fun isLongCooldownWait(
        settings: AppSettings,
        remainingMs: Long,
    ): Boolean {
        val thresholdMs = max(
            LONG_COOLDOWN_MIN_MS,
            reminderIntervalMs(settings) * LONG_COOLDOWN_INTERVAL_MULTIPLIER,
        )
        return remainingMs >= thresholdMs
    }
}
