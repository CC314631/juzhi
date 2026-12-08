package com.pulenge.plotcanvas.persistence.room

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import com.pulenge.plotcanvas.canvas.CanvasPoint
import com.pulenge.plotcanvas.canvas.CanvasTransform
import com.pulenge.plotcanvas.editor.EdgeControlPoint
import com.pulenge.plotcanvas.editor.EdgeNoteAnchor
import com.pulenge.plotcanvas.editor.PlotEdge
import com.pulenge.plotcanvas.editor.PlotEdgeColor
import com.pulenge.plotcanvas.editor.PlotEdgeId
import com.pulenge.plotcanvas.editor.PlotNode
import com.pulenge.plotcanvas.persistence.ProjectThumbnailScheduler
import com.pulenge.plotcanvas.recovery.ProjectRecoveryScheduler
import com.pulenge.plotcanvas.editor.PlotNodeId
import com.pulenge.plotcanvas.persistence.ProjectLoadResult
import com.pulenge.plotcanvas.persistence.ProjectRepository
import com.pulenge.plotcanvas.persistence.ProjectSaveResult
import com.pulenge.plotcanvas.project.BoardId
import com.pulenge.plotcanvas.project.CanvasAppearance
import com.pulenge.plotcanvas.project.CanvasPaperPreset
import com.pulenge.plotcanvas.project.BoardSnapshot
import com.pulenge.plotcanvas.project.ProjectBoardSnapshot
import com.pulenge.plotcanvas.project.ProjectDeletionState
import com.pulenge.plotcanvas.project.ProjectId
import com.pulenge.plotcanvas.project.ProjectMetadata
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Dao
abstract class BoardSnapshotDao {
    @Query("SELECT * FROM projects WHERE projectId = :projectId AND deletionState = 'Active'")
    protected abstract suspend fun activeProject(projectId: String): ProjectEntity?

    @Query("SELECT * FROM boards WHERE projectId = :projectId")
    protected abstract suspend fun boardForProject(projectId: String): BoardEntity?

    @Query("SELECT * FROM plot_nodes WHERE boardId = :boardId ORDER BY displayOrder")
    protected abstract suspend fun nodesForBoard(boardId: String): List<PlotNodeEntity>

    @Query("SELECT * FROM plot_edges WHERE boardId = :boardId ORDER BY displayOrder")
    protected abstract suspend fun edgesForBoard(boardId: String): List<PlotEdgeEntity>

    @Update protected abstract suspend fun updateBoard(value: BoardEntity)
    @Update protected abstract suspend fun updateNodes(values: List<PlotNodeEntity>)
    @Update protected abstract suspend fun updateEdges(values: List<PlotEdgeEntity>)
    @Insert(onConflict = OnConflictStrategy.ABORT) protected abstract suspend fun insertNodes(values: List<PlotNodeEntity>)
    @Insert(onConflict = OnConflictStrategy.ABORT) protected abstract suspend fun insertEdges(values: List<PlotEdgeEntity>)
    @Query("DELETE FROM plot_edges WHERE boardId = :boardId AND edgeId IN (:ids)") protected abstract suspend fun deleteEdges(boardId: String, ids: List<Long>)
    @Query("DELETE FROM plot_nodes WHERE boardId = :boardId AND nodeId IN (:ids)") protected abstract suspend fun deleteNodes(boardId: String, ids: List<Long>)
    @Query("UPDATE projects SET updatedAtEpochMillis = :timestamp, thumbnailRevision = thumbnailRevision + 1 WHERE projectId = :projectId") protected abstract suspend fun touchProject(projectId: String, timestamp: Long)

    @Transaction
    open suspend fun load(projectId: String): RoomProjectBoardSnapshot? {
        val project = activeProject(projectId) ?: return null
        val board = boardForProject(projectId) ?: return null
        return RoomProjectBoardSnapshot(project, board, nodesForBoard(board.boardId), edgesForBoard(board.boardId))
    }

    @Transaction
    open suspend fun loadHeader(projectId: String): RoomProjectHeader? {
        val project = activeProject(projectId) ?: return null
        val board = boardForProject(projectId) ?: return null
        return RoomProjectHeader(project, board)
    }

