package com.pulenge.plotcanvas.editor

import com.pulenge.plotcanvas.canvas.CanvasPoint
import kotlin.math.abs
import kotlin.math.max

/**
 * Inclusive axis-aligned world bounds. Unlike [WorldRect], an AABB may have zero width or height,
 * which is required for horizontal, vertical, and point-like paths.
 */
data class WorldAabb(
    val left: Double,
    val top: Double,
    val right: Double,
    val bottom: Double,
) {
    val isValid: Boolean
        get() = left.isFinite() && top.isFinite() && right.isFinite() &&
            bottom.isFinite() && right >= left && bottom >= top

    fun contains(point: CanvasPoint): Boolean =
        isValid && point.isFinite && point.x in left..right && point.y in top..bottom

    fun intersects(other: WorldAabb): Boolean =
        isValid && other.isValid &&
            left <= other.right && right >= other.left &&
            top <= other.bottom && bottom >= other.top

    fun expandedBy(paddingWorld: Double): WorldAabb? {
        if (!isValid || !paddingWorld.isFinite() || paddingWorld < 0.0) return null
        if (paddingWorld == 0.0) return this
        return WorldAabb(
            left = left - paddingWorld,
            top = top - paddingWorld,
            right = right + paddingWorld,
            bottom = bottom + paddingWorld,
        ).takeIf(WorldAabb::isValid)
    }
}

fun WorldRect.toWorldAabb(): WorldAabb? = takeIf(WorldRect::isValid)?.let { rect ->
    WorldAabb(
        left = rect.left,
        top = rect.top,
        right = rect.right,
        bottom = rect.bottom,
    )
}

/**
 * Returns a conservative path AABB. Quadratic bounds include derivative roots on both axes, not
 * just the start, control, and end points. Bounds include a scale-aware ULP margin so interpolation
 * round-off cannot turn a boundary touch into a false negative.
 */
fun edgePathWorldAabb(path: EdgePathGeometry): WorldAabb? = when (path) {
    is EdgePathGeometry.Straight -> {
        val segment = path.segment
        if (!segment.isFinite) null else outwardAabb(
            left = minOf(segment.start.x, segment.end.x),
            top = minOf(segment.start.y, segment.end.y),
            right = maxOf(segment.start.x, segment.end.x),
            bottom = maxOf(segment.start.y, segment.end.y),
            calculationMagnitude = maxOf(
                maxOf(abs(segment.start.x), abs(segment.start.y), 1.0),
                maxOf(abs(segment.end.x), abs(segment.end.y)),
            ),
        )
    }

    is EdgePathGeometry.Quadratic -> quadraticWorldAabb(path.curve)
}

/**
 * Exact narrow phase after [edgePathWorldAabb]. Endpoints may both be outside while the path
 * crosses the viewport, so straight segments use parametric clipping and quadratics solve each
 * viewport-boundary intersection analytically.
 */
fun edgePathIntersectsWorldAabb(
    path: EdgePathGeometry,
    viewport: WorldAabb,
): Boolean {
    if (!viewport.isValid) return false
    val pathBounds = edgePathWorldAabb(path) ?: return false
    return edgePathIntersectsKnownBounds(path, pathBounds, viewport)
}

/** The caller reuses conservative bounds derived from this exact immutable path. */
private fun edgePathIntersectsKnownBounds(
    path: EdgePathGeometry,
    pathBounds: WorldAabb,
    viewport: WorldAabb,
): Boolean {
    if (!pathBounds.intersects(viewport)) return false
    return when (path) {
        is EdgePathGeometry.Straight ->
            lineSegmentIntersectsWorldAabb(path.segment, viewport)
        is EdgePathGeometry.Quadratic ->
            quadraticIntersectsWorldAabb(path.curve, pathBounds, viewport)
    }
}

