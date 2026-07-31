package com.moyang.e4.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HistoricalReviewSelectorTest {
    private val settings = AppSettings(
        historicalWrongReviewChancePercent = 10,
        historicalFuzzyReviewChancePercent = 5,
    )

    @Test
    fun `roll in wrong range selects wrong book`() {
        assertEquals(ReviewBookType.WRONG, HistoricalReviewSelector.select(settings, roll = 9))
    }

    @Test
    fun `roll in fuzzy range selects fuzzy book`() {
        assertEquals(ReviewBookType.FUZZY, HistoricalReviewSelector.select(settings, roll = 10))
    }

    @Test
    fun `roll outside configured chance selects no historical review`() {
        assertNull(HistoricalReviewSelector.select(settings, roll = 15))
    }
}