    @Transaction
    open suspend fun saveIncrementally(snapshot: RoomProjectBoardSnapshot): Long {
        val active = activeProject(snapshot.project.projectId) ?: throw MissingProjectException
        val board = boardForProject(active.projectId) ?: throw MissingProjectException
        require(board.boardId == snapshot.board.boardId) { "Project board identity cannot change." }
        val oldNodes = nodesForBoard(board.boardId)
        val oldEdges = edgesForBoard(board.boardId)
        val nodes = diff(oldNodes, snapshot.nodes, PlotNodeEntity::nodeId, PlotNodeEntity::displayOrder)
        val edges = diff(oldEdges, snapshot.edges, PlotEdgeEntity::edgeId, PlotEdgeEntity::displayOrder)

        updateBoard(snapshot.board)
        edges.removed.chunked(SaveIdsPerStatement).forEach { deleteEdges(board.boardId, it) }
        nodes.removed.chunked(SaveIdsPerStatement).forEach { deleteNodes(board.boardId, it) }

        // Unique displayOrder is checked per row, even inside this transaction. Vacate every
        // moved row before inserting or assigning final orders, including swaps and Undo.
        // Only order changes are parked; ordinary field edits do not rewrite extra rows.
        if (nodes.reordered.isNotEmpty()) updateNodes(
            nodes.reordered.map { it.copy(displayOrder = temporaryDisplayOrder(it.displayOrder)) },
        )
        if (edges.reordered.isNotEmpty()) updateEdges(
            edges.reordered.map { it.copy(displayOrder = temporaryDisplayOrder(it.displayOrder)) },
        )
        if (nodes.added.isNotEmpty()) insertNodes(nodes.added)
        if (nodes.updated.isNotEmpty()) updateNodes(nodes.updated)
        if (edges.added.isNotEmpty()) insertEdges(edges.added)
        if (edges.updated.isNotEmpty()) updateEdges(edges.updated)
        touchProject(active.projectId, snapshot.project.updatedAtEpochMillis)
        return active.thumbnailRevision + 1
    }

    private fun <T, Id> diff(
        old: List<T>,
        desired: List<T>,
        id: (T) -> Id,
        order: (T) -> Int,
    ): Changes<T, Id> {
        val oldById = old.associateBy(id)
        val desiredById = desired.associateBy(id)
        val updated = desired.filter { value -> oldById[id(value)]?.let { it != value } == true }
        return Changes(
            added = desired.filter { id(it) !in oldById },
            updated = updated,
            removed = old.map(id).filterNot { it in desiredById },
            reordered = updated.mapNotNull { value ->
                oldById[id(value)]?.takeIf { order(it) != order(value) }
            },
        )
    }

    private fun temporaryDisplayOrder(order: Int): Int {
        require(order >= 0) { "Persisted display order must be non-negative." }
        return -order - 1
    }
}

// Leave room for boardId within the 999-binding limit of older supported Android SQLite builds.
private const val SaveIdsPerStatement = 900
private data class Changes<T, Id>(
    val added: List<T>,
    val updated: List<T>,
    val removed: List<Id>,
    val reordered: List<T>,
)
private object MissingProjectException : IllegalStateException()
data class RoomProjectBoardSnapshot(
    val project: ProjectEntity,
    val board: BoardEntity,
    val nodes: List<PlotNodeEntity>,
    val edges: List<PlotEdgeEntity>,
)
data class RoomProjectHeader(
    val project: ProjectEntity,
    val board: BoardEntity,
)

class RoomProjectRepository(
    private val database: PlotCanvasDatabase,
    private val thumbnailScheduler: ProjectThumbnailScheduler? = null,
    private val recoveryScheduler: ProjectRecoveryScheduler? = null,
) : ProjectRepository {
    override suspend fun loadProject(projectId: ProjectId): ProjectLoadResult = withContext(Dispatchers.IO) {
        try {
            val rows = database.boardSnapshotDao().load(projectId.value) ?: return@withContext ProjectLoadResult.NotFound
            ProjectLoadResult.Loaded(rows.toDomain())
        } catch (error: IllegalArgumentException) {
            ProjectLoadResult.InvalidData(error.message ?: "项目数据无效。")
        } catch (error: Throwable) {
            ProjectLoadResult.Failure(error)
        }
    }

    override suspend fun saveBoard(projectId: ProjectId, snapshot: BoardSnapshot, savedAtEpochMillis: Long): ProjectSaveResult = withContext(Dispatchers.IO) {
        try {
            snapshot.validatedEditorState()
            val current = database.boardSnapshotDao().loadHeader(projectId.value)
                ?: return@withContext ProjectSaveResult.NotFound
            val effectiveSavedAt = maxOf(savedAtEpochMillis, current.project.createdAtEpochMillis)
            val revision = database.boardSnapshotDao().saveIncrementally(
                snapshot.toRoom(current.project, effectiveSavedAt),
            )
            thumbnailScheduler?.schedule(projectId, revision, snapshot)
            runCatching {
                recoveryScheduler?.schedule(
                    ProjectBoardSnapshot(
                        project = current.project.copy(
                            updatedAtEpochMillis = effectiveSavedAt,
                            thumbnailRevision = revision,
                        ).toDomainMetadata(),
                        board = snapshot,
                    ),
                )
            }
            ProjectSaveResult.Saved
        } catch (error: MissingProjectException) {
            ProjectSaveResult.NotFound
        } catch (error: Throwable) {
            ProjectSaveResult.Failure(error)
        }
    }
}

