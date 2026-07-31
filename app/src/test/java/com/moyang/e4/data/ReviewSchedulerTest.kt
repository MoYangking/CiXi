package com.moyang.e4.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ReviewSchedulerTest {
    @Test
    fun `first correct review should schedule a short learning step`() {
        val now = 1_000_000L

        val result = ReviewScheduler.review(
            current = ReviewScheduleState(),
            result = QuizRecordResult.CORRECT,
            memoryStrength = MemoryStrength.FAMILIAR,
            now = now,
        )

        assertEquals(1, result.state.reviewCount)
        assertEquals(0, result.state.intervalDays)
        assertEquals(now + 10 * 60 * 1000L, result.state.dueAt)
        assertEquals(LearningStatus.LEARNING, result.status)
    }

    @Test
    fun `second correct review should grow into a day level interval`() {
        val now = 2_000_000L
        val current = ReviewScheduleState(
            reviewCount = 1,
            intervalDays = 0,
            easeFactor = 2.5,
            dueAt = now,
            lastReviewedAt = now - 10 * 60 * 1000L,
            lapseCount = 0,
        )

        val result = ReviewScheduler.review(
            current = current,
            result = QuizRecordResult.CORRECT,
            memoryStrength = MemoryStrength.FAMILIAR,
            now = now,
        )

        assertEquals(2, result.state.reviewCount)
        assertEquals(1, result.state.intervalDays)
        assertEquals(now + 24 * 60 * 60 * 1000L, result.state.dueAt)
    }

    @Test
    fun `wrong review should reset repetition and schedule a quick relearn`() {
        val now = 3_000_000L
        val current = ReviewScheduleState(
            reviewCount = 3,
            intervalDays = 8,
            easeFactor = 2.4,
            dueAt = now + 8 * 24 * 60 * 60 * 1000L,
            lastReviewedAt = now - 24 * 60 * 60 * 1000L,
            lapseCount = 1,
        )

        val result = ReviewScheduler.review(
            current = current,
            result = QuizRecordResult.WRONG,
            memoryStrength = MemoryStrength.COMPLETELY_FORGOTTEN,
            now = now,
        )

        assertEquals(0, result.state.reviewCount)
        assertEquals(0, result.state.intervalDays)
        assertEquals(now + 2 * 60 * 1000L, result.state.dueAt)
        assertEquals(2, result.state.lapseCount)
        assertTrue(result.state.easeFactor < current.easeFactor)
        assertEquals(LearningStatus.LEARNING, result.status)
    }
}
