package com.example.myapplication

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.myapplication.analysis.sync.ForegroundSyncCoordinator
import com.example.myapplication.analysis.sync.ForegroundSyncStatus
import com.example.myapplication.domain.InkDocument
import com.example.myapplication.ink.InkSurface
import com.example.myapplication.ink.InkTool
import com.example.myapplication.ui.workspace.MathWorkspaceViewModel
import com.example.myapplication.ui.workspace.MathWorkspaceViewModelFactory
import com.example.myapplication.ui.workspace.WorkspaceLayoutPolicy
import com.example.myapplication.ui.workspace.WorkspaceWidthClass
import com.example.myapplication.ui.workspace.RemoteSyncState
import com.example.myapplication.ui.workspace.WorkspaceUiState

@Composable
fun MathWorkspaceScreen(
    viewModelFactory: MathWorkspaceViewModelFactory,
    foregroundSync: ForegroundSyncCoordinator? = null,
    documentId: String? = null
) {
    // A stable ViewModel key ensures that future route changes never reuse another document's UI state.
    val viewModel: MathWorkspaceViewModel = viewModel(
        key = documentId?.let { "workspace:$it" },
        factory = viewModelFactory
    )
    val workspaceState = viewModel.workspaceState
    val remoteSyncState = viewModel.remoteSyncState
    val foregroundStatus = foregroundSync?.status?.collectAsState()?.value
    val lastConfirmedRevision = foregroundSync?.lastConfirmedRevision?.collectAsState()?.value
    val snapshot = when (workspaceState) {
        WorkspaceUiState.Loading -> null
        is WorkspaceUiState.Ready -> workspaceState.snapshot
        is WorkspaceUiState.Saving -> workspaceState.snapshot
        is WorkspaceUiState.LocalSaveError -> workspaceState.snapshot
    }
    var pagesExpanded by rememberSaveable { mutableStateOf(true) }
    var clearConfirmed by rememberSaveable { mutableStateOf(false) }
    var moreExpanded by rememberSaveable { mutableStateOf(false) }
    var syncDetailsExpanded by rememberSaveable { mutableStateOf(false) }

    if (clearConfirmed) {
        AlertDialog(
            onDismissRequest = { clearConfirmed = false },
            title = { Text("Clear this page?") },
            text = {
                Text(
                    "This removes every stroke from the current page. If the local save fails, " +
                        "the last committed drawing remains available."
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        clearConfirmed = false
                        viewModel.clear()
                    }
                ) {
                    Text("Clear page")
                }
            },
            dismissButton = {
                TextButton(onClick = { clearConfirmed = false }) {
                    Text("Cancel")
                }
            }
        )
    }

    if (snapshot == null) {
        val errorState = workspaceState as? WorkspaceUiState.LocalSaveError
        Box(
            modifier = Modifier.fillMaxSize().safeDrawingPadding(),
            contentAlignment = Alignment.Center
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.padding(24.dp)
            ) {
                Text(
                    if (errorState == null) {
                        "Loading workspace…"
                    } else {
                        "Unable to load the local workspace. Existing data was not replaced."
                    }
                )
                if (errorState != null) {
                    Button(onClick = viewModel::retryLocalSave) {
                        Text("Retry loading")
                    }
                }
            }
        }
        return
    }

    val isSaveError = workspaceState is WorkspaceUiState.LocalSaveError
    BoxWithConstraints(modifier = Modifier.fillMaxSize().safeDrawingPadding()) {
        val compact = WorkspaceLayoutPolicy.classify(maxWidth.value) == WorkspaceWidthClass.Compact
        val showPageAction = !WorkspaceLayoutPolicy.allowsPersistentPageRail(maxWidth.value)
        Column(modifier = Modifier.fillMaxSize()) {
            WorkspaceStatusHeader(
                compact = compact,
                showPageAction = showPageAction,
                localSaveStatus = localSaveMessage(workspaceState),
                remoteSyncStatus = if (foregroundStatus != null) {
                    foregroundSyncSummary(foregroundStatus)
                } else {
                    remoteSyncSummary(remoteSyncState)
                },
                moreExpanded = moreExpanded,
                syncDetailsExpanded = syncDetailsExpanded,
                canClear = !isSaveError && snapshot.strokes.isNotEmpty(),
                onMoreExpandedChange = { moreExpanded = it },
                onSyncDetailsSelected = {
                    syncDetailsExpanded = !syncDetailsExpanded
                    moreExpanded = false
                },
                onClearSelected = {
                    moreExpanded = false
                    clearConfirmed = true
                }
            )
            if (syncDetailsExpanded) {
                Column(
                    modifier = Modifier.fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        "Local revision: ${snapshot.revision}",
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.testTag("workspace-local-revision")
                    )
                    Text(
                        if (lastConfirmedRevision == null) {
                            "Server-confirmed revision: unknown (not verified)"
                        } else {
                            "Server-confirmed revision: $lastConfirmedRevision"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.testTag("workspace-confirmed-revision")
                    )
                    Text(
                        if (foregroundStatus != null) {
                            foregroundSyncMessage(foregroundStatus, lastConfirmedRevision)
                        } else {
                            remoteSyncMessage(remoteSyncState)
                        },
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.testTag("workspace-sync-diagnostics")
                    )
                }
            }
            if (workspaceState is WorkspaceUiState.LocalSaveError) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        workspaceState.message,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(
                        onClick = viewModel::retryLocalSave,
                        modifier = Modifier.heightIn(min = 48.dp)
                    ) {
                        Text("Retry")
                    }
                }
            }

            WorkspaceToolSelector(
                selectedTool = viewModel.selectedTool,
                onToolSelected = viewModel::selectTool
            )

            BoxWithConstraints(modifier = Modifier.weight(1f)) {
                val wideLayout = WorkspaceLayoutPolicy.allowsPersistentPageRail(maxWidth.value)
                if (wideLayout) {
                    Row(modifier = Modifier.fillMaxSize()) {
                        WorkspacePageSidebar(
                            expanded = pagesExpanded,
                            onToggle = { pagesExpanded = !pagesExpanded },
                            modifier = Modifier.width(if (pagesExpanded) 176.dp else 104.dp)
                        )
                        InkSurface(
                            document = InkDocument(snapshot.strokes),
                            selectedTool = viewModel.selectedTool,
                            onStrokesAdded = viewModel::addStrokes,
                            onStrokesRemoved = viewModel::removeStrokes,
                            interactionEnabled = !isSaveError,
                            modifier = Modifier.weight(1f).testTag("ink-surface"),
                        )
                    }
                } else {
                    // Compact/medium windows prioritize the existing single-page canvas.
                    // Do not show a placeholder page rail until S08 adds real navigation.
                    InkSurface(
                        document = InkDocument(snapshot.strokes),
                        selectedTool = viewModel.selectedTool,
                        onStrokesAdded = viewModel::addStrokes,
                        onStrokesRemoved = viewModel::removeStrokes,
                        interactionEnabled = !isSaveError,
                        modifier = Modifier.fillMaxSize().testTag("ink-surface"),
                    )
                }
            }
        }
    }
}

