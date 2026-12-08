package com.pulenge.plotcanvas.project

import com.pulenge.plotcanvas.canvas.CanvasPoint
import com.pulenge.plotcanvas.canvas.CanvasTransform
import com.pulenge.plotcanvas.editor.EdgeControlPoint
import com.pulenge.plotcanvas.editor.EdgeNoteAnchor
import com.pulenge.plotcanvas.editor.EditorState
import com.pulenge.plotcanvas.editor.PlotEdge
import com.pulenge.plotcanvas.editor.PlotEdgeColor
import com.pulenge.plotcanvas.editor.PlotEdgeId
import com.pulenge.plotcanvas.editor.PlotNode
import com.pulenge.plotcanvas.editor.PlotNodeId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BoardSnapshotTest {
    @Test
    fun snapshotKeepsAllGraphFieldsOrderHighWaterAndViewportButDropsSessionTransients() {
        val nodes = listOf(
            PlotNode(PlotNodeId(7), CanvasPoint(12.5, -4.0), "第一章", 180.0),
            PlotNode(PlotNodeId(11), CanvasPoint(400.0, 80.0), "第二章", 220.0),
        )
        val edges = listOf(
            PlotEdge(
                id = PlotEdgeId(9),
                sourceNodeId = PlotNodeId(7),
                targetNodeId = PlotNodeId(11),
                controlPoint = EdgeControlPoint(CanvasPoint(220.0, 40.0)),
                color = PlotEdgeColor.Purple,
                relationshipText = "导致",
                detailNote = "多行\n详细备注",
                noteAnchor = EdgeNoteAnchor(0.72),
            ),
        )
        val editor = EditorState(
            nodes = nodes,
            edges = edges,
            selectedEdgeId = PlotEdgeId(9),
            canvasTransform = CanvasTransform(CanvasPoint(-80.0, 36.0), 1.75),
            nextNodeIdValue = 12,
            nextEdgeIdValue = 10,
        )

        val snapshot = editor.toBoardSnapshot(BoardId("board-1"))
        val restored = snapshot.validatedEditorState()

        assertEquals(nodes, restored.nodes)
        assertEquals(edges, restored.edges)
        assertEquals(editor.canvasTransform, restored.canvasTransform)
        assertEquals(12, restored.nextNodeIdValue)
        assertEquals(10, restored.nextEdgeIdValue)
        assertNull(restored.selectedNodeId)
        assertNull(restored.selectedEdgeId)
        assertNull(restored.editingNodeId)
    }
}
