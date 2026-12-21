package com.example.myapplication.ink

import org.junit.Assert.assertEquals
import org.junit.Test

class EraserGestureTrackerTest {
    @Test
    fun repeatedHitsAndMovesEraseEachStrokeOnlyOncePerGesture() {
        val tracker = EraserGestureTracker()
        tracker.pointerPressed(10L)

        assertEquals(setOf("a"), tracker.selectNewStrokeIds(listOf("a")))
        assertEquals(emptySet<String>(), tracker.selectNewStrokeIds(listOf("a")))
        assertEquals(setOf("b"), tracker.selectNewStrokeIds(listOf("a", "b")))

        tracker.pointerReleased(10L)
        assertEquals(setOf("a"), tracker.selectNewStrokeIds(listOf("a")))
    }

    @Test
    fun simultaneousPointersKeepTheGestureSetUntilAllPointersRelease() {
        val tracker = EraserGestureTracker()
        tracker.pointerPressed(10L)
        assertEquals(setOf("a"), tracker.selectNewStrokeIds(listOf("a")))

        tracker.pointerPressed(11L)
        tracker.pointerReleased(10L)
        assertEquals(emptySet<String>(), tracker.selectNewStrokeIds(listOf("a")))

        tracker.pointerReleased(11L)
        assertEquals(setOf("a"), tracker.selectNewStrokeIds(listOf("a")))
    }

    @Test
    fun releasedPointerDoesNotBlockAnotherPointerInTheSameGesture() {
        val tracker = EraserGestureTracker()
        tracker.pointerPressed(10L)
        assertEquals(setOf("a"), tracker.selectNewStrokeIds(listOf("a")))

        tracker.pointerPressed(11L)
        tracker.pointerReleased(11L)
        assertEquals(emptySet<String>(), tracker.selectNewStrokeIds(listOf("a")))

        tracker.pointerReleased(10L)
        assertEquals(setOf("b"), tracker.selectNewStrokeIds(listOf("b")))
    }
}
