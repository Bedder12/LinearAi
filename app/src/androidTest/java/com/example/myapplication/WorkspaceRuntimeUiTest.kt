package com.example.myapplication

import androidx.activity.ComponentActivity
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.ink.brush.InputToolType
import androidx.ink.strokes.MutableStrokeInputBatch
import androidx.ink.strokes.Stroke
import androidx.lifecycle.Lifecycle
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.myapplication.analysis.sync.OutboxV1RequestMapper
import com.example.myapplication.analysis.transport.InkChangePayload
import com.example.myapplication.data.local.room.LocalWorkspaceDatabase
import com.example.myapplication.data.local.room.RoomWorkspaceRepository
import com.example.myapplication.data.local.ink.LocalInkStrokeCodec
import com.example.myapplication.domain.persistence.WorkspaceSnapshot
import com.example.myapplication.ink.InkBrushes
import com.example.myapplication.ink.StrokeHitTester
import com.example.myapplication.ui.workspace.MathWorkspaceViewModelFactory
import java.util.UUID
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class WorkspaceRuntimeUiTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val databaseName = "runtime-ui-${UUID.randomUUID()}.db"
    private lateinit var database: LocalWorkspaceDatabase
    private lateinit var repository: RoomWorkspaceRepository
    private lateinit var factory: MathWorkspaceViewModelFactory

    @Before
    fun setUp() {
        database = LocalWorkspaceDatabase.openForTest(context, databaseName)
        repository = RoomWorkspaceRepository(database)
        factory = MathWorkspaceViewModelFactory(repository)
        runBlocking(Dispatchers.IO) { repository.createOrLoadWorkspace() }
    }

    @After
    fun tearDown() {
        if (!::database.isInitialized) return

        // @After runs before the rule closes the Activity and cancels its ViewModels.
        composeRule.activityRule.scenario.moveToState(Lifecycle.State.DESTROYED)
        // A cancelled refresh may still be unwinding inside a Room transaction.
        val cleanup = FutureTask {
            database.close()
            context.deleteDatabase(databaseName)
        }
        database.transactionExecutor.execute(cleanup)
        assertTrue("Could not delete the UI test database", cleanup.get(10, TimeUnit.SECONDS))
    }

    @Test
    fun appRouteOpensThePersistedDocumentWithoutAddingARevision() {
        val before = loadSnapshot()
        composeRule.setContent { AppRoot(repository) }
        composeRule.waitUntil(10_000) {
            composeRule.onAllNodesWithText("Saved locally")
                .fetchSemanticsNodes().isNotEmpty()
        }

        composeRule.onNodeWithText("Eraser").performClick()
        composeRule.onNodeWithText("Eraser").assertIsSelected()
        composeRule.waitForIdle()

        val after = loadSnapshot()
        assertEquals(before.documentId, after.documentId)
        assertEquals(before.workSessionId, after.workSessionId)
        assertEquals(before.revision, after.revision)
        assertEquals(before.strokes.map { it.id }, after.strokes.map { it.id })
        assertTrue(runBlocking(Dispatchers.IO) { repository.readPendingBatches() }.isEmpty())
    }

    @Test
    fun localSaveStatusIsAnnouncedAsAPoliteLiveRegion() {
        composeRule.setContent { MathWorkspaceScreen(factory) }
        waitForSaved()

        composeRule.onNodeWithText("Saved locally").assert(
            SemanticsMatcher.expectValue(
                SemanticsProperties.LiveRegion,
                LiveRegionMode.Polite
            )
        )
    }

    @Test
    fun moreMenuAndSyncDiagnosticsDoNotMutateWorkspaceOrOutbox() {
        runBlocking(Dispatchers.IO) { repository.addStrokes(listOf(testStroke())) }
        composeRule.setContent { MathWorkspaceScreen(factory) }
        waitForSaved()
        composeRule.onNodeWithText("Eraser").performClick()
        val before = loadSnapshot()
        val beforeStrokes = before.strokes.map { LocalInkStrokeCodec().encode(it).toList() }
        val outboxBefore = runBlocking(Dispatchers.IO) { repository.readPendingBatches() }

        composeRule.onNodeWithTag("workspace-local-revision").assertDoesNotExist()
        composeRule.onNodeWithTag("workspace-more-button").performClick()
        composeRule.onNodeWithText("Sync details").performClick()
        composeRule.onNodeWithText("Local revision: ${before.revision}").assertExists()
        composeRule.onNodeWithText("Server-confirmed revision: unknown (not verified)")
            .assertExists()

        composeRule.onNodeWithTag("workspace-more-button").performClick()
        composeRule.onNodeWithText("Hide sync details").performClick()
        composeRule.onNodeWithTag("workspace-local-revision").assertDoesNotExist()
        composeRule.onNodeWithText("Eraser").assertIsSelected()

        val after = loadSnapshot()
        assertEquals(before.documentId, after.documentId)
        assertEquals(before.pageId, after.pageId)
        assertEquals(before.workSessionId, after.workSessionId)
        assertEquals(before.revision, after.revision)
        assertEquals(before.strokes.map { it.id }, after.strokes.map { it.id })
        assertEquals(
            beforeStrokes,
            after.strokes.map { LocalInkStrokeCodec().encode(it).toList() }
        )
        assertEquals(
            outboxBefore,
            runBlocking(Dispatchers.IO) { repository.readPendingBatches() }
        )
    }

    @Test
    fun drawingErasingClearingAndCheckAvailabilityUseDurableWorkspaceState() {
        composeRule.setContent {
            MathWorkspaceScreen(factory)
        }
        composeRule.waitUntil(10_000) {
            composeRule.onAllNodesWithText("Saved locally")
                .fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Saved locally").assertExists()
        composeRule.onNodeWithTag("workspace-more-button").performClick()
        composeRule.onNodeWithTag("workspace-clear-action").assertIsNotEnabled()
        composeRule.onNodeWithTag("workspace-more-button").performClick()
        composeRule.onNodeWithTag("workspace-sync-status").assertExists()

        val initial = loadSnapshot()
        drawStroke()
        val added = awaitSnapshot { it.revision == initial.revision + 1 }
        assertEquals(1, added.strokes.size)
        val addedStrokeId = added.strokes.single().id
        composeRule.onNodeWithText("Saved locally").assertExists()
        composeRule.waitUntil(10_000) {
            composeRule.onAllNodesWithText("Waiting to upload")
                .fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Waiting to upload").assertExists()

        composeRule.onNodeWithText("Eraser").performClick()
        composeRule.onNodeWithText("Eraser").assertIsSelected()
        val input = added.strokes.single().stroke.inputs[0]
        assertEquals(
            1,
            StrokeHitTester().findHits(
                strokes = added.strokes,
                x = input.x,
                y = input.y,
                radius = 20f
            ).size
        )
        composeRule.onNodeWithTag("ink-surface").performTouchInput {
            down(Offset(input.x, input.y))
            up()
        }
        val erased = awaitSnapshot {
            it.revision == added.revision + 1 && it.strokes.isEmpty()
        }
        assertTrue(erased.strokes.none { it.id == addedStrokeId })

        composeRule.onNodeWithText("Pen").performClick()
        drawStroke(yFraction = 0.7f)
        val secondStroke = awaitSnapshot {
            it.revision == erased.revision + 1 && it.strokes.size == 1
        }
        openClearConfirmation()
        composeRule.onNodeWithText("Clear this page?").assertExists()
        composeRule.onNodeWithText("Cancel").performClick()
        assertEquals(secondStroke.revision, loadSnapshot().revision)
        assertEquals(1, loadSnapshot().strokes.size)

        openClearConfirmation()
        composeRule.onNodeWithText("Clear this page?").assertExists()
        composeRule.onNodeWithText("Clear page").performClick()
        val cleared = awaitSnapshot {
            it.revision == secondStroke.revision + 1 && it.strokes.isEmpty()
        }
        assertEquals(initial.documentId, cleared.documentId)
        assertEquals(initial.pageId, cleared.pageId)
        assertEquals(initial.workSessionId, cleared.workSessionId)
        composeRule.waitUntil(10_000) {
            composeRule.onAllNodesWithText("Waiting to upload")
                .fetchSemanticsNodes().isNotEmpty()
        }

        val batches = runBlocking(Dispatchers.IO) { repository.readPendingBatches() }
        assertEquals(
            listOf("stroke_added", "stroke_removed", "stroke_added", "document_cleared"),
            batches.flatMap { it.events }.map { it.eventType }
        )
        assertEquals(cleared.revision, batches.last().identity.revision)
        assertEquals(InputToolType.TOUCH, added.strokes.first().stroke.inputs.getToolType())
    }

    @Test
    fun repeatedEraserDragRemovesEachStrokeOnceWithoutExtraRevision() {
        composeRule.setContent { MathWorkspaceScreen(factory) }
        waitForSaved()

        drawStroke(yFraction = 0.3f)
        val first = awaitSnapshot { it.strokes.size == 1 }
        drawStroke(yFraction = 0.7f)
        val both = awaitSnapshot { it.strokes.size == 2 }
        val initialRevision = both.revision
        assertEquals(first.revision + 1, initialRevision)

        composeRule.onNodeWithText("Eraser").performClick()
        composeRule.onNodeWithTag("ink-surface").performTouchInput {
            val start = Offset(visibleSize.width * 0.2f, visibleSize.height * 0.3f)
            down(start)
            moveTo(Offset(visibleSize.width * 0.8f, visibleSize.height * 0.38f))
            moveTo(Offset(visibleSize.width * 0.8f, visibleSize.height * 0.38f))
            moveTo(Offset(visibleSize.width * 0.8f, visibleSize.height * 0.78f))
            up()
        }

        val erased = awaitSnapshot {
            it.revision >= initialRevision + 1 && it.strokes.isEmpty()
        }
        assertEquals(initialRevision + 2, erased.revision)
        val removals = runBlocking(Dispatchers.IO) { repository.readPendingBatches() }
            .filter { it.identity.revision > initialRevision }
        assertEquals(listOf(initialRevision + 1, initialRevision + 2), removals.map { it.identity.revision })
        assertEquals(
            listOf("stroke_removed", "stroke_removed"),
            removals.map { it.events.single().eventType }
        )
        val mapper = OutboxV1RequestMapper()
        assertEquals(
            both.strokes.map { InkChangePayload.StrokeRemoved(it.id) }.toSet(),
            removals.map { mapper.map(it).changes.single().change }.toSet()
        )
        assertTrue(both.strokes.map { it.id }.none { id ->
            erased.strokes.any { it.id == id }
        })
    }

    @Test
    fun clearConfirmationRollsBackOnLocalPersistenceFailure() {
        composeRule.setContent { MathWorkspaceScreen(factory) }
        waitForSaved()
        drawStroke()
        val before = awaitSnapshot { it.strokes.size == 1 }

        database.openHelper.writableDatabase.execSQL(
            """
            CREATE TRIGGER reject_outbox_event
            BEFORE INSERT ON outbox_events
            BEGIN
                SELECT RAISE(ABORT, 'injected outbox failure');
            END
            """.trimIndent()
        )

        openClearConfirmation()
        composeRule.onNodeWithText("Clear page").performClick()
        composeRule.waitUntil(10_000) {
            composeRule.onAllNodesWithText("Local save failed")
                .fetchSemanticsNodes().isNotEmpty()
        }

        val after = loadSnapshot()
        assertEquals(before.revision, after.revision)
        assertEquals(before.strokes.map { it.id }, after.strokes.map { it.id })
        assertEquals(
            listOf("stroke_added"),
            runBlocking(Dispatchers.IO) { repository.readPendingBatches() }
                .flatMap { it.events }
                .map { it.eventType }
        )
    }

    @Test
    fun databaseFailureKeepsEditPendingUntilRetryCommitsIt() {
        database.openHelper.writableDatabase.execSQL(
            """
            CREATE TRIGGER reject_outbox_event
            BEFORE INSERT ON outbox_events
            BEGIN
                SELECT RAISE(ABORT, 'injected outbox failure');
            END
            """.trimIndent()
        )
        composeRule.setContent { MathWorkspaceScreen(factory) }
        waitForSaved()

        drawStroke()
        composeRule.waitUntil(10_000) {
            composeRule.onAllNodesWithText("Local save failed")
                .fetchSemanticsNodes().isNotEmpty()
        }
        assertEquals(0L, loadSnapshot().revision)
        assertTrue(loadSnapshot().strokes.isEmpty())
        assertTrue(runBlocking(Dispatchers.IO) { repository.readPendingBatches() }.isEmpty())

        database.openHelper.writableDatabase.execSQL("DROP TRIGGER reject_outbox_event")
        composeRule.onNodeWithText("Retry").performClick()
        val saved = awaitSnapshot { it.revision == 1L && it.strokes.size == 1 }
        assertEquals(1L, saved.revision)
        composeRule.onNodeWithText("Saved locally").assertExists()
    }

    @Test
    fun loadFailureDoesNotReplacePersistedDocumentWithAnEmptyWorkspace() {
        val existing = runBlocking(Dispatchers.IO) {
            repository.addStrokes(listOf(testStroke()))
        }
        val dao = database.workspaceDao()
        assertEquals(1, runBlocking(Dispatchers.IO) { dao.deleteAnchor() })
        val brokenRepository = RoomWorkspaceRepository(database)
        val brokenFactory = MathWorkspaceViewModelFactory(brokenRepository)

        composeRule.setContent { MathWorkspaceScreen(brokenFactory) }
        composeRule.waitUntil(10_000) {
            composeRule.onAllNodesWithText(
                "Unable to load the local workspace. Existing data was not replaced."
            ).fetchSemanticsNodes().isNotEmpty()
        }

        assertEquals(1, runBlocking(Dispatchers.IO) { dao.countDocuments() })
        assertEquals(
            existing.strokes.map { it.id },
            runBlocking(Dispatchers.IO) { dao.getStrokes(existing.pageId) }.map { it.strokeId }
        )
    }

    private fun waitForSaved() {
        composeRule.waitUntil(10_000) {
            composeRule.onAllNodesWithText("Saved locally")
                .fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun openClearConfirmation() {
        composeRule.onNodeWithTag("workspace-more-button").performClick()
        composeRule.onNodeWithTag("workspace-clear-action").performClick()
    }

    private fun drawStroke(yFraction: Float = 0.4f) {
        composeRule.onNodeWithTag("ink-surface").performTouchInput {
            down(Offset(visibleSize.width * 0.2f, visibleSize.height * yFraction))
            moveTo(
                Offset(
                    visibleSize.width * 0.8f,
                    visibleSize.height * (yFraction + 0.08f)
                )
            )
            up()
        }
    }

    private fun loadSnapshot(): WorkspaceSnapshot =
        runBlocking(Dispatchers.IO) { repository.loadWorkspace()!! }

    private fun testStroke(): Stroke =
        Stroke(
            brush = InkBrushes.defaultPen,
            inputs = MutableStrokeInputBatch().apply {
                add(
                    type = InputToolType.STYLUS,
                    x = 20f,
                    y = 30f,
                    elapsedTimeMillis = 0L,
                    pressure = 0.5f
                )
                add(
                    type = InputToolType.STYLUS,
                    x = 30f,
                    y = 40f,
                    elapsedTimeMillis = 10L,
                    pressure = 0.6f
                )
            }
        )

    private fun awaitSnapshot(predicate: (WorkspaceSnapshot) -> Boolean): WorkspaceSnapshot {
        composeRule.waitUntil(timeoutMillis = 10_000) {
            runBlocking(Dispatchers.IO) {
                repository.loadWorkspace()?.let(predicate) ?: false
            }
        }
        return loadSnapshot()
    }

}
