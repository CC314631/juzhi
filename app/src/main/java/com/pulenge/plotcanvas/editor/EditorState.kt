package com.pulenge.plotcanvas.editor

import com.pulenge.plotcanvas.canvas.CanvasPoint
import com.pulenge.plotcanvas.canvas.CanvasTransform

data class ScreenRect(
    val left: Double,
    val top: Double,
    val right: Double,
    val bottom: Double,
) {
    val isValid: Boolean
        get() = left.isFinite() && top.isFinite() && right.isFinite() &&
            bottom.isFinite() && right > left && bottom > top

    val width: Double
        get() = right - left

    val center: CanvasPoint
        get() = CanvasPoint(
            x = (left + right) / 2.0,
            y = (top + bottom) / 2.0,
        )
}

data class NodeWidthPolicy(
    val defaultWidthWorld: Double,
    val minWidthWorld: Double,
    val maxWidthWorld: Double,
)

fun nodeWidthPolicy(effectiveViewportWidthPx: Double): NodeWidthPolicy? {
    if (!effectiveViewportWidthPx.isFinite() || effectiveViewportWidthPx <= 0.0) {
        return null
    }

    return NodeWidthPolicy(
        defaultWidthWorld = effectiveViewportWidthPx / DEFAULT_NODE_WIDTH_DIVISOR,
        minWidthWorld = effectiveViewportWidthPx / MIN_NODE_WIDTH_DIVISOR,
        maxWidthWorld = effectiveViewportWidthPx,
    )
}

enum class GraphEditRejection {
    SourceNotFound,
    TargetNotFound,
    SelfLoop,
    NodePairAlreadyConnected,
    SpaceUnavailable,
    InvalidGeometry,
    IdExhausted,
    ObjectNotFound,
    StaleSelection,
}

sealed interface GraphEditResult {
    val state: EditorState

    data class Applied(
        override val state: EditorState,
        val createdNodeId: PlotNodeId? = null,
        val createdEdgeId: PlotEdgeId? = null,
    ) : GraphEditResult

    data class Rejected(
        override val state: EditorState,
        val reason: GraphEditRejection,
    ) : GraphEditResult
}

