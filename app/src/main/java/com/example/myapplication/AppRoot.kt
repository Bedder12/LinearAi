package com.example.myapplication

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.myapplication.analysis.sync.ForegroundSyncCoordinator
import com.example.myapplication.domain.persistence.WorkspaceRepository
import com.example.myapplication.ui.navigation.AppDestination
import com.example.myapplication.ui.navigation.AppNavigationViewModel
import com.example.myapplication.ui.navigation.AppNavigationViewModelFactory
import com.example.myapplication.ui.workspace.MathWorkspaceViewModelFactory

/**
 * Application-level route owner. Only the current, durable single-document route
 * exists. Further destinations/back-stack behavior belong to future S06 slices.
 */
@Composable
fun AppRoot(
    workspaceRepository: WorkspaceRepository,
    foregroundSync: ForegroundSyncCoordinator? = null
) {
    val navigationFactory = remember(workspaceRepository) {
        AppNavigationViewModelFactory(workspaceRepository)
    }
    val navigationModel: AppNavigationViewModel = viewModel(factory = navigationFactory)

    when (val destination = navigationModel.destination) {
        AppDestination.Loading -> {
            StartupScreen(message = "Opening saved workspace…")
        }
        AppDestination.Unavailable -> {
            StartupScreen(
                message = "Unable to open the saved workspace. Existing data was not replaced.",
                onRetry = navigationModel::reload
            )
        }
        is AppDestination.Workspace -> {
            // State identity is the persisted document, not a Compose instance or Activity.
            key(destination.documentId) {
                val workspaceFactory = remember(workspaceRepository, destination.documentId) {
                    MathWorkspaceViewModelFactory(
                        workspaceRepository = workspaceRepository,
                        expectedDocumentId = destination.documentId
                    )
                }
                MathWorkspaceScreen(
                    viewModelFactory = workspaceFactory,
                    foregroundSync = foregroundSync,
                    documentId = destination.documentId
                )
            }
        }
    }
}

@Composable
private fun StartupScreen(message: String, onRetry: (() -> Unit)? = null) {
    Box(
        modifier = Modifier.fillMaxSize().safeDrawingPadding(),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier.padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(message)
            if (onRetry != null) {
                Button(onClick = onRetry) { Text("Retry opening") }
            }
        }
    }
}
