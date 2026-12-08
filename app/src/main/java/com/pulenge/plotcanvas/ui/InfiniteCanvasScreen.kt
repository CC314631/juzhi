package com.pulenge.plotcanvas.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculateCentroidSize
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.zIndex
import com.pulenge.plotcanvas.canvas.CanvasPoint
import com.pulenge.plotcanvas.canvas.CanvasTransform
import com.pulenge.plotcanvas.editor.CommandManager
import com.pulenge.plotcanvas.editor.EdgeControlPoint
import com.pulenge.plotcanvas.editor.EditorState
import com.pulenge.plotcanvas.editor.GraphEditRejection
import com.pulenge.plotcanvas.editor.GraphEditResult
import com.pulenge.plotcanvas.editor.MeasuredNodeHeight
import com.pulenge.plotcanvas.editor.NodeVisibilityCandidate
import com.pulenge.plotcanvas.editor.PlotDirection
import com.pulenge.plotcanvas.editor.PlotEdgeColor
import com.pulenge.plotcanvas.editor.PlotEdgeId
import com.pulenge.plotcanvas.editor.PlotNodeId
import com.pulenge.plotcanvas.editor.ScreenRect
import com.pulenge.plotcanvas.editor.UnmeasuredNodeBoundsPolicy
import com.pulenge.plotcanvas.editor.WorldRect
import com.pulenge.plotcanvas.editor.closestEdgeAtPoint
import com.pulenge.plotcanvas.editor.closestProgressOnEdgePath
import com.pulenge.plotcanvas.editor.controlPointSnapsToStraight
import com.pulenge.plotcanvas.editor.linearPointCandidates
import com.pulenge.plotcanvas.editor.linearVisibleCandidates
import com.pulenge.plotcanvas.editor.nodeMeasurementCacheKey
import com.pulenge.plotcanvas.editor.nodeWorldRect
import com.pulenge.plotcanvas.editor.nodeWidthPolicy
import com.pulenge.plotcanvas.editor.prepareCoarseEdgeVisibilityCandidates
import com.pulenge.plotcanvas.editor.queryCoarseEdgeVisibilityCandidates
import com.pulenge.plotcanvas.editor.visibilityQueryWorldAabb
import com.pulenge.plotcanvas.editor.worldHitTolerance
import com.pulenge.plotcanvas.project.CanvasAppearance
import com.pulenge.plotcanvas.project.CanvasPaperPreset
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt
import kotlinx.coroutines.channels.Channel

@Composable
fun InfiniteCanvasScreen(modifier: Modifier = Modifier) {
    val editorSession = remember { EditorSessionState(EditorState()) }
    InfiniteCanvasContent(editorSession = editorSession, canvasAppearance = CanvasAppearance(), modifier = modifier)
}

internal class EditorSessionState(initialState: EditorState) {
    internal val commandManager = mutableStateOf(CommandManager.start(initialState))
    internal val nodeTextDraft = mutableStateOf<NodeTextDraft?>(null)

    val editorState: MutableState<EditorState> = object : MutableState<EditorState> {
        override var value: EditorState
            get() = commandManager.value.editorState
            set(value) {
                nodeTextDraft.value = null
                commandManager.value = CommandManager.start(value)
            }

        override operator fun component1(): EditorState = value

        override operator fun component2(): (EditorState) -> Unit = { value = it }
    }

    internal fun publish(manager: CommandManager) {
        commandManager.value = manager
    }

    internal fun withNodeTextDraft(manager: CommandManager = commandManager.value): CommandManager {
        val draft = nodeTextDraft.value ?: return manager
        return manager.updateTextTransaction(draft.nodeId, draft.value)
    }

    internal fun finishNodeTextTransaction(clearSelection: Boolean = false): CommandManager {
        val manager = withNodeTextDraft().finishTextTransaction(clearSelection)
        nodeTextDraft.value = null
        publish(manager)
        return manager
    }

}