@Composable
private fun WorkspaceStatusHeader(
    compact: Boolean,
    showPageAction: Boolean,
    localSaveStatus: String,
    remoteSyncStatus: String,
    moreExpanded: Boolean,
    syncDetailsExpanded: Boolean,
    canClear: Boolean,
    onMoreExpandedChange: (Boolean) -> Unit,
    onSyncDetailsSelected: () -> Unit,
    onClearSelected: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(
            start = if (compact) 12.dp else 16.dp,
            end = 8.dp
        ),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                localSaveStatus,
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.testTag("workspace-local-save-status")
                    .semantics { liveRegion = LiveRegionMode.Polite }
            )
            Text(
                remoteSyncStatus,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.testTag("workspace-sync-status")
                    .semantics { liveRegion = LiveRegionMode.Polite }
            )
        }
        if (showPageAction) {
            WorkspaceCompactPageNavigation()
        }
        Box {
            TextButton(
                onClick = { onMoreExpandedChange(!moreExpanded) },
                modifier = Modifier.heightIn(min = 48.dp).testTag("workspace-more-button")
            ) {
                Text("More")
            }
            DropdownMenu(
                expanded = moreExpanded,
                onDismissRequest = { onMoreExpandedChange(false) }
            ) {
                DropdownMenuItem(
                    text = {
                        Text(if (syncDetailsExpanded) "Hide sync details" else "Sync details")
                    },
                    onClick = onSyncDetailsSelected,
                    modifier = Modifier.testTag("workspace-sync-details-action")
                )
                DropdownMenuItem(
                    text = { Text("Clear page") },
                    enabled = canClear,
                    onClick = onClearSelected,
                    modifier = Modifier.testTag("workspace-clear-action")
                )
            }
        }
    }
}

