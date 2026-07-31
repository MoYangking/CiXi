package com.moyang.e4.data

import com.moyang.e4.data.local.RoundDeckEntity
import org.junit.Assert.assertEquals
import org.junit.Test

class QuizOutcomePolicyTest {
    @Test
    fun `snooze keeps new status and delays five minutes`() {
        val now = 1_000L
        val updated = QuizOutcomePolicy.applyToDeck(
            deckItem = deckItem(status = LearningStatus.NEW),
            result = QuizRecordResult.SNOOZED,
            now = now,
            scheduleResult = null,
        )

        assertEquals(LearningStatus.NEW, updated.status)
        assertEquals(now + 5 * 60 * 1_000L, updated.nextEligibleAt)
        assertEquals(now, updated.lastAskedAt)
    }

    @Test
    fun `wrong answer increments wrong counter`() {
        val updated = QuizOutcomePolicy.applyToDeck(
            deckItem = deckItem(status = LearningStatus.LEARNING),
            result = QuizRecordResult.WRONG,
            now = 2_000L,
            scheduleResult = ReviewScheduleResult(
                state = ReviewScheduleState(
                    reviewCount = 1,
                    intervalDays = 1,
                    easeFactor = 2.3,
                    dueAt = 3_000L,
                    lastReviewedAt = 2_000L,
                    lapseCount = 1,
                ),
                status = LearningStatus.LEARNING,
            ),
        )

        assertEquals(3, updated.wrongCount)
        assertEquals(3_000L, updated.nextEligibleAt)
    }

    private fun deckItem(status: LearningStatus) = RoundDeckEntity(
        roundKey = "round",
        wordId = 1L,
        addedFrom = AddSource.SEARCH,
        status = status,
        correctCount = 1,
        wrongCount = 2,
        lastAskedAt = null,
        nextEligibleAt = 0L,
    )
}
