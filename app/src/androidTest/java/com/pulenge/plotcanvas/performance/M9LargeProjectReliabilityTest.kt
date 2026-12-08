package com.pulenge.plotcanvas.performance

import android.os.Debug
import android.os.SystemClock
import android.util.Log
import androidx.core.content.FileProvider
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import com.pulenge.plotcanvas.PlotCanvasApplication
import com.pulenge.plotcanvas.exchange.AndroidJuzhiFileExchange
import com.pulenge.plotcanvas.exchange.JUZHI_MAX_FILE_BYTES
import com.pulenge.plotcanvas.exchange.JuzhiImportProject
import com.pulenge.plotcanvas.exchange.JuzhiFileExchangeResult
import com.pulenge.plotcanvas.exchange.JuzhiProjectCodec
import com.pulenge.plotcanvas.persistence.ProjectCatalogResult
import com.pulenge.plotcanvas.persistence.ProjectImportResult
import com.pulenge.plotcanvas.persistence.ProjectLoadResult
import com.pulenge.plotcanvas.persistence.ProjectSaveResult
import com.pulenge.plotcanvas.persistence.room.PlotCanvasDatabase
import com.pulenge.plotcanvas.persistence.room.RoomProjectCatalogRepository
import com.pulenge.plotcanvas.persistence.room.RoomProjectExchangeRepository
import com.pulenge.plotcanvas.persistence.room.RoomProjectRepository
import com.pulenge.plotcanvas.project.BoardSnapshot
import com.pulenge.plotcanvas.project.ProjectBoardSnapshot
import com.pulenge.plotcanvas.project.ProjectSortMode
import com.pulenge.plotcanvas.recovery.FileProjectRecoveryStore
import com.pulenge.plotcanvas.recovery.ProjectRecoveryService
import com.pulenge.plotcanvas.recovery.RecoveryReadResult
import com.pulenge.plotcanvas.recovery.RecoveryRestoreResult
import com.pulenge.plotcanvas.recovery.RecoveryWriteResult
import com.pulenge.plotcanvas.testing.M9GraphScale
import com.pulenge.plotcanvas.testing.M9LargeGraphFixtureFactory
import com.pulenge.plotcanvas.testing.M9RepresentativeGraphFixtureFactory
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.first
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

