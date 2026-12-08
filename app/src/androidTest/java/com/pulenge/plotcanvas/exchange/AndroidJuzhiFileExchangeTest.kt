package com.pulenge.plotcanvas.exchange

import androidx.core.content.FileProvider
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import com.pulenge.plotcanvas.canvas.CanvasPoint
import com.pulenge.plotcanvas.canvas.CanvasTransform
import com.pulenge.plotcanvas.editor.PlotNode
import com.pulenge.plotcanvas.editor.PlotNodeId
import com.pulenge.plotcanvas.persistence.ProjectExchangeRepository
import com.pulenge.plotcanvas.persistence.ProjectImportResult
import com.pulenge.plotcanvas.persistence.ProjectLoadResult
import com.pulenge.plotcanvas.persistence.ProjectRepository
import com.pulenge.plotcanvas.persistence.ProjectSaveResult
import com.pulenge.plotcanvas.persistence.room.PlotCanvasDatabase
import com.pulenge.plotcanvas.persistence.room.RoomProjectExchangeRepository
import com.pulenge.plotcanvas.persistence.room.RoomProjectRepository
import com.pulenge.plotcanvas.project.BoardId
import com.pulenge.plotcanvas.project.BoardSnapshot
import com.pulenge.plotcanvas.project.ProjectBoardSnapshot
import com.pulenge.plotcanvas.project.ProjectDeletionState
import com.pulenge.plotcanvas.project.ProjectId
import com.pulenge.plotcanvas.project.ProjectMetadata
import java.io.File
import java.io.RandomAccessFile
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AndroidJuzhiFileExchangeTest {
    @Test
    fun importsAValidJuzhiFromContentResolverUri() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val database = Room.inMemoryDatabaseBuilder(context, PlotCanvasDatabase::class.java).build()
        val file = File(File(context.cacheDir, "juzhi-share").apply { mkdirs() }, "adapter-import.juzhi")
        val stagingBefore = stagingFileNames(context)
        try {
            file.writeText(JuzhiProjectCodec.encode(sampleProject()))
            val uri = FileProvider.getUriForFile(context, context.packageName + ".juzhi.fileprovider", file)
            val adapter = AndroidJuzhiFileExchange(context, EmptyProjectRepository, RoomProjectExchangeRepository(database))

            val result = adapter.importFrom(uri)

            assertTrue(result is JuzhiFileExchangeResult.Success)
            val projectId = (result as JuzhiFileExchangeResult.Success).value
            val loaded = (RoomProjectRepository(database).loadProject(projectId) as ProjectLoadResult.Loaded).value
            assertEquals("来自 DocumentsProvider", loaded.project.name)
            assertEquals("导入节点", loaded.board.nodes.single().text)
            assertEquals(stagingBefore, stagingFileNames(context))
        } finally {
            file.delete()
            database.close()
        }
    }

    @Test
    fun successfulExportIsStrictlyDecodableAndCanBeImportedByTheSameVersion() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val database = Room.inMemoryDatabaseBuilder(context, PlotCanvasDatabase::class.java).build()
        val source = sampleProject()
        val file = File(File(context.cacheDir, "juzhi-share").apply { mkdirs() }, "adapter-export.juzhi")
        val uri = FileProvider.getUriForFile(context, context.packageName + ".juzhi.fileprovider", file)
        val stagingBefore = stagingFileNames(context)
        try {
            val adapter = AndroidJuzhiFileExchange(
                context,
                SnapshotProjectRepository(source),
                RoomProjectExchangeRepository(database),
            )

            assertTrue(adapter.exportTo(source.project.id, uri) is JuzhiFileExchangeResult.Success)
            val decoded = requireNotNull(context.contentResolver.openInputStream(uri)).use(
                JuzhiProjectCodec::decodeFromStream,
            )
            assertEquals(source.project.id.value, decoded.sourceProjectId)
            assertEquals(source.board, decoded.board)

            val imported = adapter.importFrom(uri)
            assertTrue(imported is JuzhiFileExchangeResult.Success)
            val importedId = (imported as JuzhiFileExchangeResult.Success).value
            val loaded = (RoomProjectRepository(database).loadProject(importedId) as ProjectLoadResult.Loaded).value
            assertEquals(source.board.nodes, loaded.board.nodes)
            assertEquals(source.board.edges, loaded.board.edges)
            assertEquals(source.board.canvasTransform, loaded.board.canvasTransform)
            assertEquals(stagingBefore, stagingFileNames(context))
        } finally {
            file.delete()
            database.close()
        }
    }

    @Test
    fun shareUriContainsVerifiedFileAndLeavesNoStagingFile() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val source = sampleProject()
        val stagingBefore = stagingFileNames(context)
        val adapter = AndroidJuzhiFileExchange(context, SnapshotProjectRepository(source), RejectingExchangeRepository)

        val result = adapter.createShareUri(source.project.id)

        assertTrue(result is JuzhiFileExchangeResult.Success)
        val uri = (result as JuzhiFileExchangeResult.Success).value
        try {
            val decoded = requireNotNull(context.contentResolver.openInputStream(uri)).use(
                JuzhiProjectCodec::decodeFromStream,
            )
            assertEquals(source.board, decoded.board)
            assertEquals(stagingBefore, stagingFileNames(context))
        } finally {
            context.contentResolver.delete(uri, null, null)
        }
    }

    @Test
    fun oversizedUriIsRejectedWithoutImportOrStagingResidue() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val file = File(File(context.cacheDir, "juzhi-share").apply { mkdirs() }, "adapter-oversized.juzhi")
        val stagingBefore = stagingFileNames(context)
        try {
            RandomAccessFile(file, "rw").use { it.setLength(JUZHI_MAX_FILE_BYTES + 1L) }
            val uri = FileProvider.getUriForFile(context, context.packageName + ".juzhi.fileprovider", file)
            val adapter = AndroidJuzhiFileExchange(context, EmptyProjectRepository, RejectingExchangeRepository)

            val result = adapter.importFrom(uri)

            assertTrue(result is JuzhiFileExchangeResult.InvalidFile)
            assertEquals(stagingBefore, stagingFileNames(context))
        } finally {
            file.delete()
        }
    }
}

