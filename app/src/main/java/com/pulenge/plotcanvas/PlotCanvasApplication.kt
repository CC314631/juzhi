package com.pulenge.plotcanvas

import android.app.Application
import com.pulenge.plotcanvas.persistence.ProjectCatalogRepository
import com.pulenge.plotcanvas.persistence.ProjectRepository
import com.pulenge.plotcanvas.persistence.ProjectExchangeRepository
import com.pulenge.plotcanvas.persistence.room.AndroidProjectThumbnailScheduler
import com.pulenge.plotcanvas.persistence.room.PlotCanvasDatabase
import com.pulenge.plotcanvas.persistence.room.RoomProjectCatalogRepository
import com.pulenge.plotcanvas.persistence.room.RoomProjectRepository
import com.pulenge.plotcanvas.persistence.room.RoomProjectExchangeRepository
import com.pulenge.plotcanvas.recovery.CoalescingProjectRecoveryScheduler
import com.pulenge.plotcanvas.recovery.FileProjectRecoveryStore
import com.pulenge.plotcanvas.recovery.ProjectRecoveryService
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

class PlotCanvasApplication : Application() {
    private val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val database by lazy { PlotCanvasDatabase.create(this) }
    private val recoveryStore by lazy {
        FileProjectRecoveryStore(File(noBackupFilesDir, "project-recovery"))
    }
    private val recoveryScheduler by lazy {
        CoalescingProjectRecoveryScheduler(applicationScope, recoveryStore)
    }
    val projectCatalogRepository: ProjectCatalogRepository by lazy {
        RoomProjectCatalogRepository(database, recoveryScheduler)
    }
    private val thumbnailScheduler by lazy { AndroidProjectThumbnailScheduler(applicationScope, projectCatalogRepository) }
    val projectRepository: ProjectRepository by lazy {
        RoomProjectRepository(database, thumbnailScheduler, recoveryScheduler)
    }
    val projectExchangeRepository: ProjectExchangeRepository by lazy {
        RoomProjectExchangeRepository(database, thumbnailScheduler, recoveryScheduler)
    }
    val projectRecoveryService: ProjectRecoveryService by lazy {
        ProjectRecoveryService(recoveryStore, projectExchangeRepository)
    }
}
