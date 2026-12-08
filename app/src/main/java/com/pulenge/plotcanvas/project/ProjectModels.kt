package com.pulenge.plotcanvas.project

@JvmInline
value class ProjectId(val value: String) {
    init {
        require(value.isNotBlank()) { "Project ID must not be blank." }
    }

    override fun toString(): String = value
}

@JvmInline
value class BoardId(val value: String) {
    init {
        require(value.isNotBlank()) { "Board ID must not be blank." }
    }

    override fun toString(): String = value
}

enum class ProjectDeletionState {
    Active,
    Deleted,
}

data class ProjectMetadata(
    val id: ProjectId,
    val name: String,
    val createdAtEpochMillis: Long,
    val updatedAtEpochMillis: Long,
    val deletionState: ProjectDeletionState,
    val manualSortPosition: Long,
    val thumbnailRevision: Long,
) {
    init {
        require(name.isNotBlank()) { "Project name must not be blank." }
        require(createdAtEpochMillis >= 0L) { "Creation time must be non-negative." }
        require(updatedAtEpochMillis >= createdAtEpochMillis) {
            "Update time must not precede creation time."
        }
        require(thumbnailRevision >= 0L) { "Thumbnail revision must be non-negative." }
    }
}
