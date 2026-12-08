package com.pulenge.plotcanvas.editor

import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import android.net.Uri
import androidx.core.content.FileProvider
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.test.platform.app.InstrumentationRegistry
import com.pulenge.plotcanvas.canvas.CanvasPoint
import com.pulenge.plotcanvas.canvas.CanvasTransform
import com.pulenge.plotcanvas.exchange.AndroidJuzhiFileExchange
import com.pulenge.plotcanvas.exchange.JuzhiImportProject
import com.pulenge.plotcanvas.exchange.JuzhiProjectCodec
import com.pulenge.plotcanvas.persistence.PersistenceStatus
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
import com.pulenge.plotcanvas.project.toBoardSnapshot
import java.io.File
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** No Activity, Compose, Espresso or real Room database is involved in these safety checks. */
class SaveFailureExitViewModelTest {
    @Test
    fun latestGraphViewportAndAppearanceExportWithoutDatabaseReadAndDoNotClaimSaved() = runBlocking {
        withEditor { editor, repository, loaded ->
            val manager = editedManager(loaded)
            val appearance = CanvasAppearance(CanvasPaperPreset.WarmWhite, showGrid = true, showAxes = true)
            onMain {
                editor.publish(manager)
                editor.updateCanvasAppearance(appearance, manager)
                assertFalse(editor.flushAndAwait())
                assertTrue(editor.prepareEmergencyExport(manager))
                assertFalse(editor.prepareEmergencyExport(manager))
            }
            val file = newExportTarget()
            try {
                onMain { editor.exportEmergencyTo(uri(file), exchange(repository)) }
                editor.awaitExportFinished()

                val exported = file.inputStream().use(JuzhiProjectCodec::decodeFromStream)
                assertEquals(manager.editorState.toBoardSnapshot(loaded.boardId, appearance), exported.board)
                assertEquals(repository.source.project.name, exported.name)
                assertEquals(1, repository.loadCalls.get())
                assertFalse((editor.state.value as ProjectEditorUiState.Loaded).status == PersistenceStatus.Saved)
                assertTrue(editor.failureActions.value.message.orEmpty().contains("不代表"))
                assertEquals(manager.editorState, (editor.state.value as ProjectEditorUiState.Loaded).editorState)
                assertTrue(manager.canUndo)
                assertFalse(editor.failureActions.value.discardCompleted)
            } finally {
                file.delete()
            }
        }
    }

    @Test
    fun cancellingPickerPreservesLoadedGraphHistoryAndAllowsAnotherExport() = runBlocking {
        withEditor { editor, repository, loaded ->
            val manager = editedManager(loaded)
            onMain {
                editor.publish(manager)
                assertFalse(editor.flushAndAwait())
                assertTrue(editor.prepareEmergencyExport(manager))
                editor.exportEmergencyTo(null, exchange(repository))
            }

            assertFalse(editor.failureActions.value.busy)
            assertTrue(editor.failureActions.value.message.orEmpty().contains("已取消"))
            assertEquals(manager.editorState, (editor.state.value as ProjectEditorUiState.Loaded).editorState)
            assertTrue(manager.canUndo)
            assertFalse(editor.failureActions.value.discardCompleted)
            onMain {
                assertTrue(editor.prepareEmergencyExport(manager))
                editor.finishEmergencyExport("测试结束，保留当前内容")
            }
            assertEquals(1, repository.loadCalls.get())
        }
    }

