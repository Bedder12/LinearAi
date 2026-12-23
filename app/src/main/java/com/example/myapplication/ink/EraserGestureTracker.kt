package com.example.myapplication.ink

internal class EraserGestureTracker {
    private val activePointerIds = mutableSetOf<Long>()
    private val erasedStrokeIds = mutableSetOf<String>()

    fun pointerPressed(pointerId: Long) {
        activePointerIds.add(pointerId)
    }

    fun pointerReleased(pointerId: Long) {
        activePointerIds.remove(pointerId)
        if (activePointerIds.isEmpty()) {
            erasedStrokeIds.clear()
        }
    }

    fun selectNewStrokeIds(strokeIds: Collection<String>): Set<String> {
        val newIds = strokeIds.filter { it !in erasedStrokeIds }.toSet()
        erasedStrokeIds.addAll(newIds)
        return newIds
    }

    fun reset() {
        activePointerIds.clear()
        erasedStrokeIds.clear()
    }
}