private fun RoomProjectBoardSnapshot.toDomain(): ProjectBoardSnapshot {
    validateOrder(nodes.map { it.displayOrder }, "node")
    validateOrder(edges.map { it.displayOrder }, "edge")
    val project = project.toDomainMetadata()
    val boardId = BoardId(board.boardId)
    return ProjectBoardSnapshot(
        project,
        BoardSnapshot(
            boardId = boardId,
            nodes = nodes.map { PlotNode(PlotNodeId(it.nodeId), CanvasPoint(it.x, it.y), it.text, it.width) },
            edges = edges.map { edge -> edge.toDomain() },
            canvasTransform = CanvasTransform(CanvasPoint(board.offsetX, board.offsetY), board.scale),
            nextNodeIdValue = board.nextNodeIdValue,
            nextEdgeIdValue = board.nextEdgeIdValue,
            canvasAppearance = CanvasAppearance(
                paperPreset = CanvasPaperPreset.fromStorageKey(board.paperPreset),
                showGrid = board.showGrid,
                showAxes = board.showAxes,
            ),
        ),
    )
}

private fun ProjectEntity.toDomainMetadata() = ProjectMetadata(
    id = ProjectId(projectId),
    name = name,
    createdAtEpochMillis = createdAtEpochMillis,
    updatedAtEpochMillis = updatedAtEpochMillis,
    deletionState = ProjectDeletionState.valueOf(deletionState),
    manualSortPosition = manualSortPosition,
    thumbnailRevision = thumbnailRevision,
)

private fun PlotEdgeEntity.toDomain(): PlotEdge {
    require((controlX == null) == (controlY == null)) { "控制点坐标必须同时存在或同时为空。" }
    return PlotEdge(
        id = PlotEdgeId(edgeId),
        sourceNodeId = PlotNodeId(sourceNodeId),
        targetNodeId = PlotNodeId(targetNodeId),
        controlPoint = controlX?.let { EdgeControlPoint(CanvasPoint(it, requireNotNull(controlY))) },
        color = PlotEdgeColor.entries.firstOrNull { it.name == colorKey }
            ?: throw IllegalArgumentException("未知边颜色。"),
        relationshipText = relationshipText,
        detailNote = detailNote,
        noteAnchor = noteAnchorProgress?.let(::EdgeNoteAnchor),
    )
}

private fun BoardSnapshot.toRoom(project: ProjectEntity, savedAtEpochMillis: Long): RoomProjectBoardSnapshot = RoomProjectBoardSnapshot(
    project = project.copy(updatedAtEpochMillis = savedAtEpochMillis),
    board = BoardEntity(
        boardId.value,
        project.projectId,
        canvasTransform.offset.x,
        canvasTransform.offset.y,
        canvasTransform.scale,
        nextNodeIdValue,
        nextEdgeIdValue,
        canvasAppearance.paperPreset.storageKey,
        canvasAppearance.showGrid,
        canvasAppearance.showAxes,
    ),
    nodes = nodes.mapIndexed { index, node -> PlotNodeEntity(boardId.value, node.id.sessionValue, node.topLeftWorld.x, node.topLeftWorld.y, node.widthWorld, node.text, index) },
    edges = edges.mapIndexed { index, edge -> PlotEdgeEntity(boardId.value, edge.id.sessionValue, edge.sourceNodeId.sessionValue, edge.targetNodeId.sessionValue, edge.color.name, edge.controlPoint?.positionWorld?.x, edge.controlPoint?.positionWorld?.y, edge.relationshipText, edge.detailNote, edge.noteAnchor?.progress, index) },
)

private fun validateOrder(orders: List<Int>, label: String) {
    require(orders == orders.indices.toList()) { "Persisted $label order must be contiguous." }
}
