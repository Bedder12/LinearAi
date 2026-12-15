package com.example.myapplication.analysis.sync

import com.example.myapplication.analysis.network.AnalysisNetwork
import com.example.myapplication.analysis.repository.AnalysisRepository
import com.example.myapplication.domain.persistence.WorkspaceRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/** One coordinator per app process, not one per Compose recomposition or Activity recreation. */
object ForegroundSyncCoordinatorProvider {
    @Volatile
    private var instance: ForegroundSyncCoordinator? = null

    fun get(repository: WorkspaceRepository): ForegroundSyncCoordinator =
        instance ?: synchronized(this) {
            instance ?: run {
                val sender = OutboxV1Sender(AnalysisRepository(AnalysisNetwork.api))
                ForegroundSyncCoordinator(
                    repository = repository,
                    send = sender::send,
                    scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
                ).also { instance = it }
            }
        }
}
