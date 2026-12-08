package com.pulenge.plotcanvas.persistence.room

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import com.pulenge.plotcanvas.editor.PlotEdge
import com.pulenge.plotcanvas.editor.PlotNode
import com.pulenge.plotcanvas.persistence.ProjectCatalogRepository
import com.pulenge.plotcanvas.persistence.CoalescingProjectThumbnailWork
import com.pulenge.plotcanvas.persistence.ProjectThumbnailScheduler
import com.pulenge.plotcanvas.persistence.ThumbnailWorkRequest
import com.pulenge.plotcanvas.project.BoardSnapshot
import com.pulenge.plotcanvas.project.ProjectId
import java.io.ByteArrayOutputStream
import kotlin.math.max
import kotlin.math.min
import kotlinx.coroutines.CoroutineScope

private const val ThumbnailWidth = 240
private const val ThumbnailHeight = 144
private const val ThumbnailMargin = 14.0
private const val EstimatedNodeHeight = 72.0
private const val ThumbnailEdgeLimit = 384

class AndroidProjectThumbnailScheduler(
    private val scope: CoroutineScope,
    private val catalogRepository: ProjectCatalogRepository,
) : ProjectThumbnailScheduler {
    private val work = CoalescingProjectThumbnailWork(scope) { request ->
        val png = renderProjectThumbnail(request.snapshot)
        catalogRepository.writeThumbnailIfCurrent(
            request.projectId,
            request.revision,
            png,
        )
    }

    override fun schedule(projectId: ProjectId, revision: Long, snapshot: BoardSnapshot) {
        work.schedule(ThumbnailWorkRequest(projectId, revision, snapshot))
    }
}

/** A deliberately bounded visual summary: edges first, then up to 96 node shapes. */
internal fun renderProjectThumbnail(snapshot: BoardSnapshot): ByteArray {
    val bitmap = Bitmap.createBitmap(ThumbnailWidth, ThumbnailHeight, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    canvas.drawColor(snapshot.canvasAppearance.thumbnailPaperColor())
    val nodes = snapshot.nodes.take(96)
    if (nodes.isNotEmpty()) {
        val projection = ThumbnailProjection(nodes)
        drawThumbnailEdges(canvas, snapshot.edges.take(ThumbnailEdgeLimit), projection)
        drawThumbnailNodes(canvas, nodes, projection)
    }
    return ByteArrayOutputStream().use { output ->
        bitmap.compress(Bitmap.CompressFormat.PNG, 85, output)
        bitmap.recycle()
        output.toByteArray()
    }
}

private fun com.pulenge.plotcanvas.project.CanvasAppearance.thumbnailPaperColor(): Int = paperPreset.argb
private class ThumbnailProjection(nodes: List<PlotNode>) {
    private val minX = nodes.minOf { it.topLeftWorld.x }
    private val minY = nodes.minOf { it.topLeftWorld.y }
    private val scale = min(
        (ThumbnailWidth - ThumbnailMargin * 2.0) / max(1.0, nodes.maxOf { it.topLeftWorld.x + it.widthWorld } - minX),
        (ThumbnailHeight - ThumbnailMargin * 2.0) / max(1.0, nodes.maxOf { it.topLeftWorld.y + EstimatedNodeHeight } - minY),
    )

    val byId = nodes.associateBy { it.id }

    fun x(worldX: Double): Float = (ThumbnailMargin + (worldX - minX) * scale).toFloat()
    fun y(worldY: Double): Float = (ThumbnailMargin + (worldY - minY) * scale).toFloat()
    fun nodeWidth(node: PlotNode): Float = max(10.0, node.widthWorld * scale).toFloat()
    fun nodeHeight(): Float = max(10.0, min(24.0, EstimatedNodeHeight * scale)).toFloat()
    fun centerX(node: PlotNode): Float = x(node.topLeftWorld.x) + nodeWidth(node) / 2f
    fun centerY(node: PlotNode): Float = y(node.topLeftWorld.y) + nodeHeight() / 2f
}

private fun drawThumbnailEdges(canvas: Canvas, edges: List<PlotEdge>, projection: ThumbnailProjection) {
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(117, 105, 140)
        strokeWidth = 2f
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    edges.forEach { edge ->
        val source = projection.byId[edge.sourceNodeId] ?: return@forEach
        val target = projection.byId[edge.targetNodeId] ?: return@forEach
        val control = edge.controlPoint?.positionWorld
        if (control == null) {
            canvas.drawLine(projection.centerX(source), projection.centerY(source), projection.centerX(target), projection.centerY(target), paint)
        } else {
            val path = Path().apply {
                moveTo(projection.centerX(source), projection.centerY(source))
                quadTo(projection.x(control.x), projection.y(control.y), projection.centerX(target), projection.centerY(target))
            }
            canvas.drawPath(path, paint)
        }
    }
}

private fun drawThumbnailNodes(canvas: Canvas, nodes: List<PlotNode>, projection: ThumbnailProjection) {
    val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.rgb(104, 82, 165)
    }
    val border = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.5f
        color = Color.rgb(75, 56, 122)
    }
    nodes.forEach { node ->
        val left = projection.x(node.topLeftWorld.x)
        val top = projection.y(node.topLeftWorld.y)
        val right = left + projection.nodeWidth(node)
        val bottom = top + projection.nodeHeight()
        canvas.drawRoundRect(left, top, right, bottom, 5f, 5f, fill)
        canvas.drawRoundRect(left, top, right, bottom, 5f, 5f, border)
    }
}
