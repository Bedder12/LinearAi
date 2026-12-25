package com.example.myapplication

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import android.os.Build
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.ink.brush.InputToolType
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.myapplication.analysis.sync.OutboxV1RequestMapper
import com.example.myapplication.analysis.transport.InkChangePayload
import com.example.myapplication.data.local.ink.LocalInkStrokeCodec
import com.example.myapplication.data.local.room.LocalWorkspaceDatabase
import com.example.myapplication.data.local.room.RoomWorkspaceRepository
import com.example.myapplication.domain.persistence.StoredOutboxBatch
import com.example.myapplication.domain.persistence.WorkspaceSnapshot
import java.io.File
import java.util.UUID
import kotlin.math.abs
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class VerifyInkTest {
    @get:Rule val compose = createEmptyComposeRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val dbName = "verify-ink-${UUID.randomUUID()}.db"
    private val canvas get() = compose.onNodeWithTag("ink-surface")
    private val args = InstrumentationRegistry.getArguments()
    private val runId = args.getString("inkRunId")?.let(UUID::fromString) ?: UUID.randomUUID()
    private val output = File(args.getString("additionalTestOutputDir") ?: context.cacheDir.path, "ink-$runId")
    private val measurements = JSONObject()
        .put("runId", runId.toString())
        .put("model", Build.MODEL)
        .put("api", Build.VERSION.SDK_INT)
        .put("abi", Build.SUPPORTED_ABIS.first())
    private val observedPointers = mutableListOf<JSONObject>()
    private var traceTruncated = false
    @Volatile private var traceOrigin = Offset.Zero

    @After
    fun cleanUp() {
        context.deleteDatabase(dbName)
    }

    @Test
    fun controlledStrokesSurviveReopen() {
        check(output.mkdirs() || output.isDirectory)
        try {
            verifyWorkspace()
        } finally {
            synchronized(observedPointers) {
                measurements.put("composePointerTrace", JSONArray(observedPointers))
                    .put("pointerTraceTruncated", traceTruncated)
            }
            output.resolve("measurements.json").writeText(measurements.toString(2))
        }
    }

    private fun verifyWorkspace() {
        lateinit var blank: Bitmap
        lateinit var lines: Lines
        lateinit var drawn: Ink
        val saved = withWorkspace { repository ->
            val initial = repository.readState()
            assertTrue(initial.ids.all { it.isNotBlank() })
            assertEquals(0L, initial.workspace.revision)
            assertTrue(initial.workspace.strokes.isEmpty() && initial.pending.isEmpty())
            blank = capture("blank")
            lines = Lines(blank.width / 5..blank.width * 4 / 5, listOf(blank.height / 2, 12))
            measurements.put("width", blank.width).put("height", blank.height)
                .put("startX", lines.x.first).put("endX", lines.x.last)
                .put("rows", JSONArray(lines.rows)).put("marginPx", MARGIN_PX)

            try {
                drawLines(repository, lines)
            } finally {
                capture("workspace", compose.onRoot())
            }
            val state = repository.readState()
            drawn = recordRendering("drawn", blank, lines)
            assertEquals(initial.ids, state.ids)
            state
        }

        withWorkspace { repository ->
            val restored = repository.readState()
            val reopened = recordRendering("restored", blank, lines)
            measurements.put("restoredStrokeCount", restored.workspace.strokes.size)
                .put("restoredRevision", restored.workspace.revision)
                .put("sameDocumentPageSession", saved.ids == restored.ids)
                .put("sameStrokeIds", saved.strokeIds == restored.strokeIds)
                .put("sameOutbox", saved.pending == restored.pending)
            assertEquals(saved.ids, restored.ids)
            assertEquals(saved.workspace.revision, restored.workspace.revision)
            assertEquals(saved.pending, restored.pending)
            assertEquals(saved.strokeIds, restored.strokeIds)
            val codec = LocalInkStrokeCodec()
            saved.workspace.strokes.zip(restored.workspace.strokes).forEach { (before, after) ->
                assertArrayEquals(codec.encode(before), codec.encode(after))
            }
            verifyEdits(saved, lines)
            assertRendering("drawn", drawn, lines)
            assertRendering("restored", reopened, lines)
            val expected = args.getString("inkExpectedStrokes")?.toInt() ?: lines.rows.size
            assertEquals("Restored stroke count", expected, restored.workspace.strokes.size)
        }
    }

    private fun drawLines(repository: RoomWorkspaceRepository, lines: Lines) {
        val bounds = canvas.fetchSemanticsNode().boundsInRoot
        measurements.put("canvasRootBounds", JSONObject()
            .put("left", bounds.left.toDouble()).put("top", bounds.top.toDouble())
            .put("right", bounds.right.toDouble()).put("bottom", bounds.bottom.toDouble()))
        lines.rows.forEachIndexed { index, y ->
            canvas.performTouchInput {
                down(Offset(lines.x.first.toFloat(), y.toFloat()))
                for (step in 1..24) {
                    val x = lines.x.first + (lines.x.last - lines.x.first) * step / 24f
                    moveTo(Offset(x, y.toFloat()), delayMillis = 16)
                }
                up()
            }
            compose.waitUntil(10_000) {
                runBlocking { requireNotNull(repository.loadWorkspace()).revision >= index + 1 }
            }
            waitForSave()
            assertEquals(index + 1L, repository.readState().workspace.revision)
        }
    }

    private fun verifyEdits(state: State, lines: Lines) {
        val work = state.workspace
        measurements.put("strokeCount", work.strokes.size).put("revision", work.revision)
            .put("pendingRevisions", JSONArray(state.pending.map { it.identity.revision }))
        val samples = JSONArray()
        measurements.put("strokes", samples)
        assertEquals(lines.rows.size, work.strokes.size)
        assertEquals(lines.rows.size, state.strokeIds.distinct().size)
        assertEquals(lines.rows.size, state.pending.size)
        work.strokes.forEachIndexed { index, stroke ->
            val inputs = stroke.stroke.inputs
            assertTrue(stroke.id.isNotBlank())
            assertEquals(InputToolType.TOUCH, inputs.getToolType())
            assertTrue(inputs.size >= 2)
            val batch = state.pending[index]
            assertEquals(work.workSessionId, batch.identity.workSessionId)
            assertEquals(index + 1L, batch.identity.revision)
            assertEquals(1, batch.identity.eventCount)
            val event = OutboxV1RequestMapper().map(batch).changes.single().change
            assertTrue(event is InkChangePayload.StrokeAdded)
            val payload = (event as InkChangePayload.StrokeAdded).stroke
            assertEquals(stroke.id, payload.id)
            assertEquals(inputs.getToolType().toString(), payload.toolType)
            assertEquals(inputs.size, payload.points.size)
            val maxTimeDelta = payload.points.indices.maxOf { i ->
                abs(inputs[i].elapsedTimeMillis - payload.points[i].elapsedTimeMillis)
            }
            samples.put(JSONObject()
                .put("points", inputs.size)
                .put("savedEndX", inputs[inputs.size - 1].x)
                .put("queuedEndX", payload.points.last().x)
                .put("maxSavedX", payload.points.indices.maxOf { inputs[it].x })
                .put("maxQueuedX", payload.points.maxOf { it.x })
                .put("maxTimeDeltaMs", maxTimeDelta))
            assertEquals(lines.x.first.toFloat(), inputs[0].x, 1f)
            assertEquals("Stroke $index end X", lines.x.last.toFloat(), inputs[inputs.size - 1].x, 1f)
            // Compressed Ink samples can differ by 1 ms from the original V1 timestamps.
            assertTrue("Local vs queued samples differ by $maxTimeDelta ms", maxTimeDelta <= 1)
            payload.points.forEachIndexed { i, point ->
                val input = inputs[i]
                assertTrue(
                    "Stroke $index sample $i at x=${input.x}",
                    input.x >= lines.x.first - 1 && input.x <= lines.x.last + 1
                )
                assertEquals(lines.rows[index].toFloat(), input.y, 1f)
                assertEquals(input.x, point.x, 0.1f)
                assertEquals(input.y, point.y, 0.1f)
            }
        }
    }

    // A new Activity and Room connection prevent a retained ViewModel from satisfying the reopen check.
    private fun <T> withWorkspace(checks: (RoomWorkspaceRepository) -> T): T {
        val db = LocalWorkspaceDatabase.openForTest(context, dbName)
        try {
            val repository = RoomWorkspaceRepository(db)
            return ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
                scenario.onActivity { activity ->
                    activity.setContent {
                        // Observe at the Compose ancestor without consuming pointer changes.
                        Box(Modifier.fillMaxSize()
                            .onGloballyPositioned { traceOrigin = it.positionInRoot() }
                            .pointerInput(Unit) {
                                awaitPointerEventScope {
                                    while (true) {
                                        val event = awaitPointerEvent(PointerEventPass.Initial)
                                        synchronized(observedPointers) {
                                            for (change in event.changes) {
                                                if (observedPointers.size >= 512) {
                                                    traceTruncated = true
                                                    break
                                                }
                                                val position = change.position + traceOrigin
                                                observedPointers.add(JSONObject()
                                                    .put("timeMillis", change.uptimeMillis)
                                                    .put("rootX", position.x.toDouble())
                                                    .put("rootY", position.y.toDouble())
                                                    .put("pressed", change.pressed)
                                                    .put("type", change.type.toString()))
                                            }
                                        }
                                    }
                                }
                            }) {
                            AppRoot(repository)
                        }
                    }
                }
                waitForSave()
                checks(repository)
            }
        } finally {
            db.close()
        }
    }

    private fun waitForSave() = compose.waitUntil(10_000) {
        compose.onAllNodesWithText("Saved locally").fetchSemanticsNodes().isNotEmpty()
    }

    private data class State(val workspace: WorkspaceSnapshot, val pending: List<StoredOutboxBatch>) {
        val ids = listOf(workspace.documentId, workspace.pageId, workspace.workSessionId)
        val strokeIds = workspace.strokes.map { it.id }
    }

    private fun RoomWorkspaceRepository.readState() = runBlocking {
        State(requireNotNull(loadWorkspace()), readPendingBatches())
    }

    private fun capture(name: String, node: SemanticsNodeInteraction = canvas): Bitmap {
        val bitmap = node.captureToImage().asAndroidBitmap()
        output.resolve("$name.png").outputStream().use {
            check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
        }
        return bitmap
    }

    private fun recordRendering(name: String, blank: Bitmap, lines: Lines): Ink {
        val result = measure(blank, capture(name), lines)
        measurements.put(name, JSONObject()
            .put("coveredColumns", JSONArray(result.columns))
            .put("outsidePixels", result.outside)
            .put("outsideBounds", result.bounds.toShortString()))
        return result
    }

    private fun assertRendering(name: String, result: Ink, lines: Lines) {
        assertEquals("$name unexpected ink at ${result.bounds}", 0, result.outside)
        result.columns.forEachIndexed { index, count ->
            assertTrue("$name row ${lines.rows[index]} covered only $count columns", count >= lines.x.count() * 0.9)
        }
    }

    @Test
    fun detectsStrayInkAndMissingStroke() {
        val blank = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.WHITE) }
        val ink = blank.copy(blank.config!!, true)
        val lines = Lines(10..50, listOf(12, 32))
        for (x in lines.x) ink.setPixel(x, 12, Color.BLACK)
        val missing = measure(blank, ink, lines)
        assertEquals(listOf(41, 0), missing.columns)
        assertThrows(AssertionError::class.java) { assertRendering("missing", missing, lines) }

        for (x in lines.x) ink.setPixel(x, 32, Color.BLACK)
        ink.setPixel(4, 55, Color.BLACK)
        val stray = measure(blank, ink, lines)
        assertEquals(listOf(41, 41), stray.columns)
        assertEquals(1, stray.outside)
        assertEquals(Rect(4, 55, 5, 56), stray.bounds)
        assertThrows(AssertionError::class.java) { assertRendering("stray", stray, lines) }
    }

    private data class Lines(val x: IntRange, val rows: List<Int>)
    private data class Ink(val columns: List<Int>, val outside: Int, val bounds: Rect)

    private fun measure(blank: Bitmap, image: Bitmap, lines: Lines): Ink {
        assertEquals(blank.width, image.width)
        assertEquals(blank.height, image.height)
        val hits = lines.rows.map { BooleanArray(image.width) }
        val before = IntArray(image.width)
        val after = IntArray(image.width)
        var outside = 0
        val bounds = Rect()
        for (y in 0 until image.height) {
            blank.getPixels(before, 0, image.width, 0, y, image.width, 1)
            image.getPixels(after, 0, image.width, 0, y, image.width, 1)
            val row = lines.rows.indexOfFirst { abs(it - y) <= MARGIN_PX }
            for (x in before.indices) {
                if (brightness(before[x]) - brightness(after[x]) < 3 * 64) continue
                if (row < 0 || x !in lines.x.first - MARGIN_PX..lines.x.last + MARGIN_PX) {
                    outside++
                    bounds.union(x, y, x + 1, y + 1)
                } else if (x in lines.x) {
                    hits[row][x] = true
                }
            }
        }
        return Ink(hits.map { hit -> hit.count { it } }, outside, bounds)
    }

    private fun brightness(pixel: Int) = Color.red(pixel) + Color.green(pixel) + Color.blue(pixel)

    private companion object {
        // Two 4 px pen widths allow for brush caps, smoothing and antialiasing.
        const val MARGIN_PX = 8
    }
}
