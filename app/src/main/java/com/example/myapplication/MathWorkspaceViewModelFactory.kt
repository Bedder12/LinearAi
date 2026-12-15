package com.example.myapplication.ui.workspace

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.CreationExtras
import com.example.myapplication.domain.persistence.WorkspaceRepository

class MathWorkspaceViewModelFactory(
    private val workspaceRepository: WorkspaceRepository,
    private val expectedDocumentId: String? = null
) : ViewModelProvider.Factory {

    // Kept for direct callers/tests without a SavedStateRegistryOwner.
    override fun <T : ViewModel> create(modelClass: Class<T>): T =
        createWithHandle(modelClass, SavedStateHandle())

    override fun <T : ViewModel> create(
        modelClass: Class<T>,
        extras: CreationExtras
    ): T = createWithHandle(modelClass, extras.createSavedStateHandle())

    private fun <T : ViewModel> createWithHandle(
        modelClass: Class<T>,
        savedStateHandle: SavedStateHandle
    ): T {
        if (modelClass.isAssignableFrom(MathWorkspaceViewModel::class.java)) {
            @Suppress("UNCHECKED_CAST")
            return MathWorkspaceViewModel(
                workspaceRepository = workspaceRepository,
                expectedDocumentId = expectedDocumentId,
                savedStateHandle = savedStateHandle
            ) as T
        }
        throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
    }
}