private fun lineSegmentIntersectsWorldAabb(
    segment: LineSegment,
    viewport: WorldAabb,
): Boolean {
    if (!segment.isFinite || !viewport.isValid) return false
    if (viewport.contains(segment.start) || viewport.contains(segment.end)) return true

    val deltaX = segment.end.x - segment.start.x
    val deltaY = segment.end.y - segment.start.y
    var minimumParameter = 0.0
    var maximumParameter = 1.0

    fun clip(direction: Double, distance: Double): Boolean {
        if (!direction.isFinite() || !distance.isFinite()) return false
        if (direction == 0.0) return distance >= 0.0
        val parameter = distance / direction
        if (!parameter.isFinite()) return false
        if (direction < 0.0) {
            if (parameter > maximumParameter) return false
            minimumParameter = max(minimumParameter, parameter)
        } else {
            if (parameter < minimumParameter) return false
            maximumParameter = minOf(maximumParameter, parameter)
        }
        return minimumParameter <= maximumParameter
    }

    return clip(-deltaX, segment.start.x - viewport.left) &&
        clip(deltaX, viewport.right - segment.start.x) &&
        clip(-deltaY, segment.start.y - viewport.top) &&
        clip(deltaY, viewport.bottom - segment.start.y)
}

private fun quadraticIntersectsWorldAabb(
    curve: QuadraticBezier,
    pathBounds: WorldAabb,
    viewport: WorldAabb,
): Boolean {
    if (!curve.isFinite || !viewport.isValid) return false
    if (viewport.contains(curve.start) || viewport.contains(curve.end)) return true

    val tolerance = visibilityCoordinateTolerance(curve, viewport)
    return quadraticCrossesVerticalBoundary(curve, viewport.left, viewport, pathBounds, tolerance) ||
        quadraticCrossesVerticalBoundary(curve, viewport.right, viewport, pathBounds, tolerance) ||
        quadraticCrossesHorizontalBoundary(curve, viewport.top, viewport, pathBounds, tolerance) ||
        quadraticCrossesHorizontalBoundary(curve, viewport.bottom, viewport, pathBounds, tolerance)
}

private fun quadraticCrossesVerticalBoundary(
    curve: QuadraticBezier,
    boundaryX: Double,
    viewport: WorldAabb,
    pathBounds: WorldAabb,
    tolerance: Double,
): Boolean {
    val roots = visibilityQuadraticRoots(
        a = curve.start.x - 2.0 * curve.control.x + curve.end.x,
        b = 2.0 * (curve.control.x - curve.start.x),
        c = curve.start.x - boundaryX,
    )
    if (roots.allParameters) {
        return pathBounds.bottom >= viewport.top && pathBounds.top <= viewport.bottom
    }
    return roots.values.any { parameter ->
        if (parameter < -VISIBILITY_PARAMETER_EPSILON ||
            parameter > 1.0 + VISIBILITY_PARAMETER_EPSILON
        ) {
            false
        } else {
            val point = quadraticPointAt(curve, parameter.coerceIn(0.0, 1.0))
            point.y >= viewport.top - tolerance && point.y <= viewport.bottom + tolerance
        }
    }
}

private fun quadraticCrossesHorizontalBoundary(
    curve: QuadraticBezier,
    boundaryY: Double,
    viewport: WorldAabb,
    pathBounds: WorldAabb,
    tolerance: Double,
): Boolean {
    val roots = visibilityQuadraticRoots(
        a = curve.start.y - 2.0 * curve.control.y + curve.end.y,
        b = 2.0 * (curve.control.y - curve.start.y),
        c = curve.start.y - boundaryY,
    )
    if (roots.allParameters) {
        return pathBounds.right >= viewport.left && pathBounds.left <= viewport.right
    }
    return roots.values.any { parameter ->
        if (parameter < -VISIBILITY_PARAMETER_EPSILON ||
            parameter > 1.0 + VISIBILITY_PARAMETER_EPSILON
        ) {
            false
        } else {
            val point = quadraticPointAt(curve, parameter.coerceIn(0.0, 1.0))
            point.x >= viewport.left - tolerance && point.x <= viewport.right + tolerance
        }
    }
}

private data class VisibilityQuadraticRoots(
    val values: List<Double>,
    val allParameters: Boolean = false,
)

