package com.pulenge.plotcanvas.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.pulenge.plotcanvas.canvas.CanvasPoint
import com.pulenge.plotcanvas.canvas.CanvasTransform
import com.pulenge.plotcanvas.editor.PlotNode

@Composable
internal fun PlotNodeItem(
    node: PlotNode,
    transform: CanvasTransform,
    isSelected: Boolean,
    isEditing: Boolean,
    isConnectionTarget: Boolean,
    semanticZoom: CanvasSemanticZoom = CanvasSemanticZoom.Readable,
    onSelect: () -> Unit,
    onBeginEditing: () -> Unit,
    onTextChange: (String) -> Unit,
    onMoveWorld: (CanvasPoint) -> Unit,
    onMoveStart: () -> Unit = {},
    onMoveEnd: () -> Unit = {},
    onMoveCancel: () -> Unit = {},
    onCanvasPan: (CanvasPoint) -> Unit = {},
    isSelectedAtPress: () -> Boolean = { isSelected },
    onMeasuredHeightWorld: (Double) -> Unit,
    onEditingFocusLost: () -> Unit,
    textLayoutCache: NodeTextLayoutCache? = null,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val haptics = LocalHapticFeedback.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val focusRequester = remember(node.id) { FocusRequester() }
    var hasReceivedEditingFocus by remember(node.id) { mutableStateOf(false) }
    val screenTopLeft = transform.worldToScreen(node.topLeftWorld)
    val nodeWidth = with(density) { node.widthWorld.toFloat().toDp() }
    val effectiveSemanticZoom = nodeSemanticZoom(
        canvasZoom = semanticZoom,
        isSelected = isSelected,
        isEditing = isEditing,
    )
    val borderColor = when {
        isConnectionTarget -> MaterialTheme.colorScheme.tertiary
        isSelected -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.outlineVariant
    }
    val borderWidth = when {
        isConnectionTarget -> 3.dp
        isSelected -> 2.dp
        else -> 1.dp
    }
    val containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
    val textStyle = MaterialTheme.typography.bodyLarge.copy(
        color = MaterialTheme.colorScheme.onSurface,
    )

    LaunchedEffect(isEditing) {
        if (isEditing) {
            focusRequester.requestFocus()
            keyboardController?.show()
        } else {
            hasReceivedEditingFocus = false
        }
    }

    Box(
        modifier = modifier
            .graphicsLayer {
                translationX = screenTopLeft.x.toFloat()
                translationY = screenTopLeft.y.toFloat()
                scaleX = transform.scale.toFloat()
                scaleY = transform.scale.toFloat()
                transformOrigin = TransformOrigin(0f, 0f)
                clip = false
            }
            .width(nodeWidth)
            .then(when (effectiveSemanticZoom) {
                CanvasSemanticZoom.Readable -> Modifier.defaultMinSize(minHeight = PlotNodeMinHeight)
                CanvasSemanticZoom.Preview -> Modifier.height(PlotNodePreviewHeight)
                CanvasSemanticZoom.Overview -> Modifier.height(PlotNodeOverviewHeight)
            })
            .onSizeChanged { size ->
                if (effectiveSemanticZoom == CanvasSemanticZoom.Readable) {
                    onMeasuredHeightWorld(size.height.toDouble())
                }
            }
            .then(
                if (isEditing) {
                    Modifier
                } else {
                    Modifier.nodeGestures(
                        nodeSessionId = node.id.sessionValue,
                        scale = transform.scale,
                        isSelected = isSelectedAtPress,
                        onSelect = onSelect,
                        onBeginEditing = onBeginEditing,
                        onMoveWorld = onMoveWorld,
                        onMoveStart = onMoveStart,
                        onMoveEnd = onMoveEnd,
                        onMoveCancel = onMoveCancel,
                        onCanvasPan = onCanvasPan,
                        onLongPress = { haptics.performHapticFeedback(HapticFeedbackType.LongPress) },
                    )
                },
            )
            .testTag(EditorTestTags.node(node.id.sessionValue))
            .border(
                width = borderWidth,
                color = borderColor,
                shape = PlotNodeShape,
            )
            .background(color = containerColor, shape = PlotNodeShape)
            .padding(PlotNodeContentPadding),
    ) {
        if (isEditing) {
            BasicTextField(
                value = node.text,
                onValueChange = onTextChange,
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(focusRequester)
                    .onFocusChanged { focusState ->
                        if (focusState.isFocused) {
                            hasReceivedEditingFocus = true
                        } else if (hasReceivedEditingFocus) {
                            onEditingFocusLost()
                        }
                    }
                    .testTag(EditorTestTags.textEditor(node.id.sessionValue)),
                textStyle = textStyle,
                singleLine = false,
            )
        } else if (effectiveSemanticZoom == CanvasSemanticZoom.Overview) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag(EditorTestTags.nodeOverview(node.id.sessionValue)),
            )
        } else if (effectiveSemanticZoom == CanvasSemanticZoom.Preview) {
            Text(
                text = nodeTextPreview(node.text).ifEmpty { EmptyNodePlaceholder },
                modifier = Modifier.testTag(EditorTestTags.nodePreview(node.id.sessionValue)),
                color = if (node.text.isEmpty()) {
                    MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.62f)
                } else {
                    MaterialTheme.colorScheme.onSurface
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodyMedium,
            )
        } else if (textLayoutCache != null) {
            CachedNodeText(
                text = node.text.ifEmpty { EmptyNodePlaceholder },
                modifier = if (node.text.isEmpty()) {
                    Modifier.testTag(EditorTestTags.EmptyPlaceholder)
                } else {
                    Modifier
                },
                color = if (node.text.isEmpty()) {
                    MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.62f)
                } else {
                    MaterialTheme.colorScheme.onSurface
                },
                style = MaterialTheme.typography.bodyLarge,
                cache = textLayoutCache,
            )
        } else {
            Text(
                text = node.text.ifEmpty { EmptyNodePlaceholder },
                modifier = if (node.text.isEmpty()) {
                    Modifier.testTag(EditorTestTags.EmptyPlaceholder)
                } else {
                    Modifier
                },
                color = if (node.text.isEmpty()) {
                    MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.62f)
                } else {
                    MaterialTheme.colorScheme.onSurface
                },
                style = MaterialTheme.typography.bodyLarge,
            )
        }
    }
}