private object EmptyProjectRepository : ProjectRepository {
    override suspend fun loadProject(projectId: ProjectId): ProjectLoadResult = ProjectLoadResult.NotFound

    override suspend fun saveBoard(projectId: ProjectId, snapshot: BoardSnapshot, savedAtEpochMillis: Long): ProjectSaveResult =
        ProjectSaveResult.NotFound
}

private class SnapshotProjectRepository(
    private val snapshot: ProjectBoardSnapshot,
) : ProjectRepository {
    override suspend fun loadProject(projectId: ProjectId): ProjectLoadResult =
        if (projectId == snapshot.project.id) ProjectLoadResult.Loaded(snapshot) else ProjectLoadResult.NotFound

    override suspend fun saveBoard(
        projectId: ProjectId,
        snapshot: BoardSnapshot,
        savedAtEpochMillis: Long,
    ): ProjectSaveResult = ProjectSaveResult.NotFound
}

private object RejectingExchangeRepository : ProjectExchangeRepository {
    override suspend fun importProject(
        value: JuzhiImportProject,
        importedAtEpochMillis: Long,
    ): ProjectImportResult = error("Invalid input must not reach the import repository.")
}

private fun stagingFileNames(context: android.content.Context): Set<String> =
    File(context.cacheDir, "juzhi-staging").listFiles()
        ?.filter(File::isFile)
        ?.map { it.name }
        ?.toSet()
        .orEmpty()

private fun sampleProject() = ProjectBoardSnapshot(
    ProjectMetadata(ProjectId("source"), "来自 DocumentsProvider", 0, 0, ProjectDeletionState.Active, 0, 0),
    BoardSnapshot(
        boardId = BoardId("source-board"),
        nodes = listOf(PlotNode(PlotNodeId(1), CanvasPoint.Zero, "导入节点", 180.0)),
        edges = emptyList(),
        canvasTransform = CanvasTransform(CanvasPoint.Zero, 1.0),
        nextNodeIdValue = 2,
        nextEdgeIdValue = 1,
    ),
)