private fun visibilityQuadraticRoots(
    a: Double,
    b: Double,
    c: Double,
): VisibilityQuadraticRoots {
    if (!a.isFinite() || !b.isFinite() || !c.isFinite()) {
        return VisibilityQuadraticRoots(emptyList())
    }
    val coefficientScale = maxOf(abs(a), abs(b), abs(c), 1.0)
    val epsilon = coefficientScale * VISIBILITY_POLYNOMIAL_EPSILON
    if (abs(a) <= epsilon) {
        if (abs(b) <= epsilon) {
            return VisibilityQuadraticRoots(
                values = emptyList(),
                allParameters = abs(c) <= epsilon,
            )
        }
        return VisibilityQuadraticRoots(listOf(-c / b).filter(Double::isFinite))
    }
    val discriminant = b * b - 4.0 * a * c
    val discriminantTolerance = coefficientScale * coefficientScale *
        VISIBILITY_POLYNOMIAL_EPSILON
    if (!discriminant.isFinite() || discriminant < -discriminantTolerance) {
        return VisibilityQuadraticRoots(emptyList())
    }
    val root = kotlin.math.sqrt(max(0.0, discriminant))
    return VisibilityQuadraticRoots(
        listOf(
            (-b - root) / (2.0 * a),
            (-b + root) / (2.0 * a),
        ).filter(Double::isFinite),
    )
}

private fun visibilityCoordinateTolerance(
    curve: QuadraticBezier,
    viewport: WorldAabb,
): Double {
    val magnitude = maxOf(
        abs(curve.start.x),
        abs(curve.start.y),
        abs(curve.control.x),
        abs(curve.control.y),
        abs(curve.end.x),
        abs(curve.end.y),
        abs(viewport.left),
        abs(viewport.top),
        abs(viewport.right),
        abs(viewport.bottom),
        1.0,
    )
    return maxOf(
        VISIBILITY_MIN_COORDINATE_EPSILON,
        Math.ulp(magnitude) * VISIBILITY_COORDINATE_ULP_MARGIN,
    )
}

private fun quadraticWorldAabb(curve: QuadraticBezier): WorldAabb? {
    if (!curve.isFinite) return null
    var left = minOf(curve.start.x, curve.end.x)
    var right = maxOf(curve.start.x, curve.end.x)
    var top = minOf(curve.start.y, curve.end.y)
    var bottom = maxOf(curve.start.y, curve.end.y)
    quadraticExtremumParameter(curve.start.x, curve.control.x, curve.end.x)?.let { parameter ->
        val x = quadraticCoordinateAt(curve.start.x, curve.control.x, curve.end.x, parameter)
        if (!x.isFinite()) return null
        left = minOf(left, x)
        right = maxOf(right, x)
    }
    quadraticExtremumParameter(curve.start.y, curve.control.y, curve.end.y)?.let { parameter ->
        val y = quadraticCoordinateAt(curve.start.y, curve.control.y, curve.end.y, parameter)
        if (!y.isFinite()) return null
        top = minOf(top, y)
        bottom = maxOf(bottom, y)
    }
    return outwardAabb(
        left = left,
        top = top,
        right = right,
        bottom = bottom,
        calculationMagnitude = maxOf(
            maxOf(abs(curve.start.x), abs(curve.start.y), 1.0),
            maxOf(abs(curve.control.x), abs(curve.control.y)),
            maxOf(abs(curve.end.x), abs(curve.end.y)),
        ),
    )
}

private fun quadraticCoordinateAt(start: Double, control: Double, end: Double, parameter: Double): Double {
    val oneMinusT = 1.0 - parameter
    return oneMinusT * oneMinusT * start +
        2.0 * oneMinusT * parameter * control + parameter * parameter * end
}

private fun quadraticExtremumParameter(
    start: Double,
    control: Double,
    end: Double,
): Double? {
    val coordinateScale = maxOf(abs(start), abs(control), abs(end), 1.0)
    val normalizedStart = start / coordinateScale
    val normalizedControl = control / coordinateScale
    val normalizedEnd = end / coordinateScale
    val denominator = normalizedStart - 2.0 * normalizedControl + normalizedEnd
    if (!denominator.isFinite() || denominator == 0.0) return null
    val parameter = (normalizedStart - normalizedControl) / denominator
    return parameter.takeIf { it.isFinite() && it > 0.0 && it < 1.0 }
}

