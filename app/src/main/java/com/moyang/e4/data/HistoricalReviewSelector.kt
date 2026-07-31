package com.moyang.e4.data

import kotlin.random.Random

/** Contains only the probability policy for inserting historical weak words. */
object HistoricalReviewSelector {
    fun select(
        settings: AppSettings,
        roll: Int = Random.nextInt(100),
    ): ReviewBookType? {
        require(roll in 0..99) { "roll must be between 0 and 99" }
        val wrongChance = settings.historicalWrongReviewChancePercent.coerceIn(0, 100)
        val fuzzyChance = settings.historicalFuzzyReviewChancePercent.coerceIn(0, 100)
        val totalChance = (wrongChance + fuzzyChance).coerceAtMost(100)
        return when {
            roll >= totalChance -> null
            roll < wrongChance -> ReviewBookType.WRONG
            else -> ReviewBookType.FUZZY
        }
    }
}
