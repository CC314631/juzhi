package com.pulenge.plotcanvas.editor

import com.pulenge.plotcanvas.canvas.CanvasTransform

/**
 * Pure Kotlin owner for the in-memory graph and its bounded edit history.
 *
 * History entries contain only the nodes and edges affected by an intent. The active gesture and
 * text transactions retain one immutable state reference while they are open, but those references
 * are never pushed onto either history stack.
 */
class CommandManager private constructor(
    val editorState: EditorState,
    private val undoEntries: List<HistoryEntry>,
    private val redoEntries: List<HistoryEntry>,
    private val pointerTransactionStart: EditorState?,
    private val textTransactionStart: EditorState?,
) {
    val canUndo: Boolean
        get() = undoEntries.isNotEmpty() || hasPendingTextChange

    val canRedo: Boolean
        get() = textTransactionStart == null && redoEntries.isNotEmpty()

    val undoCount: Int
        get() = undoEntries.size

    val redoCount: Int
        get() = redoEntries.size

    val hasPointerTransaction: Boolean
        get() = pointerTransactionStart != null

    val hasTextTransaction: Boolean
        get() = textTransactionStart != null

    private val hasPendingTextChange: Boolean
        get() {
            val start = textTransactionStart ?: return false
            val nodeId = start.editingNodeId ?: return false
            val originalText = start.nodes.firstOrNull { it.id == nodeId }?.text ?: return false
            val currentText = editorState.nodes.firstOrNull { it.id == nodeId }?.text ?: return false
            return originalText != currentText
        }

    fun replaceTransient(state: EditorState): CommandManager = copy(editorState = state)

    fun commit(state: EditorState): CommandManager = commitBetween(
        before = editorState,
        after = state,
    )

    fun beginPointerTransaction(): CommandManager = if (pointerTransactionStart != null) {
        this
    } else {
        copy(pointerTransactionStart = editorState)
    }

    fun updatePointerTransaction(state: EditorState): CommandManager = if (
        pointerTransactionStart == null
    ) {
        this
    } else {
        copy(editorState = state)
    }

    fun commitPointerTransaction(): CommandManager {
        val start = pointerTransactionStart ?: return this
        return copy(pointerTransactionStart = null).commitBetween(
            before = start,
            after = editorState,
        )
    }

    fun cancelPointerTransaction(): CommandManager {
        val start = pointerTransactionStart ?: return this
        return copy(
            editorState = start.withCanvasTransform(editorState.canvasTransform),
            pointerTransactionStart = null,
        )
    }

    fun beginTextTransaction(nodeId: PlotNodeId): CommandManager {
        if (editorState.nodes.none { it.id == nodeId }) return this
        val finished = if (
            textTransactionStart != null && editorState.editingNodeId != nodeId
        ) {
            finishTextTransaction()
        } else {
            this
        }
        if (finished.textTransactionStart != null) {
            return finished.replaceTransient(finished.editorState.beginEditing(nodeId))
        }
        val editing = finished.editorState.beginEditing(nodeId)
        return finished.copy(
            editorState = editing,
            textTransactionStart = editing,
        )
    }

    fun updateTextTransaction(nodeId: PlotNodeId, text: String): CommandManager {
        if (textTransactionStart == null || editorState.editingNodeId != nodeId) return this
        return copy(editorState = editorState.updateNodeText(nodeId, text))
    }

    fun finishTextTransaction(clearSelection: Boolean = false): CommandManager {
        val start = textTransactionStart
        val current = editorState.finishEditing(clearSelection = clearSelection)
        if (start == null) return copy(editorState = current)
        val nodeId = start.editingNodeId
        val originalText = nodeId?.let { id -> start.nodes.firstOrNull { it.id == id }?.text }
        val beforeText = if (nodeId != null && originalText != null) {
            current.updateNodeText(nodeId, originalText)
        } else {
            current
        }
        return copy(
            editorState = current,
            textTransactionStart = null,
        ).commitBetween(
            before = beforeText,
            after = current,
        )
    }

    fun cancelTextTransaction(clearSelection: Boolean = false): CommandManager {
        val start = textTransactionStart ?: return copy(
            editorState = editorState.finishEditing(clearSelection = clearSelection),
        )
        val nodeId = start.editingNodeId
        val originalText = nodeId?.let { id -> start.nodes.firstOrNull { it.id == id }?.text }
        val restoredText = if (nodeId != null && originalText != null) {
            editorState.updateNodeText(nodeId, originalText)
        } else {
            editorState
        }
        val restored = restoredText.finishEditing(clearSelection = clearSelection)
        return copy(editorState = restored, textTransactionStart = null)
    }

    fun undo(): CommandManager {
        var manager = cancelPointerTransaction()
        if (manager.textTransactionStart != null) {
            manager = manager.finishTextTransaction()
        }
        val entry = manager.undoEntries.lastOrNull() ?: return manager
        val restored = entry.apply(
            current = manager.editorState,
            direction = HistoryDirection.Undo,
        ) ?: return manager
        return manager.copy(
            editorState = restored,
            undoEntries = manager.undoEntries.dropLast(1),
            redoEntries = (manager.redoEntries + entry).takeLast(MAX_HISTORY_ENTRIES),
            pointerTransactionStart = null,
            textTransactionStart = null,
        )
    }

    fun redo(): CommandManager {
        if (textTransactionStart != null) return this
        val manager = cancelPointerTransaction()
        val entry = manager.redoEntries.lastOrNull() ?: return manager
        val restored = entry.apply(
            current = manager.editorState,
            direction = HistoryDirection.Redo,
        ) ?: return manager
        return manager.copy(
            editorState = restored,
            undoEntries = (manager.undoEntries + entry).takeLast(MAX_HISTORY_ENTRIES),
            redoEntries = manager.redoEntries.dropLast(1),
            pointerTransactionStart = null,
            textTransactionStart = null,
        )
    }

    private fun commitBetween(before: EditorState, after: EditorState): CommandManager {
        val entry = HistoryEntry.between(before, after) ?: return copy(editorState = after)
        return copy(
            editorState = after,
            undoEntries = (undoEntries + entry).takeLast(MAX_HISTORY_ENTRIES),
            redoEntries = emptyList(),
        )
    }

    private fun copy(
        editorState: EditorState = this.editorState,
        undoEntries: List<HistoryEntry> = this.undoEntries,
        redoEntries: List<HistoryEntry> = this.redoEntries,
        pointerTransactionStart: EditorState? = this.pointerTransactionStart,
        textTransactionStart: EditorState? = this.textTransactionStart,
    ): CommandManager = CommandManager(
        editorState = editorState,
        undoEntries = undoEntries,
        redoEntries = redoEntries,
        pointerTransactionStart = pointerTransactionStart,
        textTransactionStart = textTransactionStart,
    )

    companion object {
        fun start(initialState: EditorState = EditorState()): CommandManager = CommandManager(
            editorState = initialState,
            undoEntries = emptyList(),
            redoEntries = emptyList(),
            pointerTransactionStart = null,
            textTransactionStart = initialState.takeIf { it.editingNodeId != null },
        )
    }
}

