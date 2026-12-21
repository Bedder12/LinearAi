package com.example.myapplication

import com.example.myapplication.analysis.sync.ForegroundSyncStatus
import org.junit.Assert.assertEquals
import org.junit.Test

class WorkspaceStatusTest {
    @Test
    fun noPendingUploadsDistinguishesKnownAndUnknownConfirmation() {
        assertEquals(
            "No pending uploads. Server-confirmed revision: unknown (not verified).",
            foregroundSyncMessage(ForegroundSyncStatus.NoPendingChanges, null)
        )
        assertEquals(
            "No pending uploads. Last server-confirmed revision: 46.",
            foregroundSyncMessage(ForegroundSyncStatus.NoPendingChanges, 46L)
        )
    }

    @Test
    fun otherSyncStatesRemainActionableAndDistinct() {
        assertEquals(
            "Uploading revision 7 (2 pending batch(es))…",
            foregroundSyncMessage(ForegroundSyncStatus.Uploading(7L, 2), 6L)
        )
        assertEquals(
            "Upload of revision 7 failed temporarily; retry scheduled.",
            foregroundSyncMessage(ForegroundSyncStatus.Retrying(7L, 1000L), 6L)
        )
        assertEquals(
            "Remote sync stopped: server conflict. Local work is preserved.",
            foregroundSyncMessage(
                ForegroundSyncStatus.Blocked(7L, "server conflict"),
                6L
            )
        )
    }
}