    @Test
    fun failedExportRetainsGraphAndDuplicateCallbacksCannotEndAnInFlightWrite() = runBlocking {
        withEditor { editor, repository, loaded ->
            val manager = editedManager(loaded)
            onMain {
                editor.publish(manager)
                assertFalse(editor.flushAndAwait())
                assertTrue(editor.prepareEmergencyExport(manager))
            }
            val enteredStaging = CompletableDeferred<Unit>()
            val releaseStaging = CountDownLatch(1)
            val blockingContext = object : ContextWrapper(context) {
                override fun getCacheDir(): File {
                    enteredStaging.complete(Unit)
                    check(releaseStaging.await(10, TimeUnit.SECONDS)) { "Test did not release staging writer." }
                    return super.getCacheDir()
                }
            }
            val adapter = exchange(repository, blockingContext)
            val unavailableUri = Uri.parse("content://${context.packageName}.unavailable-emergency-provider/export.juzhi")
            try {
                onMain { editor.exportEmergencyTo(unavailableUri, adapter) }
                withTimeout(5_000L) { enteredStaging.await() }
                onMain {
                    editor.exportEmergencyTo(unavailableUri, adapter)
                    editor.exportEmergencyTo(null, adapter)
                    assertTrue(editor.failureActions.value.exporting)
                    assertFalse(editor.prepareEmergencyExport(manager))
                    editor.discardUnsavedAndExit()
                    assertFalse(editor.failureActions.value.discarding)
                }
            } finally {
                releaseStaging.countDown()
            }
            editor.awaitExportFinished()

            assertTrue(editor.failureActions.value.message.orEmpty().contains("另存失败"))
            assertEquals(manager.editorState, (editor.state.value as ProjectEditorUiState.Loaded).editorState)
            assertTrue(manager.canUndo)
            assertFalse(editor.failureActions.value.discardCompleted)
            onMain {
                assertTrue(editor.prepareEmergencyExport(manager))
                editor.finishEmergencyExport("已保留现场，可再次另存")
            }
            assertEquals(1, repository.loadCalls.get())
        }
    }

    @Test
    fun discardWaitsForInFlightSaveAndPermanentlyRejectsPublishFlushAndRetry() = runBlocking {
        val saveGate = CompletableDeferred<Unit>()
        withEditor(saveGate) { editor, repository, loaded ->
            val manager = editedManager(loaded)
            onMain {
                editor.publish(manager)
                editor.flush()
            }
            withTimeout(5_000L) { repository.saveStarted.await() }
            try {
                onMain {
                    editor.discardUnsavedAndExit()
                    assertTrue(editor.failureActions.value.discarding)
                    assertFalse(editor.failureActions.value.discardCompleted)
                    val later = manager.commit(manager.editorState.updateNodeText(PlotNodeId(1), "确认放弃后不得再写入"))
                    editor.publish(later)
                    editor.updateCanvasAppearance(CanvasAppearance(CanvasPaperPreset.LightGray), later)
                    editor.flush()
                    editor.retry()
                    assertFalse(editor.flushAndAwait())
                    assertFalse(editor.prepareEmergencyExport(manager))
                }
                assertEquals(1, repository.saveCalls.get())
                assertEquals(manager.editorState, (editor.state.value as ProjectEditorUiState.Loaded).editorState)
            } finally {
                saveGate.complete(Unit)
            }
            withTimeout(5_000L) { editor.failureActions.first { it.discardCompleted } }
            onMain {
                editor.publish(manager)
                editor.flush()
                editor.retry()
                assertFalse(editor.flushAndAwait())
            }
            delay(500L)
            assertEquals(1, repository.saveCalls.get())
            assertTrue(editor.failureActions.value.discardCompleted)
            assertFalse(editor.failureActions.value.busy)
            assertEquals(repository.source.board.nodes.single().text, "数据库内原正文")
        }
    }

    @Test
    fun activeTransactionIsRejectedThenCommittedEmptyTextCanBeExported() = runBlocking {
        withEditor { editor, repository, loaded ->
            val active = CommandManager.start(loaded.editorState)
                .beginTextTransaction(PlotNodeId(1))
                .updateTextTransaction(PlotNodeId(1), "")
            onMain {
                editor.publish(active)
                assertFalse(editor.prepareEmergencyExport(active))
                assertFalse(editor.failureActions.value.busy)
            }
            val committed = active.finishTextTransaction()
            onMain {
                editor.publish(committed)
                assertFalse(editor.flushAndAwait())
                assertTrue(editor.prepareEmergencyExport(committed))
            }
            val file = newExportTarget()
            try {
                onMain { editor.exportEmergencyTo(uri(file), exchange(repository)) }
                editor.awaitExportFinished()

                assertEquals("", file.inputStream().use(JuzhiProjectCodec::decodeFromStream).board.nodes.single().text)
                assertEquals("", (editor.state.value as ProjectEditorUiState.Loaded).editorState.nodes.single().text)
                assertTrue(committed.canUndo)
                assertEquals(1, repository.loadCalls.get())
            } finally {
                file.delete()
            }
        }
    }

