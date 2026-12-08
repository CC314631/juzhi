package com.pulenge.plotcanvas.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.pulenge.plotcanvas.canvas.CanvasPoint
import com.pulenge.plotcanvas.editor.EditorState
import com.pulenge.plotcanvas.editor.PlotEdgeId
import com.pulenge.plotcanvas.editor.PlotNodeId
import com.pulenge.plotcanvas.editor.ScreenRect
import com.pulenge.plotcanvas.editor.WorldRect
import com.pulenge.plotcanvas.editor.pointOnEdgePath
import com.pulenge.plotcanvas.editor.tangentOnEdgePath
import kotlin.math.roundToInt

internal data class EdgeNoteAnchorDraft(
    val edgeId: PlotEdgeId,
    val progress: Double,
)

@Composable
internal fun PlotEdgeContentLayer(
    state: EditorState,
    nodeBoundsWorld: Map<PlotNodeId, WorldRect>,
    noteAnchorDraft: EdgeNoteAnchorDraft?,
    geometries: List<EdgeRenderGeometry> = edgeRenderGeometries(state, nodeBoundsWorld),
    viewportScreen: ScreenRect? = null,
    showRelationshipLabels: Boolean = true,
    showNoteMarkers: Boolean = true,
    onRelationshipClick: (PlotEdgeId) -> Unit = {},
    onNoteClick: (PlotEdgeId) -> Unit = {},
    onNoteDragStart: (PlotEdgeId, CanvasPoint) -> Unit = { _, _ -> },
    onNoteDrag: (PlotEdgeId, CanvasPoint) -> Unit = { _, _ -> },
    onNoteDragEnd: (PlotEdgeId, CanvasPoint) -> Unit = { _, _ -> },
    onNoteDragCancel: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    if (!showRelationshipLabels && !showNoteMarkers) return
    val density = LocalDensity.current
    val transform = state.canvasTransform
    val labelHitSizePx = with(density) { EdgeLabelTouchSize.toPx().toDouble() }
    val noteHitSizePx = with(density) { EdgeNoteTouchSize.toPx().toDouble() }
    val noteOffsetPx = with(density) { EdgeNotePathOffset.toPx().toDouble() }
    val visualScale = edgeContentVisualScale(transform)
    val scaledNoteOffsetPx = edgeNotePathOffsetPx(noteOffsetPx, visualScale)

    Box(modifier = modifier) {
        geometries.forEach { geometry ->
            val edge = geometry.edge
            if (showRelationshipLabels && edge.relationshipText.isNotEmpty()) {
                val midpointWorld = pointOnEdgePath(geometry.path, RelationshipLabelProgress)
                val midpointScreen = midpointWorld?.let(transform::worldToScreen)
                if (midpointScreen?.let { screenPointWithinViewport(it, viewportScreen) } == true) {
                    Box(
                        modifier = Modifier
                            .offsetPx(midpointScreen, labelHitSizePx)
                            .size(EdgeLabelTouchSize)
                            .zIndex(EDGE_LABEL_Z_INDEX)
                            .pointerInput(edge.id) {
                                detectTapGestures(onTap = { onRelationshipClick(edge.id) })
                            }
                            .semantics { contentDescription = "关系文字：${edge.relationshipText}" }
                            .testTag(EditorTestTags.relationshipLabel(edge.id.sessionValue)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Surface(
                            modifier = Modifier
                                .wrapContentSize(unbounded = true)
                                .widthIn(max = EdgeLabelMaxWidth)
                                .graphicsLayer {
                                    scaleX = visualScale
                                    scaleY = visualScale
                                    transformOrigin = TransformOrigin.Center
                                },
                            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
                            shape = RoundedCornerShape(8.dp),
                            tonalElevation = 2.dp,
                        ) {
                            Text(
                                text = edge.relationshipText,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                fontSize = 13.sp,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                }
            }

            val anchor = edge.noteAnchor
            if (showNoteMarkers && anchor != null) {
                val progress = noteAnchorDraft
                    ?.takeIf { it.edgeId == edge.id }
                    ?.progress
                    ?: anchor.progress
                val pointWorld = pointOnEdgePath(geometry.path, progress)
                val tangent = tangentOnEdgePath(geometry.path, progress)
                if (pointWorld != null && tangent != null) {
                    val pathScreen = transform.worldToScreen(pointWorld)
                    if (screenPointWithinViewport(pathScreen, viewportScreen)) {
                        val markerCenter = CanvasPoint(
                            x = pathScreen.x - tangent.y * scaledNoteOffsetPx,
                            y = pathScreen.y + tangent.x * scaledNoteOffsetPx,
                        )
                        PlotEdgeNoteMarker(
                            edgeId = edge.id,
                            centerScreen = markerCenter,
                            hitSizePx = noteHitSizePx,
                            visualScale = visualScale,
                            onTap = { onNoteClick(edge.id) },
                            onDragStart = { onNoteDragStart(edge.id, it) },
                            onDrag = { onNoteDrag(edge.id, it) },
                            onDragEnd = { onNoteDragEnd(edge.id, it) },
                            onCancel = onNoteDragCancel,
                            modifier = Modifier.zIndex(EDGE_NOTE_Z_INDEX),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PlotEdgeNoteMarker(
    edgeId: PlotEdgeId,
    centerScreen: CanvasPoint,
    hitSizePx: Double,
    visualScale: Float,
    onTap: () -> Unit,
    onDragStart: (CanvasPoint) -> Unit,
    onDrag: (CanvasPoint) -> Unit,
    onDragEnd: (CanvasPoint) -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val topLeft = CanvasPoint(
        x = centerScreen.x - hitSizePx / 2.0,
        y = centerScreen.y - hitSizePx / 2.0,
    )
    val latestTopLeft by rememberUpdatedState(topLeft)
    Box(
        modifier = modifier
            .offset {
                IntOffset(topLeft.x.roundToInt(), topLeft.y.roundToInt())
            }
            .size(EdgeNoteTouchSize)
            .semantics { contentDescription = "关系详细备注" }
            .pointerInput(edgeId) {
                detectEdgeNoteGestures(
                    initialTopLeftScreen = { latestTopLeft },
                    onTap = onTap,
                    onDragStart = onDragStart,
                    onDrag = onDrag,
                    onDragEnd = onDragEnd,
                    onCancel = onCancel,
                )
            }
            .testTag(EditorTestTags.edgeNoteMarker(edgeId.sessionValue)),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(EdgeNoteVisualSize)
                .graphicsLayer {
                    scaleX = visualScale
                    scaleY = visualScale
                    transformOrigin = TransformOrigin.Center
                }
                .background(
                    color = MaterialTheme.colorScheme.tertiaryContainer,
                    shape = RoundedCornerShape(6.dp),
                ),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = "注",
                color = MaterialTheme.colorScheme.onTertiaryContainer,
                fontSize = 12.sp,
            )
        }
    }
}

private suspend fun PointerInputScope.detectEdgeNoteGestures(
    initialTopLeftScreen: () -> CanvasPoint,
    onTap: () -> Unit,
    onDragStart: (CanvasPoint) -> Unit,
    onDrag: (CanvasPoint) -> Unit,
    onDragEnd: (CanvasPoint) -> Unit,
    onCancel: () -> Unit,
) {
    var dragIsActive = false
    try {
        awaitEachGesture {
            val down = awaitFirstDown(
                requireUnconsumed = false,
                pass = PointerEventPass.Initial,
            )
            down.consume()
            var accumulated = Offset.Zero
            var currentScreen = initialTopLeftScreen() + down.position.toCanvasPoint()
            var canceled = false
            while (true) {
                val event = awaitPointerEvent(pass = PointerEventPass.Initial)
                if (event.changes.count { it.pressed } > 1) {
                    canceled = true
                    if (dragIsActive) onCancel()
                    dragIsActive = false
                    event.changes.forEach { it.consume() }
                }
                val change = event.changes.firstOrNull { it.id == down.id }
                if (change == null) {
                    if (!canceled) onCancel()
                    dragIsActive = false
                    break
                }
                if (!change.pressed) {
                    change.consume()
                    when {
                        canceled -> Unit
                        dragIsActive -> onDragEnd(currentScreen)
                        else -> onTap()
                    }
                    dragIsActive = false
                    break
                }
                val delta = change.position - change.previousPosition
                if (!delta.x.isFinite() || !delta.y.isFinite()) {
                    canceled = true
                    if (dragIsActive) onCancel()
                    dragIsActive = false
                    change.consume()
                    continue
                }
                currentScreen += delta.toCanvasPoint()
                if (!canceled && !dragIsActive) {
                    accumulated += delta
                    if (accumulated.getDistance() > viewConfiguration.touchSlop) {
                        dragIsActive = true
                        onDragStart(currentScreen)
                    }
                } else if (!canceled && dragIsActive) {
                    onDrag(currentScreen)
                }
                change.consume()
            }
        }
    } finally {
        if (dragIsActive) onCancel()
    }
}

private fun Modifier.offsetPx(center: CanvasPoint, hitSizePx: Double): Modifier = offset {
    IntOffset(
        x = (center.x - hitSizePx / 2.0).roundToInt(),
        y = (center.y - hitSizePx / 2.0).roundToInt(),
    )
}

private fun Offset.toCanvasPoint(): CanvasPoint = CanvasPoint(x.toDouble(), y.toDouble())
internal fun screenPointWithinViewport(
    point: CanvasPoint,
    viewportScreen: ScreenRect?,
): Boolean = point.isFinite && (
    viewportScreen == null || (
        viewportScreen.isValid && point.x in viewportScreen.left..viewportScreen.right &&
            point.y in viewportScreen.top..viewportScreen.bottom
        )
    )


/**
 * Relationship labels and note markers are canvas-world content. Their visible
 * size therefore uses the same scale as nodes and edge geometry. Their outer
 * touch targets deliberately remain screen-sized for accessibility and drag
 * reachability.
 */
internal fun edgeContentVisualScale(transform: com.pulenge.plotcanvas.canvas.CanvasTransform): Float =
    transform.scale.toFloat()

internal fun edgeNotePathOffsetPx(baseOffsetPx: Double, visualScale: Float): Double =
    baseOffsetPx * visualScale

private val EdgeLabelTouchSize = 48.dp
private val EdgeLabelMaxWidth = 220.dp
private val EdgeNoteTouchSize = 48.dp
private val EdgeNoteVisualSize = 26.dp
private val EdgeNotePathOffset = 28.dp
private const val RelationshipLabelProgress = 0.5
private const val EDGE_LABEL_Z_INDEX = 100f
private const val EDGE_NOTE_Z_INDEX = 2_250f
