package com.pulenge.plotcanvas.project

enum class ProjectSortMode {
    RecentEdited,
    Manual,
}

data class ProjectCardSummary(
    val id: ProjectId,
    val name: String,
    val updatedAtEpochMillis: Long,
    val manualSortPosition: Long,
    val thumbnailRevision: Long,
    val thumbnailPng: ByteArray?,
)

fun normalizedProjectName(value: String): String = value.trim()