class EditorState private constructor(
    val nodes: List<PlotNode> = emptyList(),
    val edges: List<PlotEdge> = emptyList(),
    val selectedNodeId: PlotNodeId? = null,
    val selectedEdgeId: PlotEdgeId? = null,
    val editingNodeId: PlotNodeId? = null,
    val canvasTransform: CanvasTransform = CanvasTransform(),
    internal val nextNodeIdValue: Long = FIRST_NODE_ID,
    internal val nextEdgeIdValue: Long = FIRST_EDGE_ID,
    private val validatedGraph: ValidatedEditorGraph,
) {
    constructor(
        nodes: List<PlotNode> = emptyList(),
        edges: List<PlotEdge> = emptyList(),
        selectedNodeId: PlotNodeId? = null,
        selectedEdgeId: PlotEdgeId? = null,
        editingNodeId: PlotNodeId? = null,
        canvasTransform: CanvasTransform = CanvasTransform(),
        nextNodeIdValue: Long = FIRST_NODE_ID,
        nextEdgeIdValue: Long = FIRST_EDGE_ID,
    ) : this(
        nodes = nodes,
        edges = edges,
        selectedNodeId = selectedNodeId,
        selectedEdgeId = selectedEdgeId,
        editingNodeId = editingNodeId,
        canvasTransform = canvasTransform,
        nextNodeIdValue = nextNodeIdValue,
        nextEdgeIdValue = nextEdgeIdValue,
        validatedGraph = validateEditorGraph(
            nodes = nodes,
            edges = edges,
            nextNodeIdValue = nextNodeIdValue,
            nextEdgeIdValue = nextEdgeIdValue,
        ),
    )

    init {
        require(selectedNodeId == null || selectedNodeId in validatedGraph.nodeIds) {
            "Selected node must exist."
        }
        require(selectedEdgeId == null || selectedEdgeId in validatedGraph.edgeIds) {
            "Selected edge must exist."
        }
        require(selectedNodeId == null || selectedEdgeId == null) {
            "Node and edge selection must be mutually exclusive."
        }
        require(editingNodeId == null || editingNodeId == selectedNodeId) {
            "The editing node must also be selected."
        }
    }

    /**
     * Value-compatible replacement for the former data-class copy. Reusing the exact graph lists
     * also reuses their completed invariant check, so viewport and selection changes remain O(1).
     * Any structural graph or allocator change still performs the complete validation below.
     */
    fun copy(
        nodes: List<PlotNode> = this.nodes,
        edges: List<PlotEdge> = this.edges,
        selectedNodeId: PlotNodeId? = this.selectedNodeId,
        selectedEdgeId: PlotEdgeId? = this.selectedEdgeId,
        editingNodeId: PlotNodeId? = this.editingNodeId,
        canvasTransform: CanvasTransform = this.canvasTransform,
        nextNodeIdValue: Long = this.nextNodeIdValue,
        nextEdgeIdValue: Long = this.nextEdgeIdValue,
    ): EditorState {
        val graph = if (
            nodes === this.nodes && edges === this.edges &&
            nextNodeIdValue == this.nextNodeIdValue && nextEdgeIdValue == this.nextEdgeIdValue
        ) {
            validatedGraph
        } else {
            validateEditorGraph(nodes, edges, nextNodeIdValue, nextEdgeIdValue)
        }
        return EditorState(
            nodes = nodes,
            edges = edges,
            selectedNodeId = selectedNodeId,
            selectedEdgeId = selectedEdgeId,
            editingNodeId = editingNodeId,
            canvasTransform = canvasTransform,
            nextNodeIdValue = nextNodeIdValue,
            nextEdgeIdValue = nextEdgeIdValue,
            validatedGraph = graph,
        )
    }

    internal fun sharesValidatedGraphWith(other: EditorState): Boolean =
        validatedGraph === other.validatedGraph

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is EditorState) return false
        return nodes == other.nodes && edges == other.edges &&
            selectedNodeId == other.selectedNodeId && selectedEdgeId == other.selectedEdgeId &&
            editingNodeId == other.editingNodeId && canvasTransform == other.canvasTransform &&
            nextNodeIdValue == other.nextNodeIdValue && nextEdgeIdValue == other.nextEdgeIdValue
    }

    override fun hashCode(): Int {
        var result = nodes.hashCode()
        result = 31 * result + edges.hashCode()
        result = 31 * result + (selectedNodeId?.hashCode() ?: 0)
        result = 31 * result + (selectedEdgeId?.hashCode() ?: 0)
        result = 31 * result + (editingNodeId?.hashCode() ?: 0)
        result = 31 * result + canvasTransform.hashCode()
        result = 31 * result + nextNodeIdValue.hashCode()
        result = 31 * result + nextEdgeIdValue.hashCode()
        return result
    }

    override fun toString(): String =
        "EditorState(nodes=$nodes, edges=$edges, selectedNodeId=$selectedNodeId, " +
            "selectedEdgeId=$selectedEdgeId, editingNodeId=$editingNodeId, " +
            "canvasTransform=$canvasTransform, nextNodeIdValue=$nextNodeIdValue, " +
            "nextEdgeIdValue=$nextEdgeIdValue)"

    fun createNodeAtScreen(
        screenTopLeft: CanvasPoint,
        effectiveViewportWidthPx: Double,
    ): EditorState {
        if (!screenTopLeft.isFinite) return this
        val widthPolicy = nodeWidthPolicy(effectiveViewportWidthPx) ?: return this
        return createNode(
            topLeftWorld = canvasTransform.screenToWorld(screenTopLeft),
            widthWorld = widthPolicy.defaultWidthWorld,
        )
    }

    fun createNodeAtViewportCenter(
        viewport: ScreenRect,
        emptyNodeHeightWorld: Double,
    ): EditorState {
        if (!viewport.isValid || !emptyNodeHeightWorld.isFinite() || emptyNodeHeightWorld <= 0.0) {
            return this
        }
        val widthPolicy = nodeWidthPolicy(viewport.width) ?: return this
        val centerWorld = canvasTransform.screenToWorld(viewport.center)
        val topLeftWorld = CanvasPoint(
            x = centerWorld.x - widthPolicy.defaultWidthWorld / 2.0,
            y = centerWorld.y - emptyNodeHeightWorld / 2.0,
        )
        return createNode(
            topLeftWorld = topLeftWorld,
            widthWorld = widthPolicy.defaultWidthWorld,
        )
    }

    fun selectNode(nodeId: PlotNodeId): EditorState {
        if (nodes.none { it.id == nodeId }) return this
        return copy(
            selectedNodeId = nodeId,
            selectedEdgeId = null,
            editingNodeId = editingNodeId.takeIf { it == nodeId },
        )
    }

    fun beginEditing(nodeId: PlotNodeId): EditorState {
        if (nodes.none { it.id == nodeId }) return this
        return copy(
            selectedNodeId = nodeId,
            selectedEdgeId = null,
            editingNodeId = nodeId,
        )
    }

    fun finishEditing(clearSelection: Boolean = false): EditorState = copy(
        selectedNodeId = if (clearSelection) null else selectedNodeId,
        selectedEdgeId = if (clearSelection) null else selectedEdgeId,
        editingNodeId = null,
    )

    fun clearSelectionAndEditing(): EditorState = copy(
        selectedNodeId = null,
        selectedEdgeId = null,
        editingNodeId = null,
    )

    fun selectEdge(edgeId: PlotEdgeId): EditorState {
        if (edges.none { it.id == edgeId }) return this
        return copy(
            selectedNodeId = null,
            selectedEdgeId = edgeId,
            editingNodeId = null,
        )
    }

    fun updateNodeText(nodeId: PlotNodeId, text: String): EditorState =
        updateNode(nodeId) { node -> node.copy(text = text) }

    fun moveNodeByScreenDelta(
        nodeId: PlotNodeId,
        screenDelta: CanvasPoint,
    ): EditorState {
        if (!screenDelta.isFinite) return this
        return moveNodeByWorldDelta(
            nodeId = nodeId,
            worldDelta = CanvasPoint(
                x = screenDelta.x / canvasTransform.scale,
                y = screenDelta.y / canvasTransform.scale,
            ),
        )
    }

    fun moveNodeByWorldDelta(
        nodeId: PlotNodeId,
        worldDelta: CanvasPoint,
    ): EditorState {
        if (!worldDelta.isFinite) return this
        return updateNode(nodeId) { node ->
            val newTopLeft = node.topLeftWorld + worldDelta
            if (newTopLeft.isFinite) node.copy(topLeftWorld = newTopLeft) else node
        }
    }

    fun resizeNodeByScreenDelta(
        nodeId: PlotNodeId,
        screenDeltaX: Double,
        minWidthWorld: Double,
        maxWidthWorld: Double,
    ): EditorState {
        if (!screenDeltaX.isFinite() || !minWidthWorld.isFinite() || minWidthWorld <= 0.0 ||
            !maxWidthWorld.isFinite() || maxWidthWorld < minWidthWorld
        ) {
            return this
        }
        return updateNode(nodeId) { node ->
            val requestedWidth = node.widthWorld + screenDeltaX / canvasTransform.scale
            if (!requestedWidth.isFinite()) {
                node
            } else {
                node.copy(widthWorld = requestedWidth.coerceIn(minWidthWorld, maxWidthWorld))
            }
        }
    }

    fun connectionRejection(
        sourceNodeId: PlotNodeId,
        targetNodeId: PlotNodeId,
    ): GraphEditRejection? {
        if (nodes.none { it.id == sourceNodeId }) return GraphEditRejection.SourceNotFound
        if (nodes.none { it.id == targetNodeId }) return GraphEditRejection.TargetNotFound
        if (sourceNodeId == targetNodeId) return GraphEditRejection.SelfLoop
        if (edges.any {
                it.sourceNodeId == sourceNodeId && it.targetNodeId == targetNodeId
            }) {
            return GraphEditRejection.NodePairAlreadyConnected
        }
        if (nextEdgeIdValue == Long.MAX_VALUE) return GraphEditRejection.IdExhausted
        return null
    }

    fun connectNodes(
        sourceNodeId: PlotNodeId,
        targetNodeId: PlotNodeId,
        nodeBounds: Map<PlotNodeId, WorldRect> = emptyMap(),
    ): GraphEditResult {
        val rejection = connectionRejection(sourceNodeId, targetNodeId)
        if (rejection != null) return rejected(rejection)

        val reverseIndex = edges.indexOfFirst {
            it.sourceNodeId == targetNodeId && it.targetNodeId == sourceNodeId
        }
        var updatedEdges = edges
        var createdControlPoint: EdgeControlPoint? = null
        if (reverseIndex >= 0) {
            val reverseEdge = edges[reverseIndex]
            val existingSource = nodeBounds[reverseEdge.sourceNodeId]
                ?: return rejected(GraphEditRejection.InvalidGeometry)
            val existingTarget = nodeBounds[reverseEdge.targetNodeId]
                ?: return rejected(GraphEditRejection.InvalidGeometry)
            if (!existingSource.isValid || !existingTarget.isValid ||
                existingSource.intersects(existingTarget)
            ) return rejected(GraphEditRejection.InvalidGeometry)
            val existingControlPoint: EdgeControlPoint
            if (reverseEdge.controlPoint == null) {
                val controls = defaultBidirectionalControlPoints(
                    existingSourceCenter = existingSource.center,
                    existingTargetCenter = existingTarget.center,
                ) ?: return rejected(GraphEditRejection.InvalidGeometry)
                existingControlPoint = controls.existing
                createdControlPoint = controls.created
            } else {
                existingControlPoint = reverseEdge.controlPoint
                val mirrored = mirrorControlPointAcrossCenterLine(
                    controlPoint = reverseEdge.controlPoint,
                    sourceCenter = existingSource.center,
                    targetCenter = existingTarget.center,
                ) ?: return rejected(GraphEditRejection.InvalidGeometry)
                createdControlPoint = if (
                    kotlin.math.abs(
                        signedDistanceFromCenterLine(
                            reverseEdge.controlPoint.positionWorld,
                            existingSource.center,
                            existingTarget.center,
                        ),
                    ) <= CENTER_LINE_EPSILON_WORLD
                ) {
                    defaultBidirectionalControlPoints(
                        existingSourceCenter = existingSource.center,
                        existingTargetCenter = existingTarget.center,
                    )?.created ?: return rejected(GraphEditRejection.InvalidGeometry)
                } else {
                    mirrored
                }
            }
            updatedEdges = edges.toMutableList().also { mutableEdges ->
                mutableEdges[reverseIndex] = reverseEdge.copy(
                    controlPoint = existingControlPoint,
                )
            }
        }

        val edgeId = PlotEdgeId(nextEdgeIdValue)
        val updated = copy(
            edges = updatedEdges + PlotEdge(
                id = edgeId,
                sourceNodeId = sourceNodeId,
                targetNodeId = targetNodeId,
                controlPoint = createdControlPoint,
            ),
            selectedNodeId = null,
            selectedEdgeId = edgeId,
            editingNodeId = null,
            nextEdgeIdValue = nextEdgeIdValue + 1L,
        )
        return GraphEditResult.Applied(state = updated, createdEdgeId = edgeId)
    }

    fun updateEdgeControlPoint(
        edgeId: PlotEdgeId,
        controlPoint: EdgeControlPoint?,
    ): EditorState = updateEdge(edgeId) { edge ->
        edge.copy(controlPoint = controlPoint)
    }

    fun updateEdgeColor(
        edgeId: PlotEdgeId,
        color: PlotEdgeColor,
    ): EditorState = updateEdge(edgeId) { edge -> edge.copy(color = color) }

    fun updateEdgeRelationshipText(
        edgeId: PlotEdgeId,
        value: String,
    ): EditorState {
        val normalized = normalizeRelationshipText(value)
        return updateEdge(edgeId) { edge -> edge.copy(relationshipText = normalized) }
    }

    fun updateEdgeDetailNote(
        edgeId: PlotEdgeId,
        value: String,
    ): EditorState {
        val normalized = normalizeDetailNote(value)
        return updateEdge(edgeId) { edge ->
            if (normalized.isEmpty()) {
                edge.copy(detailNote = "", noteAnchor = null)
            } else {
                edge.copy(
                    detailNote = normalized,
                    noteAnchor = edge.noteAnchor ?: EdgeNoteAnchor(DEFAULT_EDGE_NOTE_PROGRESS),
                )
            }
        }
    }

    fun updateEdgeNoteAnchor(
        edgeId: PlotEdgeId,
        progress: Double,
    ): EditorState {
        val coerced = coerceEdgeNoteProgress(progress) ?: return this
        return updateEdge(edgeId) { edge ->
            if (edge.detailNote.isEmpty()) edge else edge.copy(noteAnchor = EdgeNoteAnchor(coerced))
        }
    }

    fun insertNodeIntoEdge(
        edgeId: PlotEdgeId,
        nodeBounds: Map<PlotNodeId, WorldRect>,
        newNodeWidthWorld: Double,
        newNodeHeightWorld: Double,
        clearanceWorld: Double,
    ): GraphEditResult {
        val edgeIndex = edges.indexOfFirst { it.id == edgeId }
        if (edgeIndex < 0) return rejected(GraphEditRejection.ObjectNotFound)
        if (selectedEdgeId != edgeId) return rejected(GraphEditRejection.StaleSelection)
        if (!newNodeWidthWorld.isFinite() || newNodeWidthWorld <= 0.0 ||
            !newNodeHeightWorld.isFinite() || newNodeHeightWorld <= 0.0 ||
            !clearanceWorld.isFinite() || clearanceWorld < 0.0
        ) return rejected(GraphEditRejection.InvalidGeometry)
        if (nextNodeIdValue == Long.MAX_VALUE || nextEdgeIdValue > Long.MAX_VALUE - 2L) {
            return rejected(GraphEditRejection.IdExhausted)
        }

        val edge = edges[edgeIndex]
        val sourceBounds = nodeBounds[edge.sourceNodeId]
            ?: return rejected(GraphEditRejection.InvalidGeometry)
        val targetBounds = nodeBounds[edge.targetNodeId]
            ?: return rejected(GraphEditRejection.InvalidGeometry)
        val occupiedBounds = nodes.map { node ->
            nodeBounds[node.id] ?: return rejected(GraphEditRejection.InvalidGeometry)
        }
        if (occupiedBounds.any { !it.isValid }) {
            return rejected(GraphEditRejection.InvalidGeometry)
        }
        val originalPath = edgePathBetween(sourceBounds, targetBounds, edge.controlPoint)?.first
            ?: return rejected(GraphEditRejection.InvalidGeometry)
        val insertion = edgeInsertionGeometry(sourceBounds, targetBounds, edge.controlPoint)
            ?: return rejected(GraphEditRejection.InvalidGeometry)
        val candidateBounds = WorldRect(
            left = insertion.centerWorld.x - newNodeWidthWorld / 2.0,
            top = insertion.centerWorld.y - newNodeHeightWorld / 2.0,
            right = insertion.centerWorld.x + newNodeWidthWorld / 2.0,
            bottom = insertion.centerWorld.y + newNodeHeightWorld / 2.0,
        )
        if (!candidateBounds.isValid) return rejected(GraphEditRejection.InvalidGeometry)
        if (occupiedBounds.any { candidateBounds.intersects(it, clearanceWorld) }) {
            return rejected(GraphEditRejection.SpaceUnavailable)
        }

        val firstPath = edgePathBetween(
            sourceBounds,
            candidateBounds,
            insertion.firstControlPoint,
        )?.first ?: return rejected(GraphEditRejection.InvalidGeometry)
        edgePathBetween(
            candidateBounds,
            targetBounds,
            insertion.secondControlPoint,
        ) ?: return rejected(GraphEditRejection.InvalidGeometry)

        val nodeId = PlotNodeId(nextNodeIdValue)
        val firstEdgeId = PlotEdgeId(nextEdgeIdValue)
        val secondEdgeId = PlotEdgeId(nextEdgeIdValue + 1L)
        val transferredAnchor = if (edge.detailNote.isEmpty()) {
            null
        } else {
            val originalProgress = requireNotNull(edge.noteAnchor).progress
            val mappedProgress = if (originalProgress <= INSERTION_PATH_PROGRESS) {
                pointOnEdgePath(originalPath, originalProgress)?.let { originalPoint ->
                    closestProgressOnEdgePath(
                        pointWorld = originalPoint,
                        path = firstPath,
                        flatnessWorld = NOTE_ANCHOR_TRANSFER_FLATNESS_WORLD,
                    )?.progress
                }
            } else null
            EdgeNoteAnchor(mappedProgress ?: DEFAULT_EDGE_NOTE_PROGRESS)
        }
        val insertedNode = PlotNode(
            id = nodeId,
            topLeftWorld = CanvasPoint(candidateBounds.left, candidateBounds.top),
            widthWorld = newNodeWidthWorld,
        )
        val firstEdge = PlotEdge(
            id = firstEdgeId,
            sourceNodeId = edge.sourceNodeId,
            targetNodeId = nodeId,
            controlPoint = insertion.firstControlPoint,
            color = edge.color,
            relationshipText = edge.relationshipText,
            detailNote = edge.detailNote,
            noteAnchor = transferredAnchor,
        )
        val secondEdge = PlotEdge(
            id = secondEdgeId,
            sourceNodeId = nodeId,
            targetNodeId = edge.targetNodeId,
            controlPoint = insertion.secondControlPoint,
            color = edge.color,
        )
        val updatedEdges = edges.toMutableList().also { mutableEdges ->
            mutableEdges.removeAt(edgeIndex)
            mutableEdges.add(edgeIndex, firstEdge)
            mutableEdges.add(edgeIndex + 1, secondEdge)
        }
        return GraphEditResult.Applied(
            state = copy(
                nodes = nodes + insertedNode,
                edges = updatedEdges,
                selectedNodeId = nodeId,
                selectedEdgeId = null,
                editingNodeId = nodeId,
                nextNodeIdValue = nextNodeIdValue + 1L,
                nextEdgeIdValue = nextEdgeIdValue + 2L,
            ),
            createdNodeId = nodeId,
            createdEdgeId = firstEdgeId,
        )
    }

    fun createDirectionalSuccessor(
        sourceNodeId: PlotNodeId,
        direction: PlotDirection,
        nodeBounds: Map<PlotNodeId, WorldRect>,
        newNodeWidthWorld: Double,
        newNodeHeightWorld: Double,
        gapWorld: Double,
        slotSpacingWorld: Double,
        clearanceWorld: Double = 0.0,
    ): GraphEditResult {
        if (nodes.none { it.id == sourceNodeId }) {
            return rejected(GraphEditRejection.SourceNotFound)
        }
        val sourceBounds = nodeBounds[sourceNodeId]
            ?: return rejected(GraphEditRejection.InvalidGeometry)
        val occupiedBounds = nodes.map { node ->
            nodeBounds[node.id] ?: return rejected(GraphEditRejection.InvalidGeometry)
        }
        val placement = findDirectionalPlacement(
            source = sourceBounds,
            occupied = occupiedBounds,
            direction = direction,
            newNodeWidthWorld = newNodeWidthWorld,
            newNodeHeightWorld = newNodeHeightWorld,
            gapWorld = gapWorld,
            slotSpacingWorld = slotSpacingWorld,
            clearanceWorld = clearanceWorld,
        ) ?: return rejected(GraphEditRejection.InvalidGeometry)

        return createSuccessorAtWorldTopLeft(
            sourceNodeId = sourceNodeId,
            topLeftWorld = placement.topLeftWorld,
            widthWorld = newNodeWidthWorld,
        )
    }

    fun createSuccessorAtScreenCenter(
        sourceNodeId: PlotNodeId,
        screenCenter: CanvasPoint,
        effectiveViewportWidthPx: Double,
        newNodeHeightWorld: Double,
    ): GraphEditResult {
        if (!screenCenter.isFinite || !newNodeHeightWorld.isFinite() || newNodeHeightWorld <= 0.0) {
            return rejected(GraphEditRejection.InvalidGeometry)
        }
        val widthPolicy = nodeWidthPolicy(effectiveViewportWidthPx)
            ?: return rejected(GraphEditRejection.InvalidGeometry)
        return createSuccessorAtWorldCenter(
            sourceNodeId = sourceNodeId,
            centerWorld = canvasTransform.screenToWorld(screenCenter),
            widthWorld = widthPolicy.defaultWidthWorld,
            heightWorld = newNodeHeightWorld,
        )
    }

    fun createSuccessorAtWorldCenter(
        sourceNodeId: PlotNodeId,
        centerWorld: CanvasPoint,
        widthWorld: Double,
        heightWorld: Double,
    ): GraphEditResult {
        if (!centerWorld.isFinite || !widthWorld.isFinite() || widthWorld <= 0.0 ||
            !heightWorld.isFinite() || heightWorld <= 0.0
        ) {
            return rejected(GraphEditRejection.InvalidGeometry)
        }
        val topLeftWorld = CanvasPoint(
            x = centerWorld.x - widthWorld / 2.0,
            y = centerWorld.y - heightWorld / 2.0,
        )
        return createSuccessorAtWorldTopLeft(
            sourceNodeId = sourceNodeId,
            topLeftWorld = topLeftWorld,
            widthWorld = widthWorld,
        )
    }

    fun confirmDeleteEdge(edgeId: PlotEdgeId): GraphEditResult {
        if (edges.none { it.id == edgeId }) return rejected(GraphEditRejection.ObjectNotFound)
        if (selectedEdgeId != edgeId) return rejected(GraphEditRejection.StaleSelection)

        return GraphEditResult.Applied(
            state = copy(
                edges = edges.filterNot { it.id == edgeId },
                selectedEdgeId = null,
            ),
        )
    }

    fun confirmDeleteNode(nodeId: PlotNodeId): GraphEditResult {
        if (nodes.none { it.id == nodeId }) return rejected(GraphEditRejection.ObjectNotFound)
        if (selectedNodeId != nodeId) return rejected(GraphEditRejection.StaleSelection)

        val removedEdgeIds = edges.asSequence()
            .filter { it.sourceNodeId == nodeId || it.targetNodeId == nodeId }
            .mapTo(mutableSetOf()) { it.id }
        return GraphEditResult.Applied(
            state = copy(
                nodes = nodes.filterNot { it.id == nodeId },
                edges = edges.filterNot { it.id in removedEdgeIds },
                selectedNodeId = null,
                selectedEdgeId = selectedEdgeId.takeUnless { it in removedEdgeIds },
                editingNodeId = null,
            ),
        )
    }

    fun applyCanvasGesture(
        screenFocus: CanvasPoint,
        pan: CanvasPoint,
        zoomFactor: Double,
    ): EditorState {
        val newTransform = canvasTransform.applyGesture(
            screenFocus = screenFocus,
            pan = pan,
            zoomFactor = zoomFactor,
        )
        return if (newTransform == canvasTransform) this else copy(canvasTransform = newTransform)
    }

    private fun createNode(
        topLeftWorld: CanvasPoint,
        widthWorld: Double,
    ): EditorState {
        if (!topLeftWorld.isFinite || !widthWorld.isFinite() || widthWorld <= 0.0) return this
        if (nextNodeIdValue == Long.MAX_VALUE) return this

        val nodeId = PlotNodeId(nextNodeIdValue)
        val node = PlotNode(
            id = nodeId,
            topLeftWorld = topLeftWorld,
            widthWorld = widthWorld,
        )
        return copy(
            nodes = nodes + node,
            selectedNodeId = nodeId,
            selectedEdgeId = null,
            editingNodeId = nodeId,
            nextNodeIdValue = nextNodeIdValue + 1L,
        )
    }

    private fun createSuccessorAtWorldTopLeft(
        sourceNodeId: PlotNodeId,
        topLeftWorld: CanvasPoint,
        widthWorld: Double,
    ): GraphEditResult {
        if (nodes.none { it.id == sourceNodeId }) {
            return rejected(GraphEditRejection.SourceNotFound)
        }
        if (!topLeftWorld.isFinite || !widthWorld.isFinite() || widthWorld <= 0.0) {
            return rejected(GraphEditRejection.InvalidGeometry)
        }
        if (nextNodeIdValue == Long.MAX_VALUE || nextEdgeIdValue == Long.MAX_VALUE) {
            return rejected(GraphEditRejection.IdExhausted)
        }

        val nodeId = PlotNodeId(nextNodeIdValue)
        val edgeId = PlotEdgeId(nextEdgeIdValue)
        val updated = copy(
            nodes = nodes + PlotNode(
                id = nodeId,
                topLeftWorld = topLeftWorld,
                widthWorld = widthWorld,
            ),
            edges = edges + PlotEdge(
                id = edgeId,
                sourceNodeId = sourceNodeId,
                targetNodeId = nodeId,
            ),
            selectedNodeId = nodeId,
            selectedEdgeId = null,
            editingNodeId = nodeId,
            nextNodeIdValue = nextNodeIdValue + 1L,
            nextEdgeIdValue = nextEdgeIdValue + 1L,
        )
        return GraphEditResult.Applied(
            state = updated,
            createdNodeId = nodeId,
            createdEdgeId = edgeId,
        )
    }

    private fun rejected(reason: GraphEditRejection): GraphEditResult.Rejected =
        GraphEditResult.Rejected(state = this, reason = reason)

    private inline fun updateNode(
        nodeId: PlotNodeId,
        update: (PlotNode) -> PlotNode,
    ): EditorState {
        val index = nodes.indexOfFirst { it.id == nodeId }
        if (index < 0) return this

        val currentNode = nodes[index]
        val updatedNode = update(currentNode)
        if (updatedNode == currentNode) return this

        val updatedNodes = nodes.toMutableList()
        updatedNodes[index] = updatedNode
        return copy(nodes = updatedNodes)
    }

    private inline fun updateEdge(
        edgeId: PlotEdgeId,
        update: (PlotEdge) -> PlotEdge,
    ): EditorState {
        val index = edges.indexOfFirst { it.id == edgeId }
        if (index < 0) return this

        val currentEdge = edges[index]
        val updatedEdge = update(currentEdge)
        if (updatedEdge == currentEdge) return this

        val updatedEdges = edges.toMutableList()
        updatedEdges[index] = updatedEdge
        return copy(edges = updatedEdges)
    }

    companion object {
        private const val FIRST_NODE_ID = 1L
        private const val FIRST_EDGE_ID = 1L
    }
}

