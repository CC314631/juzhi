package com.pulenge.plotcanvas.exchange

import android.content.Context
import android.content.ContextWrapper
import android.net.Uri
import androidx.core.content.FileProvider
import androidx.test.platform.app.InstrumentationRegistry
import com.pulenge.plotcanvas.canvas.CanvasPoint
import com.pulenge.plotcanvas.canvas.CanvasTransform
import com.pulenge.plotcanvas.editor.EdgeControlPoint
import com.pulenge.plotcanvas.editor.EdgeNoteAnchor
import com.pulenge.plotcanvas.editor.PlotEdge
import com.pulenge.plotcanvas.editor.PlotEdgeColor
import com.pulenge.plotcanvas.editor.PlotEdgeId
import com.pulenge.plotcanvas.editor.PlotNode
import com.pulenge.plotcanvas.editor.PlotNodeId
import com.pulenge.plotcanvas.persistence.ProjectExchangeRepository
import com.pulenge.plotcanvas.persistence.ProjectImportResult
import com.pulenge.plotcanvas.persistence.ProjectLoadResult
import com.pulenge.plotcanvas.persistence.ProjectRepository
import com.pulenge.plotcanvas.persistence.ProjectSaveResult
import com.pulenge.plotcanvas.project.BoardId
import com.pulenge.plotcanvas.project.BoardSnapshot
import com.pulenge.plotcanvas.project.CanvasAppearance
import com.pulenge.plotcanvas.project.CanvasPaperPreset
import com.pulenge.plotcanvas.project.ProjectBoardSnapshot
import com.pulenge.plotcanvas.project.ProjectDeletionState
import com.pulenge.plotcanvas.project.ProjectId
import com.pulenge.plotcanvas.project.ProjectMetadata
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Uses isolated cache files only; it never opens the application's project database. */
class EmergencySnapshotExportTest {
    @Test
    fun exportsLatestFormalGraphWithoutReadingOrWritingEitherRepository() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val file = newExportTarget(context)
        val stagingBefore = stagingFileNames(context)
        val snapshot = currentSnapshot()
        try {
            val result = exchange(context).exportSnapshotTo(snapshot, fileUri(context, file))

            assertTrue(result is JuzhiFileExchangeResult.Success)
            val decoded = file.inputStream().use(JuzhiProjectCodec::decodeFromStream)
            assertEquals(snapshot.project.id.value, decoded.sourceProjectId)
            assertEquals(snapshot.project.name, decoded.name)
            assertEquals(snapshot.board.boardId.value, decoded.sourceBoardId)
            assertEquals(snapshot.board, decoded.board)
            assertEquals(stagingBefore, stagingFileNames(context))
        } finally {
            file.delete()
        }
    }

    @Test
    fun emptyNodeTextAndAnEmptyGraphRemainLegalSnapshots() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val file = newExportTarget(context)
        val snapshot = currentSnapshot()
        try {
            val emptyText = snapshot.copy(
                board = snapshot.board.copy(nodes = snapshot.board.nodes.map { it.copy(text = "") }),
            )
            assertTrue(exchange(context).exportSnapshotTo(emptyText, fileUri(context, file)) is JuzhiFileExchangeResult.Success)
            assertEquals(emptyText.board, file.inputStream().use(JuzhiProjectCodec::decodeFromStream).board)

            val emptyGraph = snapshot.copy(board = snapshot.board.copy(nodes = emptyList(), edges = emptyList()))
            assertTrue(exchange(context).exportSnapshotTo(emptyGraph, fileUri(context, file)) is JuzhiFileExchangeResult.Success)
            assertEquals(emptyGraph.board, file.inputStream().use(JuzhiProjectCodec::decodeFromStream).board)
        } finally {
            file.delete()
        }
    }

    @Test
    fun oversizedSnapshotIsRejectedBeforeOpeningOrTruncatingTheTarget() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val file = newExportTarget(context)
        val stagingBefore = stagingFileNames(context)
        val marker = "保留原有外部文件"
        val snapshot = currentSnapshot()
        val oversized = snapshot.copy(
            board = snapshot.board.copy(
                nodes = listOf(snapshot.board.nodes.first().copy(text = "字".repeat(JUZHI_MAX_FILE_BYTES / 3 + 1))),
                edges = emptyList(),
            ),
        )
        try {
            file.writeText(marker)

            val result = exchange(context).exportSnapshotTo(oversized, fileUri(context, file))

            assertTrue(result is JuzhiFileExchangeResult.InvalidFile)
            assertEquals(marker, file.readText())
            assertEquals(stagingBefore, stagingFileNames(context))
        } finally {
            file.delete()
        }
    }

    @Test
    fun unavailableTargetReportsFailureAndCleansVerifiedStaging() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val stagingBefore = stagingFileNames(context)

        val result = exchange(context).exportSnapshotTo(
            currentSnapshot(),
            Uri.parse("content://${context.packageName}.nonexistent-emergency-provider/target.juzhi"),
        )

        assertTrue(result is JuzhiFileExchangeResult.Failure)
        assertEquals(stagingBefore, stagingFileNames(context))
    }

    @Test
    fun cancellationDuringStagingPropagatesAndNeverOpensTheTarget() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val file = newExportTarget(context)
        val stagingBefore = stagingFileNames(context)
        val exportJob = Job()
        val cancellationContext = object : ContextWrapper(context) {
            override fun getCacheDir(): File {
                exportJob.cancel(CancellationException("Cancel emergency export before publication"))
                return super.getCacheDir()
            }
        }
        try {
            file.writeText("原文件不得被取消的导出覆盖")
            val failure = runCatching {
                withContext(exportJob) {
                    exchange(cancellationContext).exportSnapshotTo(currentSnapshot(), fileUri(context, file))
                }
            }.exceptionOrNull()

            assertTrue(failure is CancellationException)
            assertEquals("原文件不得被取消的导出覆盖", file.readText())
            assertEquals(stagingBefore, stagingFileNames(context))
        } finally {
            exportJob.cancel()
            file.delete()
        }
    }
}

