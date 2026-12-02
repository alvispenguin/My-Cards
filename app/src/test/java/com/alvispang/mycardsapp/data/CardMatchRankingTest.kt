package com.alvispang.mycardsapp.data

import org.junit.Assert.assertEquals
import org.junit.Test

class CardMatchRankingTest {
    @Test
    fun ranksByInliersThenRatioAndIncludesWeakMatches() {
        val weak = CardMatch(1, "file:///weak.jpg", 0, 0, 0.0, 0f)
        val fewerInliers = CardMatch(2, "file:///fewer.jpg", 10, 20, 0.9, 0f)
        val lowerRatio = CardMatch(3, "file:///lower-ratio.jpg", 20, 30, 0.5, 0f)
        val higherRatio = CardMatch(4, "file:///higher-ratio.jpg", 20, 30, 0.8, 0f)

        assertEquals(
            listOf(higherRatio, lowerRatio, fewerInliers, weak),
            sortCardMatches(listOf(weak, fewerInliers, lowerRatio, higherRatio))
        )
    }

    @Test
    fun usesDescendingIdForStableTies() {
        val older = CardMatch(1, "file:///older.jpg", 5, 10, 0.5, 0f)
        val newer = CardMatch(2, "file:///newer.jpg", 5, 10, 0.5, 0f)

        assertEquals(listOf(newer, older), sortCardMatches(listOf(older, newer)))
    }

    @Test
    fun displaysOnlyTheFiveHighestRankedCards() {
        val cards = (1L..7L).map { id ->
            CardMatch(id, "file:///card-$id.jpg", id.toInt(), 10, id / 10.0, 0f)
        }.reversed()

        assertEquals(
            listOf(7L, 6L, 5L, 4L, 3L),
            displayedCardMatches(cards).map { it.id }
        )
    }
}
