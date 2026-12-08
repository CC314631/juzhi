package com.pulenge.plotcanvas.persistence.room

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "projects", indices = [Index(value = ["deletionState", "updatedAtEpochMillis"])])
data class ProjectEntity(
    @PrimaryKey val projectId: String,
    val name: String,
    val createdAtEpochMillis: Long,
    val updatedAtEpochMillis: Long,
    val deletionState: String,
    val manualSortPosition: Long,
    val thumbnailRevision: Long,
)

@Entity(
    tableName = "boards",
    foreignKeys = [ForeignKey(ProjectEntity::class, ["projectId"], ["projectId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index(value = ["projectId"], unique = true)],
)
data class BoardEntity(
    @PrimaryKey val boardId: String,
    val projectId: String,
    val offsetX: Double,
    val offsetY: Double,
    val scale: Double,
    val nextNodeIdValue: Long,
    val nextEdgeIdValue: Long,
    val paperPreset: String,
    val showGrid: Boolean,
    val showAxes: Boolean,
)

@Entity(
    tableName = "plot_nodes",
    primaryKeys = ["boardId", "nodeId"],
    foreignKeys = [ForeignKey(BoardEntity::class, ["boardId"], ["boardId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index(value = ["boardId", "displayOrder"], unique = true)],
)
data class PlotNodeEntity(
    val boardId: String,
    val nodeId: Long,
    val x: Double,
    val y: Double,
    val width: Double,
    val text: String,
    val displayOrder: Int,
)

@Entity(
    tableName = "plot_edges",
    primaryKeys = ["boardId", "edgeId"],
    foreignKeys = [
        ForeignKey(BoardEntity::class, ["boardId"], ["boardId"], onDelete = ForeignKey.CASCADE),
        ForeignKey(PlotNodeEntity::class, ["boardId", "nodeId"], ["boardId", "sourceNodeId"], onDelete = ForeignKey.CASCADE),
        ForeignKey(PlotNodeEntity::class, ["boardId", "nodeId"], ["boardId", "targetNodeId"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [
        Index(value = ["boardId", "displayOrder"], unique = true),
        Index(value = ["boardId", "sourceNodeId", "targetNodeId"], unique = true),
        Index(value = ["boardId", "targetNodeId"]),
    ],
)
data class PlotEdgeEntity(
    val boardId: String,
    val edgeId: Long,
    val sourceNodeId: Long,
    val targetNodeId: Long,
    val colorKey: String,
    val controlX: Double?,
    val controlY: Double?,
    val relationshipText: String,
    val detailNote: String,
    val noteAnchorProgress: Double?,
    val displayOrder: Int,
)
@Entity(tableName = "project_home_settings")
data class ProjectHomeSettingsEntity(
    @PrimaryKey val singletonId: Int = 0,
    val sortMode: String,
)

@Entity(
    tableName = "project_thumbnails",
    foreignKeys = [ForeignKey(ProjectEntity::class, ["projectId"], ["projectId"], onDelete = ForeignKey.CASCADE)],
)
data class ProjectThumbnailEntity(
    @PrimaryKey val projectId: String,
    val revision: Long,
    val png: ByteArray,
)