class M9LargeProjectReliabilityTest {
    @Test
    fun supportedProjectSavesReopensExportsImportsAndRestoresWithoutOverwritingSource() = runBlocking {
        val manualAction = manualAcceptanceAction()
        if (manualAction != null) {
            when (manualAction) {
                ManualSupportedAction -> prepareManualAcceptanceProject(M9GraphScale.Supported)
                ManualRepresentativeAction -> prepareManualAcceptanceProject(
                    M9GraphScale.Supported,
                    representative = true,
                )
                ManualCleanupAction -> deleteManualAcceptanceProjects(
                    application = targetApplication(),
                    projectNames = ManualAcceptanceProjectNames.values.toSet() + ManualRepresentativeProjectName,
                )
                else -> assumeTrue(
                    "This test handles m9ManualProject=supported, representative, or cleanup.",
                    false,
                )
            }
            return@runBlocking
        }
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val database = Room.inMemoryDatabaseBuilder(context, PlotCanvasDatabase::class.java).build()
        val recoveryRoot = File(context.cacheDir, "m9-supported-recovery-${UUID.randomUUID()}")
        val exchangeFile = File(
            File(context.cacheDir, "juzhi-share").apply { mkdirs() },
            "m9-supported-${UUID.randomUUID()}.juzhi",
        )
        val fixture = M9LargeGraphFixtureFactory.create(M9GraphScale.Supported)
        val catalog = RoomProjectCatalogRepository(database)
        val repository = RoomProjectRepository(database)
        val exchangeRepository = RoomProjectExchangeRepository(database)
        val adapter = AndroidJuzhiFileExchange(context, repository, exchangeRepository)
        val store = FileProjectRecoveryStore(recoveryRoot)
        val memoryBefore = memoryObservation()

        try {
            val sourceProjectId = (catalog.createProject("M9 五千节点", 1L) as ProjectCatalogResult.Success).value
            val initial = (repository.loadProject(sourceProjectId) as ProjectLoadResult.Loaded).value
            val sourceBoard = fixture.project.board.copy(boardId = initial.board.boardId)

            val saveStart = SystemClock.elapsedRealtime()
            assertEquals(ProjectSaveResult.Saved, repository.saveBoard(sourceProjectId, sourceBoard, 2L))
            val saveMillis = SystemClock.elapsedRealtime() - saveStart

            val reopenStart = SystemClock.elapsedRealtime()
            val reopened = (repository.loadProject(sourceProjectId) as ProjectLoadResult.Loaded).value
            val reopenMillis = SystemClock.elapsedRealtime() - reopenStart
            assertBoardContentEquals(sourceBoard, reopened.board)

            val uri = FileProvider.getUriForFile(
                context,
                context.packageName + ".juzhi.fileprovider",
                exchangeFile,
            )
            val exportStart = SystemClock.elapsedRealtime()
            assertTrue(adapter.exportTo(sourceProjectId, uri) is JuzhiFileExchangeResult.Success)
            val exportMillis = SystemClock.elapsedRealtime() - exportStart
            assertTrue(exchangeFile.length() in 1..JUZHI_MAX_FILE_BYTES.toLong())

            val importStart = SystemClock.elapsedRealtime()
            val importedResult = adapter.importFrom(uri) as JuzhiFileExchangeResult.Success
            val importMillis = SystemClock.elapsedRealtime() - importStart
            val importedProjectId = importedResult.value
            assertNotEquals(sourceProjectId, importedProjectId)
            val imported = (repository.loadProject(importedProjectId) as ProjectLoadResult.Loaded).value
            assertBoardContentEquals(sourceBoard, imported.board, compareBoardId = false)

            val recoveryWriteStart = SystemClock.elapsedRealtime()
            assertTrue(store.write(reopened) is RecoveryWriteResult.Written)
            val recoveryWriteMillis = SystemClock.elapsedRealtime() - recoveryWriteStart
            val copy = store.list(sourceProjectId).single()
            val recoveryService = ProjectRecoveryService(store, exchangeRepository)

            val restoreStart = SystemClock.elapsedRealtime()
            val restoredResult = recoveryService.restore(sourceProjectId, copy.id, 3L)
                as RecoveryRestoreResult.Restored
            val restoreMillis = SystemClock.elapsedRealtime() - restoreStart
            assertNotEquals(sourceProjectId, restoredResult.projectId)
            val restored = (repository.loadProject(restoredResult.projectId) as ProjectLoadResult.Loaded).value
            assertBoardContentEquals(sourceBoard, restored.board, compareBoardId = false)
            val sourceAfterRestore = (repository.loadProject(sourceProjectId) as ProjectLoadResult.Loaded).value
            assertBoardContentEquals(sourceBoard, sourceAfterRestore.board)

            logObservation(
                scale = M9GraphScale.Supported,
                fields = listOf(
                    "room_save_ms=$saveMillis",
                    "room_reopen_ms=$reopenMillis",
                    "export_ms=$exportMillis",
                    "import_ms=$importMillis",
                    "recovery_write_ms=$recoveryWriteMillis",
                    "recovery_restore_ms=$restoreMillis",
                    "file_bytes=${exchangeFile.length()}",
                    "pss_before_mib=${format(memoryBefore.pssMiB)}",
                    "pss_after_mib=${format(memoryObservation().pssMiB)}",
                    "heap_after_mib=${format(memoryObservation().heapMiB)}",
                ),
            )
        } finally {
            database.close()
            exchangeFile.delete()
            recoveryRoot.deleteRecursively()
        }
    }

