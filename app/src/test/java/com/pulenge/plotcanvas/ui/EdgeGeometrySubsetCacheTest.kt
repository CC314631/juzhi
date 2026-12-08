package com.pulenge.plotcanvas.ui

import com.pulenge.plotcanvas.canvas.CanvasPoint
import com.pulenge.plotcanvas.editor.EdgeControlPoint
import com.pulenge.plotcanvas.editor.PlotEdge
import com.pulenge.plotcanvas.editor.PlotEdgeId
import com.pulenge.plotcanvas.editor.PlotNode
import com.pulenge.plotcanvas.editor.PlotNodeId
import com.pulenge.plotcanvas.editor.WorldAabb
import com.pulenge.plotcanvas.editor.WorldRect
import com.pulenge.plotcanvas.editor.edgePathBetween
import com.pulenge.plotcanvas.editor.prepareCoarseEdgeVisibilityCandidates
import com.pulenge.plotcanvas.editor.queryCoarseEdgeVisibilityCandidates
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class EdgeGeometrySubsetCacheTest {
    @Test
    fun subsetResolvesOnlyRequestedEndpointsAndKeepsGraphOrder() {
        val scene = subsetScene()
        val reads = ArrayList<PlotNodeId>()
        val trackingBounds = object : Map<PlotNodeId, WorldRect> by scene.bounds {
            override fun get(key: PlotNodeId): WorldRect? {
                reads.add(key)
                return scene.bounds[key]
            }
        }
        val selected = setOf(scene.edges[1].id)

        val result = EdgeGeometryCache().resolve(scene.edges, trackingBounds, selected)

        assertEquals(listOf(scene.edges[1].id), result.map { it.edge.id })
        assertEquals(listOf(scene.edges[1].sourceNodeId, scene.edges[1].targetNodeId), reads)
        val reversedIds = linkedSetOf(scene.edges[1].id, scene.edges[0].id)
        assertEquals(
            scene.edges.map { it.id },
            EdgeGeometryCache().resolve(scene.edges, scene.bounds, reversedIds).map { it.edge.id },
        )
    }

    @Test
    fun repeatedQueriesOfSameImmutableListDoNotRepeatWholeGraphPruningScan() {
        val scene = subsetScene()
        val observed = ObservedEdgeList(scene.edges)
        val cache = EdgeGeometryCache()
        cache.resolve(observed, scene.bounds, setOf(scene.edges[0].id))
        assertEquals(2, observed.iteratorCount)

        repeat(10) {
            cache.resolve(observed, scene.bounds, setOf(scene.edges[it % 2].id))
        }
        assertEquals(12, observed.iteratorCount)

        val replacement = ObservedEdgeList(scene.edges)
        cache.resolve(replacement, scene.bounds, emptySet())
        assertEquals(2, replacement.iteratorCount)
    }

    @Test
    fun viewportSubsetsDoNotEvictUnvisitedLiveGeometryAndDefaultResolveStaysComplete() {
        val scene = subsetScene()
        val cache = EdgeGeometryCache()
        val initial = cache.resolve(scene.edges, scene.bounds)

        assertTrue(cache.resolve(scene.edges, scene.bounds, emptySet()).isEmpty())
        val first = cache.resolve(scene.edges, scene.bounds, setOf(scene.edges[0].id)).single()
        val second = cache.resolve(scene.edges, scene.bounds, setOf(scene.edges[1].id)).single()
        assertSame(initial[0], first)
        assertSame(initial[1], second)
        val complete = cache.resolve(scene.edges, scene.bounds)
        initial.indices.forEach { assertSame(initial[it], complete[it]) }
    }

    @Test
    fun returningOffscreenGeometryUsesCurrentBoundsRatherThanItsRetainedOldPath() {
        val scene = subsetScene()
        val cache = EdgeGeometryCache()
        val initial = cache.resolve(scene.edges, scene.bounds)
        val sourceId = scene.edges[0].sourceNodeId
        val currentBounds = scene.bounds + (sourceId to WorldRect(30.0, 50.0, 130.0, 250.0))

        cache.resolve(scene.edges, currentBounds, setOf(scene.edges[1].id))
        val returned = cache.resolve(scene.edges, currentBounds, setOf(scene.edges[0].id)).single()

        assertNotSame(initial[0], returned)
        assertTrue(initial[0].path != returned.path)
        assertEquals(
            requireNotNull(
                edgePathBetween(
                    currentBounds.getValue(sourceId),
                    currentBounds.getValue(scene.edges[0].targetNodeId),
                    scene.edges[0].controlPoint,
                ),
            ).first,
            returned.path,
        )
        assertSame(initial[1], cache.resolve(scene.edges, currentBounds, setOf(scene.edges[1].id)).single())
    }

    @Test
    fun removedEdgesArePrunedEvenWhenNoGeometryIsRequested() {
        val scene = subsetScene()
        val cache = EdgeGeometryCache()
        val initial = cache.resolve(scene.edges, scene.bounds)

        cache.resolve(listOf(scene.edges[1]), scene.bounds, emptySet())
        val restored = cache.resolve(scene.edges, scene.bounds)

        assertNotSame(initial[0], restored[0])
        assertEquals(initial[0], restored[0])
        assertSame(initial[1], restored[1])
    }

    @Test
    fun everySemanticTierAndReadableSelectedExceptionRefreshesSubsetGeometry() {
        val scene = subsetScene()
        val nodes = scene.bounds.map { (id, bounds) ->
            PlotNode(id, CanvasPoint(bounds.left, bounds.top), "剧情".repeat(40), bounds.width)
        }
        val fullBounds = scene.bounds.mapValues { (_, rect) -> rect.copy(bottom = rect.top + 320.0) }
        val cache = EdgeGeometryCache()
        val edge = scene.edges[0]
        var previous: EdgeRenderGeometry? = null
        val tiers = listOf(
            CanvasSemanticZoom.Readable,
            CanvasSemanticZoom.Preview,
            CanvasSemanticZoom.Overview,
        )
        for (tier in tiers) {
            val semanticBounds = semanticNodeBounds(
                nodes, fullBounds, tier, null, null, 100.0, 56.0,
            )
            val result = cache.resolve(scene.edges, semanticBounds, setOf(edge.id)).single()
            assertEquals(
                requireNotNull(
                    edgePathBetween(
                        semanticBounds.getValue(edge.sourceNodeId),
                        semanticBounds.getValue(edge.targetNodeId),
                        edge.controlPoint,
                    ),
                ).first,
                result.path,
            )
            previous?.let { assertNotSame(it, result) }
            previous = result
        }

        val selectedBounds = semanticNodeBounds(
            nodes, fullBounds, CanvasSemanticZoom.Overview, edge.sourceNodeId, null, 100.0, 56.0,
        )
        assertEquals(320.0, selectedBounds.getValue(edge.sourceNodeId).height, 0.0)
        val prepared = prepareCoarseEdgeVisibilityCandidates(scene.edges, selectedBounds)
        val farQuery = WorldAabb(10_000.0, 10_000.0, 11_000.0, 11_000.0)
        val candidates = requireNotNull(queryCoarseEdgeVisibilityCandidates(prepared, farQuery))
        assertTrue(candidates.isEmpty())
        val pinned = candidates + edge.id
        val selected = cache.resolve(scene.edges, selectedBounds, pinned).single()
        assertEquals(edge.id, selected.edge.id)
        assertNotSame(previous, selected)
        assertEquals(
            requireNotNull(
                edgePathBetween(
                    selectedBounds.getValue(edge.sourceNodeId),
                    selectedBounds.getValue(edge.targetNodeId),
                    edge.controlPoint,
                ),
            ).first,
            selected.path,
        )
    }
}

private class ObservedEdgeList(private val source: List<PlotEdge>) : List<PlotEdge> by source {
    var iteratorCount: Int = 0
        private set

    override fun iterator(): Iterator<PlotEdge> {
        iteratorCount += 1
        return source.iterator()
    }
}

private data class SubsetScene(
    val edges: List<PlotEdge>,
    val bounds: Map<PlotNodeId, WorldRect>,
)

private fun subsetScene(): SubsetScene {
    val first = PlotNodeId(1L)
    val second = PlotNodeId(2L)
    val third = PlotNodeId(3L)
    return SubsetScene(
        edges = listOf(
            PlotEdge(PlotEdgeId(8L), first, second),
            PlotEdge(PlotEdgeId(3L), second, third, EdgeControlPoint(CanvasPoint(480.0, -180.0))),
        ),
        bounds = linkedMapOf(
            first to WorldRect(0.0, 0.0, 100.0, 80.0),
            second to WorldRect(300.0, 100.0, 400.0, 180.0),
            third to WorldRect(650.0, 30.0, 750.0, 110.0),
        ),
    )
}
