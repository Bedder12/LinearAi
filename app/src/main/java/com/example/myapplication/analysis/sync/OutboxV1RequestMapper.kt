package com.example.myapplication.analysis.sync

import com.example.myapplication.analysis.transport.AnalysisRequestPayload
import com.example.myapplication.analysis.transport.InkChangePayload
import com.example.myapplication.analysis.transport.PendingInkChangePayload
import com.example.myapplication.domain.persistence.StoredOutboxBatch
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

/**
 * Converts one complete, committed Room outbox revision into the existing v1 sync wire contract.
 *
 * The repository is responsible for validating the stored batch digest. This mapper does not
 * mutate or acknowledge the outbox and never regenerates events from the current drawing.
 */
class OutboxV1RequestMapper(
    private val json: Json = Json { classDiscriminator = "type" }
) {
    fun map(batch: StoredOutboxBatch): AnalysisRequestPayload {
        val identity = batch.identity
        require(identity.workSessionId.isNotBlank()) { "Outbox work session ID is missing" }
        require(identity.revision > 0) { "Outbox revision must be positive" }
        require(identity.eventCount > 0 && batch.events.size == identity.eventCount) {
            "Outbox revision has an incomplete event count"
        }

        val changes = batch.events.mapIndexed { index, event ->
            require(event.position == index) { "Outbox event positions must be contiguous and ordered" }
            val change = try {
                json.decodeFromString<InkChangePayload>(event.payloadJson)
            } catch (exception: SerializationException) {
                throw IllegalArgumentException("Invalid stored v1 event at position $index", exception)
            } catch (exception: IllegalArgumentException) {
                throw IllegalArgumentException("Invalid stored v1 event at position $index", exception)
            }
            val expectedType = when (change) {
                is InkChangePayload.StrokeAdded -> "stroke_added"
                is InkChangePayload.StrokeRemoved -> "stroke_removed"
                InkChangePayload.DocumentCleared -> "document_cleared"
            }
            require(event.eventType == expectedType) {
                "Stored outbox event type does not match the v1 payload at position $index"
            }
            PendingInkChangePayload(revision = identity.revision, change = change)
        }

        return AnalysisRequestPayload(
            workSessionId = identity.workSessionId,
            revision = identity.revision,
            changes = changes
        )
    }
}