@Composable
internal fun InfiniteCanvasContent(
    editorSession: EditorSessionState,
    canvasAppearance: CanvasAppearance = CanvasAppearance(),
    onCanvasAppearanceChanged: (CanvasAppearance) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val commandManager = editorSession.commandManager
    val state = commandManager.value.editorState
    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val nodeMeasurements = remember { mutableStateMapOf<PlotNodeId, MeasuredNodeHeight>() }
    val nodeMeasurementBatch = remember { NodeMeasurementBatch() }
    val measurementSignals = remember { Channel<Unit>(Channel.CONFLATED) }
    val nodeTextLayoutCache = remember { NodeTextLayoutCache() }
    val nodeLayoutBoundsCache = remember { NodeLayoutBoundsCache() }
    val nodeVisibilityBoundsCache = remember { NodeLayoutBoundsCache() }
    val edgeGeometryCache = remember { EdgeGeometryCache() }
    val edgeVisibilityCandidateCache = remember { EdgeVisibilityCandidateCache() }
    var nodeMeasurementVersion by remember { mutableStateOf(0L) }
    var canvasSemanticZoom by remember {
        mutableStateOf(initialCanvasSemanticZoom(state.canvasTransform.scale))
    }
    var canvasSize by remember { mutableStateOf(IntSize.Zero) }
    var connectionDrag by remember { mutableStateOf<ConnectionDragState?>(null) }
    var edgeControlDraft by remember { mutableStateOf<EdgeControlDraft?>(null) }
    var noteAnchorDraft by remember { mutableStateOf<EdgeNoteAnchorDraft?>(null) }
    var nodeMoveDraft by remember { mutableStateOf<NodeMoveDraft?>(null) }
    var nodeResizeDraft by remember { mutableStateOf<NodeResizeDraft?>(null) }
    var nodeTextDraft by editorSession.nodeTextDraft
    var pendingDelete by remember { mutableStateOf<DeleteTarget?>(null) }
    var pendingInsertEdgeId by remember { mutableStateOf<PlotEdgeId?>(null) }
    var relationshipEditor by remember { mutableStateOf<EdgeContentDraft?>(null) }
    var noteEditor by remember { mutableStateOf<EdgeContentDraft?>(null) }
    var insertFailureMessage by remember { mutableStateOf<String?>(null) }
    var colorPaletteEdgeId by remember { mutableStateOf<PlotEdgeId?>(null) }
    var fixedCreateBounds by remember { mutableStateOf<Rect?>(null) }
    var fixedDeleteBounds by remember { mutableStateOf<Rect?>(null) }

    val safeDrawingInsets = WindowInsets.safeDrawing
    val imeInsets = WindowInsets.ime
    val safeLeft = safeDrawingInsets.getLeft(density, layoutDirection)
    val safeTop = safeDrawingInsets.getTop(density)
    val safeRight = safeDrawingInsets.getRight(density, layoutDirection)
    val safeBottom = safeDrawingInsets.getBottom(density)
    val imeBottom = imeInsets.getBottom(density)
    val effectiveViewport = ScreenRect(
        left = safeLeft.toDouble(),
        top = safeTop.toDouble(),
        right = (canvasSize.width - safeRight).toDouble(),
        bottom = (canvasSize.height - max(safeBottom, imeBottom)).toDouble(),
    )
    val emptyNodeHeightWorld = with(density) { PlotNodeMinHeight.toPx().toDouble() }
    val previewNodeHeightWorld = with(density) { PlotNodePreviewHeight.toPx().toDouble() }
    val overviewNodeHeightWorld = with(density) { PlotNodeOverviewHeight.toPx().toDouble() }
    val nodeLayoutRevision = (
        density.density.toRawBits().toLong().shl(32) xor
            (density.fontScale.toRawBits().toLong() and 0xffff_ffffL)
        ).let { if (it == Long.MIN_VALUE) 0L else kotlin.math.abs(it) }
    val unmeasuredNodePolicy = UnmeasuredNodeBoundsPolicy(
        minimumHeightWorld = emptyNodeHeightWorld,
        lineHeightUpperBoundWorld = with(density) {
            32.dp.toPx().toDouble() * max(1f, density.fontScale)
        },
        verticalDecorationUpperBoundWorld = with(density) { 48.dp.toPx().toDouble() },
    )
    val canvasOverscanPx = with(density) { CanvasVisibilityOverscan.toPx().toDouble() }
    val placementGapWorld = with(density) { DirectionalPlacementGap.toPx().toDouble() }
    val placementSlotSpacingWorld = with(density) {
        DirectionalPlacementSlotSpacing.toPx().toDouble()
    }
    val placementClearanceWorld = with(density) {
        DirectionalPlacementClearance.toPx().toDouble()
    }
    val edgeHitTolerancePx = with(density) { EdgeHitTolerance.toPx().toDouble() }
    val edgeControlSnapThresholdPx = with(density) {
        EdgeControlSnapThreshold.toPx().toDouble()
    }
    val noteProjectionFlatnessPx = with(density) { NoteProjectionFlatness.toPx().toDouble() }
    val canvasColor = canvasAppearance.paperColor()
    val gridColor = CanvasGridColor
    val axisColor = CanvasAxisColor
    val isNarrowCanvas = canvasSize.width < with(density) { NarrowCanvasWidth.toPx().roundToInt() }


    LaunchedEffect(state.canvasTransform.scale) {
        canvasSemanticZoom = resolveCanvasSemanticZoom(
            scale = state.canvasTransform.scale,
            current = canvasSemanticZoom,
        )
    }
    fun publish(manager: CommandManager) {
        editorSession.publish(manager)
    }

    fun withNodeTextDraft(manager: CommandManager): CommandManager {
        return editorSession.withNodeTextDraft(manager)
    }

    fun finishNodeText(clearSelection: Boolean = false): CommandManager {
        return editorSession.finishNodeTextTransaction(clearSelection)
    }

    fun clearFocusAndKeyboard() {
        focusManager.clearFocus()
        keyboardController?.hide()
    }

    fun selectNode(nodeId: PlotNodeId) {
        var manager = commandManager.value
        if (manager.editorState.editingNodeId != nodeId) {
            manager = withNodeTextDraft(manager).finishTextTransaction()
            nodeTextDraft = null
        }
        publish(manager.replaceTransient(manager.editorState.selectNode(nodeId)))
    }

    fun selectEdge(edgeId: PlotEdgeId) {
        val manager = withNodeTextDraft(commandManager.value).finishTextTransaction()
        nodeTextDraft = null
        publish(manager.replaceTransient(manager.editorState.selectEdge(edgeId)))
        clearFocusAndKeyboard()
    }

    fun clearSelectionAndEditing() {
        val manager = withNodeTextDraft(commandManager.value)
            .finishTextTransaction(clearSelection = true)
        nodeTextDraft = null
        publish(manager.replaceTransient(manager.editorState.clearSelectionAndEditing()))
        clearFocusAndKeyboard()
    }

    fun commitState(nextState: EditorState) {
        publish(commandManager.value.commit(nextState))
    }

    fun startPointerTransaction() {
        publish(commandManager.value.beginPointerTransaction())
    }

    fun commitPointerTransaction() {
        publish(commandManager.value.commitPointerTransaction())
    }

    fun cancelPointerTransaction() {
        publish(commandManager.value.cancelPointerTransaction())
    }

    var previousImeBottom by remember { mutableStateOf(imeBottom) }
    LaunchedEffect(imeBottom) {
        val keyboardWasVisible = previousImeBottom > 0
        previousImeBottom = imeBottom
        if (
            keyboardWasVisible &&
            imeBottom == 0 &&
            commandManager.value.editorState.editingNodeId != null
        ) {
            finishNodeText()
        }
    }

    fun displayedNodesFor(currentState: EditorState) = currentState.nodes.map { node ->
        var displayed = node
        nodeMoveDraft?.takeIf { it.nodeId == node.id }?.let { draft ->
            displayed = displayed.copy(topLeftWorld = draft.topLeftWorld)
        }
        nodeResizeDraft?.takeIf { it.nodeId == node.id }?.let { draft ->
            displayed = displayed.copy(widthWorld = draft.widthWorld)
        }
        nodeTextDraft?.takeIf { it.nodeId == node.id }?.let { draft ->
            displayed = displayed.copy(text = draft.value)
        }
        displayed
    }

    fun nodeBoundsFor(currentState: EditorState): Map<PlotNodeId, WorldRect> {
        val displayed = displayedNodesFor(currentState)
        val fullBounds = nodeLayoutBoundsCache.resolve(
            nodes = displayed,
            measuredHeights = nodeMeasurements,
            policy = unmeasuredNodePolicy,
            layoutRevision = nodeLayoutRevision,
            preferLastMeasuredHeight = true,
        )
        return semanticNodeBounds(
            nodes = displayed,
            fullBoundsWorld = fullBounds,
            canvasZoom = resolveCanvasSemanticZoom(
                currentState.canvasTransform.scale,
                canvasSemanticZoom,
            ),
            selectedNodeId = currentState.selectedNodeId,
            editingNodeId = currentState.editingNodeId,
            previewHeightWorld = previewNodeHeightWorld,
            overviewHeightWorld = overviewNodeHeightWorld,
        )
    }

    fun edgeAtScreen(screenPosition: CanvasPoint): PlotEdgeId? {
        val currentState = commandManager.value.editorState
        val tolerance = worldHitTolerance(
            screenTolerancePx = edgeHitTolerancePx,
            scale = currentState.canvasTransform.scale,
        ) ?: return null
        val pointWorld = currentState.canvasTransform.screenToWorld(screenPosition)
        val geometries = edgeGeometryCache.resolve(
            edges = currentState.edges,
            nodeBoundsWorld = nodeBoundsFor(currentState),
        )
        val coarseIds = linearPointCandidates(
            pointWorld = pointWorld,
            toleranceWorld = tolerance,
            nodes = emptyList(),
            edges = edgeVisibilityCandidateCache.resolve(geometries),
        )?.edgeIds?.toHashSet() ?: return null
        return closestEdgeAtPoint(
            pointWorld = pointWorld,
            candidates = edgeHitCandidates(geometries.filter { it.edge.id in coarseIds }),
            toleranceWorld = tolerance,
        )
    }

    fun openRelationshipEditor(edgeId: PlotEdgeId) {
        val edge = commandManager.value.editorState.edges.firstOrNull { it.id == edgeId } ?: return
        selectEdge(edgeId)
        relationshipEditor = EdgeContentDraft(edgeId, edge.relationshipText)
    }

    fun openNoteEditor(edgeId: PlotEdgeId) {
        val edge = commandManager.value.editorState.edges.firstOrNull { it.id == edgeId } ?: return
        selectEdge(edgeId)
        noteEditor = EdgeContentDraft(edgeId, edge.detailNote)
    }

    fun noteDraftAt(edgeId: PlotEdgeId, screenPosition: CanvasPoint): EdgeNoteAnchorDraft? {
        if (!screenPosition.isFinite) return null
        val currentState = commandManager.value.editorState
        val edge = currentState.edges.firstOrNull { it.id == edgeId } ?: return null
        if (edge.detailNote.isEmpty()) return null
        val geometry = edgeGeometryCache.resolve(
            edges = currentState.edges,
            nodeBoundsWorld = nodeBoundsFor(currentState),
        ).firstOrNull { it.edge.id == edgeId } ?: return null
        val flatnessWorld = worldHitTolerance(
            screenTolerancePx = noteProjectionFlatnessPx,
            scale = currentState.canvasTransform.scale,
        ) ?: return null
        val projection = closestProgressOnEdgePath(
            pointWorld = currentState.canvasTransform.screenToWorld(screenPosition),
            path = geometry.path,
            flatnessWorld = flatnessWorld,
        ) ?: return null
        return EdgeNoteAnchorDraft(edgeId = edgeId, progress = projection.progress)
    }

    fun prepareCanvasGesture() {
        connectionDrag = null
        edgeControlDraft = null
        noteAnchorDraft = null
        nodeMoveDraft = null
        nodeResizeDraft = null
        colorPaletteEdgeId = null
        publish(commandManager.value.cancelPointerTransaction())
        val wasEditing = commandManager.value.editorState.editingNodeId != null
        if (wasEditing) {
            finishNodeText(clearSelection = true)
            clearFocusAndKeyboard()
        }
    }

    fun applyCanvasGestureSample(centroid: Offset, pan: Offset, zoom: Float) {
        prepareCanvasGesture()
        // Compose's centroid is the pointer centroid before this sample; pan moves
        // it to the current centroid. CanvasTransform applies that pan exactly once.
        val manager = commandManager.value
        publish(manager.replaceTransient(manager.editorState.applyCanvasGesture(
            screenFocus = CanvasPoint(centroid.x.toDouble(), centroid.y.toDouble()),
            pan = CanvasPoint(pan.x.toDouble(), pan.y.toDouble()),
            zoomFactor = zoom.toDouble(),
        )))
    }

    fun isValidConnectionRelease(screenPosition: CanvasPoint): Boolean {
        if (!effectiveViewport.contains(screenPosition)) return false
        val offset = Offset(screenPosition.x.toFloat(), screenPosition.y.toFloat())
        return fixedCreateBounds?.contains(offset) != true &&
            fixedDeleteBounds?.contains(offset) != true
    }

    fun connectionDragAt(
        sourceNodeId: PlotNodeId,
        direction: PlotDirection,
        screenPosition: CanvasPoint,
    ): ConnectionDragState? {
        if (!screenPosition.isFinite) return null
        val currentState = commandManager.value.editorState
        if (currentState.nodes.none { it.id == sourceNodeId }) return null
        val bounds = nodeBoundsFor(currentState)
        val currentWorld = currentState.canvasTransform.screenToWorld(screenPosition)
        val hoveredNodeId = currentState.nodes.asReversed().firstOrNull { node ->
            bounds[node.id]?.contains(currentWorld) == true
        }?.id
        val candidateTargetId = currentState.nodes.asReversed().firstOrNull { node ->
            node.id != sourceNodeId &&
                bounds[node.id]?.contains(currentWorld) == true &&
                currentState.connectionRejection(sourceNodeId, node.id) == null
        }?.id
        val widthPolicy = nodeWidthPolicy(effectiveViewport.width)
        val previewNodeRect = if (
            hoveredNodeId == null && widthPolicy != null && isValidConnectionRelease(screenPosition)
        ) {
            WorldRect(
                left = currentWorld.x - widthPolicy.defaultWidthWorld / 2.0,
                top = currentWorld.y - emptyNodeHeightWorld / 2.0,
                right = currentWorld.x + widthPolicy.defaultWidthWorld / 2.0,
                bottom = currentWorld.y + emptyNodeHeightWorld / 2.0,
            ).takeIf { it.isValid }
        } else {
            null
        }
        return ConnectionDragState(
            sourceNodeId = sourceNodeId,
            direction = direction,
            currentWorld = currentWorld,
            hoveredNodeId = hoveredNodeId,
            candidateTargetId = candidateTargetId,
            previewNodeRectWorld = previewNodeRect,
        )
    }

    fun applyGraphEdit(operation: (EditorState) -> GraphEditResult): GraphEditResult {
        var manager = withNodeTextDraft(commandManager.value).finishTextTransaction()
        nodeTextDraft = null
        val result = operation(manager.editorState)
        val applied = result as? GraphEditResult.Applied
        if (applied == null) {
            publish(manager)
            return result
        }
        manager = manager.commit(applied.state)
        applied.state.editingNodeId?.let { createdNodeId ->
            manager = manager.beginTextTransaction(createdNodeId)
        }
        publish(manager)
        return result
    }

    fun commitConnectionDrag(drag: ConnectionDragState) {
        when {
            drag.candidateTargetId != null -> {
                val result = applyGraphEdit { currentState ->
                    currentState.connectNodes(
                        sourceNodeId = drag.sourceNodeId,
                        targetNodeId = drag.candidateTargetId,
                        nodeBounds = nodeBoundsFor(currentState),
                    )
                }
                if (result is GraphEditResult.Applied) {
                    clearFocusAndKeyboard()
                }
            }

            drag.hoveredNodeId == null && drag.previewNodeRectWorld != null -> {
                val widthPolicy = nodeWidthPolicy(effectiveViewport.width) ?: return
                applyGraphEdit { currentState ->
                    currentState.createSuccessorAtWorldCenter(
                        sourceNodeId = drag.sourceNodeId,
                        centerWorld = drag.currentWorld,
                        widthWorld = widthPolicy.defaultWidthWorld,
                        heightWorld = emptyNodeHeightWorld,
                    )
                }
            }
        }
    }

    val displayedNodes = remember(
        state.nodes,
        nodeMoveDraft,
        nodeResizeDraft,
        nodeTextDraft,
    ) { displayedNodesFor(state) }
    val currentDisplayedNodes by rememberUpdatedState(displayedNodes)
    val currentLayoutRevision by rememberUpdatedState(nodeLayoutRevision)
    LaunchedEffect(measurementSignals) {
        for (signal in measurementSignals) {
            withFrameNanos { }
            Snapshot.withMutableSnapshot {
                if (nodeMeasurementBatch.flushInto(nodeMeasurements, currentDisplayedNodes, currentLayoutRevision)) {
                    nodeMeasurementVersion += 1L
                }
            }
        }
    }
    DisposableEffect(measurementSignals) {
        onDispose {
            measurementSignals.close()
            nodeMeasurementBatch.clear()
        }
    }
    val fullNodeBoundsWorld = remember(
        displayedNodes,
        nodeMeasurementVersion,
        nodeLayoutRevision,
    ) {
        nodeLayoutBoundsCache.resolve(
            nodes = displayedNodes,
            measuredHeights = nodeMeasurements,
            policy = unmeasuredNodePolicy,
            layoutRevision = nodeLayoutRevision,
            preferLastMeasuredHeight = true,
        )
    }
    val visibilityNodeBoundsWorld = remember(
        displayedNodes,
        nodeMeasurementVersion,
        nodeLayoutRevision,
    ) {
        nodeVisibilityBoundsCache.resolve(
            nodes = displayedNodes,
            measuredHeights = nodeMeasurements,
            policy = unmeasuredNodePolicy,
            layoutRevision = nodeLayoutRevision,
        )
    }
    val nodeBoundsWorld = remember(
        displayedNodes,
        fullNodeBoundsWorld,
        canvasSemanticZoom,
        state.selectedNodeId,
        state.editingNodeId,
    ) {
        semanticNodeBounds(
            nodes = displayedNodes,
            fullBoundsWorld = fullNodeBoundsWorld,
            canvasZoom = canvasSemanticZoom,
            selectedNodeId = state.selectedNodeId,
            editingNodeId = state.editingNodeId,
            previewHeightWorld = previewNodeHeightWorld,
            overviewHeightWorld = overviewNodeHeightWorld,
        )
    }
    val viewportWorld = worldViewport(effectiveViewport, state.canvasTransform)
    val coarseEdgeCandidates = remember(state.edges, nodeBoundsWorld, edgeControlDraft) {
        prepareCoarseEdgeVisibilityCandidates(
            edges = state.edges,
            nodeBoundsWorld = nodeBoundsWorld,
            controlDraftEdgeId = edgeControlDraft?.edgeId,
            controlDraftWorld = edgeControlDraft?.positionWorld,
        )
    }
    val coarseEdgeIds = remember(
        coarseEdgeCandidates,
        viewportWorld,
        canvasOverscanPx,
        state.canvasTransform.scale,
        state.selectedEdgeId,
        edgeControlDraft?.edgeId,
        noteAnchorDraft?.edgeId,
    ) {
        val query = viewportWorld?.let {
            visibilityQueryWorldAabb(it, canvasOverscanPx, state.canvasTransform.scale)
        }
        queryCoarseEdgeVisibilityCandidates(coarseEdgeCandidates, query)?.toMutableSet()?.apply {
            state.selectedEdgeId?.let(::add)
            edgeControlDraft?.edgeId?.let(::add)
            noteAnchorDraft?.edgeId?.let(::add)
        }
    }
    val baseEdgeGeometries = remember(state.edges, nodeBoundsWorld, coarseEdgeIds) {
        edgeGeometryCache.resolve(state.edges, nodeBoundsWorld, candidateEdgeIds = coarseEdgeIds)
    }
    val displayedEdgeGeometries = remember(
        baseEdgeGeometries,
        nodeBoundsWorld,
        edgeControlDraft,
    ) {
        edgeGeometriesWithDraft(baseEdgeGeometries, nodeBoundsWorld, edgeControlDraft)
    }
    val nodeVisibilityCandidates = remember(displayedNodes, visibilityNodeBoundsWorld) {
        displayedNodes.map { NodeVisibilityCandidate(it.id, visibilityNodeBoundsWorld[it.id]) }
    }
    val edgeVisibilityCandidates = remember(displayedEdgeGeometries) {
        edgeVisibilityCandidateCache.resolve(displayedEdgeGeometries)
    }
    val visibleCandidates = remember(
        viewportWorld,
        canvasOverscanPx,
        state.canvasTransform.scale,
        nodeVisibilityCandidates,
        edgeVisibilityCandidates,
    ) {
        viewportWorld?.let { viewport ->
            linearVisibleCandidates(
                viewportWorld = viewport,
                screenOverscanPx = canvasOverscanPx,
                scale = state.canvasTransform.scale,
                nodes = nodeVisibilityCandidates,
                edges = edgeVisibilityCandidates,
            )
        }
    }
    val visibleNodeIds = remember(
        visibleCandidates,
        effectiveViewport.isValid,
        displayedNodes,
        state.selectedNodeId,
        state.editingNodeId,
        connectionDrag?.sourceNodeId,
        connectionDrag?.candidateTargetId,
    ) {
        val candidates = when {
            visibleCandidates != null -> visibleCandidates.nodeIds.toHashSet()
            effectiveViewport.isValid -> displayedNodes.mapTo(HashSet()) { it.id }
            else -> HashSet()
        }
        candidates.apply {
            state.selectedNodeId?.let(::add)
            state.editingNodeId?.let(::add)
            connectionDrag?.sourceNodeId?.let(::add)
            connectionDrag?.candidateTargetId?.let(::add)
        }
    }
    val visibleEdgeIds = remember(
        visibleCandidates,
        effectiveViewport.isValid,
        displayedEdgeGeometries,
        state.selectedEdgeId,
        edgeControlDraft?.edgeId,
        noteAnchorDraft?.edgeId,
    ) {
        val candidates = when {
            visibleCandidates != null -> visibleCandidates.edgeIds.toHashSet()
            effectiveViewport.isValid -> displayedEdgeGeometries.mapTo(HashSet()) { it.edge.id }
            else -> HashSet()
        }
        candidates.apply {
            state.selectedEdgeId?.let(::add)
            edgeControlDraft?.edgeId?.let(::add)
            noteAnchorDraft?.edgeId?.let(::add)
        }
    }
    val visibleNodes = remember(displayedNodes, visibleNodeIds) {
        displayedNodes.filter { it.id in visibleNodeIds }
    }
    val visibleEdgeGeometries = remember(displayedEdgeGeometries, visibleEdgeIds) {
        displayedEdgeGeometries.filter { it.edge.id in visibleEdgeIds }
    }

    LaunchedEffect(state.editingNodeId, state.nodes) {
        val editingId = state.editingNodeId
        if (editingId == null) {
            nodeTextDraft = null
        } else if (nodeTextDraft?.nodeId != editingId) {
            state.nodes.firstOrNull { it.id == editingId }?.let { node ->
                nodeTextDraft = NodeTextDraft(node.id, node.text)
            }
        }
    }

    LaunchedEffect(state.nodes) {
        val liveIds = state.nodes.mapTo(mutableSetOf()) { it.id }
        nodeMeasurements.keys.toList().filterNot { it in liveIds }.forEach { id ->
            nodeMeasurements.remove(id)
            nodeMeasurementVersion += 1L
        }
        if (connectionDrag?.sourceNodeId?.let { it !in liveIds } == true) {
            connectionDrag = null
        }
    }

    LaunchedEffect(state.selectedEdgeId, state.edges) {
        val selectedEdgeId = state.selectedEdgeId
        if (edgeControlDraft?.edgeId != selectedEdgeId) {
            edgeControlDraft = null
        }
        if (noteAnchorDraft?.edgeId != selectedEdgeId) noteAnchorDraft = null
        if (colorPaletteEdgeId != selectedEdgeId) {
            colorPaletteEdgeId = null
        }
    }

    LaunchedEffect(state.edges) {
        val liveEdgeIds = state.edges.mapTo(mutableSetOf()) { it.id }
        if (relationshipEditor?.edgeId !in liveEdgeIds) relationshipEditor = null
        if (noteEditor?.edgeId !in liveEdgeIds) noteEditor = null
        if (pendingInsertEdgeId !in liveEdgeIds) pendingInsertEdgeId = null
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .onSizeChanged { canvasSize = it }
            .pointerInput(Unit) {
                detectMultiTouchCanvasGestures(
                    onTakeover = {
                        cancelPointerTransaction()
                        prepareCanvasGesture()
                    },
                    onGesture = ::applyCanvasGestureSample,
                )
            },
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            drawRect(canvasColor)
            if (canvasAppearance.showGrid || canvasAppearance.showAxes) {
                drawReferenceGrid(
                    transform = state.canvasTransform,
                    gridColor = gridColor.takeIf { canvasAppearance.showGrid } ?: Color.Transparent,
                    axisColor = axisColor.takeIf { canvasAppearance.showAxes } ?: Color.Transparent,
                )
            }
        }

        PlotGraphLayer(
            state = state,
            nodeBoundsWorld = nodeBoundsWorld,
            connectionDrag = connectionDrag,
            edgeControlDraft = edgeControlDraft,
            edgeGeometries = visibleEdgeGeometries,
            modifier = Modifier.fillMaxSize(),
        )

        Box(
            modifier = Modifier
                .fillMaxSize()
                .testTag(EditorTestTags.CanvasInput)
                .pointerInput(Unit) {
                    detectTapGestures(
                        onTap = { screenPosition ->
                            val edgeId = edgeAtScreen(
                                CanvasPoint(
                                    x = screenPosition.x.toDouble(),
                                    y = screenPosition.y.toDouble(),
                                ),
                            )
                            if (edgeId != null) {
                                selectEdge(edgeId)
                            } else {
                                clearSelectionAndEditing()
                            }
                        },
                        onDoubleTap = { screenPosition ->
                            val edgeId = edgeAtScreen(
                                CanvasPoint(
                                    x = screenPosition.x.toDouble(),
                                    y = screenPosition.y.toDouble(),
                                ),
                            )
                            if (edgeId != null) {
                                selectEdge(edgeId)
                            } else if (effectiveViewport.isValid) {
                                var manager = finishNodeText(clearSelection = true)
                                clearFocusAndKeyboard()
                                val created = manager.editorState
                                    .clearSelectionAndEditing()
                                    .createNodeAtScreen(
                                        screenTopLeft = CanvasPoint(
                                            x = screenPosition.x.toDouble(),
                                            y = screenPosition.y.toDouble(),
                                        ),
                                        effectiveViewportWidthPx = effectiveViewport.width,
                                    )
                                manager = manager.commit(created)
                                created.editingNodeId?.let { manager = manager.beginTextTransaction(it) }
                                publish(manager)
                            }
                        },
                    )
                }
                .pointerInput(Unit) {
                    detectTransformGestures(panZoomLock = true) { centroid, pan, zoom, _ ->
                        applyCanvasGestureSample(centroid, pan, zoom)
                    }
                },
        )

        PlotEdgeContentLayer(
            state = state,
            nodeBoundsWorld = nodeBoundsWorld,
            noteAnchorDraft = null,
            geometries = visibleEdgeGeometries,
            viewportScreen = effectiveViewport,
            showRelationshipLabels = canvasSemanticZoom == CanvasSemanticZoom.Readable,
            showNoteMarkers = false,
            onRelationshipClick = { edgeId ->
                selectEdge(edgeId)
            },
            modifier = Modifier
                .fillMaxSize()
                .zIndex(EDGE_LABEL_LAYER_Z_INDEX),
        )

        PlotEdgeContentLayer(
            state = state,
            nodeBoundsWorld = nodeBoundsWorld,
            noteAnchorDraft = noteAnchorDraft,
            geometries = visibleEdgeGeometries,
            showRelationshipLabels = false,
            viewportScreen = effectiveViewport,
            showNoteMarkers = canvasSemanticZoom == CanvasSemanticZoom.Readable,
            onRelationshipClick = { edgeId ->
                selectEdge(edgeId)
            },
            onNoteClick = ::openNoteEditor,
            onNoteDragStart = { edgeId, screenPosition ->
                selectEdge(edgeId)
                val manager = commandManager.value.beginPointerTransaction()
                publish(manager)
                noteAnchorDraft = noteDraftAt(edgeId, screenPosition)
            },
            onNoteDrag = { edgeId, screenPosition ->
                noteAnchorDraft = noteDraftAt(edgeId, screenPosition)
            },
            onNoteDragEnd = { edgeId, screenPosition ->
                val draft = noteDraftAt(edgeId, screenPosition)
                noteAnchorDraft = null
                if (draft != null) {
                    val manager = commandManager.value
                    publish(manager.updatePointerTransaction(manager.editorState.updateEdgeNoteAnchor(
                        edgeId = edgeId,
                        progress = draft.progress,
                    )))
                }
                commitPointerTransaction()
            },
            onNoteDragCancel = {
                noteAnchorDraft = null
                cancelPointerTransaction()
            },
            modifier = Modifier
                .fillMaxSize()
                .zIndex(EDGE_NOTE_LAYER_Z_INDEX),
        )

        val selectedEdge = state.edges.firstOrNull { it.id == state.selectedEdgeId }
        if (selectedEdge != null) {
            val sourceBounds = nodeBoundsWorld[selectedEdge.sourceNodeId]
            val targetBounds = nodeBoundsWorld[selectedEdge.targetNodeId]
            if (sourceBounds != null && targetBounds != null) {
                val controlPositionWorld = edgeControlDraft
                    ?.takeIf { it.edgeId == selectedEdge.id }
                    ?.positionWorld
                    ?: selectedEdge.controlPoint?.positionWorld
                    ?: CanvasPoint(
                        x = (sourceBounds.center.x + targetBounds.center.x) / 2.0,
                        y = (sourceBounds.center.y + targetBounds.center.y) / 2.0,
                    )

                fun updateEdgeControlDraft(screenPosition: CanvasPoint) {
                    if (!screenPosition.isFinite) return
                    val currentState = commandManager.value.editorState
                    if (currentState.selectedEdgeId != selectedEdge.id) return
                    val positionWorld = currentState.canvasTransform.screenToWorld(screenPosition)
                    if (positionWorld.isFinite) {
                        edgeControlDraft = EdgeControlDraft(
                            edgeId = selectedEdge.id,
                            positionWorld = positionWorld,
                        )
                    }
                }

                PlotEdgeControlPoint(
                    edgeId = selectedEdge.id,
                    positionWorld = controlPositionWorld,
                    transform = state.canvasTransform,
                    onDragStart = ::updateEdgeControlDraft,
                    onDrag = ::updateEdgeControlDraft,
                    onDragEnd = { screenPosition ->
                        val currentState = commandManager.value.editorState
                        val currentBounds = nodeBoundsFor(currentState)
                        val currentSource = currentBounds[selectedEdge.sourceNodeId]
                        val currentTarget = currentBounds[selectedEdge.targetNodeId]
                        val positionWorld = currentState.canvasTransform
                            .screenToWorld(screenPosition)
                        edgeControlDraft = null
                        if (
                            positionWorld.isFinite &&
                            currentState.selectedEdgeId == selectedEdge.id
                        ) {
                            val controlPoint = if (
                                currentSource != null && currentTarget != null &&
                                controlPointSnapsToStraight(
                                    controlPointWorld = positionWorld,
                                    sourceCenterWorld = currentSource.center,
                                    targetCenterWorld = currentTarget.center,
                                    screenThresholdPx = edgeControlSnapThresholdPx,
                                    scale = currentState.canvasTransform.scale,
                                )
                            ) null else EdgeControlPoint(positionWorld)
                            commitState(currentState.updateEdgeControlPoint(
                                selectedEdge.id,
                                controlPoint,
                            ))
                        }
                    },
                    onCancel = { edgeControlDraft = null },
                    modifier = Modifier.zIndex(EDGE_CONTROL_Z_INDEX),
                )
            }
        }

        visibleNodes.forEach { node ->
            key(node.id) {
                val isSelected = state.selectedNodeId == node.id
                val isEditing = state.editingNodeId == node.id
                PlotNodeItem(
                    node = node,
                    transform = state.canvasTransform,
                    isSelected = isSelected,
                    isSelectedAtPress = { commandManager.value.editorState.selectedNodeId == node.id },
                    isEditing = isEditing,
                    isConnectionTarget = connectionDrag?.candidateTargetId == node.id,
                    semanticZoom = canvasSemanticZoom,
                    textLayoutCache = nodeTextLayoutCache,
                    onCanvasPan = { screenDelta ->
                        applyCanvasGestureSample(
                            centroid = Offset.Zero,
                            pan = Offset(screenDelta.x.toFloat(), screenDelta.y.toFloat()),
                            zoom = 1f,
                        )
                    },
                    onSelect = {
                        val changedOwner = commandManager.value.editorState.editingNodeId != node.id
                        selectNode(node.id)
                        if (changedOwner) clearFocusAndKeyboard()
                    },
                    onBeginEditing = {
                        var manager = commandManager.value
                        if (manager.editorState.editingNodeId != node.id) {
                            finishNodeText()
                            clearFocusAndKeyboard()
                            manager = commandManager.value
                        }
                        manager = manager.beginTextTransaction(node.id)
                        manager.editorState.nodes.firstOrNull { it.id == node.id }?.let {
                            nodeTextDraft = NodeTextDraft(it.id, it.text)
                        }
                        publish(manager)
                    },
                    onTextChange = { text ->
                        if (commandManager.value.editorState.editingNodeId == node.id) {
                            nodeTextDraft = NodeTextDraft(node.id, text)
                        }
                    },
                    onMoveStart = {
                        // A drag can begin on a different node while another node still owns the
                        // inline text field. Commit that local Compose draft before selecting the
                        // drag target, otherwise selectNode() removes its editing owner and the
                        // draft can no longer be applied to the formal graph state.
                        finishNodeText()
                        clearFocusAndKeyboard()
                        var manager = commandManager.value.beginPointerTransaction()
                        manager = manager.replaceTransient(manager.editorState.selectNode(node.id))
                        nodeMoveDraft = NodeMoveDraft(node.id, node.topLeftWorld)
                        publish(manager)
                    },
                    onMoveWorld = { worldDelta ->
                        nodeMoveDraft?.takeIf { it.nodeId == node.id }?.let { draft ->
                            val moved = draft.topLeftWorld + worldDelta
                            if (moved.isFinite) nodeMoveDraft = draft.copy(topLeftWorld = moved)
                        }
                    },
                    onMoveEnd = {
                        val draft = nodeMoveDraft?.takeIf { it.nodeId == node.id }
                        nodeMoveDraft = null
                        var manager = commandManager.value
                        val original = manager.editorState.nodes.firstOrNull { it.id == node.id }
                        if (draft != null && original != null) {
                            val delta = CanvasPoint(
                                draft.topLeftWorld.x - original.topLeftWorld.x,
                                draft.topLeftWorld.y - original.topLeftWorld.y,
                            )
                            manager = manager.updatePointerTransaction(
                                manager.editorState.moveNodeByWorldDelta(node.id, delta),
                            )
                        }
                        publish(manager.commitPointerTransaction())
                    },
                    onMoveCancel = {
                        nodeMoveDraft = null
                        cancelPointerTransaction()
                    },
                    onMeasuredHeightWorld = { measuredHeight ->
                        val key = nodeMeasurementCacheKey(node, nodeLayoutRevision)
                        if (key != null) {
                            val measurement = MeasuredNodeHeight(key, measuredHeight)
                            if (nodeMeasurements[node.id] != measurement) {
                                nodeMeasurementBatch.record(measurement)
                                measurementSignals.trySend(Unit)
                            }
                        }
                    },
                    onEditingFocusLost = {
                        if (commandManager.value.editorState.editingNodeId == node.id) {
                            finishNodeText()
                        }
                    },
                    modifier = Modifier.zIndex(
                        if (isSelected) SELECTED_NODE_Z_INDEX else NODE_Z_INDEX,
                    ),
                )
            }
        }

        val selectedNode = displayedNodes.firstOrNull { it.id == state.selectedNodeId }
        val selectedNodeHeight = selectedNode?.let { node ->
            val expectedKey = nodeMeasurementCacheKey(node, nodeLayoutRevision)
            val measurement = nodeMeasurements[node.id]
            measurement?.takeIf { it.key == expectedKey }?.heightWorld
                ?: measurement?.heightWorld
        }
        if (selectedNode != null && selectedNodeHeight != null) {
            val widthPolicy = nodeWidthPolicy(effectiveViewport.width)
            if (widthPolicy != null) {
                PlotNodeWidthHandle(
                    nodeId = selectedNode.id,
                    nodeTopLeftWorld = selectedNode.topLeftWorld,
                    nodeWidthWorld = selectedNode.widthWorld,
                    nodeHeightWorld = selectedNodeHeight,
                    transform = state.canvasTransform,
                    onResizeStart = { pointerScreenX ->
                        val manager = commandManager.value.beginPointerTransaction()
                        nodeResizeDraft = NodeResizeDraft(
                            nodeId = selectedNode.id,
                            initialWidthWorld = selectedNode.widthWorld,
                            pointerStartScreenX = pointerScreenX,
                            widthWorld = selectedNode.widthWorld,
                        )
                        publish(manager)
                    },
                    onResizeScreen = { pointerScreenX ->
                        nodeResizeDraft?.takeIf { it.nodeId == selectedNode.id }?.let { draft ->
                            val scale = commandManager.value.editorState.canvasTransform.scale
                            val requested = draft.initialWidthWorld +
                                (pointerScreenX - draft.pointerStartScreenX) / scale
                            if (requested.isFinite()) {
                                nodeResizeDraft = draft.copy(
                                    widthWorld = requested.coerceIn(
                                        widthPolicy.minWidthWorld,
                                        widthPolicy.maxWidthWorld,
                                    ),
                                )
                            }
                        }
                    },
                    onResizeEnd = {
                        val draft = nodeResizeDraft?.takeIf { it.nodeId == selectedNode.id }
                        nodeResizeDraft = null
                        var manager = commandManager.value
                        val original = manager.editorState.nodes.firstOrNull {
                            it.id == selectedNode.id
                        }
                        if (draft != null && original != null) {
                            val deltaScreen = (draft.widthWorld - original.widthWorld) *
                                manager.editorState.canvasTransform.scale
                            manager = manager.updatePointerTransaction(
                                manager.editorState.resizeNodeByScreenDelta(
                                    nodeId = selectedNode.id,
                                    screenDeltaX = deltaScreen,
                                    minWidthWorld = widthPolicy.minWidthWorld,
                                    maxWidthWorld = widthPolicy.maxWidthWorld,
                                ),
                            )
                        }
                        publish(manager.commitPointerTransaction())
                    },
                    onResizeCancel = {
                        nodeResizeDraft = null
                        cancelPointerTransaction()
                    },
                    modifier = Modifier.zIndex(WIDTH_HANDLE_Z_INDEX),
                )
            }

            val selectedBounds = nodeBoundsWorld[selectedNode.id]
            if (selectedBounds != null) {
                PlotDirection.entries.forEach { direction ->
                    PlotDirectionControl(
                        nodeId = selectedNode.id,
                        direction = direction,
                        nodeBoundsWorld = selectedBounds,
                        transform = state.canvasTransform,
                        onClick = {
                            if (commandManager.value.editorState.selectedNodeId == selectedNode.id) {
                                val widthPolicy = nodeWidthPolicy(effectiveViewport.width)
                                if (widthPolicy != null) {
                                    applyGraphEdit { currentState ->
                                        currentState.createDirectionalSuccessor(
                                            sourceNodeId = selectedNode.id,
                                            direction = direction,
                                            nodeBounds = nodeBoundsFor(currentState),
                                            newNodeWidthWorld = widthPolicy.defaultWidthWorld,
                                            newNodeHeightWorld = emptyNodeHeightWorld,
                                            gapWorld = placementGapWorld,
                                            slotSpacingWorld = placementSlotSpacingWorld,
                                            clearanceWorld = placementClearanceWorld,
                                        )
                                    }
                                }
                            }
                        },
                        onDragStart = { screenPosition ->
                            connectionDrag = connectionDragAt(
                                sourceNodeId = selectedNode.id,
                                direction = direction,
                                screenPosition = screenPosition,
                            )
                        },
                        onDrag = { screenPosition ->
                            connectionDrag = connectionDragAt(
                                sourceNodeId = selectedNode.id,
                                direction = direction,
                                screenPosition = screenPosition,
                            )
                        },
                        onDragEnd = { screenPosition ->
                            val completedDrag = connectionDragAt(
                                sourceNodeId = selectedNode.id,
                                direction = direction,
                                screenPosition = screenPosition,
                            )
                            connectionDrag = null
                            if (completedDrag != null) commitConnectionDrag(completedDrag)
                        },
                        onCancel = { connectionDrag = null },
                        modifier = Modifier.zIndex(DIRECTION_CONTROL_Z_INDEX),
                    )
                }
            }
        }

        val modalHistoryBlocked = pendingDelete != null || pendingInsertEdgeId != null ||
            relationshipEditor != null || noteEditor != null || insertFailureMessage != null
        val pendingNodeTextChange = nodeTextDraft?.let { draft ->
            state.nodes.firstOrNull { it.id == draft.nodeId }?.text != draft.value
        } == true
        CanvasAppearanceControls(
            undoEnabled = !modalHistoryBlocked &&
                (commandManager.value.canUndo || pendingNodeTextChange),
            redoEnabled = !modalHistoryBlocked && commandManager.value.canRedo,
            onUndo = {
                connectionDrag = null
                edgeControlDraft = null
                noteAnchorDraft = null
                nodeMoveDraft = null
                nodeResizeDraft = null
                colorPaletteEdgeId = null
                val manager = withNodeTextDraft(commandManager.value)
                nodeTextDraft = null
                publish(manager.undo())
                clearFocusAndKeyboard()
            },
            onRedo = {
                connectionDrag = null
                edgeControlDraft = null
                noteAnchorDraft = null
                nodeMoveDraft = null
                nodeResizeDraft = null
                colorPaletteEdgeId = null
                publish(commandManager.value.redo())
                clearFocusAndKeyboard()
            },
            canvasAppearance = canvasAppearance,
            onCanvasAppearanceChanged = { appearance ->
                finishNodeText()
                clearFocusAndKeyboard()
                onCanvasAppearanceChanged(appearance)
            },
            modifier = Modifier
                .align(Alignment.TopStart)
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(FixedHistoryControlsMargin)
                .zIndex(FIXED_UI_Z_INDEX),
        )

        val deleteTarget = state.selectedNodeId?.let(DeleteTarget::Node)
            ?: selectedEdge?.id?.let(DeleteTarget::Edge)
        LaunchedEffect(deleteTarget) {
            if (deleteTarget == null) fixedDeleteBounds = null
        }
        when (deleteTarget) {
            is DeleteTarget.Node -> {
                FloatingActionButton(
                    onClick = {
                        finishNodeText()
                        clearFocusAndKeyboard()
                        pendingDelete = deleteTarget
                    },
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .windowInsetsPadding(WindowInsets.safeDrawing)
                        .padding(top = if (isNarrowCanvas) HistoryControlsOccupiedHeight else 0.dp)
                        .padding(FixedDeleteButtonMargin)
                        .onGloballyPositioned { fixedDeleteBounds = it.boundsInRoot() }
                        .testTag(EditorTestTags.DeleteButton)
                        .zIndex(FIXED_UI_Z_INDEX),
                ) {
                    Text(text = "删除", fontSize = 15.sp)
                }
            }

            is DeleteTarget.Edge -> selectedEdge?.let { edge ->
                EdgeContextBar(
                    edgeColor = edge.color,
                    paletteExpanded = colorPaletteEdgeId == edge.id,
                    onEditRelationship = { openRelationshipEditor(edge.id) },
                    onEditNote = { openNoteEditor(edge.id) },
                    onInsert = { pendingInsertEdgeId = edge.id },
                    onTogglePalette = {
                        colorPaletteEdgeId = if (colorPaletteEdgeId == edge.id) null else edge.id
                    },
                    onDismissPalette = { colorPaletteEdgeId = null },
                    onSelectColor = { color ->
                        val currentState = commandManager.value.editorState
                        if (currentState.selectedEdgeId == edge.id) {
                            commitState(currentState.updateEdgeColor(edge.id, color))
                        }
                        colorPaletteEdgeId = null
                    },
                    onDelete = { pendingDelete = deleteTarget },
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .windowInsetsPadding(WindowInsets.safeDrawing)
                        .padding(
                            start = FixedEdgeContextMargin,
                            top = HistoryControlsOccupiedHeight,
                            end = FixedEdgeContextMargin,
                        )
                        .onGloballyPositioned { fixedDeleteBounds = it.boundsInRoot() }
                        .zIndex(FIXED_UI_Z_INDEX),
                )
            }

            null -> Unit
        }

        FloatingActionButton(
            onClick = {
                if (effectiveViewport.isValid) {
                    var manager = finishNodeText(clearSelection = true)
                    clearFocusAndKeyboard()
                    val created = manager.editorState
                        .createNodeAtViewportCenter(
                            viewport = effectiveViewport,
                            emptyNodeHeightWorld = emptyNodeHeightWorld,
                        )
                    manager = manager.commit(created)
                    created.editingNodeId?.let { manager = manager.beginTextTransaction(it) }
                    publish(manager)
                }
            },
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .imePadding()
                .padding(FixedCreateButtonMargin)
                .onGloballyPositioned { fixedCreateBounds = it.boundsInRoot() }
                .testTag(EditorTestTags.CreateButton)
                .zIndex(FIXED_UI_Z_INDEX),
        ) {
            Text(text = "＋", fontSize = 28.sp)
        }

        pendingDelete?.let { target ->
            AlertDialog(
                onDismissRequest = { pendingDelete = null },
                modifier = Modifier
                    .testTag(EditorTestTags.DeleteDialog)
                    .zIndex(DIALOG_Z_INDEX),
                title = {
                    Text(text = if (target is DeleteTarget.Node) "删除剧情节点？" else "删除关系？")
                },
                text = {
                    Text(
                        text = if (target is DeleteTarget.Node) {
                            "该节点及其全部关联关系将一并删除。"
                        } else {
                            "这条关系将被删除。"
                        },
                    )
                },
                confirmButton = {
                    TextButton(
                        onClick = {
                            val result = applyGraphEdit { currentState ->
                                when (target) {
                                    is DeleteTarget.Node -> currentState.confirmDeleteNode(target.id)
                                    is DeleteTarget.Edge -> currentState.confirmDeleteEdge(target.id)
                                }
                            }
                            pendingDelete = null
                            connectionDrag = null
                            if (result is GraphEditResult.Applied) clearFocusAndKeyboard()
                        },
                        modifier = Modifier.testTag(EditorTestTags.ConfirmDeleteButton),
                    ) {
                        Text("删除")
                    }
                },
                dismissButton = {
                    TextButton(
                        onClick = { pendingDelete = null },
                        modifier = Modifier.testTag(EditorTestTags.CancelDeleteButton),
                    ) {
                        Text("取消")
                    }
                },
            )
        }

        relationshipEditor?.let { draft ->
            EdgeContentEditorDialog(
                title = "关系文字",
                value = draft.value,
                singleLine = true,
                dialogTag = EditorTestTags.EdgeTextDialog,
                fieldTag = EditorTestTags.EdgeTextField,
                saveTag = EditorTestTags.EdgeTextSave,
                cancelTag = EditorTestTags.EdgeTextCancel,
                onValueChange = { relationshipEditor = draft.copy(value = it) },
                onSave = {
                    val currentState = commandManager.value.editorState
                    if (currentState.edges.any { it.id == draft.edgeId }) {
                        commitState(currentState.updateEdgeRelationshipText(
                            draft.edgeId,
                            draft.value,
                        ))
                    }
                    relationshipEditor = null
                    clearFocusAndKeyboard()
                },
                onCancel = {
                    relationshipEditor = null
                    clearFocusAndKeyboard()
                },
            )
        }

        noteEditor?.let { draft ->
            EdgeContentEditorDialog(
                title = "详细备注",
                value = draft.value,
                singleLine = false,
                dialogTag = EditorTestTags.EdgeNoteDialog,
                fieldTag = EditorTestTags.EdgeNoteField,
                saveTag = EditorTestTags.EdgeNoteSave,
                cancelTag = EditorTestTags.EdgeNoteCancel,
                onValueChange = { noteEditor = draft.copy(value = it) },
                onSave = {
                    val currentState = commandManager.value.editorState
                    if (currentState.edges.any { it.id == draft.edgeId }) {
                        commitState(currentState.updateEdgeDetailNote(
                            draft.edgeId,
                            draft.value,
                        ))
                    }
                    noteEditor = null
                    clearFocusAndKeyboard()
                },
                onCancel = {
                    noteEditor = null
                    clearFocusAndKeyboard()
                },
            )
        }

        pendingInsertEdgeId?.let { edgeId ->
            AlertDialog(
                onDismissRequest = { pendingInsertEdgeId = null },
                modifier = Modifier.testTag(EditorTestTags.EdgeInsertDialog),
                title = { Text("在关系中插入剧情节点？") },
                text = { Text("当前关系将拆分为两段，新节点会立即进入文字编辑。") },
                confirmButton = {
                    TextButton(
                        onClick = {
                            val widthPolicy = nodeWidthPolicy(effectiveViewport.width)
                            val result = applyGraphEdit { currentState ->
                                if (widthPolicy == null) {
                                    GraphEditResult.Rejected(
                                        state = currentState,
                                        reason = GraphEditRejection.InvalidGeometry,
                                    )
                                } else {
                                    currentState.insertNodeIntoEdge(
                                        edgeId = edgeId,
                                        nodeBounds = nodeBoundsFor(currentState),
                                        newNodeWidthWorld = widthPolicy.defaultWidthWorld,
                                        newNodeHeightWorld = emptyNodeHeightWorld,
                                        clearanceWorld = placementClearanceWorld,
                                    )
                                }
                            }
                            pendingInsertEdgeId = null
                            if (result is GraphEditResult.Rejected) {
                                val reason = (result as GraphEditResult.Rejected).reason
                                insertFailureMessage = when (reason) {
                                    GraphEditRejection.SpaceUnavailable ->
                                        "空间不足，请先拉开关系两端或移开附近节点。"
                                    else -> "当前关系无法安全插入节点，请稍后重试。"
                                }
                            }
                        },
                        modifier = Modifier.testTag(EditorTestTags.EdgeInsertConfirm),
                    ) { Text("插入") }
                },
                dismissButton = {
                    TextButton(
                        onClick = { pendingInsertEdgeId = null },
                        modifier = Modifier.testTag(EditorTestTags.EdgeInsertCancel),
                    ) { Text("取消") }
                },
            )
        }

        insertFailureMessage?.let { message ->
            AlertDialog(
                onDismissRequest = { insertFailureMessage = null },
                modifier = Modifier.testTag(EditorTestTags.EdgeInsertFailureDialog),
                title = { Text("无法插入节点") },
                text = { Text(message) },
                confirmButton = {
                    TextButton(
                        onClick = { insertFailureMessage = null },
                        modifier = Modifier.testTag(EditorTestTags.EdgeInsertFailureDismiss),
                    ) { Text("知道了") }
                },
            )
        }
    }
}

