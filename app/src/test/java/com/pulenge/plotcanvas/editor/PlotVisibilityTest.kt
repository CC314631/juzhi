package com.pulenge.plotcanvas.editor

import com.pulenge.plotcanvas.canvas.CanvasPoint
import java.util.Random
import kotlin.math.hypot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class PlotVisibilityTest {
    @Test
    fun pathAabbIncludesQuadraticInteriorExtremaAndAxisAlignedPaths() {
        val curve = QuadraticBezier(
            start = CanvasPoint(-100.0, 100.0),
            control = CanvasPoint(50.0, -300.0),
            end = CanvasPoint(200.0, 100.0),
        )
        val bounds = requireNotNull(edgePathWorldAabb(EdgePathGeometry.Quadratic(curve)))

        assertEquals(-100.0, bounds.left, TOLERANCE)
        assertEquals(200.0, bounds.right, TOLERANCE)
        assertEquals(-100.0, bounds.top, TOLERANCE)
        assertEquals(100.0, bounds.bottom, TOLERANCE)
        assertTrue(bounds.contains(quadraticPointAt(curve, 0.5)))

        val horizontal = requireNotNull(
            edgePathWorldAabb(
                EdgePathGeometry.Straight(
                    LineSegment(CanvasPoint(-20.0, -5.0), CanvasPoint(40.0, -5.0)),
                ),
            ),
        )
        val vertical = requireNotNull(
            edgePathWorldAabb(
                EdgePathGeometry.Straight(
                    LineSegment(CanvasPoint(7.0, -30.0), CanvasPoint(7.0, 60.0)),
                ),
            ),
        )

        assertTrue(horizontal.isValid)
        assertTrue(horizontal.contains(CanvasPoint(10.0, -5.0)))
        assertTrue(vertical.isValid)
        assertTrue(vertical.contains(CanvasPoint(7.0, 0.0)))
    }

    @Test
    fun screenOverscanConvertsAtRepresentativeScalesAndExpandsNegativeViewport() {
        assertEquals(24.0, requireNotNull(screenOverscanToWorld(12.0, 0.5)), TOLERANCE)
        assertEquals(12.0, requireNotNull(screenOverscanToWorld(12.0, 1.0)), TOLERANCE)
        assertEquals(6.0, requireNotNull(screenOverscanToWorld(12.0, 2.0)), TOLERANCE)
        assertEquals(0.0, requireNotNull(screenOverscanToWorld(0.0, 1.0)), TOLERANCE)

        val query = requireNotNull(
            visibilityQueryWorldAabb(
                viewportWorld = WorldRect(-100.0, -80.0, 60.0, 40.0),
                screenOverscanPx = 20.0,
                scale = 2.0,
            ),
        )
        assertEquals(-110.0, query.left, TOLERANCE)
        assertEquals(-90.0, query.top, TOLERANCE)
        assertEquals(70.0, query.right, TOLERANCE)
        assertEquals(50.0, query.bottom, TOLERANCE)

        assertNull(screenOverscanToWorld(-1.0, 1.0))
        assertNull(screenOverscanToWorld(1.0, 0.0))
        assertNull(screenOverscanToWorld(Double.NaN, 1.0))
        assertNull(screenOverscanToWorld(Double.MAX_VALUE, 0.25))
    }

    @Test
    fun linearVisibilityKeepsBoundaryTouchesCrossViewportCurvesAndUnknowns() {
        val viewport = WorldRect(0.0, 0.0, 100.0, 100.0)
        val crossingCurve = EdgePathGeometry.Quadratic(
            QuadraticBezier(
                start = CanvasPoint(-50.0, 150.0),
                control = CanvasPoint(50.0, -50.0),
                end = CanvasPoint(150.0, 150.0),
            ),
        )
        val result = requireNotNull(
            linearVisibleCandidates(
                viewportWorld = viewport,
                screenOverscanPx = 0.0,
                scale = 1.0,
                nodes = listOf(
                    NodeVisibilityCandidate(PlotNodeId(1L), WorldRect(-10.0, 10.0, 0.0, 20.0)),
                    NodeVisibilityCandidate(PlotNodeId(2L), WorldRect(101.0, 0.0, 120.0, 20.0)),
                    NodeVisibilityCandidate(PlotNodeId(3L), null),
                ),
                edges = listOf(
                    EdgeVisibilityCandidate(PlotEdgeId(1L), crossingCurve),
                    EdgeVisibilityCandidate(
                        PlotEdgeId(2L),
                        EdgePathGeometry.Straight(
                            LineSegment(CanvasPoint(200.0, 200.0), CanvasPoint(300.0, 200.0)),
                        ),
                    ),
                    EdgeVisibilityCandidate(PlotEdgeId(3L), null),
                ),
            ),
        )

        assertEquals(listOf(PlotNodeId(1L), PlotNodeId(3L)), result.nodeIds)
        assertEquals(listOf(PlotEdgeId(1L), PlotEdgeId(3L)), result.edgeIds)
    }

    @Test
    fun unmeasuredLongTextUsesConservativeBoundsAndRejectsStaleMeasurements() {
        val policy = UnmeasuredNodeBoundsPolicy(
            minimumHeightWorld = 72.0,
            lineHeightUpperBoundWorld = 32.0,
            verticalDecorationUpperBoundWorld = 24.0,
        )
        val node = PlotNode(
            id = PlotNodeId(1L),
            topLeftWorld = CanvasPoint(-300.0, -500.0),
            text = "情".repeat(600),
            widthWorld = 220.0,
        )
        val expectedConservativeHeight = 24.0 + 601.0 * 32.0
        assertEquals(
            expectedConservativeHeight,
            requireNotNull(conservativeUnmeasuredNodeHeight(node.text, policy)),
            TOLERANCE,
        )

        val currentKey = requireNotNull(nodeMeasurementCacheKey(node, layoutRevision = 7L))
        val measured = MeasuredNodeHeight(currentKey, heightWorld = 450.0)
        val measuredBounds = nodeVisibilityBounds(node, measured, policy, layoutRevision = 7L)
        assertEquals(NodeBoundsOrigin.Measured, measuredBounds.origin)
        assertEquals(-50.0, requireNotNull(measuredBounds.boundsWorld).bottom, TOLERANCE)

        val staleKey = requireNotNull(
            nodeMeasurementCacheKey(node.copy(text = "old text"), layoutRevision = 7L),
        )
        val staleBounds = nodeVisibilityBounds(
            node,
            MeasuredNodeHeight(staleKey, heightWorld = 80.0),
            policy,
            layoutRevision = 7L,
        )
        assertEquals(NodeBoundsOrigin.Conservative, staleBounds.origin)
        assertEquals(
            node.topLeftWorld.y + expectedConservativeHeight,
            requireNotNull(staleBounds.boundsWorld).bottom,
            TOLERANCE,
        )
    }

    @Test
    fun cacheKeysCoverEveryGeometryAndMeasurementInvalidationInput() {
        val policy = UnmeasuredNodeBoundsPolicy(72.0, 32.0, 24.0)
        val node = PlotNode(
            id = PlotNodeId(1L),
            topLeftWorld = CanvasPoint(-20.0, 40.0),
            text = "alpha",
            widthWorld = 200.0,
        )
        val measurementKey = requireNotNull(nodeMeasurementCacheKey(node, 3L))

        assertEquals(
            measurementKey,
            nodeMeasurementCacheKey(node.copy(topLeftWorld = CanvasPoint(80.0, 90.0)), 3L),
        )
        assertTrue(measurementKey != nodeMeasurementCacheKey(node.copy(text = "beta"), 3L))
        assertTrue(measurementKey != nodeMeasurementCacheKey(node.copy(widthWorld = 240.0), 3L))
        assertTrue(measurementKey != nodeMeasurementCacheKey(node, 4L))

        val firstBoundsKey = requireNotNull(
            nodeBoundsCacheKey(
                node,
                MeasuredNodeHeight(measurementKey, 120.0),
                policy,
                layoutRevision = 3L,
            ),
        )
        val movedBoundsKey = requireNotNull(
            nodeBoundsCacheKey(
                node.copy(topLeftWorld = CanvasPoint(80.0, 90.0)),
                MeasuredNodeHeight(measurementKey, 120.0),
                policy,
                layoutRevision = 3L,
            ),
        )
        val remeasuredBoundsKey = requireNotNull(
            nodeBoundsCacheKey(
                node,
                MeasuredNodeHeight(measurementKey, 121.0),
                policy,
                layoutRevision = 3L,
            ),
        )
        assertTrue(firstBoundsKey != movedBoundsKey)
        assertTrue(firstBoundsKey != remeasuredBoundsKey)

        val sourceBounds = WorldRect(0.0, 0.0, 100.0, 80.0)
        val targetBounds = WorldRect(300.0, 0.0, 400.0, 80.0)
        val edge = PlotEdge(
            id = PlotEdgeId(1L),
            sourceNodeId = PlotNodeId(1L),
            targetNodeId = PlotNodeId(2L),
            relationshipText = "first",
        )
        val edgeKey = edgePathCacheKey(edge, sourceBounds, targetBounds)
        assertEquals(
            edgeKey,
            edgePathCacheKey(
                edge.copy(color = PlotEdgeColor.Red, relationshipText = "second"),
                sourceBounds,
                targetBounds,
            ),
        )
        assertTrue(
            edgeKey != edgePathCacheKey(
                edge.copy(controlPoint = EdgeControlPoint(CanvasPoint(200.0, -100.0))),
                sourceBounds,
                targetBounds,
            ),
        )
        assertTrue(
            edgeKey != edgePathCacheKey(
                edge,
                sourceBounds.copy(left = -1.0),
                targetBounds,
            ),
        )

        val viewport = WorldRect(-100.0, -100.0, 100.0, 100.0)
        val queryKey = requireNotNull(visibilityQueryCacheKey(viewport, 24.0, 1.0))
        assertTrue(queryKey != visibilityQueryCacheKey(viewport, 24.0, 2.0))
        assertTrue(queryKey != visibilityQueryCacheKey(viewport, 32.0, 1.0))
        assertTrue(queryKey != visibilityQueryCacheKey(viewport.copy(left = -101.0), 24.0, 1.0))
    }

    @Test
    fun fixedSeedQuadraticAabbsContainDenseBruteForceSamples() {
        val random = Random(FIXED_SEED)

        repeat(300) { index ->
            val path = randomPath(random, index)
            val bounds = requireNotNull(edgePathWorldAabb(path))
            repeat(1_025) { sample ->
                val point = requireNotNull(pointOnEdgePath(path, sample / 1_024.0))
                assertTrue("path=$index sample=$sample point=$point bounds=$bounds", bounds.contains(point))
            }
        }
    }

    @Test
    fun fixedSeedLinearVisibilityIsNoFalseNegativeSupersetOfBruteForce() {
        val random = Random(FIXED_SEED)
        val nodes = List(200) { index -> randomNodeCandidate(random, index + 1L) }
        val edges = List(320) { index ->
            EdgeVisibilityCandidate(PlotEdgeId(index + 1L), randomPath(random, index))
        }

        listOf(0.25, 0.5, 1.0, 2.0).forEach { scale ->
            repeat(18) { queryIndex ->
                val left = randomCoordinate(random)
                val top = randomCoordinate(random)
                val viewport = WorldRect(
                    left = left,
                    top = top,
                    right = left + 300.0 + random.nextDouble() * 900.0,
                    bottom = top + 300.0 + random.nextDouble() * 900.0,
                )
                val query = requireNotNull(visibilityQueryWorldAabb(viewport, 32.0, scale))
                val result = requireNotNull(
                    linearVisibleCandidates(viewport, 32.0, scale, nodes, edges),
                )
                val bruteNodes = nodes.filter { candidate ->
                    requireNotNull(candidate.boundsWorld?.toWorldAabb()).intersects(query)
                }.map(NodeVisibilityCandidate::nodeId).toSet()
                val bruteEdges = edges.filter { candidate ->
                    (0..1_024).any { sample ->
                        val point = requireNotNull(
                            pointOnEdgePath(requireNotNull(candidate.path), sample / 1_024.0),
                        )
                        query.contains(point)
                    }
                }.map(EdgeVisibilityCandidate::edgeId).toSet()

                assertEquals("scale=$scale query=$queryIndex", bruteNodes, result.nodeIds.toSet())
                assertTrue(
                    "scale=$scale query=$queryIndex missing=${bruteEdges - result.edgeIds.toSet()}",
                    result.edgeIds.toSet().containsAll(bruteEdges),
                )
            }
        }
    }

    @Test
    fun fixedSeedPointCoarseFilterIsNoFalseNegativeSupersetOfBruteForce() {
        val random = Random(FIXED_SEED xor 0x51AABBCCL)
        val nodes = List(160) { index -> randomNodeCandidate(random, index + 1L) }
        val edges = List(240) { index ->
            EdgeVisibilityCandidate(PlotEdgeId(index + 1L), randomPath(random, index))
        }

        repeat(24) { queryIndex ->
            val point = CanvasPoint(randomCoordinate(random), randomCoordinate(random))
            val tolerance = 10.0 + random.nextDouble() * 90.0
            val result = requireNotNull(linearPointCandidates(point, tolerance, nodes, edges))
            val bruteNodes = nodes.filter { candidate ->
                requireNotNull(candidate.boundsWorld?.toWorldAabb())
                    .expandedBy(tolerance)
                    ?.contains(point) == true
            }.map(NodeVisibilityCandidate::nodeId).toSet()
            val bruteEdges = edges.filter { candidate ->
                (0..1_024).any { sample ->
                    val pathPoint = requireNotNull(
                        pointOnEdgePath(requireNotNull(candidate.path), sample / 1_024.0),
                    )
                    hypot(point.x - pathPoint.x, point.y - pathPoint.y) <= tolerance
                }
            }.map(EdgeVisibilityCandidate::edgeId).toSet()

            assertEquals("query=$queryIndex", bruteNodes, result.nodeIds.toSet())
            assertTrue(
                "query=$queryIndex missing=${bruteEdges - result.edgeIds.toSet()}",
                result.edgeIds.toSet().containsAll(bruteEdges),
            )
        }
    }

    @Test
    fun degenerateInputsAreRejectedOrRetainedConservatively() {
        val invalidStraight = EdgePathGeometry.Straight(
            LineSegment(CanvasPoint(Double.NaN, 0.0), CanvasPoint(10.0, 10.0)),
        )
        val invalidCurve = EdgePathGeometry.Quadratic(
            QuadraticBezier(
                CanvasPoint.Zero,
                CanvasPoint(Double.POSITIVE_INFINITY, 1.0),
                CanvasPoint(10.0, 10.0),
            ),
        )
        assertNull(edgePathWorldAabb(invalidStraight))
        assertNull(edgePathWorldAabb(invalidCurve))
        assertNull(WorldAabb(10.0, 0.0, 0.0, 10.0).expandedBy(1.0))

        val viewport = WorldRect(0.0, 0.0, 100.0, 100.0)
        val conservative = requireNotNull(
            linearVisibleCandidates(
                viewport,
                screenOverscanPx = 0.0,
                scale = 1.0,
                nodes = listOf(
                    NodeVisibilityCandidate(
                        PlotNodeId(1L),
                        WorldRect(Double.NaN, 0.0, 10.0, 10.0),
                    ),
                ),
                edges = listOf(EdgeVisibilityCandidate(PlotEdgeId(1L), invalidStraight)),
            ),
        )
        assertEquals(listOf(PlotNodeId(1L)), conservative.nodeIds)
        assertEquals(listOf(PlotEdgeId(1L)), conservative.edgeIds)

        assertNull(
            linearVisibleCandidates(
                WorldRect(0.0, 0.0, 0.0, 100.0),
                0.0,
                1.0,
                emptyList(),
                emptyList(),
            ),
        )
        assertNull(linearVisibleCandidates(viewport, -1.0, 1.0, emptyList(), emptyList()))
        assertNull(linearVisibleCandidates(viewport, 1.0, 0.0, emptyList(), emptyList()))
        assertNull(
            linearPointCandidates(
                CanvasPoint(Double.NaN, 0.0),
                1.0,
                emptyList(),
                emptyList(),
            ),
        )
        assertNull(linearPointCandidates(CanvasPoint.Zero, -1.0, emptyList(), emptyList()))
        assertNull(nodeMeasurementCacheKey(validNode(), layoutRevision = -1L))

        val overflowPolicy = UnmeasuredNodeBoundsPolicy(
            minimumHeightWorld = Double.MAX_VALUE,
            lineHeightUpperBoundWorld = Double.MAX_VALUE,
            verticalDecorationUpperBoundWorld = 0.0,
        )
        val unbounded = nodeVisibilityBounds(
            validNode().copy(text = "overflow"),
            measuredHeight = null,
            policy = overflowPolicy,
            layoutRevision = 0L,
        )
        assertEquals(NodeBoundsOrigin.Unbounded, unbounded.origin)
        assertNull(unbounded.boundsWorld)
    }

    @Test
    fun exactPathIntersectionRejectsAabbOnlyFalsePositivesAndKeepsCrossings() {
        val viewport = WorldAabb(0.0, 0.0, 10.0, 10.0)
        val aabbOnlyLine = EdgePathGeometry.Straight(
            LineSegment(CanvasPoint(-10.0, 40.0), CanvasPoint(40.0, -10.0)),
        )
        val aabbOnlyCurve = EdgePathGeometry.Quadratic(
            QuadraticBezier(
                start = CanvasPoint(-10.0, 30.0),
                control = CanvasPoint(30.0, -10.0),
                end = CanvasPoint(50.0, 30.0),
            ),
        )
        val crossingLine = EdgePathGeometry.Straight(
            LineSegment(CanvasPoint(-5.0, 5.0), CanvasPoint(15.0, 5.0)),
        )
        val crossingCurve = EdgePathGeometry.Quadratic(
            QuadraticBezier(
                start = CanvasPoint(-5.0, 20.0),
                control = CanvasPoint(5.0, -20.0),
                end = CanvasPoint(15.0, 20.0),
            ),
        )

        assertTrue(requireNotNull(edgePathWorldAabb(aabbOnlyLine)).intersects(viewport))
        assertTrue(requireNotNull(edgePathWorldAabb(aabbOnlyCurve)).intersects(viewport))
        assertFalse(edgePathIntersectsWorldAabb(aabbOnlyLine, viewport))
        assertFalse(edgePathIntersectsWorldAabb(aabbOnlyCurve, viewport))
        assertTrue(edgePathIntersectsWorldAabb(crossingLine, viewport))
        assertTrue(edgePathIntersectsWorldAabb(crossingCurve, viewport))
    }

    @Test
    fun exactPathIntersectionHandlesPointLikeDegenerates() {
        val viewport = WorldAabb(0.0, 0.0, 10.0, 10.0)
        val inside = EdgePathGeometry.Straight(
            LineSegment(CanvasPoint(5.0, 5.0), CanvasPoint(5.0, 5.0)),
        )
        val outside = EdgePathGeometry.Quadratic(
            QuadraticBezier(
                CanvasPoint(20.0, 20.0),
                CanvasPoint(20.0, 20.0),
                CanvasPoint(20.0, 20.0),
            ),
        )

        assertTrue(edgePathIntersectsWorldAabb(inside, viewport))
        assertFalse(edgePathIntersectsWorldAabb(outside, viewport))
    }

    @Test
    fun candidateCopiesRecomputeDerivedBoundsForMovedReplacedAndUnknownGeometry() {
        val node = NodeVisibilityCandidate(
            PlotNodeId(7L),
            WorldRect(10.0, 10.0, 20.0, 20.0),
        )
        val edge = EdgeVisibilityCandidate(
            PlotEdgeId(9L),
            EdgePathGeometry.Straight(
                LineSegment(CanvasPoint(10.0, 15.0), CanvasPoint(90.0, 15.0)),
            ),
        )
        val movedNode = node.copy(boundsWorld = WorldRect(210.0, 210.0, 220.0, 220.0))
        val movedEdge = edge.copy(
            path = EdgePathGeometry.Straight(
                LineSegment(CanvasPoint(210.0, 215.0), CanvasPoint(290.0, 215.0)),
            ),
        )

        assertEquals(node.boundsWorld?.toWorldAabb(), node.boundsAabbWorld)
        assertEquals(edgePathWorldAabb(requireNotNull(edge.path)), edge.pathBoundsWorld)
        assertSame(node.boundsAabbWorld, node.boundsAabbWorld)
        assertSame(edge.pathBoundsWorld, edge.pathBoundsWorld)
        assertEquals(movedNode.boundsWorld?.toWorldAabb(), movedNode.boundsAabbWorld)
        assertEquals(edgePathWorldAabb(requireNotNull(movedEdge.path)), movedEdge.pathBoundsWorld)
        assertTrue(node.boundsAabbWorld != movedNode.boundsAabbWorld)
        assertTrue(edge.pathBoundsWorld != movedEdge.pathBoundsWorld)

        val viewport = WorldRect(0.0, 0.0, 100.0, 100.0)
        assertEquals(
            LinearGraphCandidates(listOf(node.nodeId), listOf(edge.edgeId)),
            linearVisibleCandidates(viewport, 0.0, 1.0, listOf(node), listOf(edge)),
        )
        assertEquals(
            LinearGraphCandidates(emptyList(), emptyList()),
            linearVisibleCandidates(viewport, 0.0, 1.0, listOf(movedNode), listOf(movedEdge)),
        )
        assertEquals(
            LinearGraphCandidates(emptyList(), emptyList()),
            linearPointCandidates(CanvasPoint(15.0, 15.0), 0.0, listOf(movedNode), listOf(movedEdge)),
        )

        val unknownNode = movedNode.copy(boundsWorld = null)
        val unknownEdge = movedEdge.copy(path = null)
        val invalidNode = movedNode.copy(
            boundsWorld = WorldRect(Double.NaN, 0.0, 10.0, 10.0),
        )
        val invalidEdge = movedEdge.copy(
            path = EdgePathGeometry.Straight(
                LineSegment(CanvasPoint(Double.NaN, 0.0), CanvasPoint.Zero),
            ),
        )
        assertNull(unknownNode.boundsAabbWorld)
        assertNull(unknownEdge.pathBoundsWorld)
        assertNull(invalidNode.boundsAabbWorld)
        assertNull(invalidEdge.pathBoundsWorld)
        listOf(unknownNode to unknownEdge, invalidNode to invalidEdge).forEach { (nextNode, nextEdge) ->
            val expected = LinearGraphCandidates(listOf(node.nodeId), listOf(edge.edgeId))
            assertEquals(
                expected,
                linearVisibleCandidates(viewport, 0.0, 1.0, listOf(nextNode), listOf(nextEdge)),
            )
            assertEquals(
                expected,
                linearPointCandidates(CanvasPoint(15.0, 15.0), 0.0, listOf(nextNode), listOf(nextEdge)),
            )
        }
    }

    @Test
    fun cachedVisibilityPreservesInputOrderForCrossingsTouchesUnknownsAndDegenerates() {
        val viewport = WorldRect(0.0, 0.0, 100.0, 100.0)
        val nodes = listOf(
            NodeVisibilityCandidate(PlotNodeId(90L), WorldRect(-10.0, 10.0, 0.0, 20.0)),
            NodeVisibilityCandidate(PlotNodeId(5L), WorldRect(101.0, 0.0, 120.0, 20.0)),
            NodeVisibilityCandidate(PlotNodeId(71L), null),
            NodeVisibilityCandidate(PlotNodeId(3L), WorldRect(100.0, 100.0, 110.0, 110.0)),
        )
        val edges = listOf(
            EdgeVisibilityCandidate(
                PlotEdgeId(80L),
                EdgePathGeometry.Quadratic(
                    QuadraticBezier(
                        CanvasPoint(-50.0, 150.0),
                        CanvasPoint(50.0, -50.0),
                        CanvasPoint(150.0, 150.0),
                    ),
                ),
            ),
            EdgeVisibilityCandidate(
                PlotEdgeId(4L),
                EdgePathGeometry.Straight(
                    LineSegment(CanvasPoint(-10.0, 240.0), CanvasPoint(240.0, -10.0)),
                ),
            ),
            EdgeVisibilityCandidate(PlotEdgeId(60L), null),
            EdgeVisibilityCandidate(
                PlotEdgeId(2L),
                EdgePathGeometry.Quadratic(
                    QuadraticBezier(
                        CanvasPoint(-20.0, 50.0),
                        CanvasPoint(50.0, -50.0),
                        CanvasPoint(120.0, 50.0),
                    ),
                ),
            ),
            EdgeVisibilityCandidate(
                PlotEdgeId(55L),
                EdgePathGeometry.Straight(
                    LineSegment(CanvasPoint(100.0, 100.0), CanvasPoint(100.0, 100.0)),
                ),
            ),
            EdgeVisibilityCandidate(
                PlotEdgeId(1L),
                EdgePathGeometry.Quadratic(
                    QuadraticBezier(
                        CanvasPoint(150.0, 150.0),
                        CanvasPoint(150.0, 150.0),
                        CanvasPoint(150.0, 150.0),
                    ),
                ),
            ),
            EdgeVisibilityCandidate(
                PlotEdgeId(42L),
                EdgePathGeometry.Straight(
                    LineSegment(CanvasPoint(Double.NaN, 0.0), CanvasPoint.Zero),
                ),
            ),
        )
        val expected = LinearGraphCandidates(
            nodeIds = listOf(PlotNodeId(90L), PlotNodeId(71L), PlotNodeId(3L)),
            edgeIds = listOf(PlotEdgeId(80L), PlotEdgeId(60L), PlotEdgeId(2L), PlotEdgeId(55L), PlotEdgeId(42L)),
        )

        listOf(0.25, 0.5, 1.0, 2.0).forEach { scale ->
            assertEquals(expected, linearVisibleCandidates(viewport, 0.0, scale, nodes, edges))
            assertEquals(
                directVisibleCandidates(viewport, 0.0, scale, nodes, edges),
                linearVisibleCandidates(viewport, 0.0, scale, nodes, edges),
            )
            assertEquals(
                directPointCandidates(CanvasPoint(100.0, 100.0), 12.0 / scale, nodes, edges),
                linearPointCandidates(CanvasPoint(100.0, 100.0), 12.0 / scale, nodes, edges),
            )
        }
    }

    @Test
    fun fixedSeedCachedScansEqualDirectReferenceAcrossRepeatedViewportAndPointQueries() {
        val random = Random(FIXED_SEED xor 0x43414348454CL)
        val nodes = List(160) { index -> randomNodeCandidate(random, 1_000L - index) } + listOf(
            NodeVisibilityCandidate(PlotNodeId(2_001L), null),
            NodeVisibilityCandidate(PlotNodeId(2_002L), WorldRect(5.0, 0.0, -5.0, 10.0)),
        )
        val edges = List(240) { index ->
            EdgeVisibilityCandidate(PlotEdgeId(1_000L - index), randomPath(random, index))
        } + listOf(
            EdgeVisibilityCandidate(PlotEdgeId(2_001L), null),
            EdgeVisibilityCandidate(
                PlotEdgeId(2_002L),
                EdgePathGeometry.Quadratic(
                    QuadraticBezier(CanvasPoint.Zero, CanvasPoint(Double.POSITIVE_INFINITY, 0.0), CanvasPoint.Zero),
                ),
            ),
        )

        listOf(0.25, 0.5, 1.0, 2.0).forEach { scale ->
            repeat(24) { queryIndex ->
                val left = randomCoordinate(random)
                val top = randomCoordinate(random)
                val viewport = WorldRect(left, top, left + 700.0, top + 500.0)
                val point = CanvasPoint(randomCoordinate(random), randomCoordinate(random))
                val tolerance = (8.0 + random.nextDouble() * 40.0) / scale

                assertEquals(
                    "viewport scale=$scale query=$queryIndex",
                    directVisibleCandidates(viewport, 32.0, scale, nodes, edges),
                    linearVisibleCandidates(viewport, 32.0, scale, nodes, edges),
                )
                assertEquals(
                    "point scale=$scale query=$queryIndex",
                    directPointCandidates(point, tolerance, nodes, edges),
                    linearPointCandidates(point, tolerance, nodes, edges),
                )
            }
        }
    }

    private fun validNode(): PlotNode = PlotNode(
        id = PlotNodeId(99L),
        topLeftWorld = CanvasPoint.Zero,
        text = "",
        widthWorld = 100.0,
    )
}

