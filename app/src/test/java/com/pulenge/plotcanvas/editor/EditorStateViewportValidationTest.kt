package com.pulenge.plotcanvas.editor

import com.pulenge.plotcanvas.canvas.CanvasPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class EditorStateViewportValidationTest {
    @Test
    fun viewportAndSelectionChangesReuseCompletedGraphValidation() {
        val nodes = List(NodeCount) { index ->
            PlotNode(
                id = PlotNodeId(index + 1L),
                topLeftWorld = CanvasPoint(index * 20.0, index * 30.0),
                text = "剧情".repeat(100),
                widthWorld = 360.0,
            )
        }
        val edges = buildList {
            repeat(NodeCount) { index ->
                add(
                    PlotEdge(
                        id = PlotEdgeId(size + 1L),
                        sourceNodeId = nodes[index].id,
                        targetNodeId = nodes[(index + 1) % NodeCount].id,
                    ),
                )
                add(
                    PlotEdge(
                        id = PlotEdgeId(size + 1L),
                        sourceNodeId = nodes[index].id,
                        targetNodeId = nodes[(index + 2) % NodeCount].id,
                    ),
                )
            }
        }
        val initial = EditorState(
            nodes = nodes,
            edges = edges,
            nextNodeIdValue = NodeCount + 1L,
            nextEdgeIdValue = edges.size + 1L,
        )

        var current = initial
        repeat(240) { sample ->
            val next = current.applyCanvasGesture(
                screenFocus = CanvasPoint(540.0, 960.0),
                pan = CanvasPoint(1.0 + sample / 100.0, -0.75),
                zoomFactor = if (sample % 2 == 0) 1.001 else 0.999,
            )
            assertTrue(current.sharesValidatedGraphWith(next))
            current = next
        }
        val selected = current.selectNode(nodes[10].id)
        assertTrue(current.sharesValidatedGraphWith(selected))
        assertEquals(nodes, selected.nodes)
        assertEquals(edges, selected.edges)

        val structurallyChanged = selected.moveNodeByWorldDelta(nodes[10].id, CanvasPoint(8.0, -4.0))
        assertFalse(selected.sharesValidatedGraphWith(structurallyChanged))
    }

    @Test
    fun structuralChangesStillRunCompleteInvariantValidation() {
        val first = PlotNode(PlotNodeId(1L), CanvasPoint.Zero, "", 320.0)
        val second = PlotNode(PlotNodeId(2L), CanvasPoint(500.0, 0.0), "", 320.0)
        val edge = PlotEdge(PlotEdgeId(1L), first.id, second.id)

        assertThrows(IllegalArgumentException::class.java) {
            EditorState(
                nodes = listOf(first),
                edges = listOf(edge),
                nextNodeIdValue = 2L,
                nextEdgeIdValue = 2L,
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            EditorState(
                nodes = listOf(first, second),
                edges = listOf(edge, edge.copy(id = PlotEdgeId(2L))),
                nextNodeIdValue = 3L,
                nextEdgeIdValue = 3L,
            )
        }
    }
}

private const val NodeCount = 250

