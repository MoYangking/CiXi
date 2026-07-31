package com.moyang.e4.data

import kotlin.math.ceil

private const val DAY_MS = 24 * 60 * 60 * 1000L
private const val HOUR_MS = 60 * 60 * 1000L
private const val MINUTE_MS = 60 * 1000L
private const val DEFAULT_EASE_FACTOR = 2.5
private const val MIN_EASE_FACTOR = 1.3
private const val MAX_EASE_FACTOR = 2.8
private const val FIRST_SUCCESS_STEP_MS = 10 * MINUTE_MS
private const val HARD_REVIEW_STEP_MS = 20 * MINUTE_MS
private const val SHORT_LAPSE_STEP_MS = 5 * MINUTE_MS
private const val FULL_LAPSE_STEP_MS = 2 * MINUTE_MS

data class ReviewScheduleState(
    val reviewCount: Int = 0,
    val intervalDays: Int = 0,
    val easeFactor: Double = DEFAULT_EASE_FACTOR,
    val dueAt: Long = 0L,
    val lastReviewedAt: Long? = null,
    val lapseCount: Int = 0,
)

data class ReviewScheduleResult(
    val state: ReviewScheduleState,
    val status: LearningStatus,
)

object ReviewScheduler {
    fun review(
        current: ReviewScheduleState,
        result: QuizRecordResult,
        memoryStrength: MemoryStrength,
        now: Long,
    ): ReviewScheduleResult {
        val state = current.normalized()
        return when (result) {
            QuizRecordResult.CORRECT -> reviewCorrect(state, now)
            QuizRecordResult.FUZZY -> reviewFuzzy(state, now)
            QuizRecordResult.WRONG -> reviewWrong(state, memoryStrength, now)
            QuizRecordResult.SNOOZED -> ReviewScheduleResult(state, LearningStatus.LEARNING)
        }
    }

    private fun reviewCorrect(
        current: ReviewScheduleState,
        now: Long,
    ): ReviewScheduleResult {
        val nextEaseFactor = adjustedEaseFactor(current.easeFactor, quality = 5)
        val nextReviewCount = current.reviewCount + 1
        val nextIntervalDays = when (nextReviewCount) {
            1 -> 0
            2 -> 1
            3 -> 6
            else -> ceil(maxOf(6, current.intervalDays).toDouble() * nextEaseFactor).toInt()
        }
        val nextDueAt = when (nextReviewCount) {
            1 -> now + FIRST_SUCCESS_STEP_MS
            2 -> now + DAY_MS
            3 -> now + 6 * DAY_MS
            else -> now + nextIntervalDays * DAY_MS
        }
        val nextState = ReviewScheduleState(
            reviewCount = nextReviewCount,
            intervalDays = nextIntervalDays,
            easeFactor = nextEaseFactor,
            dueAt = nextDueAt,
            lastReviewedAt = now,
            lapseCount = current.lapseCount,
        )
        return ReviewScheduleResult(
            state = nextState,
            status = statusFor(nextState),
        )
    }

    private fun reviewFuzzy(
        current: ReviewScheduleState,
        now: Long,
    ): ReviewScheduleResult {
        val nextEaseFactor = adjustedEaseFactor(current.easeFactor, quality = 3)
        val nextReviewCount = maxOf(1, current.reviewCount)
        val nextIntervalDays = if (current.reviewCount <= 1) 0 else maxOf(1, current.intervalDays)
        val nextDueAt = if (current.reviewCount == 0) {
            now + HARD_REVIEW_STEP_MS
        } else {
            now + 6 * HOUR_MS
        }
        val nextState = ReviewScheduleState(
            reviewCount = nextReviewCount,
            intervalDays = nextIntervalDays,
            easeFactor = nextEaseFactor,
            dueAt = nextDueAt,
            lastReviewedAt = now,
            lapseCount = current.lapseCount,
        )
        return ReviewScheduleResult(
            state = nextState,
            status = LearningStatus.LEARNING,
        )
    }

    private fun reviewWrong(
        current: ReviewScheduleState,
        memoryStrength: MemoryStrength,
        now: Long,
    ): ReviewScheduleResult {
        val quality = when (memoryStrength) {
            MemoryStrength.COMPLETELY_FORGOTTEN -> 1
            MemoryStrength.EASY_CONFUSED -> 2
            else -> 2
        }
        val nextEaseFactor = adjustedEaseFactor(current.easeFactor, quality)
        val nextState = ReviewScheduleState(
            reviewCount = 0,
            intervalDays = 0,
            easeFactor = nextEaseFactor,
            dueAt = now + when (memoryStrength) {
                MemoryStrength.COMPLETELY_FORGOTTEN -> FULL_LAPSE_STEP_MS
                else -> SHORT_LAPSE_STEP_MS
            },
            lastReviewedAt = now,
            lapseCount = current.lapseCount + 1,
        )
        return ReviewScheduleResult(
            state = nextState,
            status = LearningStatus.LEARNING,
        )
    }

    private fun adjustedEaseFactor(current: Double, quality: Int): Double {
        val next = current + (0.1 - (5 - quality) * (0.08 + (5 - quality) * 0.02))
        return next.coerceIn(MIN_EASE_FACTOR, MAX_EASE_FACTOR)
    }

    private fun statusFor(state: ReviewScheduleState): LearningStatus {
        return when {
            state.reviewCount <= 0 -> LearningStatus.NEW
            state.reviewCount >= 4 || state.intervalDays >= 21 -> LearningStatus.MASTERED
            else -> LearningStatus.LEARNING
        }
    }

    private fun ReviewScheduleState.normalized(): ReviewScheduleState {
        return copy(
            reviewCount = reviewCount.coerceAtLeast(0),
            intervalDays = intervalDays.coerceAtLeast(0),
            easeFactor = if (easeFactor == 0.0) DEFAULT_EASE_FACTOR else easeFactor.coerceIn(MIN_EASE_FACTOR, MAX_EASE_FACTOR),
            dueAt = dueAt.coerceAtLeast(0L),
            lapseCount = lapseCount.coerceAtLeast(0),
        )
    }
}
