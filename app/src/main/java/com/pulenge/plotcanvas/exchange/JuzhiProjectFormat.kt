package com.pulenge.plotcanvas.exchange

import com.pulenge.plotcanvas.canvas.CanvasPoint
import com.pulenge.plotcanvas.canvas.CanvasTransform
import com.pulenge.plotcanvas.editor.EdgeControlPoint
import com.pulenge.plotcanvas.editor.EdgeNoteAnchor
import com.pulenge.plotcanvas.editor.PlotEdge
import com.pulenge.plotcanvas.editor.PlotEdgeColor
import com.pulenge.plotcanvas.editor.PlotEdgeId
import com.pulenge.plotcanvas.editor.PlotNode
import com.pulenge.plotcanvas.editor.PlotNodeId
import com.pulenge.plotcanvas.project.BoardId
import com.pulenge.plotcanvas.project.BoardSnapshot
import com.pulenge.plotcanvas.project.CanvasAppearance
import com.pulenge.plotcanvas.project.CanvasPaperPreset
import com.pulenge.plotcanvas.project.ProjectBoardSnapshot
import com.pulenge.plotcanvas.project.normalizedProjectName
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.io.OutputStream
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromStream
import kotlinx.serialization.json.encodeToStream

const val JUZHI_FILE_EXTENSION = "juzhi"
const val JUZHI_MIME_TYPE = "application/vnd.juzhi.project+json"
const val JUZHI_FORMAT = "juzhi-project"
const val JUZHI_FORMAT_VERSION = 1
const val JUZHI_MAX_FILE_BYTES = 20 * 1024 * 1024
const val JUZHI_MAX_IMPORT_BYTES = JUZHI_MAX_FILE_BYTES

class JuzhiFormatException(message: String, cause: Throwable? = null) : IllegalArgumentException(message, cause)

/** Source IDs are validation/export metadata only; import always allocates local IDs. */
data class JuzhiImportProject(
    val sourceProjectId: String,
    val sourceBoardId: String,
    val name: String,
    val board: BoardSnapshot,
)

object JuzhiProjectCodec {
    private val json = Json {
        encodeDefaults = true
        explicitNulls = true
        ignoreUnknownKeys = false
        isLenient = false
        allowSpecialFloatingPointValues = false
    }

    fun encode(snapshot: ProjectBoardSnapshot): String = json.encodeToString(snapshot.toDocument())

    fun decode(bytes: ByteArray): JuzhiImportProject {
        if (bytes.size > JUZHI_MAX_FILE_BYTES) throw JuzhiFormatException("文件超过 20 MiB 上限。")
        return ByteArrayInputStream(bytes).use(::decodeFromStream)
    }

    fun encodeToStream(snapshot: ProjectBoardSnapshot, output: OutputStream): Long =
        encodeToStream(snapshot, output, JUZHI_MAX_FILE_BYTES.toLong())

    internal fun encodeToStream(
        snapshot: ProjectBoardSnapshot,
        output: OutputStream,
        maximumBytes: Long,
    ): Long {
        val bounded = JuzhiBoundedOutputStream(output, maximumBytes)
        try {
            encodeDocumentToStream(snapshot.toDocument(), bounded)
            bounded.flush()
        } catch (error: JuzhiFormatException) {
            throw error
        } catch (error: Throwable) {
            throw JuzhiFormatException("无法生成有效的剧织项目文件。", error)
        }
        return bounded.bytesWritten
    }

    fun decodeFromStream(input: InputStream): JuzhiImportProject =
        decodeFromStream(input, JUZHI_MAX_FILE_BYTES.toLong())

    internal fun decodeFromStream(input: InputStream, maximumBytes: Long): JuzhiImportProject {
        val strictInput = JuzhiStrictUtf8InputStream(JuzhiBoundedInputStream(input, maximumBytes))
        val document = try {
            decodeDocumentFromStream(strictInput)
        } catch (error: JuzhiFormatException) {
            throw error
        } catch (error: Throwable) {
            throw JuzhiFormatException("剧织项目文件格式无效。", error)
        }
        return try {
            document.toImportProject()
        } catch (error: IllegalArgumentException) {
            throw JuzhiFormatException(error.message ?: "剧织项目文件内容无效。", error)
        }
    }

    @OptIn(ExperimentalSerializationApi::class)
    private fun encodeDocumentToStream(document: JuzhiProjectDocument, output: OutputStream) {
        json.encodeToStream(document, output)
    }

    @OptIn(ExperimentalSerializationApi::class)
    private fun decodeDocumentFromStream(input: InputStream): JuzhiProjectDocument =
        json.decodeFromStream(input)
}

@Serializable
private data class JuzhiProjectDocument(
    val format: String,
    val formatVersion: Int,
    val project: JuzhiProjectInfo,
    val board: JuzhiBoardInfo,
)

@Serializable
private data class JuzhiProjectInfo(
    val sourceProjectId: String,
    val name: String,
)

