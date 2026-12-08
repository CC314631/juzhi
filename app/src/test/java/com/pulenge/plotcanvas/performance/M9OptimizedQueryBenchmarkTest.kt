package com.pulenge.plotcanvas.performance

import com.pulenge.plotcanvas.canvas.CanvasPoint
import com.pulenge.plotcanvas.editor.EdgeVisibilityCandidate
import com.pulenge.plotcanvas.editor.NodeVisibilityCandidate
import com.pulenge.plotcanvas.editor.WorldRect
import com.pulenge.plotcanvas.editor.linearPointCandidates
import com.pulenge.plotcanvas.editor.linearVisibleCandidates
import com.pulenge.plotcanvas.testing.M9GraphScale
import com.pulenge.plotcanvas.testing.M9LargeGraphFixtureFactory
import com.pulenge.plotcanvas.ui.EdgeGeometryCache
import java.util.Locale
import kotlin.system.measureNanoTime
import org.junit.Assert.assertTrue
import org.junit.Test

/** Repeatable post-M9 collector. Timings are observations and are not brittle test thresholds. */
class M9OptimizedQueryBenchmarkTest {
    @Test
    fun collectVisibilityAndSharedGeometryMeasurements() {
        M9GraphScale.entries.forEach { scale ->
            val fixture = M9LargeGraphFixtureFactory.create(scale)
            val nodes = fixture.project.board.nodes.map { node ->
                NodeVisibilityCandidate(node.id, fixture.nodeBoundsWorld[node.id])
            }
            val cache = EdgeGeometryCache()
            var geometries = emptyList<com.pulenge.plotcanvas.ui.EdgeRenderGeometry>()
            val coldGeometryNanos = measureNanoTime {
                geometries = cache.resolve(fixture.project.board.edges, fixture.nodeBoundsWorld)
            }
            val edgeCandidates = geometries.map { geometry ->
                EdgeVisibilityCandidate(geometry.edge.id, geometry.path)
            }
            val warmGeometryNanos = measureNanoTime {
                cache.resolve(fixture.project.board.edges, fixture.nodeBoundsWorld)
            }
            val firstBounds = requireNotNull(fixture.nodeBoundsWorld[fixture.project.board.nodes.first().id])
            val viewport = WorldRect(
                left = firstBounds.left - 240.0,
                top = firstBounds.top - 320.0,
                right = firstBounds.left + 1_200.0,
                bottom = firstBounds.top + 2_800.0,
            )
            var visibleCount = 0
            val visibilityNanos = measureNanoTime {
                repeat(QuerySamples) {
                    val result = requireNotNull(
                        linearVisibleCandidates(
                            viewportWorld = viewport,
                            screenOverscanPx = 96.0,
                            scale = 1.0,
                            nodes = nodes,
                            edges = edgeCandidates,
                        ),
                    )
                    visibleCount = result.nodeIds.size + result.edgeIds.size
                }
            }
            var pointCount = 0
            val pointNanos = measureNanoTime {
                repeat(QuerySamples) {
                    val result = requireNotNull(
                        linearPointCandidates(
                            pointWorld = CanvasPoint(firstBounds.center.x, firstBounds.center.y),
                            toleranceWorld = 14.0,
                            nodes = nodes,
                            edges = edgeCandidates,
                        ),
                    )
                    pointCount = result.nodeIds.size + result.edgeIds.size
                }
            }

            assertTrue(geometries.isNotEmpty())
            assertTrue(visibleCount > 0)
            assertTrue(pointCount > 0)
            println(
                listOf(
                    "M9_OPTIMIZED",
                    "scale=${scale.name}",
                    "nodes=${scale.nodeCount}",
                    "edges=${scale.edgeCount}",
                    "geometry_cold_ms=${millis(coldGeometryNanos)}",
                    "geometry_warm_ms=${millis(warmGeometryNanos)}",
                    "visibility_queries=$QuerySamples",
                    "visibility_ms_per_query=${millis(visibilityNanos.toDouble() / QuerySamples)}",
                    "point_queries=$QuerySamples",
                    "point_ms_per_query=${millis(pointNanos.toDouble() / QuerySamples)}",
                    "last_visible_candidates=$visibleCount",
                    "last_point_candidates=$pointCount",
                ).joinToString("|"),
            )
        }
    }
}

private fun millis(nanos: Long): String = millis(nanos.toDouble())

private fun millis(nanos: Double): String = String.format(Locale.ROOT, "%.3f", nanos / 1_000_000.0)

private const val QuerySamples = 20