@Composable
private fun Modifier.nodeGestures(
    nodeSessionId: Long,
    scale: Double,
    isSelected: () -> Boolean,
    onSelect: () -> Unit,
    onBeginEditing: () -> Unit,
    onMoveWorld: (CanvasPoint) -> Unit,
    onMoveStart: () -> Unit,
    onMoveEnd: () -> Unit,
    onMoveCancel: () -> Unit,
    onCanvasPan: (CanvasPoint) -> Unit,
    onLongPress: () -> Unit,
): Modifier {
    val selected by rememberUpdatedState(isSelected)
    val select by rememberUpdatedState(onSelect)
    val edit by rememberUpdatedState(onBeginEditing)
    val move by rememberUpdatedState(onMoveWorld)
    val start by rememberUpdatedState(onMoveStart)
    val end by rememberUpdatedState(onMoveEnd)
    val cancel by rememberUpdatedState(onMoveCancel)
    val pan by rememberUpdatedState(onCanvasPan)
    val longPress by rememberUpdatedState(onLongPress)
    return this
        .pointerInput(nodeSessionId) {
            detectTapGestures(
                // Select on release, without waiting for the double-tap timeout. The next
                // pointer down can then immediately drag the deliberately selected node.
                onPress = { if (tryAwaitRelease()) select() },
                onDoubleTap = { edit() },
            )
        }
        .pointerInput(nodeSessionId, scale) {
            detectNodeDragGestures(
                scale = scale,
                isSelected = { selected() },
                onDragWorld = { move(it) },
                onGestureStart = { start() },
                onGestureEnd = { end() },
                onGestureCancel = { cancel() },
                onCanvasPan = { pan(it) },
                onLongPress = { longPress() },
            )
        }
}

