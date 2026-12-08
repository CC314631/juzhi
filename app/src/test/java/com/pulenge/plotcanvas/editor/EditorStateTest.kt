package com.pulenge.plotcanvas.editor

import com.pulenge.plotcanvas.canvas.CanvasPoint
import com.pulenge.plotcanvas.canvas.CanvasTransform
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class EditorStateTest {
    @Test
    fun doubleTapScreenPositionCreatesAtConvertedWorldTopLeft() {
        val state = EditorState(
            canvasTransform = CanvasTransform(
                offset = CanvasPoint(x = 40.0, y = -20.0),
                scale = 2.0,
            ),
        )

        val created = state.createNodeAtScreen(
            screenTopLeft = CanvasPoint(x = 240.0, y = 180.0),
            effectiveViewportWidthPx = 900.0,
        )

        val node = created.nodes.single()
        assertPointEquals(CanvasPoint(x = 100.0, y = 100.0), node.topLeftWorld)
        assertEquals(300.0, node.widthWorld, TOLERANCE)
        assertEquals(node.id, created.selectedNodeId)
        assertEquals(node.id, created.editingNodeId)
    }

    @Test
    fun fixedButtonCreatesNodeCenteredInEffectiveViewport() {
        val state = EditorState(
            canvasTransform = CanvasTransform(
                offset = CanvasPoint(x = -100.0, y = 50.0),
                scale = 2.0,
            ),
        )
        val viewport = ScreenRect(left = 10.0, top = 20.0, right = 1010.0, bottom = 820.0)

        val created = state.createNodeAtViewportCenter(
            viewport = viewport,
            emptyNodeHeightWorld = 72.0,
        )

        val node = created.nodes.single()
        val expectedCenterWorld = state.canvasTransform.screenToWorld(viewport.center)
        assertEquals(1_000.0 / 3.0, node.widthWorld, TOLERANCE)
        assertPointEquals(
            CanvasPoint(
                x = expectedCenterWorld.x - node.widthWorld / 2.0,
                y = expectedCenterWorld.y - 36.0,
            ),
            node.topLeftWorld,
        )
    }

    @Test
    fun nodeWidthsUseScaleOneBaselineAndIgnoreCurrentScale() {
        val widths = listOf(0.5, 1.0, 2.0).map { scale ->
            EditorState(canvasTransform = CanvasTransform(scale = scale))
                .createNodeAtScreen(
                    screenTopLeft = CanvasPoint.Zero,
                    effectiveViewportWidthPx = 1_200.0,
                )
                .nodes
                .single()
                .widthWorld
        }

        assertEquals(listOf(400.0, 400.0, 400.0), widths)
        val policy = requireNotNull(nodeWidthPolicy(1_200.0))
        assertEquals(400.0, policy.defaultWidthWorld, TOLERANCE)
        assertEquals(300.0, policy.minWidthWorld, TOLERANCE)
        assertEquals(1_200.0, policy.maxWidthWorld, TOLERANCE)
    }

    @Test
    fun sessionIdsAreMonotonicUniqueAndNotReused() {
        val first = EditorState().createNodeAtScreen(CanvasPoint.Zero, 900.0)
        val second = first.createNodeAtScreen(CanvasPoint(x = 20.0, y = 30.0), 900.0)

        assertEquals(PlotNodeId(1L), second.nodes[0].id)
        assertEquals(PlotNodeId(2L), second.nodes[1].id)
        assertNotEquals(second.nodes[0].id, second.nodes[1].id)
        assertEquals(3L, second.nextNodeIdValue)
    }

    @Test
    fun screenDragConvertsToWorldDeltaAtRepresentativeScales() {
        listOf(0.5, 1.0, 2.0).forEach { scale ->
            val created = EditorState(canvasTransform = CanvasTransform(scale = scale))
                .createNodeAtScreen(CanvasPoint.Zero, 900.0)
            val nodeId = created.nodes.single().id

            val moved = created.moveNodeByScreenDelta(
                nodeId = nodeId,
                screenDelta = CanvasPoint(x = 60.0, y = -30.0),
            )

            assertPointEquals(
                CanvasPoint(x = 60.0 / scale, y = -30.0 / scale),
                moved.nodes.single().topLeftWorld,
            )
        }
    }

    @Test
    fun movingNodeChangesOnlyItsWorldPosition() {
        val created = EditorState()
            .createNodeAtScreen(CanvasPoint(x = 10.0, y = 20.0), 900.0)
        val node = created.nodes.single()
        val withText = created.updateNodeText(node.id, "Opening scene")

        val moved = withText.moveNodeByWorldDelta(
            nodeId = node.id,
            worldDelta = CanvasPoint(x = 15.0, y = -5.0),
        )

        val movedNode = moved.nodes.single()
        assertPointEquals(CanvasPoint(x = 25.0, y = 15.0), movedNode.topLeftWorld)
        assertEquals("Opening scene", movedNode.text)
        assertEquals(node.widthWorld, movedNode.widthWorld, TOLERANCE)
    }

    @Test
    fun resizingChangesOnlyWidthAndClampsAtBaselineMinimumAndMaximum() {
        val created = EditorState(canvasTransform = CanvasTransform(scale = 2.0))
            .createNodeAtScreen(CanvasPoint(x = 30.0, y = 40.0), 1_200.0)
        val node = created.nodes.single()
        val policy = requireNotNull(nodeWidthPolicy(1_200.0))

        val widened = created.resizeNodeByScreenDelta(
            nodeId = node.id,
            screenDeltaX = 100.0,
            minWidthWorld = policy.minWidthWorld,
            maxWidthWorld = policy.maxWidthWorld,
        )
        val maximized = widened.resizeNodeByScreenDelta(
            nodeId = node.id,
            screenDeltaX = 10_000.0,
            minWidthWorld = policy.minWidthWorld,
            maxWidthWorld = policy.maxWidthWorld,
        )
        val continuedPastMaximum = maximized.resizeNodeByScreenDelta(
            nodeId = node.id,
            screenDeltaX = 100.0,
            minWidthWorld = policy.minWidthWorld,
            maxWidthWorld = policy.maxWidthWorld,
        )
        val narrowed = continuedPastMaximum.resizeNodeByScreenDelta(
            nodeId = node.id,
            screenDeltaX = -10_000.0,
            minWidthWorld = policy.minWidthWorld,
            maxWidthWorld = policy.maxWidthWorld,
        )

        assertEquals(450.0, widened.nodes.single().widthWorld, TOLERANCE)
        assertEquals(policy.maxWidthWorld, maximized.nodes.single().widthWorld, TOLERANCE)
        assertEquals(maximized, continuedPastMaximum)
        assertEquals(policy.minWidthWorld, narrowed.nodes.single().widthWorld, TOLERANCE)
        assertPointEquals(node.topLeftWorld, narrowed.nodes.single().topLeftWorld)
        assertEquals(node.text, narrowed.nodes.single().text)
    }

    @Test
    fun invalidMovementAndResizeInputsLeaveStateUnchanged() {
        val created = EditorState().createNodeAtScreen(CanvasPoint.Zero, 900.0)
        val nodeId = created.nodes.single().id

        assertEquals(
            created,
            created.moveNodeByScreenDelta(
                nodeId = nodeId,
                screenDelta = CanvasPoint(x = Double.NaN, y = 0.0),
            ),
        )
        assertEquals(
            created,
            created.resizeNodeByScreenDelta(
                nodeId = nodeId,
                screenDeltaX = Double.POSITIVE_INFINITY,
                minWidthWorld = 225.0,
                maxWidthWorld = 900.0,
            ),
        )
    }

    @Test
    fun selectionAndEditingAlwaysHaveOneConsistentTarget() {
        val twoNodes = EditorState()
            .createNodeAtScreen(CanvasPoint.Zero, 900.0)
            .finishEditing(clearSelection = true)
            .createNodeAtScreen(CanvasPoint(x = 400.0, y = 300.0), 900.0)
        val firstId = twoNodes.nodes[0].id
        val secondId = twoNodes.nodes[1].id

        val editingFirst = twoNodes.beginEditing(firstId)
        val selectedSecond = editingFirst.selectNode(secondId)
        val editingSecond = selectedSecond.beginEditing(secondId)

        assertEquals(firstId, editingFirst.selectedNodeId)
        assertEquals(firstId, editingFirst.editingNodeId)
        assertEquals(secondId, selectedSecond.selectedNodeId)
        assertNull(selectedSecond.editingNodeId)
        assertEquals(secondId, editingSecond.selectedNodeId)
        assertEquals(secondId, editingSecond.editingNodeId)
    }

    @Test
    fun emptyTextSurvivesFinishingEditingAndClearingSelection() {
        val created = EditorState().createNodeAtScreen(CanvasPoint.Zero, 900.0)

        val finished = created.finishEditing(clearSelection = true)

        assertEquals(1, finished.nodes.size)
        assertEquals("", finished.nodes.single().text)
        assertNull(finished.selectedNodeId)
        assertNull(finished.editingNodeId)
    }

    @Test
    fun changingCanvasScaleDoesNotRewriteExistingNodeWidth() {
        val created = EditorState().createNodeAtScreen(CanvasPoint.Zero, 900.0)
        val originalWidth = created.nodes.single().widthWorld

        val zoomed = created.applyCanvasGesture(
            screenFocus = CanvasPoint(x = 200.0, y = 300.0),
            pan = CanvasPoint.Zero,
            zoomFactor = 2.0,
        )

        assertEquals(2.0, zoomed.canvasTransform.scale, TOLERANCE)
        assertEquals(originalWidth, zoomed.nodes.single().widthWorld, TOLERANCE)
    }

    private fun assertPointEquals(expected: CanvasPoint, actual: CanvasPoint) {
        assertEquals(expected.x, actual.x, TOLERANCE)
        assertEquals(expected.y, actual.y, TOLERANCE)
    }

    companion object {
        private const val TOLERANCE = 1e-9
    }
}
