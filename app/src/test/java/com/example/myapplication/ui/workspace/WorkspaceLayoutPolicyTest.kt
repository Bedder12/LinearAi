package com.example.myapplication.ui.workspace

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkspaceLayoutPolicyTest {
    @Test
    fun usesAvailableContentWidthAtOriginalS01Boundaries() {
        assertEquals(WorkspaceWidthClass.Compact, WorkspaceLayoutPolicy.classify(0f))
        assertEquals(WorkspaceWidthClass.Compact, WorkspaceLayoutPolicy.classify(599.9f))
        assertEquals(WorkspaceWidthClass.Medium, WorkspaceLayoutPolicy.classify(600f))
        assertEquals(WorkspaceWidthClass.Medium, WorkspaceLayoutPolicy.classify(839.9f))
        assertEquals(WorkspaceWidthClass.Expanded, WorkspaceLayoutPolicy.classify(840f))
        assertEquals(WorkspaceWidthClass.Expanded, WorkspaceLayoutPolicy.classify(1199.9f))
        assertEquals(WorkspaceWidthClass.Wide, WorkspaceLayoutPolicy.classify(1200f))
    }

    @Test
    fun railIsNeverPersistentBelowExpandedAndReservesCanvasWidth() {
        assertFalse(WorkspaceLayoutPolicy.allowsPersistentPageRail(599f))
        assertFalse(WorkspaceLayoutPolicy.allowsPersistentPageRail(600f))
        assertFalse(WorkspaceLayoutPolicy.allowsPersistentPageRail(839.9f))
        assertTrue(WorkspaceLayoutPolicy.allowsPersistentPageRail(840f))
        assertTrue(WorkspaceLayoutPolicy.allowsPersistentPageRail(1199.9f))
        assertTrue(WorkspaceLayoutPolicy.allowsPersistentPageRail(1200f))
        assertTrue(
            840f - WorkspaceLayoutPolicy.PERSISTENT_PAGE_RAIL_DP >=
                WorkspaceLayoutPolicy.MIN_CANVAS_WIDTH_DP
        )
    }

    @Test
    fun invalidContentWidthsAreRejected() {
        assertThrows(IllegalArgumentException::class.java) {
            WorkspaceLayoutPolicy.classify(Float.NaN)
        }
        assertThrows(IllegalArgumentException::class.java) {
            WorkspaceLayoutPolicy.classify(-1f)
        }
    }
}
