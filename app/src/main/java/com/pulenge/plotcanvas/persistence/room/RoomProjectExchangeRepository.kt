package com.pulenge.plotcanvas.persistence.room

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import com.pulenge.plotcanvas.exchange.JuzhiImportProject
import com.pulenge.plotcanvas.persistence.ProjectImportResult
import com.pulenge.plotcanvas.persistence.ProjectExchangeRepository
import com.pulenge.plotcanvas.persistence.ProjectThumbnailScheduler
import com.pulenge.plotcanvas.recovery.ProjectRecoveryScheduler
import com.pulenge.plotcanvas.project.BoardId
import com.pulenge.plotcanvas.project.ProjectDeletionState
import com.pulenge.plotcanvas.project.ProjectId
import com.pulenge.plotcanvas.project.ProjectMetadata
import com.pulenge.plotcanvas.project.ProjectBoardSnapshot
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Dao
abstract class ProjectExchangeDao {
    @Query("SELECT COALESCE(MAX(manualSortPosition), -1) + 1 FROM projects")
    protected abstract suspend fun nextManualSortPosition(): Long

    @Insert(onConflict = OnConflictStrategy.ABORT)
    protected abstract suspend fun insertProject(value: ProjectEntity)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    protected abstract suspend fun insertBoard(value: BoardEntity)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    protected abstract suspend fun insertNodes(values: List<PlotNodeEntity>)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    protected abstract suspend fun insertEdges(values: List<PlotEdgeEntity>)

    @Transaction
    open suspend fun insertImported(
        projectId: String,
        boardId: String,
        import: JuzhiImportProject,
        importedAtEpochMillis: Long,
    ): Long {
        val snapshot = import.board
        snapshot.validatedEditorState()
        val project = ProjectEntity(
            projectId = projectId,
            name = import.name,
            createdAtEpochMillis = importedAtEpochMillis,
            updatedAtEpochMillis = importedAtEpochMillis,
            deletionState = ProjectDeletionState.Active.name,
            manualSortPosition = nextManualSortPosition(),
            thumbnailRevision = 1L,
        )
        val board = BoardEntity(
            boardId = boardId,
            projectId = projectId,
            offsetX = snapshot.canvasTransform.offset.x,
            offsetY = snapshot.canvasTransform.offset.y,
            scale = snapshot.canvasTransform.scale,
            nextNodeIdValue = snapshot.nextNodeIdValue,
            nextEdgeIdValue = snapshot.nextEdgeIdValue,
            paperPreset = snapshot.canvasAppearance.paperPreset.storageKey,
            showGrid = snapshot.canvasAppearance.showGrid,
            showAxes = snapshot.canvasAppearance.showAxes,
        )
        insertProject(project)
        insertBoard(board)
        insertNodes(snapshot.nodes.mapIndexed { index, node ->
            PlotNodeEntity(boardId, node.id.sessionValue, node.topLeftWorld.x, node.topLeftWorld.y, node.widthWorld, node.text, index)
        })
        insertEdges(snapshot.edges.mapIndexed { index, edge ->
            PlotEdgeEntity(
                boardId, edge.id.sessionValue, edge.sourceNodeId.sessionValue, edge.targetNodeId.sessionValue,
                edge.color.name, edge.controlPoint?.positionWorld?.x, edge.controlPoint?.positionWorld?.y,
                edge.relationshipText, edge.detailNote, edge.noteAnchor?.progress, index,
            )
        })
        return project.thumbnailRevision
    }
}

class RoomProjectExchangeRepository(
    private val database: PlotCanvasDatabase,
    private val thumbnailScheduler: ProjectThumbnailScheduler? = null,
    private val recoveryScheduler: ProjectRecoveryScheduler? = null,
) : ProjectExchangeRepository {
    override suspend fun importProject(value: JuzhiImportProject, importedAtEpochMillis: Long): ProjectImportResult = withContext(Dispatchers.IO) {
        try {
            value.board.validatedEditorState()
            val projectId = ProjectId(UUID.randomUUID().toString())
            val boardId = BoardId(UUID.randomUUID().toString())
            val revision = database.projectExchangeDao().insertImported(projectId.value, boardId.value, value, importedAtEpochMillis)
            val importedBoard = value.board.copy(boardId = boardId)
            thumbnailScheduler?.schedule(projectId, revision, importedBoard)
            runCatching {
                recoveryScheduler?.schedule(
                    ProjectBoardSnapshot(
                        project = ProjectMetadata(
                            id = projectId,
                            name = value.name,
                            createdAtEpochMillis = importedAtEpochMillis,
                            updatedAtEpochMillis = importedAtEpochMillis,
                            deletionState = ProjectDeletionState.Active,
                            manualSortPosition = 0L,
                            thumbnailRevision = revision,
                        ),
                        board = importedBoard,
                    ),
                )
            }
            ProjectImportResult.Imported(projectId)
        } catch (error: IllegalArgumentException) {
            ProjectImportResult.InvalidData(error.message ?: "导入项目无效。")
        } catch (error: Throwable) {
            ProjectImportResult.Failure(error)
        }
    }
}
