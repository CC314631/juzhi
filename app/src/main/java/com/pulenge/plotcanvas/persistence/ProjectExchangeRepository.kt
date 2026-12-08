package com.pulenge.plotcanvas.persistence

import com.pulenge.plotcanvas.exchange.JuzhiImportProject
import com.pulenge.plotcanvas.project.ProjectId

interface ProjectExchangeRepository {
    suspend fun importProject(value: JuzhiImportProject, importedAtEpochMillis: Long): ProjectImportResult
}

sealed interface ProjectImportResult {
    data class Imported(val projectId: ProjectId) : ProjectImportResult
    data class InvalidData(val message: String) : ProjectImportResult
    data class Failure(val cause: Throwable) : ProjectImportResult
}