@Composable
private fun CanvasAppearanceControls(
    undoEnabled: Boolean,
    redoEnabled: Boolean,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    canvasAppearance: CanvasAppearance,
    onCanvasAppearanceChanged: (CanvasAppearance) -> Unit,
    modifier: Modifier = Modifier,
) {
    var paperMenuExpanded by remember { mutableStateOf(false) }
    Surface(modifier = modifier, shape = RoundedCornerShape(20.dp), tonalElevation = 4.dp) {
        Row {
            CanvasControlButton("撤销", onUndo, undoEnabled, Modifier.testTag(EditorTestTags.UndoButton)) {
                Text(text = "↶", fontSize = 22.sp)
            }
            CanvasControlButton("重做", onRedo, redoEnabled, Modifier.testTag(EditorTestTags.RedoButton)) {
                Text(text = "↷", fontSize = 22.sp)
            }
            Box {
                CanvasControlButton(
                    contentDescription = "纸张",
                    onClick = { paperMenuExpanded = !paperMenuExpanded },
                    modifier = Modifier.testTag(EditorTestTags.CanvasPaperButton),
                ) {
                    Box(
                        modifier = Modifier
                            .size(18.dp)
                            .background(canvasAppearance.paperColor(), RoundedCornerShape(3.dp)),
                    )
                }
                DropdownMenu(
                    expanded = paperMenuExpanded,
                    onDismissRequest = { paperMenuExpanded = false },
                    modifier = Modifier.testTag(EditorTestTags.CanvasPaperMenu),
                ) {
                    CanvasPaperPreset.entries.forEach { preset ->
                        DropdownMenuItem(
                            text = { Text(if (preset == canvasAppearance.paperPreset) "✓ ${preset.displayName()}" else preset.displayName()) },
                            onClick = {
                                onCanvasAppearanceChanged(canvasAppearance.copy(paperPreset = preset))
                                paperMenuExpanded = false
                            },
                            modifier = Modifier.testTag(preset.testTag()),
                        )
                    }
                }
            }
            CanvasControlButton(
                contentDescription = "网格",
                onClick = { onCanvasAppearanceChanged(canvasAppearance.copy(showGrid = !canvasAppearance.showGrid)) },
                modifier = Modifier.testTag(EditorTestTags.CanvasGridButton),
            ) {
                Text(text = "▦", fontSize = 20.sp, color = if (canvasAppearance.showGrid) CanvasGridColor else Color.Unspecified)
            }
            CanvasControlButton(
                contentDescription = "坐标轴",
                onClick = { onCanvasAppearanceChanged(canvasAppearance.copy(showAxes = !canvasAppearance.showAxes)) },
                modifier = Modifier.testTag(EditorTestTags.CanvasAxesButton),
            ) {
                Text(text = "╋", fontSize = 20.sp, color = if (canvasAppearance.showAxes) CanvasAxisColor else Color.Unspecified)
            }
        }
    }
}

