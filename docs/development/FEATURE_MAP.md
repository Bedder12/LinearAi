# Single-page workspace

[AppRoot](../../app/src/main/java/com/example/myapplication/AppRoot.kt) opens one anchored document.
[MathWorkspaceScreen](../../app/src/main/java/com/example/myapplication/MathWorkspaceScreen.kt) renders its committed snapshot.
Use these journeys to locate behavior and regression checks. See [current status](../ux-redesign/PROGRESS.md#current-status)
for recorded runs and gaps.

| Journey | What to try and observe | Where to check |
|---|---|---|
| Pen | Draw on the canvas with Pen selected by default. A finished stroke commits locally with a revision and outbox event. A failed save keeps the last committed drawing and offers Retry. | [InkSurface](../../app/src/main/java/com/example/myapplication/ink/InkSurface.kt) and [drawing and retry tests](../../app/src/androidTest/java/com/example/myapplication/WorkspaceRuntimeUiTest.kt) |
| Eraser | Drag across a stroke. It removes the whole stroke. Repeated hits on the same ID in a gesture are ignored. Hitting different strokes can produce multiple revisions. | [Gesture tracker](../../app/src/main/java/com/example/myapplication/ink/EraserGestureTracker.kt) and [deduplication tests](../../app/src/test/java/com/example/myapplication/ink/EraserGestureTrackerTest.kt) |
| More > Clear page | Disabled on an empty page or local save error. Cancel keeps ink and revision. Confirm removes all strokes on the only page, preserving IDs for the document, page and work session. The v1 event remains `document_cleared`. | [Room transaction](../../app/src/main/java/com/example/myapplication/data/local/room/RoomWorkspaceRepository.kt) and [cancel, confirm and rollback tests](../../app/src/androidTest/java/com/example/myapplication/WorkspaceRuntimeUiTest.kt) |
| More > Sync details | Compare local revision with the server-confirmed revision, which may be unknown. Toggle Hide sync details without editing ink. “Saved locally” and “No pending uploads” alone establish no server acknowledgment. | [Status tests](../../app/src/test/java/com/example/myapplication/WorkspaceStatusTest.kt) and [diagnostics test](../../app/src/androidTest/java/com/example/myapplication/WorkspaceRuntimeUiTest.kt) |
| Rotation | After saving ink, select Eraser and rotate. Check the tool, document/page/session IDs, stroke data and revision. Isolate uploads when comparing the outbox. The automated test recreates the Activity without rotating a device. | [Workspace state](../../app/src/main/java/com/example/myapplication/ui/workspace/MathWorkspaceViewModel.kt) and [recreation test](../../app/src/androidTest/java/com/example/myapplication/RuntimeProcessDeathTest.kt) |
| Page rail | At ≥840 dp available after insets, with ≥560 dp left for ink, use Hide pages and Show pages. The rail identifies active Page 1. Narrower windows omit the rail. | [Width policy](../../app/src/main/java/com/example/myapplication/ui/workspace/WorkspaceLayoutPolicy.kt) and [sidebar tests](../../app/src/androidTest/java/com/example/myapplication/WorkspacePageSidebarTest.kt) |

## What sync does

[MainActivity](../../app/src/main/java/com/example/myapplication/MainActivity.kt) enables automatic foreground upload only in debuggable builds.
The [coordinator](../../app/src/main/java/com/example/myapplication/analysis/sync/ForegroundSyncCoordinator.kt) sends the oldest committed Room batch.
[FastAPI v1](../../backend/app/api/analysis.py) calls the [revision service](../../backend/app/services/revision_sync.py)
to commit ordered ink events in PostgreSQL. Only an exact acknowledgment advances the Room checkpoint
and removes that batch. The endpoint has no owner authorization or math verifier.

## Future design

[S01](../ux-redesign/research/ux-spec.md) describes Home, Library, multiple documents, page creation
and navigation, continuous pages, zoom/pan and AI math review. None is available from this workspace.
See the [S02 dependencies](../ux-redesign/research/architecture/S02-implementation-handoff.md#dependency-ordered-implementation-plan)
before proposing changes.