internal data class IndexedEntity<T>(
    val index: Int,
    val value: T,
)

internal data class EntityChange<T>(
    val before: IndexedEntity<T>?,
    val after: IndexedEntity<T>?,
)

internal data class HistorySelection(
    val nodeId: PlotNodeId? = null,
    val edgeId: PlotEdgeId? = null,
) {
    init {
        require(nodeId == null || edgeId == null)
    }
}

internal data class HistoryEntry(
    val nodeChanges: List<EntityChange<PlotNode>>,
    val edgeChanges: List<EntityChange<PlotEdge>>,
    val nodeIdHighWater: Long,
    val edgeIdHighWater: Long,
    val undoSelection: HistorySelection,
    val redoSelection: HistorySelection,
) {
    fun apply(current: EditorState, direction: HistoryDirection): EditorState? {
        val restoredNodes = applyChanges(
            current = current.nodes,
            changes = nodeChanges,
            direction = direction,
            idOf = PlotNode::id,
            mergeChange = ::mergeNodeChange,
        ) ?: return null
        val restoredEdges = applyChanges(
            current = current.edges,
            changes = edgeChanges,
            direction = direction,
            idOf = PlotEdge::id,
            mergeChange = ::mergeEdgeChange,
        ) ?: return null
        val requested = if (direction == HistoryDirection.Undo) undoSelection else redoSelection
        val selectedNodeId = requested.nodeId?.takeIf { id -> restoredNodes.any { it.id == id } }
        val selectedEdgeId = if (selectedNodeId == null) {
            requested.edgeId?.takeIf { id -> restoredEdges.any { it.id == id } }
        } else {
            null
        }
        return runCatching {
            EditorState(
                nodes = restoredNodes,
                edges = restoredEdges,
                selectedNodeId = selectedNodeId,
                selectedEdgeId = selectedEdgeId,
                editingNodeId = null,
                canvasTransform = current.canvasTransform,
                nextNodeIdValue = maxOf(current.nextNodeIdValue, nodeIdHighWater),
                nextEdgeIdValue = maxOf(current.nextEdgeIdValue, edgeIdHighWater),
            )
        }.getOrNull()
    }

    companion object {
        fun between(before: EditorState, after: EditorState): HistoryEntry? {
            val nodeChanges = changesBetween(before.nodes, after.nodes, PlotNode::id)
            val edgeChanges = changesBetween(before.edges, after.edges, PlotEdge::id)
            if (nodeChanges.isEmpty() && edgeChanges.isEmpty()) return null
            return HistoryEntry(
                nodeChanges = nodeChanges,
                edgeChanges = edgeChanges,
                nodeIdHighWater = maxOf(before.nextNodeIdValue, after.nextNodeIdValue),
                edgeIdHighWater = maxOf(before.nextEdgeIdValue, after.nextEdgeIdValue),
                undoSelection = before.historySelection(),
                redoSelection = after.historySelection(),
            )
        }
    }
}