/** Temporary navigation for the existing single page in narrow windows. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun WorkspaceCompactPageNavigation() {
    var open by rememberSaveable { mutableStateOf(false) }
    TextButton(onClick = { open = true }, modifier = Modifier.heightIn(min = 48.dp)) {
        Text("Open pages")
    }
    if (open) {
        ModalBottomSheet(onDismissRequest = { open = false }) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text("Pages", style = MaterialTheme.typography.titleMedium)
                Text("Page 1 — active", style = MaterialTheme.typography.titleSmall)
                TextButton(onClick = { open = false }, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text("Close pages")
                }
            }
        }
    }
}

internal fun foregroundSyncMessage(
    state: ForegroundSyncStatus,
    lastConfirmedRevision: Long?
): String = when (state) {
    ForegroundSyncStatus.Stopped -> "Foreground sync is stopped. Local saves are unaffected."
    ForegroundSyncStatus.NoPendingChanges -> if (lastConfirmedRevision == null) {
        "No pending uploads. Server-confirmed revision: unknown (not verified)."
    } else {
        "No pending uploads. Last server-confirmed revision: $lastConfirmedRevision."
    }
    is ForegroundSyncStatus.Pending ->
        "Pending remote synchronization: ${state.batchCount} batch(es)."
    is ForegroundSyncStatus.Uploading ->
        "Uploading revision ${state.revision} (${state.batchCount} pending batch(es))…"
    is ForegroundSyncStatus.Retrying ->
        "Upload of revision ${state.revision} failed temporarily; retry scheduled."
    is ForegroundSyncStatus.Blocked ->
        "Remote sync stopped: ${state.reason.trimEnd('.')}. Local work is preserved."
}

internal fun localSaveMessage(state: WorkspaceUiState): String = when (state) {
    WorkspaceUiState.Loading -> "Loading workspace…"
    is WorkspaceUiState.Ready -> "Saved locally"
    is WorkspaceUiState.Saving -> "Saving"
    is WorkspaceUiState.LocalSaveError -> "Local save failed"
}

internal fun foregroundSyncSummary(state: ForegroundSyncStatus): String = when (state) {
    ForegroundSyncStatus.Stopped -> "Sync stopped"
    ForegroundSyncStatus.NoPendingChanges -> "No pending uploads"
    is ForegroundSyncStatus.Pending -> "Waiting to upload"
    is ForegroundSyncStatus.Uploading -> "Uploading"
    is ForegroundSyncStatus.Retrying -> "Retry"
    is ForegroundSyncStatus.Blocked -> "Blocked"
}

internal fun remoteSyncSummary(state: RemoteSyncState): String = when (state) {
    RemoteSyncState.Checking -> "Checking upload status"
    RemoteSyncState.NoPendingChanges -> "No pending uploads"
    is RemoteSyncState.Pending -> "Waiting to upload"
    RemoteSyncState.Unavailable -> "Upload status unavailable"
}

private fun remoteSyncMessage(state: RemoteSyncState): String =
    when (state) {
        RemoteSyncState.Checking -> "Checking local sync queue…"
        RemoteSyncState.NoPendingChanges ->
            "No pending remote changes. Remote synchronization is unavailable."
        is RemoteSyncState.Pending ->
            "Pending remote synchronization: ${state.batchCount} batch(es). Events remain on this device."
        RemoteSyncState.Unavailable ->
            "Remote sync status is unavailable. No sync was attempted."
    }

/**
 * Slice 01: stateless tool selector.
 * The ViewModel remains the source of truth for the active ink tool.
 */
@Composable
internal fun WorkspaceToolSelector(
    selectedTool: InkTool,
    onToolSelected: (InkTool) -> Unit,
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.padding(horizontal = 8.dp),
    ) {
        FilterChip(
            selected = selectedTool == InkTool.PEN,
            onClick = { onToolSelected(InkTool.PEN) },
            label = { Text("Pen") },
        )
        FilterChip(
            selected = selectedTool == InkTool.ERASER,
            onClick = { onToolSelected(InkTool.ERASER) },
            label = { Text("Eraser") },
        )
    }
}

/**
 * Navigation shell for the existing single-page document.
 * It reports the anchored page truthfully and deliberately exposes no fake page operations.
 */
@Composable
internal fun WorkspacePageSidebar(
    expanded: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
) {
    Surface(modifier = modifier, color = MaterialTheme.colorScheme.surfaceVariant) {
        Column(modifier = Modifier.padding(8.dp)) {
            Text(
                text = "Pages",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
            )
            Button(onClick = onToggle) {
                Text(if (expanded) "Hide pages" else "Show pages")
            }
            if (expanded) {
                Text(
                    text = "Page 1 — active",
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.padding(8.dp),
                )
                if (!compact) {
                    Text(
                        text = "Current document",
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(horizontal = 8.dp),
                    )
                }
            }
        }
    }
}
