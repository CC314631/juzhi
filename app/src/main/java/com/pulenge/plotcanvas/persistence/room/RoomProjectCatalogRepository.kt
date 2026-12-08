package com.pulenge.plotcanvas.persistence.room

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import com.pulenge.plotcanvas.canvas.CanvasPoint
import com.pulenge.plotcanvas.canvas.CanvasTransform
import com.pulenge.plotcanvas.editor.EditorState
import com.pulenge.plotcanvas.persistence.ProjectCatalogRepository
import com.pulenge.plotcanvas.persistence.ProjectCatalogResult
import com.pulenge.plotcanvas.project.BoardId
import com.pulenge.plotcanvas.project.ProjectCardSummary
import com.pulenge.plotcanvas.project.ProjectDeletionState
import com.pulenge.plotcanvas.project.ProjectId
import com.pulenge.plotcanvas.project.ProjectSortMode
import com.pulenge.plotcanvas.project.normalizedProjectName
import com.pulenge.plotcanvas.recovery.ProjectRecoveryCleaner
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

data class ProjectCardRow(
    val projectId: String,
    val name: String,
    val updatedAtEpochMillis: Long,
    val manualSortPosition: Long,
    val thumbnailRevision: Long,
    val png: ByteArray?,
)

@Dao
abstract class ProjectCatalogDao {
    @Query("SELECT p.projectId, p.name, p.updatedAtEpochMillis, p.manualSortPosition, p.thumbnailRevision, t.png FROM projects p LEFT JOIN project_thumbnails t ON p.projectId = t.projectId WHERE p.deletionState = 'Active' ORDER BY p.updatedAtEpochMillis DESC, p.projectId ASC")
    abstract fun activeRecent(): Flow<List<ProjectCardRow>>

    @Query("SELECT p.projectId, p.name, p.updatedAtEpochMillis, p.manualSortPosition, p.thumbnailRevision, t.png FROM projects p LEFT JOIN project_thumbnails t ON p.projectId = t.projectId WHERE p.deletionState = 'Active' ORDER BY p.manualSortPosition ASC, p.projectId ASC")
    abstract fun activeManual(): Flow<List<ProjectCardRow>>

    @Query("SELECT p.projectId, p.name, p.updatedAtEpochMillis, p.manualSortPosition, p.thumbnailRevision, t.png FROM projects p LEFT JOIN project_thumbnails t ON p.projectId = t.projectId WHERE p.deletionState = 'Deleted' ORDER BY p.updatedAtEpochMillis DESC, p.projectId ASC")
    abstract fun deleted(): Flow<List<ProjectCardRow>>

    @Query("SELECT COALESCE(MAX(manualSortPosition), -1) + 1 FROM projects")
    protected abstract suspend fun nextManualSortPosition(): Long

    @Insert(onConflict = OnConflictStrategy.ABORT)
    protected abstract suspend fun insertProject(project: ProjectEntity)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    protected abstract suspend fun insertBoard(board: BoardEntity)

    @Query("UPDATE projects SET name = :name WHERE projectId = :projectId AND deletionState = 'Active'")
    abstract suspend fun rename(projectId: String, name: String): Int

    @Query("UPDATE projects SET deletionState = 'Deleted' WHERE projectId IN (:projectIds) AND deletionState = 'Active'")
    abstract suspend fun softDelete(projectIds: List<String>): Int

    @Query("UPDATE projects SET deletionState = 'Active' WHERE projectId IN (:projectIds) AND deletionState = 'Deleted'")
    abstract suspend fun restore(projectIds: List<String>): Int

    @Query("SELECT projectId FROM projects WHERE projectId IN (:projectIds) AND deletionState = 'Deleted'")
    protected abstract suspend fun deletedIds(projectIds: List<String>): List<String>

    @Query("DELETE FROM projects WHERE projectId IN (:projectIds) AND deletionState = 'Deleted'")
    protected abstract suspend fun permanentlyDeleteRows(projectIds: List<String>): Int

    @Query("SELECT projectId FROM projects WHERE deletionState = 'Active'")
    protected abstract suspend fun activeIds(): List<String>

    @Query("UPDATE projects SET manualSortPosition = :position WHERE projectId = :projectId AND deletionState = 'Active'")
    protected abstract suspend fun setManualPosition(projectId: String, position: Long): Int

    @Query("SELECT sortMode FROM project_home_settings WHERE singletonId = 0")
    abstract suspend fun sortMode(): String?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun saveSettings(value: ProjectHomeSettingsEntity)

    @Query("SELECT thumbnailRevision FROM projects WHERE projectId = :projectId")
    protected abstract suspend fun thumbnailRevision(projectId: String): Long?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    protected abstract suspend fun saveThumbnail(value: ProjectThumbnailEntity)

    @Transaction
    open suspend fun saveThumbnailIfCurrent(projectId: String, revision: Long, png: ByteArray): Boolean {
        if (thumbnailRevision(projectId) != revision) return false
        saveThumbnail(ProjectThumbnailEntity(projectId, revision, png))
        return true
    }

    @Transaction
    open suspend fun createProject(project: ProjectEntity, board: BoardEntity) {
        insertProject(project)
        insertBoard(board)
    }

    @Transaction
    open suspend fun reorder(projectIds: List<String>): Boolean {
        val active = activeIds()
        if (active.size != projectIds.size || active.toSet() != projectIds.toSet()) return false
        projectIds.forEachIndexed { index, id -> setManualPosition(id, index.toLong()) }
        return true
    }