internal enum class HistoryDirection {
    Undo,
    Redo,
}

private fun EditorState.historySelection(): HistorySelection = HistorySelection(
    nodeId = selectedNodeId,
    edgeId = selectedEdgeId,
)

private fun EditorState.withCanvasTransform(transform: CanvasTransform): EditorState = copy(
    canvasTransform = transform,
)

private fun <T, ID> changesBetween(
    before: List<T>,
    after: List<T>,
    idOf: (T) -> ID,
): List<EntityChange<T>> {
    val beforeById = before.withIndex().associate { (index, value) ->
        idOf(value) to IndexedEntity(index, value)
    }
    val afterById = after.withIndex().associate { (index, value) ->
        idOf(value) to IndexedEntity(index, value)
    }
    val orderedIds = buildList {
        addAll(before.map(idOf))
        after.map(idOf).filterNotTo(this) { it in beforeById }
    }
    return orderedIds.mapNotNull { id ->
        val beforeEntity = beforeById[id]
        val afterEntity = afterById[id]
        if (beforeEntity?.value == afterEntity?.value) null else EntityChange(beforeEntity, afterEntity)
    }
}

private fun <T, ID> applyChanges(
    current: List<T>,
    changes: List<EntityChange<T>>,
    direction: HistoryDirection,
    idOf: (T) -> ID,
    mergeChange: (actual: T, source: T, target: T) -> T?,
): List<T>? {
    if (changes.isEmpty()) return current
    val source = changes.map { change ->
        if (direction == HistoryDirection.Undo) change.after else change.before
    }
    val target = changes.map { change ->
        if (direction == HistoryDirection.Undo) change.before else change.after
    }
    val affectedIds = changes.mapNotNull { change ->
        change.before?.value?.let(idOf) ?: change.after?.value?.let(idOf)
    }.toSet()
    val resolvedTargets = source.zip(target).map { (expected, replacement) ->
        when {
            expected == null && replacement != null -> {
                if (current.any { idOf(it) == idOf(replacement.value) }) return null
                replacement
            }
            expected != null && replacement == null -> {
                val actualIndex = current.indexOfFirst { idOf(it) == idOf(expected.value) }
                if (actualIndex != expected.index || current.getOrNull(actualIndex) != expected.value) return null
                null
            }
            expected != null && replacement != null -> {
                val actualIndex = current.indexOfFirst { idOf(it) == idOf(expected.value) }
                if (actualIndex != expected.index) return null
                val actual = current.getOrNull(actualIndex) ?: return null
                val merged = mergeChange(actual, expected.value, replacement.value) ?: return null
                replacement.copy(value = merged)
            }
            else -> return null
        }
    }
    val unchanged = current.filterNot { idOf(it) in affectedIds }
    val targetEntities = resolvedTargets.filterNotNull()
    val resultSize = unchanged.size + targetEntities.size
    val slots = MutableList<T?>(resultSize) { null }
    for (entity in targetEntities) {
        if (entity.index !in slots.indices || slots[entity.index] != null) return null
        slots[entity.index] = entity.value
    }
    val unchangedIterator = unchanged.iterator()
    for (index in slots.indices) {
        if (slots[index] == null) {
            if (!unchangedIterator.hasNext()) return null
            slots[index] = unchangedIterator.next()
        }
    }
    if (unchangedIterator.hasNext()) return null
    @Suppress("UNCHECKED_CAST")
    return slots as List<T>
}

