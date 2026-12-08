package com.pulenge.plotcanvas.performance

import com.pulenge.plotcanvas.canvas.CanvasPoint
import com.pulenge.plotcanvas.editor.EdgeVisibilityCandidate
import com.pulenge.plotcanvas.editor.NodeVisibilityCandidate
import com.pulenge.plotcanvas.editor.PlotEdgeId
import com.pulenge.plotcanvas.editor.WorldRect
import com.pulenge.plotcanvas.editor.linearVisibleCandidates
import com.pulenge.plotcanvas.editor.pointOnEdgePath
import com.pulenge.plotcanvas.editor.toWorldAabb
import com.pulenge.plotcanvas.testing.M9GraphScale
import com.pulenge.plotcanvas.testing.M9LargeGraphFixture
import com.pulenge.plotcanvas.testing.M9LargeGraphFixtureFactory
import com.pulenge.plotcanvas.testing.M9RepresentativeGraphFixtureFactory
import com.pulenge.plotcanvas.ui.CanvasSemanticZoom
import com.pulenge.plotcanvas.ui.EdgeGeometryCache
import com.pulenge.plotcanvas.ui.initialCanvasSemanticZoom
import com.pulenge.plotcanvas.ui.semanticNodeBounds
import java.util.Locale
import kotlin.math.floor
import kotlin.system.measureNanoTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Candidate-count collector for the adversarial and story-representative 5k profiles. */
class M9ViewportProfileBenchmarkTest {
    @Test
    fun collectFourScalesAtGraphStartMiddleAndDenseCluster() {
        val fixtures = listOf(
            "adversarial" to M9LargeGraphFixtureFactory.create(M9GraphScale.Supported),
            "representative" to M9RepresentativeGraphFixtureFactory.create(M9GraphScale.Supported),
        )

        fixtures.forEach { (profile, fixture) ->
            focusPoints(fixture).forEach { (focusName, focus) ->
                listOf(0.25, 0.5, 1.0, 2.0).forEach { scale ->
                    val result = collect(profile, fixture, focusName, focus, scale)

                    assertTrue(result.nodeCount > 0)
                    assertTrue(result.edgeCount >= 0)
                    assertTrue(result.labelCount <= result.edgeCount)
                    assertTrue(result.noteCount <= result.edgeCount)
                    if (scale <= 0.5) {
                        assertEquals(0, result.labelCount)
                        assertEquals(0, result.noteCount)
                    }
                    println(result.asLogLine())
                }
            }
        }
    }

