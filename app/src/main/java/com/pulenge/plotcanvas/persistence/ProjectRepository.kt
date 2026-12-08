package com.pulenge.plotcanvas.persistence

import com.pulenge.plotcanvas.project.BoardSnapshot
import com.pulenge.plotcanvas.project.ProjectCardSummary
import com.pulenge.plotcanvas.project.ProjectBoardSnapshot
import com.pulenge.plotcanvas.project.ProjectId
import com.pulenge.plotcanvas.project.ProjectSortMode
import kotlinx.coroutines.flow.Flow

interface ProjectRepository {
    suspend fun loadProject(projectId: ProjectId): ProjectLoadResult

    suspend fun saveBoard(
        projectId: ProjectId,
        snapshot: BoardSnapshot,
        savedAtEpochMillis: Long,
    ): ProjectSaveResult
}

sealed interface ProjectLoadResult {
    data class Loaded(val value: ProjectBoardSnapshot) : ProjectLoadResult
    data object NotFound : ProjectLoadResult
    data class InvalidData(val message: String) : ProjectLoadResult
    data class Failure(val cause: Throwable) : ProjectLoadResult
}

sealed interface ProjectSaveResult {
    data object Saved : ProjectSaveResult
    data object NotFound : ProjectSaveResult
    data class Failure(val cause: Throwable) : ProjectSaveResult
}

interface ProjectCatalogRepository {
    fun observeActiveProjects(sortMode: ProjectSortMode): Flow<List<ProjectCardSummary>>
    fun observeDeletedProjects(): Flow<List<ProjectCardSummary>>
    suspend fun createProject(name: String, nowEpochMillis: Long): ProjectCatalogResult<ProjectId>
    suspend fun renameProject(projectId: ProjectId, name: String): ProjectCatalogResult<Unit>
    suspend fun writeThumbnailIfCurrent(projectId: ProjectId, revision: Long, png: ByteArray): ProjectCatalogResult<Unit>
    suspend fun softDelete(projectIds: Set<ProjectId>): ProjectCatalogResult<Unit>
    suspend fun restore(projectIds: Set<ProjectId>): ProjectCatalogResult<Unit>
    suspend fun permanentlyDelete(projectIds: Set<ProjectId>): ProjectCatalogResult<Unit>
    suspend fun updateManualOrder(projectIds: List<ProjectId>): ProjectCatalogResult<Unit>
    suspend fun loadSortMode(): ProjectSortMode
    suspend fun saveSortMode(sortMode: ProjectSortMode): ProjectCatalogResult<Unit>
}

sealed interface ProjectCatalogResult<out T> {
    data class Success<T>(val value: T) : ProjectCatalogResult<T>
    data class InvalidName(val message: String) : ProjectCatalogResult<Nothing>
    data object NotFound : ProjectCatalogResult<Nothing>
    data class Failure(val cause: Throwable) : ProjectCatalogResult<Nothing>
}