@Serializable
private data class JuzhiBoardInfo(
    val sourceBoardId: String,
    val canvasAppearance: JuzhiCanvasAppearance,
    val viewport: JuzhiViewport,
    val nextNodeId: Long,
    val nextEdgeId: Long,
    val nodes: List<JuzhiNode>,
    val edges: List<JuzhiEdge>,
)

@Serializable
private data class JuzhiCanvasAppearance(
    val paperPreset: String,
    val showGrid: Boolean,
    val showAxes: Boolean,
)

@Serializable
private data class JuzhiViewport(val offsetX: Double, val offsetY: Double, val scale: Double)

@Serializable
private data class JuzhiNode(val id: Long, val x: Double, val y: Double, val width: Double, val text: String)

@Serializable
private data class JuzhiEdge(
    val id: Long,
    val sourceNodeId: Long,
    val targetNodeId: Long,
    val color: String,
    val controlX: Double? = null,
    val controlY: Double? = null,
    val relationshipText: String,
    val detailNote: String,
    val noteAnchorProgress: Double? = null,
)

private fun ProjectBoardSnapshot.toDocument() = JuzhiProjectDocument(
    format = JUZHI_FORMAT,
    formatVersion = JUZHI_FORMAT_VERSION,
    project = JuzhiProjectInfo(project.id.value, project.name),
    board = JuzhiBoardInfo(
        sourceBoardId = board.boardId.value,
        canvasAppearance = JuzhiCanvasAppearance(
            paperPreset = board.canvasAppearance.paperPreset.storageKey,
            showGrid = board.canvasAppearance.showGrid,
            showAxes = board.canvasAppearance.showAxes,
        ),
        viewport = JuzhiViewport(board.canvasTransform.offset.x, board.canvasTransform.offset.y, board.canvasTransform.scale),
        nextNodeId = board.nextNodeIdValue,
        nextEdgeId = board.nextEdgeIdValue,
        nodes = board.nodes.map { JuzhiNode(it.id.sessionValue, it.topLeftWorld.x, it.topLeftWorld.y, it.widthWorld, it.text) },
        edges = board.edges.map { edge ->
            JuzhiEdge(
                id = edge.id.sessionValue,
                sourceNodeId = edge.sourceNodeId.sessionValue,
                targetNodeId = edge.targetNodeId.sessionValue,
                color = edge.color.name,
                controlX = edge.controlPoint?.positionWorld?.x,
                controlY = edge.controlPoint?.positionWorld?.y,
                relationshipText = edge.relationshipText,
                detailNote = edge.detailNote,
                noteAnchorProgress = edge.noteAnchor?.progress,
            )
        },
    ),
)

private fun JuzhiProjectDocument.toImportProject(): JuzhiImportProject {
    require(format == JUZHI_FORMAT) { "不是剧织项目文件。" }
    require(formatVersion == JUZHI_FORMAT_VERSION) { "不支持的剧织项目文件版本。" }
    require(project.sourceProjectId.isNotBlank()) { "项目来源 ID 不能为空。" }
    require(board.sourceBoardId.isNotBlank()) { "画布来源 ID 不能为空。" }
    val name = normalizedProjectName(project.name)
    require(name.isNotBlank()) { "项目名称不能为空。" }
    require((board.edges.all { (it.controlX == null) == (it.controlY == null) })) { "控制点坐标必须同时存在或同时为空。" }
    val appearance = CanvasAppearance(
        paperPreset = CanvasPaperPreset.fromStorageKey(board.canvasAppearance.paperPreset),
        showGrid = board.canvasAppearance.showGrid,
        showAxes = board.canvasAppearance.showAxes,
    )
    val snapshot = BoardSnapshot(
        boardId = BoardId(board.sourceBoardId),
        nodes = board.nodes.map { PlotNode(PlotNodeId(it.id), CanvasPoint(it.x, it.y), it.text, it.width) },
        edges = board.edges.map {
            PlotEdge(
                id = PlotEdgeId(it.id),
                sourceNodeId = PlotNodeId(it.sourceNodeId),
                targetNodeId = PlotNodeId(it.targetNodeId),
                controlPoint = it.controlX?.let { x -> EdgeControlPoint(CanvasPoint(x, requireNotNull(it.controlY))) },
                color = PlotEdgeColor.entries.firstOrNull { color -> color.name == it.color }
                    ?: throw IllegalArgumentException("未知边颜色。"),
                relationshipText = it.relationshipText,
                detailNote = it.detailNote,
                noteAnchor = it.noteAnchorProgress?.let(::EdgeNoteAnchor),
            )
        },
        canvasTransform = CanvasTransform(CanvasPoint(board.viewport.offsetX, board.viewport.offsetY), board.viewport.scale),
        nextNodeIdValue = board.nextNodeId,
        nextEdgeIdValue = board.nextEdgeId,
        canvasAppearance = appearance,
    )
    snapshot.validatedEditorState()
    return JuzhiImportProject(project.sourceProjectId, board.sourceBoardId, name, snapshot)
}