@Composable
private fun CanvasControlButton(
    contentDescription: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    IconButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.semantics { this.contentDescription = contentDescription },
    ) { content() }
}

private fun CanvasPaperPreset.displayName(): String = when (this) {
    CanvasPaperPreset.White -> "白纸"
    CanvasPaperPreset.WarmWhite -> "昏黄"
    CanvasPaperPreset.PaleGreen -> "淡绿"
    CanvasPaperPreset.LightGray -> "浅灰"
}

private fun CanvasPaperPreset.testTag(): String = when (this) {
    CanvasPaperPreset.White -> EditorTestTags.CanvasPaperWhite
    CanvasPaperPreset.WarmWhite -> EditorTestTags.CanvasPaperWarmWhite
    CanvasPaperPreset.PaleGreen -> EditorTestTags.CanvasPaperPaleGreen
    CanvasPaperPreset.LightGray -> EditorTestTags.CanvasPaperLightGray
}


@Composable
private fun EdgeContextBar(
    edgeColor: PlotEdgeColor,
    paletteExpanded: Boolean,
    onEditRelationship: () -> Unit,
    onEditNote: () -> Unit,
    onInsert: () -> Unit,
    onTogglePalette: () -> Unit,
    onDismissPalette: () -> Unit,
    onSelectColor: (PlotEdgeColor) -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val defaultGray = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f)
    Surface(
        modifier = modifier
            .widthIn(max = EdgeContextMaxWidth)
            .testTag(EditorTestTags.EdgeContextBar),
        shape = RoundedCornerShape(20.dp),
        tonalElevation = 4.dp,
    ) {
        Row {
            TextButton(
                onClick = onEditRelationship,
                modifier = Modifier.testTag(EditorTestTags.EdgeTextButton),
            ) { Text("文字") }
            TextButton(
                onClick = onEditNote,
                modifier = Modifier.testTag(EditorTestTags.EdgeNoteButton),
            ) { Text("备注") }
            Box {
                TextButton(
                    onClick = onTogglePalette,
                    modifier = Modifier.testTag(EditorTestTags.EdgeColorButton),
                ) {
                    Box(
                        modifier = Modifier
                            .size(18.dp)
                            .background(edgeColor.toUiColor(defaultGray), CircleShape),
                    )
                    Text(text = "\u989c\u8272")
                }
                DropdownMenu(
                    expanded = paletteExpanded,
                    onDismissRequest = onDismissPalette,
                    modifier = Modifier.testTag(EditorTestTags.EdgeColorPalette),
                ) {
                    PlotEdgeColor.entries.forEach { color ->
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = if (color == edgeColor) {
                                        "\u2713 " + color.displayName()
                                    } else {
                                        color.displayName()
                                    },
                                )
                            },
                            leadingIcon = {
                                Box(
                                    modifier = Modifier
                                        .size(22.dp)
                                        .background(color.toUiColor(defaultGray), CircleShape),
                                )
                            },
                            onClick = { onSelectColor(color) },
                            modifier = Modifier.testTag(EditorTestTags.edgeColor(color.name)),
                        )
                    }
                }
            }
            TextButton(
                onClick = onInsert,
                modifier = Modifier.testTag(EditorTestTags.EdgeInsertButton),
            ) { Text("插入") }
            TextButton(
                onClick = onDelete,
                modifier = Modifier.testTag(EditorTestTags.DeleteButton),
            ) {
                Text("\u5220\u9664")
            }
        }
    }
}