    @Transaction
    open suspend fun permanentlyDelete(projectIds: List<String>): List<String> {
        val deleted = deletedIds(projectIds)
        if (deleted.isNotEmpty()) permanentlyDeleteRows(deleted)
        return deleted
    }

    @Transaction
    open suspend fun insertProjectAtEnd(projectId: String, name: String, nowEpochMillis: Long): ProjectId {
        val boardId = BoardId(UUID.randomUUID().toString())
        val project = ProjectEntity(projectId, name, nowEpochMillis, nowEpochMillis, ProjectDeletionState.Active.name, nextManualSortPosition(), 0L)
        val board = BoardEntity(boardId.value, projectId, 0.0, 0.0, 1.0, EditorState().nextNodeIdValue, EditorState().nextEdgeIdValue, "white", false, false)
        createProject(project, board)
        return ProjectId(projectId)
    }
}

class RoomProjectCatalogRepository(
    private val database: PlotCanvasDatabase,
    private val recoveryCleaner: ProjectRecoveryCleaner? = null,
) : ProjectCatalogRepository {
    private val dao = database.projectCatalogDao()

    override fun observeActiveProjects(sortMode: ProjectSortMode): Flow<List<ProjectCardSummary>> =
        (if (sortMode == ProjectSortMode.RecentEdited) dao.activeRecent() else dao.activeManual()).map { rows -> rows.map(ProjectCardRow::toSummary) }

    override fun observeDeletedProjects(): Flow<List<ProjectCardSummary>> = dao.deleted().map { rows -> rows.map(ProjectCardRow::toSummary) }

    override suspend fun createProject(name: String, nowEpochMillis: Long): ProjectCatalogResult<ProjectId> = withContext(Dispatchers.IO) {
        val normalized = normalizedProjectName(name)
        if (normalized.isBlank()) return@withContext ProjectCatalogResult.InvalidName("项目名称不能为空。")
        try {
            ProjectCatalogResult.Success(dao.insertProjectAtEnd(UUID.randomUUID().toString(), normalized, nowEpochMillis))
        } catch (error: Throwable) {
            ProjectCatalogResult.Failure(error)
        }
    }

    override suspend fun renameProject(projectId: ProjectId, name: String): ProjectCatalogResult<Unit> = withContext(Dispatchers.IO) {
        val normalized = normalizedProjectName(name)
        if (normalized.isBlank()) return@withContext ProjectCatalogResult.InvalidName("项目名称不能为空。")
        update { dao.rename(projectId.value, normalized) }
    }

    override suspend fun softDelete(projectIds: Set<ProjectId>): ProjectCatalogResult<Unit> = withContext(Dispatchers.IO) {
        update { dao.softDelete(projectIds.map(ProjectId::value)) }
    }

    override suspend fun restore(projectIds: Set<ProjectId>): ProjectCatalogResult<Unit> = withContext(Dispatchers.IO) {
        update { dao.restore(projectIds.map(ProjectId::value)) }
    }

    override suspend fun permanentlyDelete(projectIds: Set<ProjectId>): ProjectCatalogResult<Unit> = withContext(Dispatchers.IO) {
        try {
            val deleted = dao.permanentlyDelete(projectIds.map(ProjectId::value)).map(::ProjectId).toSet()
            if (deleted.isEmpty()) {
                ProjectCatalogResult.NotFound
            } else {
                recoveryCleaner?.deleteCopies(deleted)
                ProjectCatalogResult.Success(Unit)
            }
        } catch (error: Throwable) {
            ProjectCatalogResult.Failure(error)
        }
    }

    override suspend fun updateManualOrder(projectIds: List<ProjectId>): ProjectCatalogResult<Unit> = withContext(Dispatchers.IO) {
        try {
            if (dao.reorder(projectIds.map(ProjectId::value))) ProjectCatalogResult.Success(Unit) else ProjectCatalogResult.NotFound
        } catch (error: Throwable) {
            ProjectCatalogResult.Failure(error)
        }
    }

    override suspend fun loadSortMode(): ProjectSortMode = withContext(Dispatchers.IO) {
        dao.sortMode()?.let { value -> ProjectSortMode.entries.firstOrNull { it.name == value } } ?: ProjectSortMode.RecentEdited
    }

    override suspend fun saveSortMode(sortMode: ProjectSortMode): ProjectCatalogResult<Unit> = withContext(Dispatchers.IO) {
        try {
            dao.saveSettings(ProjectHomeSettingsEntity(sortMode = sortMode.name))
            ProjectCatalogResult.Success(Unit)
        } catch (error: Throwable) {
            ProjectCatalogResult.Failure(error)
        }
    }

    override suspend fun writeThumbnailIfCurrent(projectId: ProjectId, revision: Long, png: ByteArray): ProjectCatalogResult<Unit> = withContext(Dispatchers.IO) {
        try {
            if (dao.saveThumbnailIfCurrent(projectId.value, revision, png)) ProjectCatalogResult.Success(Unit) else ProjectCatalogResult.NotFound
        } catch (error: Throwable) {
            ProjectCatalogResult.Failure(error)
        }
    }

    private suspend fun update(operation: suspend () -> Int): ProjectCatalogResult<Unit> = try {
        if (operation() > 0) ProjectCatalogResult.Success(Unit) else ProjectCatalogResult.NotFound
    } catch (error: Throwable) {
        ProjectCatalogResult.Failure(error)
    }
}

private fun ProjectCardRow.toSummary() = ProjectCardSummary(
    id = ProjectId(projectId),
    name = name,
    updatedAtEpochMillis = updatedAtEpochMillis,
    manualSortPosition = manualSortPosition,
    thumbnailRevision = thumbnailRevision,
    thumbnailPng = png,
)