private class ValidatedEditorGraph(
    val nodeIds: Set<PlotNodeId>,
    val edgeIds: Set<PlotEdgeId>,
)

private fun validateEditorGraph(
    nodes: List<PlotNode>,
    edges: List<PlotEdge>,
    nextNodeIdValue: Long,
    nextEdgeIdValue: Long,
): ValidatedEditorGraph {
    require(nextNodeIdValue > 0L) { "Next session node ID must be positive." }
    require(nextEdgeIdValue > 0L) { "Next session edge ID must be positive." }

    val nodeIds = HashSet<PlotNodeId>(nodes.size * 4 / 3 + 1)
    var maximumNodeId = 0L
    nodes.forEach { node ->
        require(nodeIds.add(node.id)) { "Node IDs must be unique." }
        maximumNodeId = maxOf(maximumNodeId, node.id.sessionValue)
    }
    require(nextNodeIdValue > maximumNodeId) {
        "Next session node ID must be greater than every existing node ID."
    }

    val edgeIds = HashSet<PlotEdgeId>(edges.size * 4 / 3 + 1)
    val orderedPairs = HashSet<Pair<PlotNodeId, PlotNodeId>>(edges.size * 4 / 3 + 1)
    var maximumEdgeId = 0L
    edges.forEach { edge ->
        require(edgeIds.add(edge.id)) { "Edge IDs must be unique." }
        maximumEdgeId = maxOf(maximumEdgeId, edge.id.sessionValue)
        require(edge.sourceNodeId in nodeIds && edge.targetNodeId in nodeIds) {
            "Every edge endpoint must reference an existing node."
        }
        require(orderedPairs.add(edge.sourceNodeId to edge.targetNodeId)) {
            "An ordered node pair can have at most one edge."
        }
    }
    require(nextEdgeIdValue > maximumEdgeId) {
        "Next session edge ID must be greater than every existing edge ID."
    }
    return ValidatedEditorGraph(nodeIds = nodeIds, edgeIds = edgeIds)
}

private const val DEFAULT_NODE_WIDTH_DIVISOR = 3.0
private const val MIN_NODE_WIDTH_DIVISOR = 4.0
private const val CENTER_LINE_EPSILON_WORLD = 1e-6
private const val INSERTION_PATH_PROGRESS = 0.5
private const val NOTE_ANCHOR_TRANSFER_FLATNESS_WORLD = 0.25
