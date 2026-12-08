package com.pulenge.plotcanvas.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pulenge.plotcanvas.canvas.CanvasPoint
import com.pulenge.plotcanvas.canvas.CanvasTransform
import com.pulenge.plotcanvas.editor.EdgeControlPoint
import com.pulenge.plotcanvas.editor.EdgeHitCandidate
import com.pulenge.plotcanvas.editor.EdgePathGeometry
import com.pulenge.plotcanvas.editor.EditorState
import com.pulenge.plotcanvas.editor.LineSegment
import com.pulenge.plotcanvas.editor.PlotDirection
import com.pulenge.plotcanvas.editor.PlotEdge
import com.pulenge.plotcanvas.editor.PlotEdgeColor
import com.pulenge.plotcanvas.editor.PlotEdgeId
import com.pulenge.plotcanvas.editor.PlotNodeId
import com.pulenge.plotcanvas.editor.WorldRect
import com.pulenge.plotcanvas.editor.arrowHeadForDirection
import com.pulenge.plotcanvas.editor.boundaryPointToward
import com.pulenge.plotcanvas.editor.edgePathBetween
import com.pulenge.plotcanvas.editor.straightEdgeBetween
import kotlin.math.max
import kotlin.math.roundToInt

internal data class ConnectionDragState(
    val sourceNodeId: PlotNodeId,
    val direction: PlotDirection,
    val currentWorld: CanvasPoint,
    val hoveredNodeId: PlotNodeId?,
    val candidateTargetId: PlotNodeId?,
    val previewNodeRectWorld: WorldRect?,
)

internal data class EdgeControlDraft(
    val edgeId: PlotEdgeId,
    val positionWorld: CanvasPoint,
)

internal data class EdgeRenderGeometry(
    val edge: PlotEdge,
    val path: EdgePathGeometry,
    val directionToTarget: CanvasPoint,
)

internal fun edgeRenderGeometries(
    state: EditorState,
    nodeBoundsWorld: Map<PlotNodeId, WorldRect>,
    edgeControlDraft: EdgeControlDraft? = null,
): List<EdgeRenderGeometry> = state.edges.mapNotNull { edge ->
    val source = nodeBoundsWorld[edge.sourceNodeId] ?: return@mapNotNull null
    val target = nodeBoundsWorld[edge.targetNodeId] ?: return@mapNotNull null
    val displayedControl = edgeControlDraft
        ?.takeIf { it.edgeId == edge.id }
        ?.positionWorld
        ?.let(::EdgeControlPoint)
        ?: edge.controlPoint
    val (path, direction) = edgePathBetween(source, target, displayedControl)
        ?: return@mapNotNull null
    EdgeRenderGeometry(edge = edge, path = path, directionToTarget = direction)
}

internal fun edgeHitCandidates(
    state: EditorState,
    nodeBoundsWorld: Map<PlotNodeId, WorldRect>,
): List<EdgeHitCandidate> = edgeHitCandidates(edgeRenderGeometries(state, nodeBoundsWorld))

internal fun edgeHitCandidates(
    geometries: List<EdgeRenderGeometry>,
): List<EdgeHitCandidate> = geometries.map { geometry ->
    when (val path = geometry.path) {
        is EdgePathGeometry.Straight -> EdgeHitCandidate(
            edgeId = geometry.edge.id,
            segment = path.segment,
        )
        is EdgePathGeometry.Quadratic -> EdgeHitCandidate(
            edgeId = geometry.edge.id,
            segment = LineSegment(path.curve.start, path.curve.end),
            quadraticControl = path.curve.control,
        )
    }
}

