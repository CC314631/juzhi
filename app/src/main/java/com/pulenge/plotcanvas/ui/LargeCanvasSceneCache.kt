package com.pulenge.plotcanvas.ui

import com.pulenge.plotcanvas.canvas.CanvasPoint
import com.pulenge.plotcanvas.canvas.CanvasTransform
import com.pulenge.plotcanvas.editor.EdgeControlPoint
import com.pulenge.plotcanvas.editor.EdgePathCacheKey
import com.pulenge.plotcanvas.editor.EdgeVisibilityCandidate
import com.pulenge.plotcanvas.editor.MeasuredNodeHeight
import com.pulenge.plotcanvas.editor.NodeBoundsCacheKey
import com.pulenge.plotcanvas.editor.PlotEdge
import com.pulenge.plotcanvas.editor.PlotEdgeId
import com.pulenge.plotcanvas.editor.PlotNode
import com.pulenge.plotcanvas.editor.PlotNodeId
import com.pulenge.plotcanvas.editor.ScreenRect
import com.pulenge.plotcanvas.editor.UnmeasuredNodeBoundsPolicy
import com.pulenge.plotcanvas.editor.WorldRect
import com.pulenge.plotcanvas.editor.edgePathBetween
import com.pulenge.plotcanvas.editor.edgePathCacheKey
import com.pulenge.plotcanvas.editor.nodeBoundsCacheKey
import com.pulenge.plotcanvas.editor.nodeMeasurementCacheKey
import com.pulenge.plotcanvas.editor.nodeVisibilityBounds

/** Discardable UI-only caches. They are never persisted or recorded in edit history. */
internal class NodeLayoutBoundsCache {
    private data class Entry(val key: NodeBoundsCacheKey?, val boundsWorld: WorldRect?)
    private val entries = HashMap<PlotNodeId, Entry>()

    fun resolve(
        nodes: List<PlotNode>,
        measuredHeights: Map<PlotNodeId, MeasuredNodeHeight>,
        policy: UnmeasuredNodeBoundsPolicy,
        layoutRevision: Long,
        preferLastMeasuredHeight: Boolean = false,
    ): Map<PlotNodeId, WorldRect> {
        val liveIds = nodes.mapTo(HashSet(nodes.size * 4 / 3 + 1)) { it.id }
        entries.keys.removeAll { it !in liveIds }
        val result = LinkedHashMap<PlotNodeId, WorldRect>(nodes.size * 4 / 3 + 1)
        nodes.forEach { node ->
            val measured = measuredHeights[node.id]?.let { measurement ->
                val currentKey = nodeMeasurementCacheKey(node, layoutRevision)
                if (
                    preferLastMeasuredHeight &&
                    currentKey != null &&
                    measurement.key != currentKey
                ) {
                    MeasuredNodeHeight(currentKey, measurement.heightWorld)
                } else {
                    measurement
                }
            }
            val key = nodeBoundsCacheKey(node, measured, policy, layoutRevision)
            val cached = entries[node.id]
            val entry = if (cached != null && cached.key == key) cached else Entry(
                key = key,
                boundsWorld = nodeVisibilityBounds(node, measured, policy, layoutRevision).boundsWorld,
            ).also { entries[node.id] = it }
            entry.boundsWorld?.let { result[node.id] = it }
        }
        return result
    }
}

internal class EdgeGeometryCache {
    private data class Entry(val key: EdgePathCacheKey, val geometry: EdgeRenderGeometry?)
    private val entries = HashMap<PlotEdgeId, Entry>()
    private var synchronizedEdges: List<PlotEdge>? = null

    fun resolve(
        edges: List<PlotEdge>,
        nodeBoundsWorld: Map<PlotNodeId, WorldRect>,
        candidateEdgeIds: Set<PlotEdgeId>? = null,
    ): List<EdgeRenderGeometry> {
        // Editor edge lists are immutable. Viewport subsets must not evict still-live geometry,
        // or allocate a whole-graph live-ID set for every pan/zoom sample.
        if (edges !== synchronizedEdges) {
            val liveIds = edges.mapTo(HashSet(edges.size * 4 / 3 + 1)) { it.id }
            entries.keys.removeAll { it !in liveIds }
            synchronizedEdges = edges
        }
        return edges.mapNotNull { edge ->
            if (candidateEdgeIds != null && edge.id !in candidateEdgeIds) return@mapNotNull null
            val source = nodeBoundsWorld[edge.sourceNodeId]
            val target = nodeBoundsWorld[edge.targetNodeId]
            val key = edgePathCacheKey(edge, source, target)
            val cached = entries[edge.id]
            val entry = if (cached != null && cached.key == key) cached else Entry(
                key = key,
                geometry = edgeGeometry(edge, source, target, edge.controlPoint),
            ).also { entries[edge.id] = it }
            val geometry = entry.geometry ?: return@mapNotNull null
            if (geometry.edge == edge) {
                geometry
            } else {
                geometry.copy(edge = edge).also { refreshed ->
                    entries[edge.id] = Entry(key = key, geometry = refreshed)
                }
            }
        }
    }
}

/** Retains one immutable candidate per live edge, independent of color and content changes. */
internal class EdgeVisibilityCandidateCache {
    private val entries = HashMap<PlotEdgeId, EdgeVisibilityCandidate>()

    fun resolve(geometries: List<EdgeRenderGeometry>): List<EdgeVisibilityCandidate> {
        val liveIds = geometries.mapTo(HashSet(geometries.size * 4 / 3 + 1)) { it.edge.id }
        entries.keys.removeAll { it !in liveIds }
        return geometries.map { geometry ->
            val cached = entries[geometry.edge.id]
            if (cached != null && cached.path == geometry.path) {
                cached
            } else {
                EdgeVisibilityCandidate(geometry.edge.id, geometry.path).also {
                    entries[geometry.edge.id] = it
                }
            }
        }
    }
}

internal fun edgeGeometriesWithDraft(
    base: List<EdgeRenderGeometry>,
    nodeBoundsWorld: Map<PlotNodeId, WorldRect>,
    draft: EdgeControlDraft?,
): List<EdgeRenderGeometry> {
    draft ?: return base
    val index = base.indexOfFirst { it.edge.id == draft.edgeId }
    if (index < 0) return base
    val edge = base[index].edge
    val replacement = edgeGeometry(
        edge,
        nodeBoundsWorld[edge.sourceNodeId],
        nodeBoundsWorld[edge.targetNodeId],
        EdgeControlPoint(draft.positionWorld),
    ) ?: return base
    return base.toMutableList().also { it[index] = replacement }
}

private fun edgeGeometry(
    edge: PlotEdge,
    source: WorldRect?,
    target: WorldRect?,
    controlPoint: EdgeControlPoint?,
): EdgeRenderGeometry? {
    if (source == null || target == null) return null
    val (path, direction) = edgePathBetween(source, target, controlPoint) ?: return null
    return EdgeRenderGeometry(edge, path, direction)
}

internal fun worldViewport(viewportScreen: ScreenRect, transform: CanvasTransform): WorldRect? {
    if (!viewportScreen.isValid) return null
    val topLeft = transform.screenToWorld(CanvasPoint(viewportScreen.left, viewportScreen.top))
    val bottomRight = transform.screenToWorld(CanvasPoint(viewportScreen.right, viewportScreen.bottom))
    return WorldRect(
        left = minOf(topLeft.x, bottomRight.x),
        top = minOf(topLeft.y, bottomRight.y),
        right = maxOf(topLeft.x, bottomRight.x),
        bottom = maxOf(topLeft.y, bottomRight.y),
    ).takeIf(WorldRect::isValid)
}
