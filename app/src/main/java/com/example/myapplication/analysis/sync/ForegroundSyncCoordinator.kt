package com.example.myapplication.analysis.sync

import com.example.myapplication.analysis.repository.SyncResult
import com.example.myapplication.domain.persistence.StoredOutboxBatch
import com.example.myapplication.domain.persistence.WorkspaceRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/**
 * Observable transport state, separate from the local Room commit state and from math analysis.
 * "NoPendingChanges" is not proof of a server-acknowledged revision; S04-C will persist that fact.
 */
sealed interface ForegroundSyncStatus {
    data object Stopped : ForegroundSyncStatus
    data object NoPendingChanges : ForegroundSyncStatus
    data class Pending(val batchCount: Int) : ForegroundSyncStatus
    data class Uploading(val revision: Long, val batchCount: Int) : ForegroundSyncStatus
    data class Retrying(val revision: Long, val delayMillis: Long) : ForegroundSyncStatus
    data class Blocked(val revision: Long?, val reason: String) : ForegroundSyncStatus
}

/**
 * Single foreground-only dispatcher for the existing single-workspace v1 revision stream.
 *
 * - Room's observable outbox count wakes the dispatcher after a durable local commit.
 * - Uploads the oldest complete revision, never an in-memory reconstruction.
 * - Only acknowledges the exact sent batch identity after a matching successful response.
 * - Cancelling a send leaves its outbox entry intact; the next foreground start replays it.
 * - A conflict, gap or invalid payload stops automatic uploads rather than discarding history.
 *
 * The provided scope should outlive Activity recreation. start/stop are driven by the foreground
 * Activity lifecycle. No background delivery, authorization, or durable sync checkpoint is claimed.
 */
class ForegroundSyncCoordinator(
    private val repository: WorkspaceRepository,
    private val send: suspend (StoredOutboxBatch) -> SyncResult,
    private val scope: CoroutineScope,
    private val debounceMillis: Long = 1_000L,
    private val initialRetryMillis: Long = 1_000L,
    private val maximumRetryMillis: Long = 30_000L
) {
    init {
        require(debounceMillis >= 0)
        require(initialRetryMillis > 0)
        require(maximumRetryMillis >= initialRetryMillis)
    }

    private var worker: Job? = null
    private val _status = MutableStateFlow<ForegroundSyncStatus>(ForegroundSyncStatus.Stopped)
    val status: StateFlow<ForegroundSyncStatus> = _status.asStateFlow()

    /** Null is an honest unknown, including after upgrading a pre-checkpoint database. */
    val lastConfirmedRevision: StateFlow<Long?> = repository.observeLastConfirmedRevision()
        .stateIn(scope, SharingStarted.Eagerly, null)

    @Synchronized
    fun start() {
        val previous = worker
        if (previous?.isActive == true) return
        worker = scope.launch {
            // A cancelled HTTP call can still be unwinding; never overlap dispatcher generations.
            previous?.join()
            try {
                watchAndSync()
            } catch (exception: CancellationException) {
                _status.value = ForegroundSyncStatus.Stopped
                throw exception
            } catch (exception: Exception) {
                _status.value = ForegroundSyncStatus.Blocked(
                    revision = null,
                    reason = "The local sync queue could not be processed."
                )
            }
        }
    }

    @Synchronized
    fun stop() {
        worker?.cancel()
        _status.value = ForegroundSyncStatus.Stopped
    }

    private suspend fun watchAndSync(): Unit = coroutineScope {
        val wakeups = Channel<Unit>(Channel.CONFLATED)
        val observer = launch {
            repository.observePendingBatchCount()
                .distinctUntilChanged()
                .collect { count ->
                    if (count > 0) {
                        if (_status.value == ForegroundSyncStatus.Stopped ||
                            _status.value == ForegroundSyncStatus.NoPendingChanges
                        ) {
                            _status.value = ForegroundSyncStatus.Pending(count)
                        }
                        wakeups.trySend(Unit)
                    } else if (_status.value !is ForegroundSyncStatus.Uploading &&
                        _status.value !is ForegroundSyncStatus.Retrying
                    ) {
                        _status.value = ForegroundSyncStatus.NoPendingChanges
                    }
                }
        }
        try {
            for (wake in wakeups) {
                delay(debounceMillis)
                if (!drainPending()) break
            }
        } finally {
            observer.cancel()
            wakeups.close()
        }
    }

    /** Returns false for a non-retryable error. Pending entries are never removed on error. */
    private suspend fun drainPending(): Boolean {
        var failures = 0
        while (true) {
            val pending = repository.readPendingBatches()
            if (pending.isEmpty()) {
                _status.value = ForegroundSyncStatus.NoPendingChanges
                return true
            }
            val batch = pending.first()
            val revision = batch.identity.revision
            _status.value = ForegroundSyncStatus.Uploading(revision, pending.size)

            val result = try {
                send(batch)
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: Exception) {
                _status.value = ForegroundSyncStatus.Blocked(
                    revision, "The committed revision could not be sent safely."
                )
                return false
            }

            when (result) {
                is SyncResult.Success -> {
                    if (result.acceptedRevision != revision) {
                        _status.value = ForegroundSyncStatus.Blocked(
                            revision, "The server acknowledgment does not match the sent revision."
                        )
                        return false
                    }
                    // Room checks the batch ID, revision, count and digest inside one transaction.
                    // A concurrently created newer revision is not included in this acknowledgment.
                    repository.acknowledgeBatches(listOf(batch.identity))
                    failures = 0
                }
                SyncResult.TemporaryFailure -> {
                    val multiplier = 1L shl minOf(failures, 5)
                    val wait = minOf(maximumRetryMillis, initialRetryMillis * multiplier)
                    failures++
                    _status.value = ForegroundSyncStatus.Retrying(revision, wait)
                    delay(wait)
                }
                is SyncResult.RevisionGap -> {
                    _status.value = ForegroundSyncStatus.Blocked(
                        revision, "The server reports a missing earlier revision."
                    )
                    return false
                }
                SyncResult.RevisionConflict -> {
                    _status.value = ForegroundSyncStatus.Blocked(
                        revision, "The server has conflicting revision history."
                    )
                    return false
                }
                SyncResult.InvalidRequest -> {
                    _status.value = ForegroundSyncStatus.Blocked(
                        revision, "The server rejected the committed revision."
                    )
                    return false
                }
                SyncResult.UnexpectedFailure -> {
                    _status.value = ForegroundSyncStatus.Blocked(
                        revision, "The server response could not be verified."
                    )
                    return false
                }
            }
        }
    }
}
