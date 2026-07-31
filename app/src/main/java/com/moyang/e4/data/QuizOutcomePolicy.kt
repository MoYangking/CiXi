package com.moyang.e4.data

import com.moyang.e4.data.local.RoundDeckEntity

/** Applies one answer to learning counters and the next eligible review time. */
internal object QuizOutcomePolicy {
    fun applyToDeck(
        deckItem: RoundDeckEntity,
        result: QuizRecordResult,
        now: Long,
        scheduleResult: ReviewScheduleResult?,
    ): RoundDeckEntity {
        if (result == QuizRecordResult.SNOOZED) {
            return deckItem.copy(
                status = if (deckItem.status == LearningStatus.NEW) LearningStatus.NEW else LearningStatus.LEARNING,
                lastAskedAt = now,
                nextEligibleAt = now + SNOOZE_DELAY_MS,
            )
        }

        val schedule = requireNotNull(scheduleResult)
        return when (result) {
            QuizRecordResult.CORRECT -> deckItem.copy(
                status = schedule.status,
                correctCount = deckItem.correctCount + 1,
                lastAskedAt = now,
                nextEligibleAt = schedule.state.dueAt,
            )

            QuizRecordResult.FUZZY,
            QuizRecordResult.WRONG -> deckItem.copy(
                status = schedule.status,
                wrongCount = deckItem.wrongCount + 1,
                lastAskedAt = now,
                nextEligibleAt = schedule.state.dueAt,
            )

            QuizRecordResult.SNOOZED -> error("Handled above")
        }
    }

    fun defaultMemoryStrength(result: QuizRecordResult): MemoryStrength = when (result) {
        QuizRecordResult.CORRECT -> MemoryStrength.FAMILIAR
        QuizRecordResult.FUZZY -> MemoryStrength.EASY_CONFUSED
        QuizRecordResult.WRONG -> MemoryStrength.COMPLETELY_FORGOTTEN
        QuizRecordResult.SNOOZED -> MemoryStrength.UNSPECIFIED
    }

    private const val SNOOZE_DELAY_MS = 5 * 60 * 1000L
}