    private fun collect(
        profile: String,
        fixture: M9LargeGraphFixture,
        focusName: String,
        focus: CanvasPoint,
        scale: Double,
    ): ViewportObservation {
        val semanticZoom = initialCanvasSemanticZoom(scale)
        val bounds = semanticNodeBounds(
            nodes = fixture.project.board.nodes,
            fullBoundsWorld = fixture.nodeBoundsWorld,
            canvasZoom = semanticZoom,
            selectedNodeId = null,
            editingNodeId = null,
            previewHeightWorld = PreviewHeightWorld,
            overviewHeightWorld = OverviewHeightWorld,
        )
        val geometries = EdgeGeometryCache().resolve(fixture.project.board.edges, bounds)
        val viewport = WorldRect(
            left = focus.x - ReferenceViewportWidthPx / scale / 2.0,
            top = focus.y - ReferenceViewportHeightPx / scale / 2.0,
            right = focus.x + ReferenceViewportWidthPx / scale / 2.0,
            bottom = focus.y + ReferenceViewportHeightPx / scale / 2.0,
        )
        val nodeCandidates = fixture.project.board.nodes.map { node ->
            NodeVisibilityCandidate(node.id, bounds[node.id])
        }
        val edgeCandidates = geometries.map { geometry ->
            EdgeVisibilityCandidate(geometry.edge.id, geometry.path)
        }
        var visibleNodes = emptyList<com.pulenge.plotcanvas.editor.PlotNodeId>()
        var visibleEdges = emptyList<PlotEdgeId>()
        val queryNanos = measureNanoTime {
            val candidates = requireNotNull(
                linearVisibleCandidates(
                    viewportWorld = viewport,
                    screenOverscanPx = ReferenceOverscanPx,
                    scale = scale,
                    nodes = nodeCandidates,
                    edges = edgeCandidates,
                ),
            )
            visibleNodes = candidates.nodeIds
            visibleEdges = candidates.edgeIds
        }
        val viewportAabb = requireNotNull(viewport.toWorldAabb())
        val visibleEdgeIds = visibleEdges.toHashSet()
        val visibleGeometries = geometries.filter { it.edge.id in visibleEdgeIds }
        val showContent = semanticZoom == CanvasSemanticZoom.Readable
        val labelCount = if (showContent) {
            visibleGeometries.count { geometry ->
                geometry.edge.relationshipText.isNotEmpty() &&
                    pointOnEdgePath(geometry.path, 0.5)?.let(viewportAabb::contains) == true
            }
        } else {
            0
        }
        val noteCount = if (showContent) {
            visibleGeometries.count { geometry ->
                val anchor = geometry.edge.noteAnchor ?: return@count false
                pointOnEdgePath(geometry.path, anchor.progress)?.let(viewportAabb::contains) == true
            }
        } else {
            0
        }
        return ViewportObservation(
            profile = profile,
            focus = focusName,
            scale = scale,
            semanticZoom = semanticZoom,
            nodeCount = visibleNodes.size,
            edgeCount = visibleEdges.size,
            labelCount = labelCount,
            noteCount = noteCount,
            queryNanos = queryNanos,
        )
    }
}

private data class ViewportObservation(
    val profile: String,
    val focus: String,
    val scale: Double,
    val semanticZoom: CanvasSemanticZoom,
    val nodeCount: Int,
    val edgeCount: Int,
    val labelCount: Int,
    val noteCount: Int,
    val queryNanos: Long,
) {
    fun asLogLine(): String = listOf(
        "M9_VIEWPORT",
        "profile=$profile",
        "focus=$focus",
        "scale=$scale",
        "detail=${semanticZoom.name}",
        "nodes=$nodeCount",
        "edges=$edgeCount",
        "labels=$labelCount",
        "notes=$noteCount",
        "query_ms=${String.format(Locale.ROOT, "%.3f", queryNanos / 1_000_000.0)}",
    ).joinToString("|")
}

private fun focusPoints(fixture: M9LargeGraphFixture): List<Pair<String, CanvasPoint>> {
    val board = fixture.project.board
    val first = requireNotNull(fixture.nodeBoundsWorld[board.nodes.first().id]).center
    val middle = requireNotNull(fixture.nodeBoundsWorld[board.nodes[board.nodes.size / 2].id]).center
    val buckets = LinkedHashMap<Pair<Long, Long>, MutableList<CanvasPoint>>()
    fixture.nodeBoundsWorld.values.forEach { bounds ->
        val center = bounds.center
        val key = floor(center.x / DensityBucketWorld).toLong() to
            floor(center.y / DensityBucketWorld).toLong()
        buckets.getOrPut(key) { ArrayList() } += center
    }
    val densest = requireNotNull(buckets.maxByOrNull { it.value.size }).value
    val denseCenter = CanvasPoint(
        x = densest.sumOf(CanvasPoint::x) / densest.size,
        y = densest.sumOf(CanvasPoint::y) / densest.size,
    )
    return listOf(
        "graph_start" to first,
        "graph_middle" to middle,
        "dense_cluster" to denseCenter,
    )
}

private const val ReferenceViewportWidthPx = 1_440.0
private const val ReferenceViewportHeightPx = 3_200.0
private const val ReferenceOverscanPx = 336.0
private const val PreviewHeightWorld = 252.0
private const val OverviewHeightWorld = 154.0
private const val DensityBucketWorld = 5_000.0