private fun directVisibleCandidates(
    viewportWorld: WorldRect,
    screenOverscanPx: Double,
    scale: Double,
    nodes: List<NodeVisibilityCandidate>,
    edges: List<EdgeVisibilityCandidate>,
): LinearGraphCandidates {
    val query = requireNotNull(visibilityQueryWorldAabb(viewportWorld, screenOverscanPx, scale))
    return LinearGraphCandidates(
        nodeIds = nodes.filter { candidate ->
            candidate.boundsWorld?.toWorldAabb()?.intersects(query) ?: true
        }.map(NodeVisibilityCandidate::nodeId),
        edgeIds = edges.filter { candidate ->
            candidate.path?.let { path ->
                edgePathWorldAabb(path) == null || edgePathIntersectsWorldAabb(path, query)
            } ?: true
        }.map(EdgeVisibilityCandidate::edgeId),
    )
}

private fun directPointCandidates(
    pointWorld: CanvasPoint,
    toleranceWorld: Double,
    nodes: List<NodeVisibilityCandidate>,
    edges: List<EdgeVisibilityCandidate>,
): LinearGraphCandidates = LinearGraphCandidates(
    nodeIds = nodes.filter { candidate ->
        candidate.boundsWorld?.toWorldAabb()?.expandedBy(toleranceWorld)?.contains(pointWorld) ?: true
    }.map(NodeVisibilityCandidate::nodeId),
    edgeIds = edges.filter { candidate ->
        candidate.path?.let(::edgePathWorldAabb)?.expandedBy(toleranceWorld)?.contains(pointWorld) ?: true
    }.map(EdgeVisibilityCandidate::edgeId),
)