    private val context: Context
        get() = InstrumentationRegistry.getInstrumentation().targetContext

    private suspend fun withEditor(
        saveGate: CompletableDeferred<Unit>? = null,
        block: suspend (ProjectEditorViewModel, FailingRepository, ProjectEditorUiState.Loaded) -> Unit,
    ) {
        val repository = FailingRepository(saveGate)
        val store = ViewModelStore()
        val editor = onMain {
            ViewModelProvider(
                store,
                ProjectEditorViewModel.Factory(context.applicationContext as Application, repository.source.project.id, repository),
            )[ProjectEditorViewModel::class.java]
        }
        try {
            val loaded = withTimeout(5_000L) { editor.state.filterIsInstance<ProjectEditorUiState.Loaded>().first() }
            block(editor, repository, loaded)
        } finally {
            saveGate?.complete(Unit)
            onMain { store.clear() }
        }
    }

    private suspend fun ProjectEditorViewModel.awaitExportFinished() {
        withTimeout(10_000L) { failureActions.first { !it.busy } }
    }

    private fun editedManager(loaded: ProjectEditorUiState.Loaded): CommandManager {
        val edited = loaded.editorState.updateNodeText(PlotNodeId(1), "数据库失败后仍需保留的最新正文\n第二行")
        val manager = CommandManager.start(loaded.editorState).commit(edited)
        return manager.replaceTransient(manager.editorState.copy(canvasTransform = CanvasTransform(CanvasPoint(123.5, -456.0), 0.5)))
    }

    private fun newExportTarget(): File = File.createTempFile(
        "save-failure-vm-",
        ".juzhi",
        File(context.cacheDir, "juzhi-share").apply { mkdirs() },
    )

    private fun uri(file: File): Uri =
        FileProvider.getUriForFile(context, context.packageName + ".juzhi.fileprovider", file)

    private fun exchange(repository: ProjectRepository, exportContext: Context = context) = AndroidJuzhiFileExchange(
        exportContext,
        repository,
        object : ProjectExchangeRepository {
            override suspend fun importProject(value: JuzhiImportProject, importedAtEpochMillis: Long): ProjectImportResult =
                error("Emergency export must never import into the application's database.")
        },
    )

    private suspend fun <T> onMain(block: suspend () -> T): T = withContext(Dispatchers.Main) { block() }

    private class FailingRepository(private val saveGate: CompletableDeferred<Unit>?) : ProjectRepository {
        val source = ProjectBoardSnapshot(
            ProjectMetadata(ProjectId("headless-failure-project"), "独立失败测试项目", 0, 0, ProjectDeletionState.Active, 0, 0),
            BoardSnapshot(
                BoardId("headless-failure-board"),
                listOf(PlotNode(PlotNodeId(1), CanvasPoint.Zero, "数据库内原正文", 240.0)),
                emptyList(),
                CanvasTransform(),
                2L,
                1L,
            ),
        )
        val loadCalls = AtomicInteger()
        val saveCalls = AtomicInteger()
        val saveStarted = CompletableDeferred<Unit>()

        override suspend fun loadProject(projectId: ProjectId): ProjectLoadResult {
            check(loadCalls.incrementAndGet() == 1) { "Do not reload a stale database snapshot for emergency export." }
            assertEquals(source.project.id, projectId)
            return ProjectLoadResult.Loaded(source)
        }

        override suspend fun saveBoard(projectId: ProjectId, snapshot: BoardSnapshot, savedAtEpochMillis: Long): ProjectSaveResult {
            assertEquals(source.project.id, projectId)
            saveCalls.incrementAndGet()
            saveStarted.complete(Unit)
            saveGate?.await()
            return ProjectSaveResult.Failure(IOException("Independent test repository always rejects saves."))
        }
    }
}