private suspend fun PointerInputScope.detectNodeDragGestures(
    scale: Double,
    isSelected: () -> Boolean,
    onDragWorld: (CanvasPoint) -> Unit,
    onGestureStart: () -> Unit,
    onGestureEnd: () -> Unit,
    onGestureCancel: () -> Unit,
    onCanvasPan: (CanvasPoint) -> Unit,
    onLongPress: () -> Unit,
) {
    awaitEachGesture {
        val down = awaitFirstDown(
            requireUnconsumed = false,
            pass = PointerEventPass.Initial,
        )
        val intent = NodeDragIntent(isSelected(), viewConfiguration.touchSlop)
        val longPressTimeout = viewConfiguration.longPressTimeoutMillis
        var lastEventTime = down.uptimeMillis
        var accumulatedLocal = Offset.Zero
        var nodeTransactionStarted = false
        var isCanceled = false
        var transactionClosed = false

        try {
            while (true) {
                val event = if (!isCanceled && intent.target == null) {
                    val remaining = longPressTimeout - (lastEventTime - down.uptimeMillis)
                    withTimeoutOrNull(remaining.coerceAtLeast(1L)) {
                        awaitPointerEvent(pass = PointerEventPass.Initial)
                    }
                } else {
                    awaitPointerEvent(pass = PointerEventPass.Initial)
                }
                if (event == null) {
                    if (!isCanceled && intent.onLongPress()) {
                        nodeTransactionStarted = true
                        onGestureStart()
                        onLongPress()
                    }
                    continue
                }
                val hasSecondPointer = event.changes.count { it.pressed } > 1
                val lostSinglePointerOwnership = intent.target == null &&
                    event.changes.any { it.isConsumed }
                if (hasSecondPointer || lostSinglePointerOwnership) {
                    isCanceled = true
                }

                if (isCanceled) {
                    event.changes.forEach { it.consume() }
                    if (event.changes.none { it.pressed }) break
                    continue
                }

                val change = event.changes.firstOrNull { it.id == down.id }
                if (change == null) {
                    isCanceled = true
                    break
                }
                lastEventTime = change.uptimeMillis
                // Event timestamps also cover batched input: the hold may have
                // elapsed before the first movement following a stationary press.
                if (lastEventTime - down.uptimeMillis >= longPressTimeout && intent.onLongPress()) {
                    nodeTransactionStarted = true
                    onGestureStart()
                    onLongPress()
                }
                if (!change.pressed) {
                    if (intent.target != null) change.consume()
                    break
                }
                val localDelta = change.position - change.previousPosition
                if (!localDelta.x.isFinite() || !localDelta.y.isFinite()) {
                    isCanceled = true
                    change.consume()
                    continue
                }

                if (intent.target == null) {
                    accumulatedLocal += localDelta
                    val accumulatedScreenDistance =
                        accumulatedLocal.getDistance() * scale.toFloat()
                    val target = intent.onMovement(accumulatedScreenDistance)
                    if (target != null) {
                        if (target == NodeDragTarget.Node) {
                            nodeTransactionStarted = true
                            onGestureStart()
                        }
                        change.consume()

                        val localDistance = accumulatedLocal.getDistance()
                        val localSlop = viewConfiguration.touchSlop / scale.toFloat()
                        val overSlop = accumulatedLocal *
                            ((localDistance - localSlop) / localDistance)
                        if (target == NodeDragTarget.Node) {
                            onDragWorld(overSlop.toCanvasPoint())
                        } else {
                            onCanvasPan((overSlop * scale.toFloat()).toCanvasPoint())
                        }
                    }
                } else {
                    change.consume()
                    if (intent.target == NodeDragTarget.Node) {
                        onDragWorld(localDelta.toCanvasPoint())
                    } else {
                        onCanvasPan((localDelta * scale.toFloat()).toCanvasPoint())
                    }
                }
            }
            if (nodeTransactionStarted) {
                if (isCanceled) onGestureCancel() else onGestureEnd()
                transactionClosed = true
            }
        } finally {
            if (nodeTransactionStarted && !transactionClosed) onGestureCancel()
        }
    }
}

private fun Offset.toCanvasPoint(): CanvasPoint = CanvasPoint(
    x = x.toDouble(),
    y = y.toDouble(),
)

internal val PlotNodeMinHeight = 72.dp
private val PlotNodeContentPadding = 12.dp
private val PlotNodeShape = androidx.compose.foundation.shape.RoundedCornerShape(12.dp)
private const val EmptyNodePlaceholder = "未填写剧情"
internal val PlotNodePreviewHeight = 72.dp
internal val PlotNodeOverviewHeight = 44.dp