@Composable
private fun PlotNodeWidthHandle(
    nodeId: PlotNodeId,
    nodeTopLeftWorld: CanvasPoint,
    nodeWidthWorld: Double,
    nodeHeightWorld: Double,
    transform: CanvasTransform,
    onResizeStart: (Double) -> Unit,
    onResizeScreen: (Double) -> Unit,
    onResizeEnd: () -> Unit,
    onResizeCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val cornerWorld = CanvasPoint(
        x = nodeTopLeftWorld.x + nodeWidthWorld,
        y = nodeTopLeftWorld.y + nodeHeightWorld,
    )
    val cornerScreen = transform.worldToScreen(cornerWorld)
    val hitSizePx = with(density) { WidthHandleTouchSize.toPx() }
    val visualSize = (12.dp * transform.scale.toFloat()).coerceIn(8.dp, 18.dp)
    var handleBoundsInRoot by remember(nodeId) { mutableStateOf(Rect.Zero) }
    val currentOnResizeStart by rememberUpdatedState(onResizeStart)
    val currentOnResizeScreen by rememberUpdatedState(onResizeScreen)
    val currentOnResizeEnd by rememberUpdatedState(onResizeEnd)
    val currentOnResizeCancel by rememberUpdatedState(onResizeCancel)

    fun pointerScreenX(localPosition: Offset): Double =
        handleBoundsInRoot.left.toDouble() + localPosition.x.toDouble()

    Box(
        modifier = modifier
            .offset {
                IntOffset(
                    x = (cornerScreen.x - hitSizePx / 2.0).roundToInt(),
                    y = (cornerScreen.y - hitSizePx / 2.0).roundToInt(),
                )
            }
            .size(WidthHandleTouchSize)
            .onGloballyPositioned { coordinates ->
                handleBoundsInRoot = coordinates.boundsInRoot()
            }
            .pointerInput(nodeId) {
                detectDragGestures(
                    onDragStart = { position ->
                        currentOnResizeStart(pointerScreenX(position))
                    },
                    onDrag = { change, _ ->
                        change.consume()
                        currentOnResizeScreen(pointerScreenX(change.position))
                    },
                    onDragEnd = { currentOnResizeEnd() },
                    onDragCancel = { currentOnResizeCancel() },
                )
            }
            .testTag(EditorTestTags.widthHandle(nodeId.sessionValue)),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(visualSize)
                .background(
                    color = MaterialTheme.colorScheme.primary,
                    shape = RoundedCornerShape(3.dp),
                ),
        )
    }
}

