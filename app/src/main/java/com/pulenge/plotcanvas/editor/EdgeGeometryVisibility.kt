package com.pulenge.plotcanvas.editor

import com.pulenge.plotcanvas.canvas.CanvasPoint
import kotlin.math.abs

/** An immutable, viewport-independent broad-phase bound; null is unknown, never invisible. */
data class CoarseEdgeVisibilityCandidate(
    val edgeId: PlotEdgeId,
    val boundsWorld: WorldAabb?,
)

/**
 * Prepare only when edges, displayed node bounds, or the control draft change. The full quadratic
 * from node centers through its control contains every clipped edge subcurve in its convex hull.
 * Taking both entire endpoint rectangles is deliberately looser and avoids resolving that curve.
 */
fun prepareCoarseEdgeVisibilityCandidates(
    edges: List<PlotEdge>,
    nodeBoundsWorld: Map<PlotNodeId, WorldRect>,
    controlDraftEdgeId: PlotEdgeId? = null,
    controlDraftWorld: CanvasPoint? = null,
): List<CoarseEdgeVisibilityCandidate> = edges.map { edge ->
    val usesDraft = edge.id == controlDraftEdgeId
    val control = if (usesDraft) controlDraftWorld else edge.controlPoint?.positionWorld
    CoarseEdgeVisibilityCandidate(
        edgeId = edge.id,
        boundsWorld = if (usesDraft && control == null) {
            null
        } else {
            conservativeEdgeWorldAabb(
                source = nodeBoundsWorld[edge.sourceNodeId],
                target = nodeBoundsWorld[edge.targetNodeId],
                control = control,
            )
        },
    )
}

/** Stable-order linear query of prepared bounds. Null means the caller must not cull any edge. */
fun queryCoarseEdgeVisibilityCandidates(
    candidates: Iterable<CoarseEdgeVisibilityCandidate>,
    queryWorld: WorldAabb?,
): Set<PlotEdgeId>? {
    if (queryWorld == null || !queryWorld.isValid) return null
    val result = LinkedHashSet<PlotEdgeId>()
    for (candidate in candidates) {
        val bounds = candidate.boundsWorld
        if (bounds == null || !bounds.isValid || bounds.intersects(queryWorld)) {
            result.add(candidate.edgeId)
        }
    }
    return result
}

/** Finite control-hull bounds with outward rounding; unknown or overflowing input stays unknown. */
fun conservativeEdgeWorldAabb(
    source: WorldRect?,
    target: WorldRect?,
    control: CanvasPoint?,
): WorldAabb? {
    if (source == null || target == null || !source.isValid || !target.isValid ||
        (control != null && !control.isFinite)
    ) return null

    var left = minOf(source.left, target.left)
    var top = minOf(source.top, target.top)
    var right = maxOf(source.right, target.right)
    var bottom = maxOf(source.bottom, target.bottom)
    if (control != null) {
        left = minOf(left, control.x)
        top = minOf(top, control.y)
        right = maxOf(right, control.x)
        bottom = maxOf(bottom, control.y)
    }
    val magnitude = maxOf(abs(left), abs(top), abs(right), abs(bottom), 1.0)
    val roundingMargin = Math.ulp(magnitude) * COARSE_EDGE_AABB_ULP_MARGIN
    if (!roundingMargin.isFinite() || roundingMargin <= 0.0) return null
    return WorldAabb(
        left = Math.nextDown(left - roundingMargin),
        top = Math.nextDown(top - roundingMargin),
        right = Math.nextUp(right + roundingMargin),
        bottom = Math.nextUp(bottom + roundingMargin),
    ).takeIf(WorldAabb::isValid)
}

private const val COARSE_EDGE_AABB_ULP_MARGIN = 64.0