private fun outwardAabb(
    left: Double,
    top: Double,
    right: Double,
    bottom: Double,
    calculationMagnitude: Double,
): WorldAabb? {
    val roundingMargin = Math.ulp(calculationMagnitude) * PATH_AABB_ULP_MARGIN
    if (!roundingMargin.isFinite() || roundingMargin <= 0.0) return null
    return WorldAabb(
        left = Math.nextDown(left - roundingMargin),
        top = Math.nextDown(top - roundingMargin),
        right = Math.nextUp(right + roundingMargin),
        bottom = Math.nextUp(bottom + roundingMargin),
    ).takeIf(WorldAabb::isValid)
}

private const val PATH_AABB_ULP_MARGIN = 32.0
private const val VISIBILITY_POLYNOMIAL_EPSILON = 1e-12
private const val VISIBILITY_PARAMETER_EPSILON = 1e-10
private const val VISIBILITY_MIN_COORDINATE_EPSILON = 1e-9
private const val VISIBILITY_COORDINATE_ULP_MARGIN = 64.0

/** Converts screen-pixel overscan to non-negative world-space padding. */
fun screenOverscanToWorld(screenOverscanPx: Double, scale: Double): Double? {
    if (!screenOverscanPx.isFinite() || screenOverscanPx < 0.0 ||
        !scale.isFinite() || scale <= 0.0
    ) {
        return null
    }
    return (screenOverscanPx / scale).takeIf { it.isFinite() && it >= 0.0 }
}

fun visibilityQueryWorldAabb(
    viewportWorld: WorldRect,
    screenOverscanPx: Double,
    scale: Double,
): WorldAabb? {
    val viewport = viewportWorld.toWorldAabb() ?: return null
    val overscanWorld = screenOverscanToWorld(screenOverscanPx, scale) ?: return null
    return viewport.expandedBy(overscanWorld)
}

/**
 * The caller supplies upper bounds for one laid-out line and total vertical decoration. Assigning
 * every UTF-16 unit its own line plus one spare line is intentionally conservative for unmeasured
 * text, including explicit line breaks and surrogate pairs.
 */
data class UnmeasuredNodeBoundsPolicy(
    val minimumHeightWorld: Double,
    val lineHeightUpperBoundWorld: Double,
    val verticalDecorationUpperBoundWorld: Double,
) {
    init {
        require(minimumHeightWorld.isFinite() && minimumHeightWorld > 0.0)
        require(lineHeightUpperBoundWorld.isFinite() && lineHeightUpperBoundWorld > 0.0)
        require(verticalDecorationUpperBoundWorld.isFinite() && verticalDecorationUpperBoundWorld >= 0.0)
    }
}

data class NodeMeasurementCacheKey(
    val nodeId: PlotNodeId,
    val text: String,
    val widthWorld: Double,
    /**
     * Must change when density, font scale, typography, padding, or other measurement inputs change.
     */
    val layoutRevision: Long,
) {
    init {
        require(widthWorld.isFinite() && widthWorld > 0.0)
        require(layoutRevision >= 0L)
    }
}

data class MeasuredNodeHeight(
    val key: NodeMeasurementCacheKey,
    val heightWorld: Double,
) {
    init {
        require(heightWorld.isFinite() && heightWorld > 0.0)
    }
}

data class NodeBoundsCacheKey(
    val measurementKey: NodeMeasurementCacheKey,
    val topLeftWorld: CanvasPoint,
    val acceptedMeasuredHeightWorld: Double?,
    val fallbackPolicy: UnmeasuredNodeBoundsPolicy,
)

enum class NodeBoundsOrigin {
    Measured,
    Conservative,
    Unbounded,
}

data class NodeVisibilityBounds(
    val boundsWorld: WorldRect?,
    val origin: NodeBoundsOrigin,
)

