package com.example.myapplication.ui.navigation

import androidx.ink.strokes.Stroke
import com.example.myapplication.domain.TrackedStroke
import com.example.myapplication.domain.persistence.OutboxBatchIdentity
import com.example.myapplication.domain.persistence.StoredOutboxBatch
import com.example.myapplication.domain.persistence.WorkspaceRepository
import com.example.myapplication.domain.persistence.WorkspaceRepositoryException
import com.example.myapplication.domain.persistence.WorkspaceSnapshot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AppNavigationViewModelTest {
    @Test
    fun routeComesFromSavedDocumentWithoutCreatingNewIdentityOrEdits() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val repository = FakeRepository()
            val navigation = AppNavigationViewModel(repository)
            assertEquals(AppDestination.Loading, navigation.destination)
            advanceUntilIdle()

            assertEquals(AppDestination.Workspace("document-7"), navigation.destination)
            assertEquals(1, repository.loadCount)
            assertEquals(0, repository.mutationCount)
            assertEquals(7L, repository.snapshot.revision)

            // Recreating the route owner still uses Room's stable ID, not a random one.
            val recreated = AppNavigationViewModel(repository)
            advanceUntilIdle()
            assertEquals(AppDestination.Workspace("document-7"), recreated.destination)
            assertEquals(0, repository.mutationCount)
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun loadFailureKeepsWorkspaceUnavailableUntilExplicitRetry() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val repository = FakeRepository().apply { failNextLoad = true }
            val navigation = AppNavigationViewModel(repository)
            advanceUntilIdle()
            assertEquals(AppDestination.Unavailable, navigation.destination)
            assertEquals(0, repository.mutationCount)

            navigation.reload()
            advanceUntilIdle()
            assertEquals(AppDestination.Workspace("document-7"), navigation.destination)
            assertEquals(2, repository.loadCount)
            assertEquals(0, repository.mutationCount)
        } finally {
            Dispatchers.resetMain()
        }
    }

    private class FakeRepository : WorkspaceRepository {
        val snapshot = WorkspaceSnapshot(
            documentId = "document-7",
            pageId = "page-1",
            workSessionId = "session-1",
            revision = 7L,
            strokes = emptyList(),
            documentFormatVersion = 1,
            pageFormatVersion = 1,
            coordinateProfileId = "legacy-raw-canvas-v1",
            coordinateProfileVersion = 1,
            coordinateUnit = "canvas-px"
        )
        var failNextLoad = false
        var loadCount = 0
        var mutationCount = 0

        override suspend fun createOrLoadWorkspace(): WorkspaceSnapshot {
            loadCount++
            if (failNextLoad) {
                failNextLoad = false
                throw WorkspaceRepositoryException("unavailable")
            }
            return snapshot
        }
        override suspend fun loadWorkspace(): WorkspaceSnapshot = snapshot
        override suspend fun addStrokes(strokes: Collection<Stroke>): WorkspaceSnapshot {
            mutationCount++
            error("Navigation must not mutate documents")
        }
        override suspend fun addTrackedStrokes(strokes: Collection<TrackedStroke>): WorkspaceSnapshot {
            mutationCount++
            error("Navigation must not mutate documents")
        }
        override suspend fun removeStrokes(strokes: Collection<TrackedStroke>): WorkspaceSnapshot {
            mutationCount++
            error("Navigation must not mutate documents")
        }
        override suspend fun clear(): WorkspaceSnapshot {
            mutationCount++
            error("Navigation must not mutate documents")
        }
        override suspend fun readPendingBatches(): List<StoredOutboxBatch> = emptyList()
        override fun observePendingBatchCount(): Flow<Int> = flowOf(0)
        override fun observeLastConfirmedRevision(): Flow<Long?> = flowOf(null)
        override suspend fun acknowledgeBatches(batches: List<OutboxBatchIdentity>) {
            mutationCount++
            error("Navigation must not acknowledge uploads")
        }
    }
}
