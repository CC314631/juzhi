package com.pulenge.plotcanvas.persistence

import com.pulenge.plotcanvas.project.BoardSnapshot
import com.pulenge.plotcanvas.project.ProjectId

interface ProjectThumbnailScheduler {
    fun schedule(projectId: ProjectId, revision: Long, snapshot: BoardSnapshot)
}
