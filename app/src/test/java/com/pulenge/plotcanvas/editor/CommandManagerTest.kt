package com.pulenge.plotcanvas.editor

import com.pulenge.plotcanvas.canvas.CanvasPoint
import com.pulenge.plotcanvas.canvas.CanvasTransform
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CommandManagerTest {
    @Test
    fun historyEntryStoresOnlyAffectedEntitiesAndPreservesOrder() {
        val before = stateWithNodes(3)
        val after = before.moveNodeByWorldDelta(nodeId(2), CanvasPoint(15.0, -4.0))
        val entry = requireNotNull(HistoryEntry.between(before, after))

        assertEquals(1, entry.nodeChanges.size)
        assertTrue(entry.edgeChanges.isEmpty())
        assertEquals(nodeId(2), entry.nodeChanges.single().before?.value?.id)

        val manager = CommandManager.start(before).commit(after)
        val undone = manager.undo()
        val redone = undone.redo()
        assertEquals(before.nodes, undone.editorState.nodes)
        assertEquals(after.nodes, redone.editorState.nodes)
        assertEquals(listOf(nodeId(1), nodeId(2), nodeId(3)), redone.editorState.nodes.map { it.id })
    }

    @Test
    fun noOpDoesNotCreateHistoryOrClearRedo() {
        val initial = stateWithNodes(1)
        val changed = initial.updateNodeText(nodeId(1), "changed")
        val undone = CommandManager.start(initial).commit(changed).undo()
        val noOp = undone.commit(undone.editorState.updateNodeText(nodeId(1), ""))

        assertEquals(0, noOp.undoCount)
        assertEquals(1, noOp.redoCount)
        assertEquals("changed", noOp.redo().editorState.nodes.single().text)
    }

    @Test
    fun newEditAfterUndoClearsRedo() {
        val initial = stateWithNodes(1)
        val first = initial.updateNodeText(nodeId(1), "first")
        val undone = CommandManager.start(initial).commit(first).undo()
        val branched = undone.commit(
            undone.editorState.moveNodeByWorldDelta(nodeId(1), CanvasPoint(5.0, 0.0)),
        )

        assertFalse(branched.canRedo)
        assertEquals(0, branched.redoCount)
    }

    @Test
    fun historyIsBoundedToOneHundredEffectiveIntents() {
        var manager = CommandManager.start(stateWithNodes(1))
        repeat(105) { index ->
            manager = manager.commit(manager.editorState.updateNodeText(nodeId(1), "value-$index"))
        }

        assertEquals(MAX_HISTORY_ENTRIES, manager.undoCount)
        repeat(MAX_HISTORY_ENTRIES) { manager = manager.undo() }
        assertEquals("value-4", manager.editorState.nodes.single().text)
        assertFalse(manager.canUndo)
    }

    @Test
    fun undoDoesNotReclaimIdsAndRedoRestoresOriginalId() {
        val initial = EditorState()
        val created = initial.createNodeAtScreen(CanvasPoint(0.0, 0.0), 900.0)
        val manager = CommandManager.start(initial).commit(created)
        val undone = manager.undo()

        assertTrue(undone.editorState.nodes.isEmpty())
        assertEquals(nodeId(1), manager.editorState.nodes.single().id)
        assertEquals(nodeId(1), undone.redo().editorState.nodes.single().id)

        val branched = undone.commit(
            undone.editorState.createNodeAtScreen(CanvasPoint(100.0, 0.0), 900.0),
        )
        assertEquals(nodeId(2), branched.editorState.nodes.single().id)
    }

    @Test
    fun cancelledAndOriginPointerTransactionsDoNotEnterHistory() {
        val initial = stateWithNodes(1)
        val moved = initial.moveNodeByWorldDelta(nodeId(1), CanvasPoint(80.0, 40.0))
        val cancelled = CommandManager.start(initial)
            .beginPointerTransaction()
            .updatePointerTransaction(moved)
            .cancelPointerTransaction()

        assertEquals(initial.nodes, cancelled.editorState.nodes)
        assertEquals(0, cancelled.undoCount)

        val returned = CommandManager.start(initial)
            .beginPointerTransaction()
            .updatePointerTransaction(moved)
            .updatePointerTransaction(initial)
            .commitPointerTransaction()
        assertEquals(0, returned.undoCount)
    }

    @Test
    fun pointerGestureCommitsOnceRegardlessOfPreviewFrames() {
        val initial = stateWithNodes(1)
        var manager = CommandManager.start(initial).beginPointerTransaction()
        repeat(20) {
            manager = manager.updatePointerTransaction(
                manager.editorState.moveNodeByWorldDelta(nodeId(1), CanvasPoint(1.0, 0.0)),
            )
        }
        manager = manager.commitPointerTransaction()

        assertEquals(1, manager.undoCount)
        assertEquals(20.0, manager.editorState.nodes.single().topLeftWorld.x, 0.0)
        assertEquals(initial.nodes, manager.undo().editorState.nodes)
    }

    @Test
    fun textSessionIsOneIntentAndUndoWhileEditingRevertsWholeSession() {
        val initial = stateWithNodes(1)
        var manager = CommandManager.start(initial).beginTextTransaction(nodeId(1))
        val text = "完整的一次编辑"
        text.indices.forEach { index ->
            manager = manager.updateTextTransaction(nodeId(1), text.take(index + 1))
        }
        val undone = manager.undo()

        assertEquals("", undone.editorState.nodes.single().text)
        assertNull(undone.editorState.editingNodeId)
        assertEquals(0, undone.undoCount)
        assertEquals(1, undone.redoCount)
        assertEquals(text, undone.redo().editorState.nodes.single().text)
    }

    @Test
    fun redoIsDisabledDuringTextEditing() {
        val initial = stateWithNodes(1)
        val withRedo = CommandManager.start(initial)
            .commit(initial.updateNodeText(nodeId(1), "saved"))
            .undo()
        val editing = withRedo.beginTextTransaction(nodeId(1))

        assertFalse(editing.canRedo)
        assertEquals(editing.editorState, editing.redo().editorState)
    }

    @Test
    fun undoRedoPreserveCurrentCanvasTransform() {
        val initial = stateWithNodes(1)
        val changed = initial.updateNodeText(nodeId(1), "history")
        val transform = CanvasTransform(
            scale = 2.0,
            offset = CanvasPoint(123.0, -75.0),
        )
        val manager = CommandManager.start(initial)
            .commit(changed)
            .replaceTransient(changed.copy(canvasTransform = transform))

        val undone = manager.undo()
        val redone = undone.redo()
        assertEquals(transform, undone.editorState.canvasTransform)
        assertEquals(transform, redone.editorState.canvasTransform)
    }

    @Test
    fun reverseConnectionGeometryIsAtomic() {
        val base = stateWithNodes(2)
        val bounds = nodeBounds(base)
        val forward = (base.connectNodes(nodeId(1), nodeId(2), bounds) as GraphEditResult.Applied).state
        val reverse = (forward.connectNodes(nodeId(2), nodeId(1), bounds) as GraphEditResult.Applied).state
        val manager = CommandManager.start(forward).commit(reverse)
        val undone = manager.undo().editorState

        assertEquals(1, undone.edges.size)
        assertNull(undone.edges.single().controlPoint)
        val redone = manager.undo().redo().editorState
        assertEquals(reverse.edges, redone.edges)
        assertTrue(redone.edges.all { it.controlPoint != null })
    }

    @Test
    fun cascadingDeleteAndInsertionAreAtomic() {
        val base = stateWithNodes(3)
        val first = (base.connectNodes(nodeId(1), nodeId(2)) as GraphEditResult.Applied).state
        val connected = (first.connectNodes(nodeId(2), nodeId(3)) as GraphEditResult.Applied).state
        val selected = connected.selectNode(nodeId(2))
        val deleted = (selected.confirmDeleteNode(nodeId(2)) as GraphEditResult.Applied).state
        val deletion = CommandManager.start(selected).commit(deleted)

        assertTrue(deletion.editorState.edges.isEmpty())
        assertEquals(selected.nodes, deletion.undo().editorState.nodes)
        assertEquals(selected.edges, deletion.undo().editorState.edges)

        val insertionBase = stateWithNodes(2, spacing = 600.0)
        val bounds = nodeBounds(insertionBase)
        val edgeState = (insertionBase.connectNodes(nodeId(1), nodeId(2)) as GraphEditResult.Applied).state
        val inserted = edgeState.insertNodeIntoEdge(
            edgeId = edgeState.edges.single().id,
            nodeBounds = bounds,
            newNodeWidthWorld = 100.0,
            newNodeHeightWorld = 80.0,
            clearanceWorld = 10.0,
        ) as GraphEditResult.Applied
        val insertion = CommandManager.start(edgeState).commit(inserted.state)
        assertEquals(3, insertion.editorState.nodes.size)
        assertEquals(2, insertion.editorState.edges.size)
        assertEquals(edgeState.nodes, insertion.undo().editorState.nodes)
        assertEquals(edgeState.edges, insertion.undo().editorState.edges)
        assertEquals(inserted.state.edges, insertion.undo().redo().editorState.edges)
    }

    @Test
    fun widthGestureDuringTextSessionCreatesIndependentHistoryEntries() {
        val initial = stateWithNodes(1).beginEditing(nodeId(1))
        var manager = CommandManager.start(initial)
            .updateTextTransaction(nodeId(1), "文字")
            .beginPointerTransaction()
        manager = manager.updatePointerTransaction(
            manager.editorState.resizeNodeByScreenDelta(nodeId(1), 80.0, 50.0, 500.0),
        ).commitPointerTransaction()
        val widthAfterGesture = manager.editorState.nodes.single().widthWorld
        manager = manager.finishTextTransaction()

        assertEquals(2, manager.undoCount)
        val undoText = manager.undo()
        assertEquals("", undoText.editorState.nodes.single().text)
        assertEquals(widthAfterGesture, undoText.editorState.nodes.single().widthWorld, 0.0)

        val undoWidth = undoText.undo()
        assertEquals(initial.nodes.single().widthWorld, undoWidth.editorState.nodes.single().widthWorld, 0.0)
        val redoWidth = undoWidth.redo()
        assertEquals(widthAfterGesture, redoWidth.editorState.nodes.single().widthWorld, 0.0)
        assertEquals("", redoWidth.editorState.nodes.single().text)
        val redoText = redoWidth.redo()
        assertEquals("文字", redoText.editorState.nodes.single().text)
        assertEquals(widthAfterGesture, redoText.editorState.nodes.single().widthWorld, 0.0)
    }

    private fun stateWithNodes(count: Int, spacing: Double = 200.0): EditorState = EditorState(
        nodes = (1..count).map { value ->
            PlotNode(
                id = nodeId(value),
                topLeftWorld = CanvasPoint((value - 1) * spacing, 0.0),
                widthWorld = 100.0,
            )
        },
        nextNodeIdValue = count + 1L,
    )

    private fun nodeBounds(state: EditorState): Map<PlotNodeId, WorldRect> = state.nodes.associate {
        it.id to WorldRect(
            left = it.topLeftWorld.x,
            top = it.topLeftWorld.y,
            right = it.topLeftWorld.x + it.widthWorld,
            bottom = it.topLeftWorld.y + 100.0,
        )
    }

    private fun nodeId(value: Int): PlotNodeId = PlotNodeId(value.toLong())
}