    @Test
    fun stressProjectSaveReopenExchangeAndRecoveryObservation() = runBlocking {
        val manualAction = manualAcceptanceAction()
        if (manualAction != null) {
            if (manualAction == ManualStressAction) {
                prepareManualAcceptanceProject(M9GraphScale.Stress)
            } else {
                assumeTrue("This test handles m9ManualProject=stress.", false)
            }
            return@runBlocking
        }
        val arguments = InstrumentationRegistry.getArguments()
        assumeTrue("Run explicitly with m9Stress=true", arguments.getString("m9Stress") == "true")

        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val database = Room.inMemoryDatabaseBuilder(context, PlotCanvasDatabase::class.java).build()
        val root = File(context.cacheDir, "m9-stress-${UUID.randomUUID()}")
        val exchangeFile = File(root, "stress.juzhi")
        val fixture = M9LargeGraphFixtureFactory.create(M9GraphScale.Stress)
        val catalog = RoomProjectCatalogRepository(database)
        val repository = RoomProjectRepository(database)
        val store = FileProjectRecoveryStore(File(root, "recovery"))
        val memoryBefore = memoryObservation()

        try {
            root.mkdirs()
            val projectId = (catalog.createProject("M9 一万节点压力", 1L) as ProjectCatalogResult.Success).value
            val initial = (repository.loadProject(projectId) as ProjectLoadResult.Loaded).value
            val board = fixture.project.board.copy(boardId = initial.board.boardId)

            val saveStart = SystemClock.elapsedRealtime()
            assertEquals(ProjectSaveResult.Saved, repository.saveBoard(projectId, board, 2L))
            val saveMillis = SystemClock.elapsedRealtime() - saveStart
            val reopenStart = SystemClock.elapsedRealtime()
            val reopened = (repository.loadProject(projectId) as ProjectLoadResult.Loaded).value
            val reopenMillis = SystemClock.elapsedRealtime() - reopenStart
            assertBoardContentEquals(board, reopened.board)

            val exchangeStart = SystemClock.elapsedRealtime()
            val bytes = FileOutputStream(exchangeFile).use { JuzhiProjectCodec.encodeToStream(reopened, it) }
            val parsed = FileInputStream(exchangeFile).use(JuzhiProjectCodec::decodeFromStream)
            val exchangeMillis = SystemClock.elapsedRealtime() - exchangeStart
            assertTrue(bytes in 1..JUZHI_MAX_FILE_BYTES.toLong())
            assertEquals(board.nodes.size, parsed.board.nodes.size)
            assertEquals(board.edges.size, parsed.board.edges.size)

            val recoveryStart = SystemClock.elapsedRealtime()
            assertTrue(store.write(reopened) is RecoveryWriteResult.Written)
            val copy = store.list(projectId).single()
            val recoveryRead = store.read(projectId, copy.id) as RecoveryReadResult.Loaded
            val recoveryMillis = SystemClock.elapsedRealtime() - recoveryStart
            assertEquals(board.nodes.size, recoveryRead.project.board.nodes.size)
            assertEquals(board.edges.size, recoveryRead.project.board.edges.size)

            val memoryAfter = memoryObservation()
            logObservation(
                scale = M9GraphScale.Stress,
                fields = listOf(
                    "room_save_ms=$saveMillis",
                    "room_reopen_ms=$reopenMillis",
                    "exchange_round_trip_ms=$exchangeMillis",
                    "recovery_write_read_ms=$recoveryMillis",
                    "file_bytes=$bytes",
                    "pss_before_mib=${format(memoryBefore.pssMiB)}",
                    "pss_after_mib=${format(memoryAfter.pssMiB)}",
                    "heap_after_mib=${format(memoryAfter.heapMiB)}",
                ),
            )
        } finally {
            database.close()
            root.deleteRecursively()
        }
    }
}

private suspend fun prepareManualAcceptanceProject(scale: M9GraphScale, representative: Boolean = false) {
    val application = targetApplication()
    val projectName = if (representative) {
        ManualRepresentativeProjectName
    } else {
        requireNotNull(ManualAcceptanceProjectNames[scale])
    }
    if (!representative) deleteManualAcceptanceProjects(application, setOf(projectName))
    val fixture = if (representative) {
        M9RepresentativeGraphFixtureFactory.create(scale)
    } else {
        M9LargeGraphFixtureFactory.create(scale)
    }
    val importedProjectId = when (val result = application.projectExchangeRepository.importProject(
        value = JuzhiImportProject(
            sourceProjectId = "m9-manual-${if (representative) "representative" else scale.name.lowercase(Locale.ROOT)}",
            sourceBoardId = fixture.project.board.boardId.value,
            name = projectName,
            board = fixture.project.board,
        ),
        importedAtEpochMillis = System.currentTimeMillis(),
    )) {
        is ProjectImportResult.Imported -> result.projectId
        is ProjectImportResult.InvalidData -> error(result.message)
        is ProjectImportResult.Failure -> throw result.cause
    }
    val loaded = when (val result = application.projectRepository.loadProject(importedProjectId)) {
        is ProjectLoadResult.Loaded -> result.value
        ProjectLoadResult.NotFound -> error("Prepared M9 project was not persisted.")
        is ProjectLoadResult.InvalidData -> error(result.message)
        is ProjectLoadResult.Failure -> throw result.cause
    }

    assertEquals(projectName, loaded.project.name)
    assertBoardContentEquals(fixture.project.board, loaded.board, compareBoardId = false)
    assertEquals(
        200.64,
        loaded.board.nodes.sumOf { node -> node.text.count(Char::isHan) }.toDouble() /
            loaded.board.nodes.size,
        0.001,
    )
    assertTrue(loaded.board.edges.any { it.controlPoint != null })
    assertTrue(loaded.board.edges.any { it.relationshipText.isNotEmpty() })
    assertTrue(loaded.board.edges.any { it.detailNote.isNotEmpty() && it.noteAnchor != null })
    Log.i(
        ManualAcceptanceLogTag,
        "prepared|scale=${scale.name}|projectId=${importedProjectId.value}|name=$projectName|" +
            "nodes=${loaded.board.nodes.size}|edges=${loaded.board.edges.size}",
    )
}

