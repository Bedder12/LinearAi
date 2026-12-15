package com.example.myapplication.analysis.sync

import com.example.myapplication.analysis.network.AnalysisApi
import com.example.myapplication.analysis.repository.AnalysisRepository
import com.example.myapplication.analysis.repository.SyncResult
import com.example.myapplication.analysis.transport.AnalysisRequestPayload
import com.example.myapplication.analysis.transport.AnalysisResponsePayload
import com.example.myapplication.analysis.transport.InkChangePayload
import com.example.myapplication.domain.persistence.OutboxBatchIdentity
import com.example.myapplication.domain.persistence.StoredOutboxBatch
import com.example.myapplication.domain.persistence.StoredOutboxEvent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class OutboxV1RequestMapperTest {
    private val sessionId = "550e8400-e29b-41d4-a716-446655440000"
    private val json = Json { classDiscriminator = "type" }
    private val mapper = OutboxV1RequestMapper()

    private fun event(position: Int, type: String, payload: String) =
        StoredOutboxEvent(position = position, eventType = type, payloadJson = payload)

    private fun batch(
        revision: Long = 3,
        events: List<StoredOutboxEvent> = listOf(
            event(0, "document_cleared", """{"type":"document_cleared"}""")
        ),
        eventCount: Int = events.size
    ) = StoredOutboxBatch(
        identity = OutboxBatchIdentity(
            batchId = "batch-1",
            workSessionId = sessionId,
            revision = revision,
            eventCount = eventCount,
            payloadSha256 = "repository-validated-digest"
        ),
        events = events
    )

    @Test
    fun mapsAnOrderedMultiEventRevisionWithoutChangingTheWireContract() {
        val added = """{"type":"stroke_added","stroke":{"id":"stroke-a","toolType":"STYLUS","points":[{"x":1.5,"y":2.5,"elapsedTimeMillis":10}]}}"""
        val removed = """{"type":"stroke_removed","strokeId":"stroke-a"}"""
        val stored = batch(
            revision = 7,
            events = listOf(
                event(0, "stroke_added", added),
                event(1, "stroke_removed", removed),
                event(2, "document_cleared", """{"type":"document_cleared"}""")
            )
        )

        val request = mapper.map(stored)

        assertEquals(sessionId, request.workSessionId)
        assertEquals(7L, request.revision)
        assertEquals(listOf(7L, 7L, 7L), request.changes.map { it.revision })
        assertEquals(
            listOf(
                InkChangePayload.StrokeAdded::class,
                InkChangePayload.StrokeRemoved::class,
                InkChangePayload.DocumentCleared::class
            ),
            request.changes.map { it.change::class }
        )
        val encoded = json.encodeToString(request)
        assertEquals(request, json.decodeFromString<AnalysisRequestPayload>(encoded))
        assertEquals("stroke-a", (request.changes[0].change as InkChangePayload.StrokeAdded).stroke.id)
        assertEquals("stroke-a", (request.changes[1].change as InkChangePayload.StrokeRemoved).strokeId)
    }

    @Test
    fun remappingTheSameCommittedBatchProducesIdenticalJson() {
        val stored = batch(revision = 8)
        val first = json.encodeToString(mapper.map(stored))
        val second = json.encodeToString(mapper.map(stored))
        assertEquals(first, second)
    }

    @Test
    fun incompleteOrUnorderedBatchesAreRejected() {
        assertThrows(IllegalArgumentException::class.java) {
            mapper.map(batch(eventCount = 2))
        }
        assertThrows(IllegalArgumentException::class.java) {
            mapper.map(batch(events = listOf(event(1, "document_cleared", """{"type":"document_cleared"}"""))))
        }
        assertThrows(IllegalArgumentException::class.java) {
            mapper.map(batch(revision = 0))
        }
    }

    @Test
    fun mismatchedOrMalformedEventPayloadIsRejected() {
        assertThrows(IllegalArgumentException::class.java) {
            mapper.map(batch(events = listOf(event(0, "stroke_removed", """{"type":"document_cleared"}"""))))
        }
        assertThrows(IllegalArgumentException::class.java) {
            mapper.map(batch(events = listOf(event(0, "stroke_removed", "not-json"))))
        }
    }

    @Test
    fun oneShotSendReturnsResultWithoutAcknowledgingAnOutbox() = runTest {
        val requests = mutableListOf<AnalysisRequestPayload>()
        val api = object : AnalysisApi {
            override suspend fun check(request: AnalysisRequestPayload): AnalysisResponsePayload {
                requests += request
                return AnalysisResponsePayload(request.revision, "accepted")
            }
        }
        val stored = batch(revision = 9)
        val sender = OutboxV1Sender(AnalysisRepository(api), mapper)

        assertEquals(SyncResult.Success(9), sender.send(stored))
        assertEquals(1, requests.size)
        assertEquals(mapper.map(stored), requests.single())
        assertTrue(stored.events.isNotEmpty())
    }
}
