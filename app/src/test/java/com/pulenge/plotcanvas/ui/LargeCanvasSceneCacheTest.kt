package com.pulenge.plotcanvas.ui

import com.pulenge.plotcanvas.canvas.CanvasPoint
import com.pulenge.plotcanvas.canvas.CanvasTransform
import com.pulenge.plotcanvas.editor.EdgeControlPoint
import com.pulenge.plotcanvas.editor.EdgeNoteAnchor
import com.pulenge.plotcanvas.editor.EdgePathGeometry
import com.pulenge.plotcanvas.editor.MeasuredNodeHeight
import com.pulenge.plotcanvas.editor.PlotEdge
import com.pulenge.plotcanvas.editor.PlotEdgeColor
import com.pulenge.plotcanvas.editor.PlotEdgeId
import com.pulenge.plotcanvas.editor.PlotNodeId
import com.pulenge.plotcanvas.editor.PlotNode
import com.pulenge.plotcanvas.editor.ScreenRect
import com.pulenge.plotcanvas.editor.UnmeasuredNodeBoundsPolicy
import com.pulenge.plotcanvas.editor.WorldRect
import com.pulenge.plotcanvas.editor.edgePathWorldAabb
import com.pulenge.plotcanvas.editor.nodeMeasurementCacheKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class LargeCanvasSceneCacheTest {
    @Test
    fun renderBoundsKeepLastMeasuredHeightUntilEditedTextIsRemeasured() {
        val original = PlotNode(
            id = PlotNodeId(1L),
            topLeftWorld = CanvasPoint(10.0, 20.0),
            text = "剧情文字".repeat(40),
            widthWorld = 300.0,
        )
        val measurement = MeasuredNodeHeight(
            key = requireNotNull(nodeMeasurementCacheKey(original, layoutRevision = 1L)),
            heightWorld = 180.0,
        )
        val edited = original.copy(text = original.text.dropLast(1))
        val policy = UnmeasuredNodeBoundsPolicy(
            minimumHeightWorld = 72.0,
            lineHeightUpperBoundWorld = 32.0,
            verticalDecorationUpperBoundWorld = 48.0,
        )

        val renderBounds = NodeLayoutBoundsCache().resolve(
            nodes = listOf(edited),
            measuredHeights = mapOf(edited.id to measurement),
            policy = policy,
            layoutRevision = 1L,
            preferLastMeasuredHeight = true,
        ).getValue(edited.id)
        val conservativeVisibilityBounds = NodeLayoutBoundsCache().resolve(
            nodes = listOf(edited),
            measuredHeights = mapOf(edited.id to measurement),
            policy = policy,
            layoutRevision = 1L,
        ).getValue(edited.id)

        assertEquals(180.0, renderBounds.height, 0.0)
        assertTrue(conservativeVisibilityBounds.height > renderBounds.height)
    }

    @Test
    fun worldViewportUsesTheInverseCanvasTransform() {
        val viewport = worldViewport(
            viewportScreen = ScreenRect(100.0, 200.0, 500.0, 800.0),
            transform = CanvasTransform(offset = CanvasPoint(20.0, 40.0), scale = 2.0),
        )

        assertEquals(WorldRect(40.0, 80.0, 240.0, 380.0), viewport)
    }

    @Test
    fun edgeCacheReusesUnchangedGeometryAndInvalidatesOnlyChangedBounds() {
        val first = PlotNodeId(1L)
        val second = PlotNodeId(2L)
        val third = PlotNodeId(3L)
        val edges = listOf(
            PlotEdge(PlotEdgeId(1L), first, second),
            PlotEdge(PlotEdgeId(2L), second, third, EdgeControlPoint(CanvasPoint(430.0, 50.0))),
        )
        val bounds = linkedMapOf(
            first to WorldRect(0.0, 0.0, 100.0, 80.0),
            second to WorldRect(250.0, 0.0, 350.0, 80.0),
            third to WorldRect(500.0, 0.0, 600.0, 80.0),
        )
        val cache = EdgeGeometryCache()
        val initial = cache.resolve(edges, bounds)

        val unchanged = cache.resolve(edges, bounds.toMap())
        assertSame(initial[0], unchanged[0])
        assertSame(initial[1], unchanged[1])

        val moved = bounds.toMutableMap().also {
            it[first] = WorldRect(10.0, 20.0, 110.0, 100.0)
        }
        val updated = cache.resolve(edges, moved)
        assertNotSame(initial[0], updated[0])
        assertSame(initial[1], updated[1])
    }

    @Test
    fun edgeCacheRefreshesNonGeometryContentWithoutRebuildingThePath() {
        val first = PlotNodeId(1L)
        val second = PlotNodeId(2L)
        val edge = PlotEdge(PlotEdgeId(1L), first, second)
        val bounds = mapOf(
            first to WorldRect(0.0, 0.0, 100.0, 80.0),
            second to WorldRect(250.0, 0.0, 350.0, 80.0),
        )
        val cache = EdgeGeometryCache()
        val initial = cache.resolve(listOf(edge), bounds).single()

        val changed = edge.copy(
            color = PlotEdgeColor.Purple,
            relationshipText = "new relationship",
        )
        val refreshed = cache.resolve(listOf(changed), bounds).single()

        assertNotSame(initial, refreshed)
        assertSame(initial.path, refreshed.path)
        assertEquals(changed, refreshed.edge)
    }

    @Test
    fun controlDraftReplacesOnlyItsDisplayedEdge() {
        val first = PlotNodeId(1L)
        val second = PlotNodeId(2L)
        val third = PlotNodeId(3L)
        val edges = listOf(
            PlotEdge(PlotEdgeId(1L), first, second),
            PlotEdge(PlotEdgeId(2L), second, third),
        )
        val bounds = mapOf(
            first to WorldRect(0.0, 0.0, 100.0, 80.0),
            second to WorldRect(250.0, 0.0, 350.0, 80.0),
            third to WorldRect(500.0, 0.0, 600.0, 80.0),
        )
        val base = EdgeGeometryCache().resolve(edges, bounds)

        val displayed = edgeGeometriesWithDraft(
            base = base,
            nodeBoundsWorld = bounds,
            draft = EdgeControlDraft(PlotEdgeId(1L), CanvasPoint(170.0, 180.0)),
        )

        assertNotSame(base[0], displayed[0])
        assertSame(base[1], displayed[1])
    }

    @Test
    fun visibilityCandidateCacheReusesEqualPathsAndPreservesRequestedOrder() {
        val scene = visibilityScene()
        val geometries = EdgeGeometryCache().resolve(scene.edges, scene.bounds)
        val cache = EdgeVisibilityCandidateCache()
        val initial = cache.resolve(geometries)
        val equalGeometries = geometries.map { geometry ->
            geometry.copy(
                path = when (val path = geometry.path) {
                    is EdgePathGeometry.Straight -> path.copy(segment = path.segment.copy())
                    is EdgePathGeometry.Quadratic -> path.copy(curve = path.curve.copy())
                },
            )
        }

        val unchanged = cache.resolve(equalGeometries)
        initial.indices.forEach { index ->
            assertNotSame(geometries[index].path, equalGeometries[index].path)
            assertSame(initial[index], unchanged[index])
            assertSame(initial[index].pathBoundsWorld, unchanged[index].pathBoundsWorld)
        }
        val reversed = cache.resolve(equalGeometries.reversed())
        assertEquals(initial.map { it.edgeId }.reversed(), reversed.map { it.edgeId })
        assertSame(initial[1], reversed[0])
        assertSame(initial[0], reversed[1])
    }

    @Test
    fun visibilityCandidateCacheReusesPathAcrossColorRelationshipAndNoteChanges() {
        val scene = visibilityScene()
        val geometryCache = EdgeGeometryCache()
        val candidateCache = EdgeVisibilityCandidateCache()
        val initialGeometry = geometryCache.resolve(scene.edges, scene.bounds)
        val initial = candidateCache.resolve(initialGeometry)
        val updatedEdge = scene.edges[0].copy(
            color = PlotEdgeColor.Purple,
            relationshipText = "changed relationship",
            detailNote = "Detailed content\nwith another line",
            noteAnchor = EdgeNoteAnchor(0.72),
        )
        val updatedGeometry = geometryCache.resolve(listOf(updatedEdge, scene.edges[1]), scene.bounds)
        val updated = candidateCache.resolve(updatedGeometry)

        assertNotSame(initialGeometry[0], updatedGeometry[0])
        assertEquals(updatedEdge, updatedGeometry[0].edge)
        assertSame(initialGeometry[0].path, updatedGeometry[0].path)
        assertSame(initial[0], updated[0])
        assertSame(initial[1], updated[1])
    }

    @Test
    fun visibilityCandidateCacheInvalidatesChangedDimensionsPositionAndEndpointGeometry() {
        val scene = visibilityScene()
        val sourceId = scene.edges[0].sourceNodeId
        val source = scene.bounds.getValue(sourceId)
        val changedBounds = listOf(
            source.copy(right = source.right + 40.0),
            source.copy(bottom = source.bottom + 60.0),
            source.copy(
                left = source.left - 30.0,
                top = source.top - 20.0,
                right = source.right - 30.0,
                bottom = source.bottom - 20.0,
            ),
        )
        changedBounds.forEach { nextSource ->
            val geometryCache = EdgeGeometryCache()
            val candidateCache = EdgeVisibilityCandidateCache()
            val initial = candidateCache.resolve(geometryCache.resolve(scene.edges, scene.bounds))
            val nextBounds = scene.bounds + (sourceId to nextSource)
            val changed = candidateCache.resolve(geometryCache.resolve(scene.edges, nextBounds))

            assertNotSame("source=$nextSource", initial[0], changed[0])
            assertTrue(initial[0].path != changed[0].path)
            assertEquals(edgePathWorldAabb(requireNotNull(changed[0].path)), changed[0].pathBoundsWorld)
            assertSame(initial[1], changed[1])
        }

        val geometryCache = EdgeGeometryCache()
        val candidateCache = EdgeVisibilityCandidateCache()
        val initial = candidateCache.resolve(geometryCache.resolve(scene.edges, scene.bounds))
        val redirectedEdge = scene.edges[0].copy(targetNodeId = scene.edges[1].targetNodeId)
        val redirected = candidateCache.resolve(
            geometryCache.resolve(listOf(redirectedEdge, scene.edges[1]), scene.bounds),
        )
        assertEquals(initial[0].edgeId, redirected[0].edgeId)
        assertNotSame(initial[0], redirected[0])
        assertTrue(initial[0].path != redirected[0].path)
        assertSame(initial[1], redirected[1])
    }

    @Test
    fun visibilityCandidateCacheTracksRemeasuredNodeHeightWithoutStaleBounds() {
        val scene = visibilityScene()
        val nodes = scene.bounds.map { (id, bounds) ->
            PlotNode(id, CanvasPoint(bounds.left, bounds.top), "剧情文字", bounds.width)
        }
        val policy = UnmeasuredNodeBoundsPolicy(72.0, 32.0, 24.0)
        val measurements = nodes.associate { node ->
            node.id to MeasuredNodeHeight(requireNotNull(nodeMeasurementCacheKey(node, 1L)), 80.0)
        }
        val boundsCache = NodeLayoutBoundsCache()
        val geometryCache = EdgeGeometryCache()
        val candidateCache = EdgeVisibilityCandidateCache()
        val firstBounds = boundsCache.resolve(nodes, measurements, policy, 1L)
        val initial = candidateCache.resolve(geometryCache.resolve(scene.edges, firstBounds))
        val sourceId = scene.edges[0].sourceNodeId
        val updatedMeasurements = measurements + (
            sourceId to measurements.getValue(sourceId).copy(heightWorld = 180.0)
        )
        val nextBounds = boundsCache.resolve(nodes, updatedMeasurements, policy, 1L)
        val updated = candidateCache.resolve(geometryCache.resolve(scene.edges, nextBounds))

        assertEquals(180.0, nextBounds.getValue(sourceId).height, 0.0)
        assertNotSame(initial[0], updated[0])
        assertTrue(initial[0].path != updated[0].path)
        assertEquals(edgePathWorldAabb(requireNotNull(updated[0].path)), updated[0].pathBoundsWorld)
        assertSame(initial[1], updated[1])
    }

    @Test
    fun visibilityCandidateCacheFollowsControlDraftCancellationAndCommit() {
        val scene = visibilityScene()
        val geometryCache = EdgeGeometryCache()
        val candidateCache = EdgeVisibilityCandidateCache()
        val base = geometryCache.resolve(scene.edges, scene.bounds)
        val initial = candidateCache.resolve(base)
        val draft = EdgeControlDraft(scene.edges[0].id, CanvasPoint(170.0, 260.0))
        val previewGeometry = edgeGeometriesWithDraft(base, scene.bounds, draft)
        val preview = candidateCache.resolve(previewGeometry)

        assertNotSame(initial[0], preview[0])
        assertTrue(initial[0].path != preview[0].path)
        assertSame(initial[1], preview[1])
        assertEquals(scene.edges[0], previewGeometry[0].edge)
        assertNull(scene.edges[0].controlPoint)

        val cancelled = candidateCache.resolve(edgeGeometriesWithDraft(base, scene.bounds, null))
        assertNotSame(preview[0], cancelled[0])
        assertEquals(initial[0], cancelled[0])
        assertEquals(initial[0].pathBoundsWorld, cancelled[0].pathBoundsWorld)
        assertSame(initial[1], cancelled[1])

        val secondPreview = candidateCache.resolve(edgeGeometriesWithDraft(base, scene.bounds, draft))
        val committedEdge = scene.edges[0].copy(controlPoint = EdgeControlPoint(draft.positionWorld))
        val committedGeometry = geometryCache.resolve(listOf(committedEdge, scene.edges[1]), scene.bounds)
        val committed = candidateCache.resolve(committedGeometry)

        assertEquals(committedEdge, committedGeometry[0].edge)
        assertEquals(preview[0].path, committed[0].path)
        assertSame(secondPreview[0], committed[0])
        assertEquals(edgePathWorldAabb(requireNotNull(committed[0].path)), committed[0].pathBoundsWorld)
        assertSame(initial[1], committed[1])
    }

    @Test
    fun visibilityCandidateCacheDropsRemovedEdgesBeforeTheirIdsReappear() {
        val scene = visibilityScene()
        val geometries = EdgeGeometryCache().resolve(scene.edges, scene.bounds)
        val cache = EdgeVisibilityCandidateCache()
        val initial = cache.resolve(geometries)
        val remaining = cache.resolve(listOf(geometries[1]))

        assertEquals(listOf(initial[1].edgeId), remaining.map { it.edgeId })
        assertSame(initial[1], remaining.single())
        val restored = cache.resolve(geometries)
        assertNotSame(initial[0], restored[0])
        assertEquals(initial[0], restored[0])
        assertSame(initial[1], restored[1])

        assertTrue(cache.resolve(emptyList()).isEmpty())
        val afterEmpty = cache.resolve(geometries)
        restored.indices.forEach { index ->
            assertNotSame(restored[index], afterEmpty[index])
            assertEquals(restored[index], afterEmpty[index])
        }
    }
}

private data class VisibilityScene(
    val edges: List<PlotEdge>,
    val bounds: Map<PlotNodeId, WorldRect>,
)

private fun visibilityScene(): VisibilityScene {
    val first = PlotNodeId(1L)
    val second = PlotNodeId(2L)
    val third = PlotNodeId(3L)
    return VisibilityScene(
        edges = listOf(
            PlotEdge(PlotEdgeId(8L), first, second),
            PlotEdge(PlotEdgeId(3L), second, third, EdgeControlPoint(CanvasPoint(430.0, -100.0))),
        ),
        bounds = linkedMapOf(
            first to WorldRect(0.0, 0.0, 100.0, 80.0),
            second to WorldRect(250.0, 100.0, 350.0, 180.0),
            third to WorldRect(500.0, 30.0, 600.0, 110.0),
        ),
    )
}
