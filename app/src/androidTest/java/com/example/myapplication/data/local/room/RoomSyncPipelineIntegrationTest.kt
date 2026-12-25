package com.example.myapplication.data.local.room

import androidx.ink.brush.InputToolType
import androidx.ink.strokes.MutableStrokeInputBatch
import androidx.ink.strokes.Stroke
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.myapplication.analysis.network.AnalysisApi
import com.example.myapplication.analysis.repository.AnalysisRepository
import com.example.myapplication.analysis.sync.ForegroundSyncCoordinator
import com.example.myapplication.analysis.sync.ForegroundSyncStatus
import com.example.myapplication.analysis.sync.OutboxV1Sender
import com.example.myapplication.analysis.transport.AnalysisRequestPayload
import com.example.myapplication.analysis.transport.AnalysisResponsePayload
import com.example.myapplication.analysis.transport.InkChangePayload
import com.example.myapplication.ink.InkBrushes
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Runs the real Android Room outbox -> mapper -> sender -> coordinator -> Room checkpoint.
 * FastAPI is replaced by a deterministic fake here. The separate backend HTTP/PostgreSQL test
 * verifies the real server; this test deliberately does not claim full-device server E2E.
 */
@RunWith(AndroidJUnit4::class)
class RoomSyncPipelineIntegrationTest {

    @Test
    fun lostServerReplyReplaysIdenticalRoomBatchAndPersistsExactCheckpoint() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val databaseName = "room-sync-e2e-${UUID.randomUUID()}.db"
        val database = LocalWorkspaceDatabase.openForTest(context, databaseName)
        val syncJob = SupervisorJob()
        val scope = CoroutineScope(syncJob + Dispatchers.Default)

        suspend fun closeAfterSync() {
            // stop() only cancels the worker. The scope also owns the checkpoint collector.
            withTimeout(10_000) { syncJob.cancelAndJoin() }
            if (database.isOpen) database.close()
        }

        try {
            val repository = RoomWorkspaceRepository(database)
            val snapshot = repository.createOrLoadWorkspace()
            val inputs = MutableStrokeInputBatch().apply {
                add(
                    type = InputToolType.STYLUS,
                    x = 12f,
                    y = 24f,
                    elapsedTimeMillis = 0L,
                    pressure = 0.6f
                )
                add(
                    type = InputToolType.STYLUS,
                    x = 18f,
                    y = 32f,
                    elapsedTimeMillis = 17L,
                    pressure = 0.7f
                )
            }
            repository.addStrokes(listOf(Stroke(brush = InkBrushes.defaultPen, inputs = inputs))) // revision 1
            repository.clear() // revision 2, clears the persisted stroke
            assertEquals(listOf(1L, 2L), repository.readPendingBatches().map { it.identity.revision })

            val requests = mutableListOf<AnalysisRequestPayload>()
            val api = object : AnalysisApi {
                private var committed = 0L
                override suspend fun check(request: AnalysisRequestPayload): AnalysisResponsePayload {
                    synchronized(requests) {
                        requests += request
                        if (request.revision > committed) committed = request.revision
                        // The server *committed* revision 1, but the client did not receive its reply.
                        if (requests.size == 1) throw IOException("simulated lost HTTP reply")
                        return AnalysisResponsePayload(committed, "accepted")
                    }
                }
            }
            val sender = OutboxV1Sender(AnalysisRepository(api))
            val coordinator = ForegroundSyncCoordinator(
                repository = repository,
                send = sender::send,
                scope = scope,
                debounceMillis = 0,
                initialRetryMillis = 25,
                maximumRetryMillis = 100
            )

            coordinator.start()
            withTimeout(10_000) {
                coordinator.status.first { it == ForegroundSyncStatus.NoPendingChanges }
            }

            val sent = synchronized(requests) { requests.toList() }
            assertEquals(listOf(1L, 1L, 2L), sent.map { it.revision })
            assertEquals(sent[0], sent[1]) // exact same immutable outbox revision on retry
            assertTrue(sent[0].changes.single().change is InkChangePayload.StrokeAdded)
            assertTrue(sent[2].changes.single().change is InkChangePayload.DocumentCleared)
            assertEquals(snapshot.workSessionId, sent[0].workSessionId)
            assertTrue(repository.readPendingBatches().isEmpty())

            val document = database.workspaceDao().getDocument(snapshot.documentId)!!
            assertEquals(2L, document.revision)
            assertEquals(2L, document.lastConfirmedServerRevision)

            // Confirmations are durable across repository/Room reopening.
            coordinator.stop()
            closeAfterSync()
            val reopened = LocalWorkspaceDatabase.openForTest(context, databaseName)
            try {
                val restored = reopened.workspaceDao().getDocument(snapshot.documentId)!!
                assertEquals(2L, restored.lastConfirmedServerRevision)
                assertEquals(document, restored)
                assertTrue(RoomWorkspaceRepository(reopened).readPendingBatches().isEmpty())
            } finally {
                reopened.close()
            }
        } finally {
            closeAfterSync()
            context.deleteDatabase(databaseName)
        }
    }
}
