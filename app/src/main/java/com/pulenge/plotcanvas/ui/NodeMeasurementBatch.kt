package com.pulenge.plotcanvas.ui

import com.pulenge.plotcanvas.editor.MeasuredNodeHeight
import com.pulenge.plotcanvas.editor.PlotNode
import com.pulenge.plotcanvas.editor.PlotNodeId
import com.pulenge.plotcanvas.editor.nodeMeasurementCacheKey

/** Latest layout feedback per node, applied together before the next composition frame. */
internal class NodeMeasurementBatch {
    private val pending = LinkedHashMap<PlotNodeId, MeasuredNodeHeight>()

    fun record(measurement: MeasuredNodeHeight) {
        pending[measurement.key.nodeId] = measurement
    }

    fun flushInto(
        target: MutableMap<PlotNodeId, MeasuredNodeHeight>,
        currentNodes: List<PlotNode>,
        layoutRevision: Long,
    ): Boolean {
        if (pending.isEmpty()) return false
        var changed = false
        for (node in currentNodes) {
            val measurement = pending[node.id] ?: continue
            if (measurement.key == nodeMeasurementCacheKey(node, layoutRevision) &&
                target[node.id] != measurement
            ) {
                target[node.id] = measurement
                changed = true
            }
        }
        pending.clear()
        return changed
    }

    fun clear() {
        pending.clear()
    }
}
