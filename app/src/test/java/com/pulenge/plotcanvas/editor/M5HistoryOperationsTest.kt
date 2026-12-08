package com.pulenge.plotcanvas.editor

import com.pulenge.plotcanvas.canvas.CanvasPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class M5HistoryOperationsTest {
    @Test
    fun allNodeFieldEditsRoundTrip() {
        val base = stateWithNodes(1).selectNode(nodeId(1))
        val edits = listOf(
            base.updateNodeText(nodeId(1), "正文"),
            base.moveNodeByWorldDelta(nodeId(1), CanvasPoint(30.0, -20.0)),
            base.resizeNodeByScreenDelta(nodeId(1), 80.0, 50.0, 500.0),
        )

        edits.forEach { after -> assertRoundTrip(base, after) }
    }

    @Test
    fun allEdgeFieldEditsRoundTrip() {
        val base = connectedState()
        val edgeId = base.edges.single().id
        val withNote = base.updateEdgeDetailNote(edgeId, "详细备注")
        val edits = listOf(
            base.updateEdgeControlPoint(edgeId, EdgeControlPoint(CanvasPoint(300.0, 80.0))),
            base.updateEdgeColor(edgeId, PlotEdgeColor.Purple),
            base.updateEdgeRelationshipText(edgeId, "推动\n关系"),
            withNote,
            withNote.updateEdgeNoteAnchor(edgeId, 0.84),
        )

        edits.forEach { after -> assertRoundTrip(base, after) }
    }

    @Test
    fun independentEdgeDeleteRoundTripsWithSelection() {
        val base = connectedState()
        val edge = base.edges.single()
        val deleted = (base.confirmDeleteEdge(edge.id) as GraphEditResult.Applied).state
        val manager = CommandManager.start(base).commit(deleted)

        assertTrue(manager.editorState.edges.isEmpty())
        assertNull(manager.editorState.selectedEdgeId)
        val undone = manager.undo()
        assertEquals(listOf(edge), undone.editorState.edges)
        assertEquals(edge.id, undone.editorState.selectedEdgeId)
        assertTrue(undone.redo().editorState.edges.isEmpty())
    }

    @Test
    fun successorNodeAndEdgeAreOneAtomicEntry() {
        val base = stateWithNodes(1).selectNode(nodeId(1))
        val result = base.createSuccessorAtWorldCenter(
            sourceNodeId = nodeId(1),
            centerWorld = CanvasPoint(400.0, 100.0),
            widthWorld = 120.0,
            heightWorld = 80.0,
        ) as GraphEditResult.Applied
        val manager = CommandManager.start(base).commit(result.state)

        assertEquals(1, manager.undoCount)
        assertEquals(2, manager.editorState.nodes.size)
        assertEquals(1, manager.editorState.edges.size)
        val undone = manager.undo()
        assertEquals(base.nodes, undone.editorState.nodes)
        assertEquals(base.edges, undone.editorState.edges)
        assertEquals(result.state.nodes, undone.redo().editorState.nodes)
        assertEquals(result.state.edges, undone.redo().editorState.edges)
    }

    @Test
    fun redoCanRepeatMultipleRoundsWithoutBreakingGraphInvariant() {
        val base = stateWithNodes(3)
        val first = (base.connectNodes(nodeId(1), nodeId(2)) as GraphEditResult.Applied).state
        val second = (first.connectNodes(nodeId(2), nodeId(3)) as GraphEditResult.Applied).state
        var manager = CommandManager.start(base).commit(first).commit(second)

        repeat(5) {
            manager = manager.undo().undo().redo().redo()
            assertEquals(second.nodes, manager.editorState.nodes)
            assertEquals(second.edges, manager.editorState.edges)
            assertEquals(2, manager.editorState.edges.map { it.sourceNodeId to it.targetNodeId }.toSet().size)
        }
    }

    @Test
    fun failedOperationDoesNotConsumeIdOrClearRedo() {
        val initial = stateWithNodes(2)
        val created = (initial.connectNodes(nodeId(1), nodeId(2)) as GraphEditResult.Applied).state
        val undone = CommandManager.start(initial).commit(created).undo()
        val rejected = undone.editorState.connectNodes(nodeId(1), nodeId(1))

        assertTrue(rejected is GraphEditResult.Rejected)
        val unchanged = undone.commit(rejected.state)
        assertEquals(1, unchanged.redoCount)
        assertEquals(created.edges.single().id, unchanged.redo().editorState.edges.single().id)
    }

    @Test
    fun noteClearRestoresContentAndAnchorTogether() {
        val base = connectedState()
        val edgeId = base.edges.single().id
        val withNote = base.updateEdgeDetailNote(edgeId, "保留内容")
            .updateEdgeNoteAnchor(edgeId, 0.82)
        val cleared = withNote.updateEdgeDetailNote(edgeId, "  ")
        val manager = CommandManager.start(withNote).commit(cleared)

        assertEquals("", manager.editorState.edges.single().detailNote)
        assertNull(manager.editorState.edges.single().noteAnchor)
        val restored = manager.undo().editorState.edges.single()
        assertEquals("保留内容", restored.detailNote)
        assertEquals(0.82, requireNotNull(restored.noteAnchor).progress, 0.0)
    }

    @Test
    fun sameValueEditDoesNotClearRedo() {
        val base = connectedState()
        val edgeId = base.edges.single().id
        val changed = base.updateEdgeColor(edgeId, PlotEdgeColor.Red)
        val undone = CommandManager.start(base).commit(changed).undo()
        val sameColor = undone.editorState.updateEdgeColor(edgeId, PlotEdgeColor.DefaultGray)
        val noOp = undone.commit(sameColor)

        assertFalse(noOp.canUndo)
        assertTrue(noOp.canRedo)
    }

    private fun assertRoundTrip(before: EditorState, after: EditorState) {
        val manager = CommandManager.start(before).commit(after)
        val undone = manager.undo()
        val redone = undone.redo()
        assertEquals(before.nodes, undone.editorState.nodes)
        assertEquals(before.edges, undone.editorState.edges)
        assertEquals(after.nodes, redone.editorState.nodes)
        assertEquals(after.edges, redone.editorState.edges)
    }

    private fun connectedState(): EditorState {
        val state = stateWithNodes(2)
        return (state.connectNodes(nodeId(1), nodeId(2)) as GraphEditResult.Applied).state
    }

    private fun stateWithNodes(count: Int): EditorState = EditorState(
        nodes = (1..count).map { value ->
            PlotNode(
                id = nodeId(value),
                topLeftWorld = CanvasPoint((value - 1) * 500.0, 100.0),
                widthWorld = 120.0,
            )
        },
        nextNodeIdValue = count + 1L,
    )

    private fun nodeId(value: Int): PlotNodeId = PlotNodeId(value.toLong())
}
