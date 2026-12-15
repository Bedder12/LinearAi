package com.example.myapplication.ui.navigation

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.myapplication.domain.persistence.WorkspaceRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * S06-B route owner for the *existing single anchored document*.
 *
 * The repository currently has no document-ID-scoped CRUD API. Do not expose routes
 * for other documents, a Home/Library destination, or a back stack until that API exists.
 */
sealed interface AppDestination {
    data object Loading : AppDestination
    data class Workspace(val documentId: String) : AppDestination
    data object Unavailable : AppDestination
}

class AppNavigationViewModel(
    private val repository: WorkspaceRepository
) : ViewModel() {
    var destination by mutableStateOf<AppDestination>(AppDestination.Loading)
        private set

    init {
        reload()
    }

    /** Resolves the route from durable identity; never generates a route-local ID. */
    fun reload() {
        destination = AppDestination.Loading
        viewModelScope.launch {
            try {
                val snapshot = repository.createOrLoadWorkspace()
                require(snapshot.documentId.isNotBlank()) {
                    "Persisted document ID cannot be blank"
                }
                destination = AppDestination.Workspace(snapshot.documentId)
            } catch (exception: CancellationException) {
                throw exception
            } catch (_: Exception) {
                // No fallback document: corrupted/unavailable local data must remain untouched.
                destination = AppDestination.Unavailable
            }
        }
    }
}

class AppNavigationViewModelFactory(
    private val repository: WorkspaceRepository
) : ViewModelProvider.Factory {
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        require(modelClass.isAssignableFrom(AppNavigationViewModel::class.java))
        @Suppress("UNCHECKED_CAST")
        return AppNavigationViewModel(repository) as T
    }
}
