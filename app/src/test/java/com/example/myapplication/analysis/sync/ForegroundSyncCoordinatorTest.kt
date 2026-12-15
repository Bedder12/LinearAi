package com.example.myapplication.analysis.sync

import androidx.ink.strokes.Stroke
import com.example.myapplication.analysis.repository.SyncResult
import com.example.myapplication.domain.TrackedStroke
import com.example.myapplication.domain.persistence.OutboxBatchIdentity
import com.example.myapplication.domain.persistence.StoredOutboxBatch
import com.example.myapplication.domain.persistence.StoredOutboxEvent
import com.example.myapplication.domain.persistence.WorkspaceRepository
import com.example.myapplication.domain.persistence.WorkspaceSnapshot
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ForegroundSyncCoordinatorTest {

    @Test
    fun uploadsCommittedBatchesInRevisionOrderAndAcknowledgesOnlySentIdentities() = runTest {
        val outbox = FakeOutbox()
        outbox.append(1)
        outbox.append(2)
        val sent = mutableListOf<Long>()
        val coordinator = ForegroundSyncCoordinator(
            repository = outbox,
            send = { batch ->
                sent += batch.identity.revision
                SyncResult.Success(batch.identity.revision)
            },
            scope = backgroundScope,
            debounceMillis = 0
        )

        coordinator.start()
        runCurrent()

        assertEquals(listOf(1L, 2L), sent)
        assertEquals(listOf(1L, 2L), outbox.acknowledged)
        assertEquals(0, outbox.readPendingBatches().size)
        assertEquals(ForegroundSyncStatus.NoPendingChanges, coordinator.status.value)
        coordinator.stop()
    }

    @Test
    fun editsArrivingDuringUploadAreNotAccidentallyAcknowledgedWithEarlierBatch() = runTest {
        val outbox = FakeOutbox()
        outbox.append(1)
        val pendingBeforeFirstAck = mutableListOf<Long>()
        val coordinator = ForegroundSyncCoordinator(
            repository = outbox,
            send = { batch ->
                if (batch.identity.revision == 1L) {
                    outbox.append(2)
                    pendingBeforeFirstAck += outbox.readPendingBatches().map { it.identity.revision }
                }
                SyncResult.Success(batch.identity.revision)
            },
            scope = backgroundScope,
            debounceMillis = 0
        )

        coordinator.start()
        runCurrent()

        assertEquals(listOf(1L, 2L), pendingBeforeFirstAck)
        assertEquals(listOf(1L, 2L), outbox.acknowledged)
        assertTrue(outbox.readPendingBatches().isEmpty())
        coordinator.stop()
    }

    @Test
    fun temporaryFailureRetriesTheIdenticalStoredBatchWithoutAcknowledgingEarly() = runTest {
        val outbox = FakeOutbox()
        outbox.append(5)
        val sent = mutableListOf<OutboxBatchIdentity>()
        val coordinator = ForegroundSyncCoordinator(
            repository = outbox,
            send = { batch ->
                sent += batch.identity
                if (sent.size == 1) SyncResult.TemporaryFailure
                else SyncResult.Success(batch.identity.revision)
            },
            scope = backgroundScope,
            debounceMillis = 0,
            initialRetryMillis = 100,
            maximumRetryMillis = 200
        )

        coordinator.start()
        runCurrent()

        assertEquals(1, sent.size)
        assertTrue(coordinator.status.value is ForegroundSyncStatus.Retrying)
        assertTrue(outbox.acknowledged.isEmpty())

        advanceTimeBy(100)
        runCurrent()

        assertEquals(2, sent.size)
        assertEquals(sent[0], sent[1])
        assertEquals(listOf(5L), outbox.acknowledged)
        coordinator.stop()
    }

    @Test
    fun conflictBlocksFurtherRevisionsAndPreservesTheOutbox() = runTest {
        val outbox = FakeOutbox()
        outbox.append(1)
        outbox.append(2)
        val sent = mutableListOf<Long>()
        val coordinator = ForegroundSyncCoordinator(
            repository = outbox,
            send = { batch ->
                sent += batch.identity.revision
                SyncResult.RevisionConflict
            },
            scope = backgroundScope,
            debounceMillis = 0
        )

        coordinator.start()
        runCurrent()

        assertEquals(listOf(1L), sent)
        assertEquals(listOf(1L, 2L), outbox.readPendingBatches().map { it.identity.revision })
        assertTrue(outbox.acknowledged.isEmpty())
        assertTrue(coordinator.status.value is ForegroundSyncStatus.Blocked)
        coordinator.stop()
    }

    @Test
    fun stoppingDuringUncertainUploadRetainsBatchForForegroundReplay() = runTest {
        val outbox = FakeOutbox()
        outbox.append(1)
        val neverResponds = CompletableDeferred<Unit>()
        var attempts = 0
        val coordinator = ForegroundSyncCoordinator(
            repository = outbox,
            send = { batch ->
                attempts++
                if (attempts == 1) neverResponds.await()
                SyncResult.Success(batch.identity.revision)
            },
            scope = backgroundScope,
            debounceMillis = 0
        )

        coordinator.start()
        runCurrent()
        assertEquals(1, attempts)
        assertTrue(outbox.acknowledged.isEmpty())

        coordinator.stop()
        runCurrent()
        assertEquals(1, outbox.readPendingBatches().size)

        coordinator.start()
        runCurrent()
        assertEquals(2, attempts)
        assertEquals(listOf(1L), outbox.acknowledged)
        coordinator.stop()
    }

    private class FakeOutbox : WorkspaceRepository {
        private val batches = mutableListOf<StoredOutboxBatch>()
        private val pendingCount = MutableStateFlow(0)
        val acknowledged = mutableListOf<Long>()

        fun append(revision: Long) {
            batches += StoredOutboxBatch(
                identity = OutboxBatchIdentity(
                    batchId = "batch-$revision",
                    workSessionId = "550e8400-e29b-41d4-a716-446655440000",
                    revision = revision,
                    eventCount = 1,
                    payloadSha256 = "digest-$revision"
                ),
                events = listOf(
                    StoredOutboxEvent(
                        position = 0,
                        eventType = "document_cleared",
                        payloadJson = """{"type":"document_cleared"}"""
                    )
                )
            )
            pendingCount.value = batches.size
        }

        override fun observePendingBatchCount(): Flow<Int> = pendingCount
        private val lastConfirmed = MutableStateFlow<Long?>(null)
        override fun observeLastConfirmedRevision(): Flow<Long?> = lastConfirmed
        override suspend fun readPendingBatches(): List<StoredOutboxBatch> =
            batches.sortedBy { it.identity.revision }.toList()

        override suspend fun acknowledgeBatches(batches: List<OutboxBatchIdentity>) {
            for (identity in batches) {
                val index = this.batches.indexOfFirst { it.identity == identity }
                check(index >= 0) { "Acknowledgment was not for a pending exact batch" }
                this.batches.removeAt(index)
                acknowledged += identity.revision
            }
            lastConfirmed.value = batches.lastOrNull()?.revision ?: lastConfirmed.value
            pendingCount.value = this.batches.size
        }

        override suspend fun createOrLoadWorkspace(): WorkspaceSnapshot = error("Not used")
        override suspend fun loadWorkspace(): WorkspaceSnapshot? = error("Not used")
        override suspend fun addStrokes(strokes: Collection<Stroke>): WorkspaceSnapshot = error("Not used")
        override suspend fun addTrackedStrokes(strokes: Collection<TrackedStroke>): WorkspaceSnapshot =
            error("Not used")
        override suspend fun removeStrokes(strokes: Collection<TrackedStroke>): WorkspaceSnapshot =
            error("Not used")
        override suspend fun clear(): WorkspaceSnapshot = error("Not used")
    }
}