private fun exchange(context: Context) = AndroidJuzhiFileExchange(
    context,
    object : ProjectRepository {
        override suspend fun loadProject(projectId: ProjectId): ProjectLoadResult =
            error("Emergency export must not load the stale database copy.")

        override suspend fun saveBoard(
            projectId: ProjectId,
            snapshot: BoardSnapshot,
            savedAtEpochMillis: Long,
        ): ProjectSaveResult = error("Emergency export must not depend on a successful database save.")
    },
    object : ProjectExchangeRepository {
        override suspend fun importProject(value: JuzhiImportProject, importedAtEpochMillis: Long): ProjectImportResult =
            error("Emergency export must not import, overwrite or delete any project.")
    },
)

private fun newExportTarget(context: Context): File = File.createTempFile(
    "emergency-export-",
    ".juzhi",
    File(context.cacheDir, "juzhi-share").apply { mkdirs() },
)

private fun fileUri(context: Context, file: File): Uri =
    FileProvider.getUriForFile(context, context.packageName + ".juzhi.fileprovider", file)

private fun stagingFileNames(context: Context): Set<String> =
    File(context.cacheDir, "juzhi-staging").listFiles()?.filter(File::isFile)?.map { it.name }?.toSet().orEmpty()

private fun currentSnapshot() = ProjectBoardSnapshot(
    project = ProjectMetadata(
        ProjectId("emergency-memory-project"),
        "尚未成功保存的最新剧情",
        100L,
        200L,
        ProjectDeletionState.Active,
        0L,
        3L,
    ),
    board = BoardSnapshot(
        boardId = BoardId("emergency-memory-board"),
        nodes = listOf(
            PlotNode(PlotNodeId(3), CanvasPoint(-400.5, 80.25), "刚刚输入的新正文\n空行之后\n\n仍需完整保留", 280.0),
            PlotNode(PlotNodeId(9), CanvasPoint(600.0, -300.0), "后继剧情", 350.0),
        ),
        edges = listOf(
            PlotEdge(
                PlotEdgeId(7),
                PlotNodeId(3),
                PlotNodeId(9),
                EdgeControlPoint(CanvasPoint(125.0, -150.0)),
                PlotEdgeColor.Purple,
                "最新关系  文字",
                "多行备注\n尚未保存\n完整导出",
                EdgeNoteAnchor(0.81),
            ),
            PlotEdge(
                PlotEdgeId(12),
                PlotNodeId(9),
                PlotNodeId(3),
                EdgeControlPoint(CanvasPoint(-25.0, 290.0)),
                PlotEdgeColor.Green,
            ),
        ),
        canvasTransform = CanvasTransform(CanvasPoint(453.5, -282.75), 0.5),
        nextNodeIdValue = 43L,
        nextEdgeIdValue = 37L,
        canvasAppearance = CanvasAppearance(CanvasPaperPreset.PaleGreen, showGrid = true, showAxes = true),
    ),
)