private fun DrawScope.drawReferenceGrid(
    transform: CanvasTransform,
    gridColor: Color,
    axisColor: Color,
) {
    val worldSpacing = adaptiveWorldGridSpacing(transform.scale)
    val screenSpacing = worldSpacing * transform.scale
    val lineWidth = 1.dp.toPx()

    var x = positiveModulo(transform.offset.x, screenSpacing)
    while (x <= size.width.toDouble()) {
        drawLine(
            color = gridColor,
            start = Offset(x = x.toFloat(), y = 0f),
            end = Offset(x = x.toFloat(), y = size.height),
            strokeWidth = lineWidth,
        )
        x += screenSpacing
    }

    var y = positiveModulo(transform.offset.y, screenSpacing)
    while (y <= size.height.toDouble()) {
        drawLine(
            color = gridColor,
            start = Offset(x = 0f, y = y.toFloat()),
            end = Offset(x = size.width, y = y.toFloat()),
            strokeWidth = lineWidth,
        )
        y += screenSpacing
    }

    val origin = transform.worldToScreen(CanvasPoint.Zero)
    if (origin.x in 0.0..size.width.toDouble()) {
        drawLine(
            color = axisColor,
            start = Offset(x = origin.x.toFloat(), y = 0f),
            end = Offset(x = origin.x.toFloat(), y = size.height),
            strokeWidth = 1.5.dp.toPx(),
        )
    }
    if (origin.y in 0.0..size.height.toDouble()) {
        drawLine(
            color = axisColor,
            start = Offset(x = 0f, y = origin.y.toFloat()),
            end = Offset(x = size.width, y = origin.y.toFloat()),
            strokeWidth = 1.5.dp.toPx(),
        )
    }
}

