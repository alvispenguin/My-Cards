package com.alvispang.mycardsapp.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class CollectionGridZoomTest {
    @Test
    fun pinchInAndOutAdjustsAllFourColumnCounts() {
        var state = CollectionGridZoom(2)
        state = state.apply(1f / 1.2f)
        assertEquals(3, state.columns)
        state = state.apply(1f / 1.2f)
        assertEquals(4, state.columns)
        state = state.apply(1.2f)
        assertEquals(3, state.columns)
        state = state.apply(1.2f)
        assertEquals(2, state.columns)
        state = state.apply(1.2f)
        assertEquals(1, state.columns)
    }

    @Test
    fun smallMovementsAccumulateAndLargeMovementsCanSkipSteps() {
        val partial = CollectionGridZoom(2).apply(1.1f)
        assertEquals(2, partial.columns)
        assertEquals(1, partial.apply(1.1f).columns)
        assertEquals(4, CollectionGridZoom(1).apply(0.5f).columns)
    }

    @Test
    fun clampsAtLimitsWithoutAccumulatingMovementBeyondThem() {
        val minimum = CollectionGridZoom(1).apply(2f)
        assertEquals(1, minimum.columns)
        assertEquals(1f, minimum.accumulatedZoom, 0.0001f)
        assertEquals(2, minimum.apply(0.8f).columns)

        val maximum = CollectionGridZoom(4).apply(0.5f)
        assertEquals(4, maximum.columns)
        assertEquals(1f, maximum.accumulatedZoom, 0.0001f)
        assertEquals(3, maximum.apply(1.25f).columns)
    }
}