fun nodeMeasurementCacheKey(
    node: PlotNode,
    layoutRevision: Long,
): NodeMeasurementCacheKey? = if (layoutRevision < 0L) {
    null
} else {
    NodeMeasurementCacheKey(
        nodeId = node.id,
        text = node.text,
        widthWorld = node.widthWorld,
        layoutRevision = layoutRevision,
    )
}

fun conservativeUnmeasuredNodeHeight(
    text: String,
    policy: UnmeasuredNodeBoundsPolicy,
): Double? {
    val lineSlots = text.length.toLong() + 1L
    val contentHeight = lineSlots.toDouble() * policy.lineHeightUpperBoundWorld
    val height = max(
        policy.minimumHeightWorld,
        contentHeight + policy.verticalDecorationUpperBoundWorld,
    )
    return height.takeIf { it.isFinite() && it > 0.0 }
}

fun nodeBoundsCacheKey(
    node: PlotNode,
    measuredHeight: MeasuredNodeHeight?,
    policy: UnmeasuredNodeBoundsPolicy,
    layoutRevision: Long,
): NodeBoundsCacheKey? {
    val currentMeasurementKey = nodeMeasurementCacheKey(node, layoutRevision) ?: return null
    val acceptedHeight = measuredHeight
        ?.takeIf { it.key == currentMeasurementKey }
        ?.heightWorld
    return NodeBoundsCacheKey(
        measurementKey = currentMeasurementKey,
        topLeftWorld = node.topLeftWorld,
        acceptedMeasuredHeightWorld = acceptedHeight,
        fallbackPolicy = policy,
    )
}

/**
 * Uses measured height only when its full measurement key matches. Stale or absent measurements
 * fall back to the conservative text-height rule. If finite bounds cannot be represented, null
 * means unbounded and linear queries must retain the node.
 */
fun nodeVisibilityBounds(
    node: PlotNode,
    measuredHeight: MeasuredNodeHeight?,
    policy: UnmeasuredNodeBoundsPolicy,
    layoutRevision: Long,
): NodeVisibilityBounds {
    val currentMeasurementKey = nodeMeasurementCacheKey(node, layoutRevision)
    val acceptedHeight = measuredHeight
        ?.takeIf { it.key == currentMeasurementKey }
        ?.heightWorld
    val origin = if (acceptedHeight != null) {
        NodeBoundsOrigin.Measured
    } else {
        NodeBoundsOrigin.Conservative
    }
    val height = acceptedHeight ?: conservativeUnmeasuredNodeHeight(node.text, policy)
    val bounds = height?.let { nodeWorldRect(node, it) }
    return if (bounds == null) {
        NodeVisibilityBounds(boundsWorld = null, origin = NodeBoundsOrigin.Unbounded)
    } else {
        NodeVisibilityBounds(boundsWorld = bounds, origin = origin)
    }
}

data class EdgePathCacheKey(
    val edgeId: PlotEdgeId,
    val sourceNodeId: PlotNodeId,
    val targetNodeId: PlotNodeId,
    val sourceBoundsWorld: WorldRect?,
    val targetBoundsWorld: WorldRect?,
    val controlPointWorld: CanvasPoint?,
)

fun edgePathCacheKey(
    edge: PlotEdge,
    sourceBoundsWorld: WorldRect?,
    targetBoundsWorld: WorldRect?,
): EdgePathCacheKey = EdgePathCacheKey(
    edgeId = edge.id,
    sourceNodeId = edge.sourceNodeId,
    targetNodeId = edge.targetNodeId,
    sourceBoundsWorld = sourceBoundsWorld,
    targetBoundsWorld = targetBoundsWorld,
    controlPointWorld = edge.controlPoint?.positionWorld,
)

data class VisibilityQueryCacheKey(
    val viewportWorld: WorldRect,
    val screenOverscanPx: Double,
    val scale: Double,
    val overscanWorld: Double,
)

