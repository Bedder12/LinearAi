package com.example.myapplication.ink

import android.graphics.Matrix
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.ink.authoring.compose.InProgressStrokes
import androidx.ink.rendering.android.canvas.CanvasStrokeRenderer
import androidx.ink.strokes.Stroke
import com.example.myapplication.domain.InkDocument
import com.example.myapplication.domain.TrackedStroke

@Composable
fun InkSurface(
    document: InkDocument,
    selectedTool: InkTool,
    onStrokesAdded: (Collection<Stroke>) -> Unit,
    onStrokesRemoved: (Set<TrackedStroke>) -> Unit,
    interactionEnabled: Boolean = true,
    modifier: Modifier = Modifier
) {

    val currentDocument by rememberUpdatedState(document)

    val renderer = remember {
        CanvasStrokeRenderer.create()
    }

    val identityMatrix = remember {
        Matrix()
    }

    val hitTester = remember {
        StrokeHitTester()
    }

    Box(
        modifier = modifier.pointerInput(selectedTool, interactionEnabled) {

            awaitPointerEventScope {

                val eraserTracker = EraserGestureTracker()

                while (true) {

                    val event = awaitPointerEvent(
                        PointerEventPass.Initial
                    )

                    if (!interactionEnabled) {
                        event.changes.forEach { it.consume() }
                    } else event.changes.forEach { change ->

                        val decision =
                            InkInputPolicy.classify(change.type)

                        if (decision == InkInputChecker.IGNORE) {

                            change.consume()

                        } else if (
                            selectedTool == InkTool.ERASER &&
                            change.pressed
                        ) {
                            eraserTracker.pointerPressed(change.id.value)

                            val hits = hitTester.findHits(
                                strokes = currentDocument.strokes,
                                x = change.position.x,
                                y = change.position.y,
                                radius = 20f
                            )

                            val newIds = eraserTracker.selectNewStrokeIds(hits.map { it.id })
                            val newHits = hits.filter { it.id in newIds }.toSet()
                            if (newHits.isNotEmpty()) {
                                onStrokesRemoved(newHits)
                            }

                            change.consume()
                        } else if (
                            selectedTool == InkTool.ERASER &&
                            !change.pressed
                        ) {
                            eraserTracker.pointerReleased(change.id.value)
                            change.consume()
                        }
                    }
                }
            }
        }
    ) {

        Box(
            modifier = Modifier.fillMaxSize()
        ) {

            Canvas(
                modifier = Modifier.fillMaxSize()
            ) {

                document.strokes.forEach { trackedStroke ->
                    renderer.draw(
                        canvas = drawContext.canvas.nativeCanvas,
                        stroke = trackedStroke.stroke,
                        strokeToScreenTransform = identityMatrix
                    )
                }
            }

            if (interactionEnabled && selectedTool == InkTool.PEN) {

                InProgressStrokes(
                    defaultBrush = InkBrushes.defaultPen,
                    onStrokesFinished = { finishedStrokes ->
                        onStrokesAdded(finishedStrokes)
                    }
                )
            }
        }
    }
}