private fun adaptiveWorldGridSpacing(scale: Double): Double {
    var worldSpacing = BASE_GRID_SPACING_WORLD
    var screenSpacing = worldSpacing * scale

    while (screenSpacing < MIN_GRID_SPACING_SCREEN) {
        worldSpacing *= 2.0
        screenSpacing *= 2.0
    }
    while (screenSpacing > MAX_GRID_SPACING_SCREEN) {
        worldSpacing /= 2.0
        screenSpacing /= 2.0
    }

    return worldSpacing
}

private fun positiveModulo(value: Double, modulus: Double): Double =
    ((value % modulus) + modulus) % modulus

private fun CanvasAppearance.paperColor(): Color = Color(paperPreset.argb)
private fun ScreenRect.contains(point: CanvasPoint): Boolean =
    isValid && point.isFinite && point.x in left..right && point.y in top..bottom

/**
 * Observes every descendant hit path from their common ancestor. Single-pointer
 * input is left untouched for the normal node/control/canvas recognizers. Once a
 * second pointer appears, this recognizer owns the rest of that gesture, asks the
 * command manager to roll back any open one-pointer transaction, and forwards only
 * canvas pan/zoom samples using the same touch-slop math as detectTransformGestures.
 */
private suspend fun PointerInputScope.detectMultiTouchCanvasGestures(
    onTakeover: () -> Unit,
    onGesture: (centroid: Offset, pan: Offset, zoom: Float) -> Unit,
) {
    awaitEachGesture {
        awaitFirstDown(
            requireUnconsumed = false,
            pass = PointerEventPass.Initial,
        )
        var ownsGesture = false
        var pastTouchSlop = false
        var cumulativeZoom = 1f
        var cumulativePan = Offset.Zero

        while (true) {
            val event = awaitPointerEvent(pass = PointerEventPass.Initial)
            if (!ownsGesture && event.changes.count { it.pressed } > 1) {
                ownsGesture = true
                onTakeover()
            }

            if (ownsGesture) {
                val zoomChange = event.calculateZoom()
                val panChange = event.calculatePan()
                val sampleIsFinite = zoomChange.isFinite() && zoomChange > 0f &&
                    panChange.x.isFinite() && panChange.y.isFinite()

                if (sampleIsFinite && !pastTouchSlop) {
                    cumulativeZoom *= zoomChange
                    cumulativePan += panChange
                    val centroidSize = event.calculateCentroidSize(useCurrent = false)
                    val zoomMotion = abs(1f - cumulativeZoom) * centroidSize
                    val panMotion = cumulativePan.getDistance()
                    pastTouchSlop = zoomMotion > viewConfiguration.touchSlop ||
                        panMotion > viewConfiguration.touchSlop
                }

                if (sampleIsFinite && pastTouchSlop) {
                    val centroid = event.calculateCentroid(useCurrent = false)
                    if (centroid.x.isFinite() && centroid.y.isFinite()) {
                        onGesture(centroid, panChange, zoomChange)
                    }
                }

                // Initial pass runs ancestor-to-descendant. Consuming here cancels
                // tap/drag recognizers below before they can commit another sample.
                event.changes.forEach { it.consume() }
            }

            if (event.changes.none { it.pressed }) break
        }
    }
}