@Composable
internal fun PlotGraphLayer(
    state: EditorState,
    nodeBoundsWorld: Map<PlotNodeId, WorldRect>,
    connectionDrag: ConnectionDragState?,
    edgeControlDraft: EdgeControlDraft?,
    edgeGeometries: List<EdgeRenderGeometry> = edgeRenderGeometries(
        state = state,
        nodeBoundsWorld = nodeBoundsWorld,
        edgeControlDraft = edgeControlDraft,
    ),
    modifier: Modifier = Modifier,
) {
    val defaultEdgeColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f)
    val selectedHaloColor = MaterialTheme.colorScheme.tertiary.copy(alpha = 0.72f)
    val auxiliaryColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.55f)
    val previewColor = MaterialTheme.colorScheme.tertiary
    val outlineColor = MaterialTheme.colorScheme.tertiary.copy(alpha = 0.72f)
    Canvas(modifier = modifier) {
        val normalStroke = 2.dp.toPx()
        val selectedHaloStroke = 7.dp.toPx()
        val arrowLength = 12.dp.toPx().toDouble()
        val arrowHalfWidth = 6.dp.toPx().toDouble()

        edgeGeometries.forEach { geometry ->
            val screenPath = geometry.path.toScreen(state.canvasTransform)
            val isSelected = geometry.edge.id == state.selectedEdgeId
            val businessColor = geometry.edge.color.toUiColor(defaultEdgeColor)
            val arrow = arrowHeadForDirection(
                tip = screenPath.end,
                directionToTarget = geometry.directionToTarget,
                length = arrowLength,
                halfWidth = arrowHalfWidth,
            )
            if (isSelected) {
                drawEdgePath(screenPath, selectedHaloColor, selectedHaloStroke)
                arrow?.let {
                    drawArrowHead(it, selectedHaloColor, selectedHaloStroke)
                }
            }
            drawEdgePath(screenPath, businessColor, normalStroke)
            arrow?.let { drawArrowHead(it, businessColor, normalStroke) }

            if (isSelected) {
                val source = nodeBoundsWorld[geometry.edge.sourceNodeId]
                val target = nodeBoundsWorld[geometry.edge.targetNodeId]
                val control = edgeControlDraft
                    ?.takeIf { it.edgeId == geometry.edge.id }
                    ?.positionWorld
                    ?: geometry.edge.controlPoint?.positionWorld
                    ?: if (source != null && target != null) {
                        CanvasPoint(
                            x = (source.center.x + target.center.x) / 2.0,
                            y = (source.center.y + target.center.y) / 2.0,
                        )
                    } else null
                control?.let(state.canvasTransform::worldToScreen)?.let { controlScreen ->
                    drawLine(
                        color = auxiliaryColor,
                        start = screenPath.start.toOffset(),
                        end = controlScreen.toOffset(),
                        strokeWidth = 1.dp.toPx(),
                    )
                    drawLine(
                        color = auxiliaryColor,
                        start = controlScreen.toOffset(),
                        end = screenPath.end.toOffset(),
                        strokeWidth = 1.dp.toPx(),
                    )
                }
            }
        }

        connectionDrag?.let { drag ->
            val source = nodeBoundsWorld[drag.sourceNodeId]
            val target = drag.candidateTargetId?.let(nodeBoundsWorld::get)
            val previewSegment = when {
                source == null -> null
                target != null -> straightEdgeBetween(source, target)?.segment
                else -> boundaryPointToward(source, drag.currentWorld)?.let { start ->
                    LineSegment(start = start, end = drag.currentWorld)
                }
            }
            previewSegment?.takeIf { it.isFinite && it.length > 0.0 }?.let { segment ->
                val screenSegment = segment.toScreen(state.canvasTransform)
                drawLine(
                    color = previewColor,
                    start = screenSegment.start.toOffset(),
                    end = screenSegment.end.toOffset(),
                    strokeWidth = 2.dp.toPx(),
                )
            }

            drag.previewNodeRectWorld?.let { rect ->
                val topLeft = state.canvasTransform.worldToScreen(
                    CanvasPoint(x = rect.left, y = rect.top),
                )
                val bottomRight = state.canvasTransform.worldToScreen(
                    CanvasPoint(x = rect.right, y = rect.bottom),
                )
                val width = (bottomRight.x - topLeft.x).toFloat()
                val height = (bottomRight.y - topLeft.y).toFloat()
                if (width.isFinite() && height.isFinite() && width > 0f && height > 0f) {
                    drawRect(
                        color = outlineColor,
                        topLeft = topLeft.toOffset(),
                        size = Size(width = width, height = height),
                        style = Stroke(width = 2.dp.toPx()),
                    )
                }
            }
        }
    }
}

