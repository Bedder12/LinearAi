package com.example.myapplication

import com.example.myapplication.analysis.sync.ForegroundSyncStatus
import com.example.myapplication.domain.persistence.WorkspaceSnapshot
import com.example.myapplication.ui.workspace.RemoteSyncState
import com.example.myapplication.ui.workspace.WorkspaceUiState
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

    @Test
    fun compactStatusLabelsSeparateLocalSaveFromRemoteSync() {
        val snapshot = WorkspaceSnapshot(
            documentId = "document",
            pageId = "page",
            workSessionId = "session",
            revision = 2L,
            strokes = emptyList(),
            documentFormatVersion = 1,
            pageFormatVersion = 1,
            coordinateProfileId = "legacy-raw-canvas-v1",
            coordinateProfileVersion = 1,
            coordinateUnit = "canvas-px"
        )

        assertEquals("Saved locally", localSaveMessage(WorkspaceUiState.Ready(snapshot)))
        assertEquals("Saving", localSaveMessage(WorkspaceUiState.Saving(snapshot, 1)))
        assertEquals(
            "Local save failed",
            localSaveMessage(WorkspaceUiState.LocalSaveError(snapshot, 1, "disk failure"))
        )
        assertEquals("Waiting to upload", remoteSyncSummary(RemoteSyncState.Pending(1)))
        assertEquals("Uploading", foregroundSyncSummary(ForegroundSyncStatus.Uploading(3L, 1)))
        assertEquals("Retry", foregroundSyncSummary(ForegroundSyncStatus.Retrying(3L, 1000L)))
        assertEquals("Blocked", foregroundSyncSummary(ForegroundSyncStatus.Blocked(3L, "conflict")))
    }
}