private fun mergeNodeChange(actual: PlotNode, source: PlotNode, target: PlotNode): PlotNode? {
    if (actual.id != source.id || target.id != source.id) return null
    var merged = actual
    if (source.topLeftWorld != target.topLeftWorld) {
        if (actual.topLeftWorld != source.topLeftWorld) return null
        merged = merged.copy(topLeftWorld = target.topLeftWorld)
    }
    if (source.text != target.text) {
        if (actual.text != source.text) return null
        merged = merged.copy(text = target.text)
    }
    if (source.widthWorld != target.widthWorld) {
        if (actual.widthWorld != source.widthWorld) return null
        merged = merged.copy(widthWorld = target.widthWorld)
    }
    return merged
}

private fun mergeEdgeChange(actual: PlotEdge, source: PlotEdge, target: PlotEdge): PlotEdge? {
    if (actual.id != source.id || target.id != source.id) return null
    var merged = actual
    if (source.sourceNodeId != target.sourceNodeId) {
        if (actual.sourceNodeId != source.sourceNodeId) return null
        merged = merged.copy(sourceNodeId = target.sourceNodeId)
    }
    if (source.targetNodeId != target.targetNodeId) {
        if (actual.targetNodeId != source.targetNodeId) return null
        merged = merged.copy(targetNodeId = target.targetNodeId)
    }
    if (source.controlPoint != target.controlPoint) {
        if (actual.controlPoint != source.controlPoint) return null
        merged = merged.copy(controlPoint = target.controlPoint)
    }
    if (source.color != target.color) {
        if (actual.color != source.color) return null
        merged = merged.copy(color = target.color)
    }
    if (source.relationshipText != target.relationshipText) {
        if (actual.relationshipText != source.relationshipText) return null
        merged = merged.copy(relationshipText = target.relationshipText)
    }
    val detailChanged = source.detailNote != target.detailNote
    val anchorChanged = source.noteAnchor != target.noteAnchor
    if (detailChanged || anchorChanged) {
        if (actual.detailNote != source.detailNote || actual.noteAnchor != source.noteAnchor) {
            return null
        }
        merged = merged.copy(
            detailNote = target.detailNote,
            noteAnchor = target.noteAnchor,
        )
    }
    return merged
}

const val MAX_HISTORY_ENTRIES = 100