private fun randomNodeCandidate(random: Random, id: Long): NodeVisibilityCandidate {
    val left = randomCoordinate(random)
    val top = randomCoordinate(random)
    return NodeVisibilityCandidate(
        nodeId = PlotNodeId(id),
        boundsWorld = WorldRect(
            left = left,
            top = top,
            right = left + 40.0 + random.nextDouble() * 360.0,
            bottom = top + 40.0 + random.nextDouble() * 760.0,
        ),
    )
}

private fun randomPath(random: Random, index: Int): EdgePathGeometry {
    val start = CanvasPoint(randomCoordinate(random), randomCoordinate(random))
    val end = when {
        index % 11 == 0 -> CanvasPoint(
            x = start.x + 50.0 + random.nextDouble() * 1_000.0,
            y = start.y,
        )
        index % 13 == 0 -> CanvasPoint(
            x = start.x,
            y = start.y + 50.0 + random.nextDouble() * 1_000.0,
        )
        else -> CanvasPoint(randomCoordinate(random), randomCoordinate(random))
    }
    if (index % 3 == 0) {
        return EdgePathGeometry.Straight(LineSegment(start, end))
    }
    val midpoint = CanvasPoint(
        x = (start.x + end.x) / 2.0,
        y = (start.y + end.y) / 2.0,
    )
    val control = CanvasPoint(
        x = midpoint.x + (random.nextDouble() - 0.5) * 4_000.0,
        y = midpoint.y + (random.nextDouble() - 0.5) * 4_000.0,
    )
    return EdgePathGeometry.Quadratic(QuadraticBezier(start, control, end))
}

private fun randomCoordinate(random: Random): Double =
    (random.nextDouble() - 0.5) * 6_000.0

private const val FIXED_SEED = 0x4D39_5649_5349_424CL
private const val TOLERANCE = 1e-9