@Composable
internal fun PlotEdgeControlPoint(
    edgeId: PlotEdgeId,
    positionWorld: CanvasPoint,
    transform: CanvasTransform,
    onDragStart: (CanvasPoint) -> Unit,
    onDrag: (CanvasPoint) -> Unit,
    onDragEnd: (CanvasPoint) -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val centerScreen = transform.worldToScreen(positionWorld)
    val hitSizePx = with(density) { EdgeControlTouchSize.toPx() }
    val topLeftScreen = CanvasPoint(
        x = centerScreen.x - hitSizePx / 2.0,
        y = centerScreen.y - hitSizePx / 2.0,
    )
    val latestTopLeftScreen by rememberUpdatedState(topLeftScreen)

    Box(
        modifier = modifier
            .offset {
                IntOffset(
                    x = topLeftScreen.x.roundToInt(),
                    y = topLeftScreen.y.roundToInt(),
                )
            }
            .size(EdgeControlTouchSize)
            .semantics {
                contentDescription = "\u5173\u7cfb\u7ebf\u63a7\u5236\u70b9"
            }
            .pointerInput(edgeId) {
                detectEdgeControlGestures(
                    initialTopLeftScreen = { latestTopLeftScreen },
                    onDragStart = onDragStart,
                    onDrag = onDrag,
                    onDragEnd = onDragEnd,
                    onCancel = onCancel,
                )
            }
            .testTag(EditorTestTags.edgeControl(edgeId.sessionValue)),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(EdgeControlVisualSize)
                .background(
                    color = MaterialTheme.colorScheme.secondary,
                    shape = CircleShape,
                ),
        )
    }
}

@Composable
internal fun PlotDirectionControl(
    nodeId: PlotNodeId,
    direction: PlotDirection,
    nodeBoundsWorld: WorldRect,
    transform: CanvasTransform,
    onClick: () -> Unit,
    onDragStart: (CanvasPoint) -> Unit,
    onDrag: (CanvasPoint) -> Unit,
    onDragEnd: (CanvasPoint) -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val hitSizePx = with(density) { DirectionControlTouchSize.toPx() }
    val outwardGapPx = with(density) { DirectionControlOutwardGap.toPx() }.toDouble()
    val minCenterDistancePx = with(density) { DirectionControlMinCenterDistance.toPx() }.toDouble()
    val centerScreen = transform.worldToScreen(nodeBoundsWorld.center)
    val halfWidthScreen = nodeBoundsWorld.width * transform.scale / 2.0
    val halfHeightScreen = nodeBoundsWorld.height * transform.scale / 2.0
    val controlCenter = when (direction) {
        PlotDirection.Up -> CanvasPoint(
            x = centerScreen.x,
            y = centerScreen.y - max(halfHeightScreen + outwardGapPx, minCenterDistancePx),
        )

        PlotDirection.Right -> CanvasPoint(
            x = centerScreen.x + max(halfWidthScreen + outwardGapPx, minCenterDistancePx),
            y = centerScreen.y,
        )

        PlotDirection.Down -> CanvasPoint(
            x = centerScreen.x,
            y = centerScreen.y + max(halfHeightScreen + outwardGapPx, minCenterDistancePx),
        )

        PlotDirection.Left -> CanvasPoint(
            x = centerScreen.x - max(halfWidthScreen + outwardGapPx, minCenterDistancePx),
            y = centerScreen.y,
        )
    }
    val topLeftScreen = CanvasPoint(
        x = controlCenter.x - hitSizePx / 2.0,
        y = controlCenter.y - hitSizePx / 2.0,
    )

    Box(
        modifier = modifier
            .offset {
                IntOffset(
                    x = topLeftScreen.x.roundToInt(),
                    y = topLeftScreen.y.roundToInt(),
                )
            }
            .size(DirectionControlTouchSize)
            .semantics {
                contentDescription = "${direction.accessibilityName()}创建后续剧情"
            }
            .pointerInput(nodeId, direction, topLeftScreen) {
                detectDirectionControlGestures(
                    controlTopLeftScreen = topLeftScreen,
                    onClick = onClick,
                    onDragStart = onDragStart,
                    onDrag = onDrag,
                    onDragEnd = onDragEnd,
                    onCancel = onCancel,
                )
            }
            .testTag(EditorTestTags.directionControl(nodeId.sessionValue, direction)),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(DirectionControlVisualSize)
                .background(
                    color = MaterialTheme.colorScheme.primaryContainer,
                    shape = CircleShape,
                ),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = "+",
                color = MaterialTheme.colorScheme.onPrimaryContainer,
                fontSize = 20.sp,
            )
        }
    }
}