fun visibilityQueryCacheKey(
    viewportWorld: WorldRect,
    screenOverscanPx: Double,
    scale: Double,
): VisibilityQueryCacheKey? {
    val overscanWorld = screenOverscanToWorld(screenOverscanPx, scale) ?: return null
    if (!viewportWorld.isValid || viewportWorld.toWorldAabb()?.expandedBy(overscanWorld) == null) {
        return null
    }
    return VisibilityQueryCacheKey(
        viewportWorld = viewportWorld,
        screenOverscanPx = screenOverscanPx,
        scale = scale,
        overscanWorld = overscanWorld,
    )
}

data class NodeVisibilityCandidate(
    val nodeId: PlotNodeId,
    /** Null or invalid bounds are unknown and therefore cannot be safely culled. */
    val boundsWorld: WorldRect?,
) {
    internal val boundsAabbWorld: WorldAabb? = boundsWorld?.toWorldAabb()
}

data class EdgeVisibilityCandidate(
    val edgeId: PlotEdgeId,
    /** Null or invalid paths are unknown and therefore cannot be safely culled. */
    val path: EdgePathGeometry?,
) {
    // Derived once per immutable candidate, not per viewport. A data-class copy recalculates it.
    internal val pathBoundsWorld: WorldAabb? = path?.let(::edgePathWorldAabb)
}

data class LinearGraphCandidates(
    val nodeIds: List<PlotNodeId>,
    val edgeIds: List<PlotEdgeId>,
)

/**
 * Stable-order O(N + E) visibility scan. It intentionally admits false positives: any unknown
 * bounds remain candidates, while known bounds use inclusive intersection with the overscanned
 * viewport.
 */
fun linearVisibleCandidates(
    viewportWorld: WorldRect,
    screenOverscanPx: Double,
    scale: Double,
    nodes: Iterable<NodeVisibilityCandidate>,
    edges: Iterable<EdgeVisibilityCandidate>,
): LinearGraphCandidates? {
    val query = visibilityQueryWorldAabb(viewportWorld, screenOverscanPx, scale) ?: return null
    val nodeIds = ArrayList<PlotNodeId>()
    for (candidate in nodes) {
        val bounds = candidate.boundsAabbWorld
        if (bounds == null || bounds.intersects(query)) nodeIds.add(candidate.nodeId)
    }
    val edgeIds = ArrayList<PlotEdgeId>()
    for (candidate in edges) {
        val path = candidate.path
        val bounds = candidate.pathBoundsWorld
        if (path == null || bounds == null || edgePathIntersectsKnownBounds(path, bounds, query)) {
            edgeIds.add(candidate.edgeId)
        }
    }
    return LinearGraphCandidates(nodeIds, edgeIds)
}

/**
 * Stable-order coarse scan for pointer queries. AABB expansion can produce false positives but
 * cannot omit a known node or path whose true distance from [pointWorld] is within tolerance.
 */
fun linearPointCandidates(
    pointWorld: CanvasPoint,
    toleranceWorld: Double,
    nodes: Iterable<NodeVisibilityCandidate>,
    edges: Iterable<EdgeVisibilityCandidate>,
): LinearGraphCandidates? {
    if (!pointWorld.isFinite || !toleranceWorld.isFinite() || toleranceWorld < 0.0) return null

    fun containsPointOrUnknown(bounds: WorldAabb?): Boolean {
        if (bounds == null) return true
        val left = bounds.left - toleranceWorld
        val top = bounds.top - toleranceWorld
        val right = bounds.right + toleranceWorld
        val bottom = bounds.bottom + toleranceWorld
        if (!left.isFinite() || !top.isFinite() || !right.isFinite() || !bottom.isFinite()) return true
        return pointWorld.x in left..right && pointWorld.y in top..bottom
    }

    val nodeIds = ArrayList<PlotNodeId>()
    for (candidate in nodes) {
        if (containsPointOrUnknown(candidate.boundsAabbWorld)) nodeIds.add(candidate.nodeId)
    }
    val edgeIds = ArrayList<PlotEdgeId>()
    for (candidate in edges) {
        if (containsPointOrUnknown(candidate.pathBoundsWorld)) edgeIds.add(candidate.edgeId)
    }
    return LinearGraphCandidates(nodeIds, edgeIds)
}