private sealed interface DeleteTarget {
    data class Node(val id: PlotNodeId) : DeleteTarget

    data class Edge(val id: PlotEdgeId) : DeleteTarget
}

private data class EdgeContentDraft(
    val edgeId: PlotEdgeId,
    val value: String,
)

private data class NodeMoveDraft(
    val nodeId: PlotNodeId,
    val topLeftWorld: CanvasPoint,
)

private data class NodeResizeDraft(
    val nodeId: PlotNodeId,
    val initialWidthWorld: Double,
    val pointerStartScreenX: Double,
    val widthWorld: Double,
)

internal data class NodeTextDraft(
    val nodeId: PlotNodeId,
    val value: String,
)

private fun PlotEdgeColor.displayName(): String = when (this) {
    PlotEdgeColor.DefaultGray -> "灰色"
    PlotEdgeColor.Red -> "红色"
    PlotEdgeColor.Orange -> "橙色"
    PlotEdgeColor.Green -> "绿色"
    PlotEdgeColor.Blue -> "蓝色"
    PlotEdgeColor.Purple -> "紫色"
}

private val FixedCreateButtonMargin = 20.dp
private val FixedHistoryControlsMargin = 12.dp
private val FixedDeleteButtonMargin = 20.dp
private val FixedEdgeContextMargin = 12.dp
private val HistoryControlsOccupiedHeight = 68.dp
private val EdgeContextMaxWidth = 360.dp
private val NarrowCanvasWidth = 344.dp
private val CanvasGridColor = Color(0x335B6470)
private val CanvasAxisColor = Color(0xFF536273)
private val CanvasVisibilityOverscan = 96.dp

private val WidthHandleTouchSize = 48.dp
private val DirectionalPlacementGap = 88.dp
private val DirectionalPlacementSlotSpacing = 112.dp
private val DirectionalPlacementClearance = 16.dp
private val EdgeHitTolerance = 14.dp
private val EdgeControlSnapThreshold = 12.dp
private val NoteProjectionFlatness = 1.dp
private const val EDGE_CONTROL_Z_INDEX = 2_300f
private const val EDGE_LABEL_LAYER_Z_INDEX = 100f
private const val EDGE_NOTE_LAYER_Z_INDEX = 2_350f
private const val NODE_Z_INDEX = 1_000f
private const val SELECTED_NODE_Z_INDEX = 1_100f
private const val WIDTH_HANDLE_Z_INDEX = 2_000f
private const val DIRECTION_CONTROL_Z_INDEX = 2_100f
private const val FIXED_UI_Z_INDEX = 3_000f
private const val DIALOG_Z_INDEX = 4_000f
private const val BASE_GRID_SPACING_WORLD = 64.0
private const val MIN_GRID_SPACING_SCREEN = 40.0
private const val MAX_GRID_SPACING_SCREEN = 96.0