private suspend fun PointerInputScope.detectEdgeControlGestures(
    initialTopLeftScreen: () -> CanvasPoint,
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
                if (event.changes.count { it.pressed } > 1 ||
                    event.changes.any { it.isConsumed }
                ) {
                    canceled = true
                    if (dragIsActive) {
                        dragIsActive = false
                        onCancel()
                    }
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
                    if (!canceled && dragIsActive) onDragEnd(currentScreen)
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

private suspend fun PointerInputScope.detectDirectionControlGestures(
    controlTopLeftScreen: CanvasPoint,
    onClick: () -> Unit,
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
            var currentScreen = controlTopLeftScreen + down.position.toCanvasPoint()
            var canceled = false

            while (true) {
                val event = awaitPointerEvent(pass = PointerEventPass.Initial)
                if (event.changes.count { it.pressed } > 1 ||
                    event.changes.any { it.isConsumed }
                ) {
                    canceled = true
                    if (dragIsActive) {
                        dragIsActive = false
                        onCancel()
                    }
                }
                val change = event.changes.firstOrNull { it.id == down.id }
                if (change == null) {
                    if (!canceled) onCancel()
                    dragIsActive = false
                    break
                }
                currentScreen = controlTopLeftScreen + change.position.toCanvasPoint()

                if (!change.pressed) {
                    change.consume()
                    when {
                        canceled -> Unit
                        dragIsActive -> onDragEnd(currentScreen)
                        else -> onClick()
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

private fun DrawScope.drawEdgePath(
    path: EdgePathGeometry,
    color: Color,
    strokeWidth: Float,
) {
    when (path) {
        is EdgePathGeometry.Straight -> drawLine(
            color = color,
            start = path.segment.start.toOffset(),
            end = path.segment.end.toOffset(),
            strokeWidth = strokeWidth,
        )
        is EdgePathGeometry.Quadratic -> drawPath(
            path = Path().apply {
                moveTo(path.curve.start.x.toFloat(), path.curve.start.y.toFloat())
                quadraticTo(
                    path.curve.control.x.toFloat(),
                    path.curve.control.y.toFloat(),
                    path.curve.end.x.toFloat(),
                    path.curve.end.y.toFloat(),
                )
            },
            color = color,
            style = Stroke(width = strokeWidth),
        )
    }
}

private fun DrawScope.drawArrowHead(
    arrow: com.pulenge.plotcanvas.editor.ArrowHead,
    color: Color,
    strokeWidth: Float,
) {
    drawLine(color, arrow.tip.toOffset(), arrow.left.toOffset(), strokeWidth)
    drawLine(color, arrow.tip.toOffset(), arrow.right.toOffset(), strokeWidth)
}

private fun EdgePathGeometry.toScreen(transform: CanvasTransform): EdgePathGeometry = when (this) {
    is EdgePathGeometry.Straight -> EdgePathGeometry.Straight(segment.toScreen(transform))
    is EdgePathGeometry.Quadratic -> EdgePathGeometry.Quadratic(
        curve = com.pulenge.plotcanvas.editor.QuadraticBezier(
            start = transform.worldToScreen(curve.start),
            control = transform.worldToScreen(curve.control),
            end = transform.worldToScreen(curve.end),
        ),
    )
}

private fun LineSegment.toScreen(transform: CanvasTransform): LineSegment = LineSegment(
    start = transform.worldToScreen(start),
    end = transform.worldToScreen(end),
)

private fun Offset.toCanvasPoint(): CanvasPoint = CanvasPoint(x = x.toDouble(), y = y.toDouble())

private fun CanvasPoint.toOffset(): Offset = Offset(x = x.toFloat(), y = y.toFloat())

internal fun PlotEdgeColor.toUiColor(defaultGray: Color): Color = when (this) {
    PlotEdgeColor.DefaultGray -> defaultGray
    PlotEdgeColor.Red -> Color(0xFFC62828)
    PlotEdgeColor.Orange -> Color(0xFFEF6C00)
    PlotEdgeColor.Green -> Color(0xFF2E7D32)
    PlotEdgeColor.Blue -> Color(0xFF1565C0)
    PlotEdgeColor.Purple -> Color(0xFF7B1FA2)
}

private fun PlotDirection.accessibilityName(): String = when (this) {
    PlotDirection.Up -> "向上"
    PlotDirection.Right -> "向右"
    PlotDirection.Down -> "向下"
    PlotDirection.Left -> "向左"
}

private val EdgeControlTouchSize = 48.dp
private val EdgeControlVisualSize = 22.dp
private val DirectionControlTouchSize = 48.dp
private val DirectionControlVisualSize = 28.dp
private val DirectionControlOutwardGap = 12.dp
private val DirectionControlMinCenterDistance = 56.dp
