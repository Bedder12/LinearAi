package com.example.myapplication.analysis.sync

import com.example.myapplication.analysis.repository.AnalysisRepository
import com.example.myapplication.analysis.repository.SyncResult
import com.example.myapplication.domain.persistence.StoredOutboxBatch

/**
 * One-shot transport only. The caller retains ownership of retry scheduling and of the durable
 * acknowledgment transaction. In particular, Success does not delete any pending batch.
 */
class OutboxV1Sender(
    private val repository: AnalysisRepository,
    private val mapper: OutboxV1RequestMapper = OutboxV1RequestMapper()
) {
    suspend fun send(batch: StoredOutboxBatch): SyncResult =
        repository.analyze(mapper.map(batch))
}