private suspend fun deleteManualAcceptanceProjects(
    application: PlotCanvasApplication,
    projectNames: Set<String>,
) {
    val catalog = application.projectCatalogRepository
    val activeIds = catalog.observeActiveProjects(ProjectSortMode.RecentEdited)
        .first()
        .filter { it.name in projectNames }
        .mapTo(linkedSetOf()) { it.id }
    if (activeIds.isNotEmpty()) {
        assertTrue(catalog.softDelete(activeIds) is ProjectCatalogResult.Success)
    }
    val deletedIds = catalog.observeDeletedProjects()
        .first()
        .filter { it.name in projectNames }
        .mapTo(linkedSetOf()) { it.id }
    if (deletedIds.isNotEmpty()) {
        assertTrue(catalog.permanentlyDelete(deletedIds) is ProjectCatalogResult.Success)
    }
    Log.i(
        ManualAcceptanceLogTag,
        "cleanup|names=${projectNames.joinToString()}|deleted=${deletedIds.size}",
    )
}

private fun targetApplication(): PlotCanvasApplication =
    InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as PlotCanvasApplication

private fun manualAcceptanceAction(): String? =
    InstrumentationRegistry.getArguments().getString(ManualAcceptanceArgument)
        ?.trim()
        ?.lowercase(Locale.ROOT)
        ?.takeIf(String::isNotEmpty)

private fun Char.isHan(): Boolean =
    Character.UnicodeScript.of(code) == Character.UnicodeScript.HAN

private val ManualAcceptanceProjectNames = mapOf(
    M9GraphScale.Supported to "【M9 验收专用，可安全删除】5000 节点",
    M9GraphScale.Stress to "【M9 压力专用，可安全删除】10000 节点",
)
private const val ManualRepresentativeProjectName = "【M9 剧情代表图，可安全删除】5000 节点"
private const val ManualAcceptanceArgument = "m9ManualProject"
private const val ManualSupportedAction = "supported"
private const val ManualRepresentativeAction = "representative"
private const val ManualStressAction = "stress"
private const val ManualCleanupAction = "cleanup"
private const val ManualAcceptanceLogTag = "M9_MANUAL"

private fun assertBoardContentEquals(
    expected: BoardSnapshot,
    actual: BoardSnapshot,
    compareBoardId: Boolean = true,
) {
    if (compareBoardId) assertEquals(expected.boardId, actual.boardId)
    assertEquals(expected.nodes, actual.nodes)
    assertEquals(expected.edges, actual.edges)
    assertEquals(expected.canvasTransform, actual.canvasTransform)
    assertEquals(expected.nextNodeIdValue, actual.nextNodeIdValue)
    assertEquals(expected.nextEdgeIdValue, actual.nextEdgeIdValue)
    assertEquals(expected.canvasAppearance, actual.canvasAppearance)
}

private data class MemoryObservation(val pssMiB: Double, val heapMiB: Double)

private fun memoryObservation(): MemoryObservation {
    val runtime = Runtime.getRuntime()
    return MemoryObservation(
        pssMiB = Debug.getPss().toDouble() / 1024.0,
        heapMiB = (runtime.totalMemory() - runtime.freeMemory()).toDouble() / (1024.0 * 1024.0),
    )
}

private fun logObservation(scale: M9GraphScale, fields: List<String>) {
    Log.i(
        PerformanceLogTag,
        (listOf("scale=${scale.name}", "nodes=${scale.nodeCount}", "edges=${scale.edgeCount}") + fields)
            .joinToString("|"),
    )
}

private fun format(value: Double): String = String.format(Locale.ROOT, "%.1f", value)

private const val PerformanceLogTag = "M9_PERF"
