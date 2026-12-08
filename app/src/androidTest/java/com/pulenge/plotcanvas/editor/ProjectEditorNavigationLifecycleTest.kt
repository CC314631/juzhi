package com.pulenge.plotcanvas.editor

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.pulenge.plotcanvas.exchange.AndroidJuzhiFileExchange
import com.pulenge.plotcanvas.exchange.JuzhiImportProject
import com.pulenge.plotcanvas.home.ProjectApp
import com.pulenge.plotcanvas.home.ProjectHomeViewModel
import com.pulenge.plotcanvas.persistence.ProjectCatalogRepository
import com.pulenge.plotcanvas.persistence.ProjectCatalogResult
import com.pulenge.plotcanvas.persistence.ProjectExchangeRepository
import com.pulenge.plotcanvas.persistence.ProjectImportResult
import com.pulenge.plotcanvas.persistence.ProjectLoadResult
import com.pulenge.plotcanvas.persistence.PersistenceStatus
import com.pulenge.plotcanvas.persistence.ProjectRepository
import com.pulenge.plotcanvas.persistence.ProjectSaveResult
import com.pulenge.plotcanvas.project.BoardId
import com.pulenge.plotcanvas.project.BoardSnapshot
import com.pulenge.plotcanvas.project.ProjectBoardSnapshot
import com.pulenge.plotcanvas.project.ProjectCardSummary
import com.pulenge.plotcanvas.project.ProjectDeletionState
import com.pulenge.plotcanvas.project.ProjectId
import com.pulenge.plotcanvas.project.ProjectMetadata
import com.pulenge.plotcanvas.project.ProjectSortMode
import com.pulenge.plotcanvas.project.toBoardSnapshot
import com.pulenge.plotcanvas.recovery.ProjectRecoveryService
import com.pulenge.plotcanvas.recovery.ProjectRecoveryStore
import com.pulenge.plotcanvas.recovery.RecoveryCopyId
import com.pulenge.plotcanvas.recovery.RecoveryCopySummary
import com.pulenge.plotcanvas.recovery.RecoveryExportResult
import com.pulenge.plotcanvas.recovery.RecoveryReadResult
import com.pulenge.plotcanvas.recovery.RecoveryWriteResult
import com.pulenge.plotcanvas.ui.EditorTestTags
import com.pulenge.plotcanvas.ui.theme.PlotCanvasDemoTheme
import java.io.OutputStream
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.Job
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class ProjectEditorNavigationLifecycleTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val projectId = ProjectId("navigation-lifecycle")
    private val repository = InMemoryRepository(projectId)
    private val editors = CopyOnWriteArrayList<ProjectEditorViewModel>()
    private val deepLinkRequest = mutableStateOf("initial-request")
    private var home: ProjectHomeViewModel? = null

    @After
    fun releaseTestScopes() {
        composeRule.runOnUiThread {
            home?.viewModelScope?.cancel()
            editors.forEach { it.viewModelScope.cancel() }
        }
    }

    @Test
    fun leavingEditorClearsItsScopeAndReopeningLoadsSavedTextInANewViewModel() {
        setContent()
        val expected = "saved before releasing the editor"
        createAndType(expected)
        val first = editors.single()
        val firstJob = requireNotNull(first.viewModelScope.coroutineContext[Job])

        pressBack()

        composeRule.waitUntil(5_000L) { !firstJob.isActive }
        composeRule.onNodeWithContentDescription("项目 Navigation lifecycle").assertExists()
        assertEquals(expected, repository.board.nodes.single().text)

        composeRule.onNodeWithContentDescription("项目 Navigation lifecycle").performClick()
        composeRule.waitUntil(5_000L) {
            editors.size == 2 && editors.last().state.value is ProjectEditorUiState.Loaded
        }
        assertNotSame(first, editors.last())
        assertEquals(2, repository.loadCount)
        val reopened = editors.last().state.value as ProjectEditorUiState.Loaded
        assertEquals(expected, reopened.editorState.nodes.single().text)
        assertEquals(null, reopened.editorState.editingNodeId)
        composeRule.onNodeWithTag(EditorTestTags.node(1L)).assertExists()
    }

    @Test
    fun failedExitKeepsTheEditorUntilTheLatestTextCanBeSaved() {
        repository.failSaves = true
        setContent()
        createAndType("retained after failed exit")
        val editor = editors.single()
        val job = requireNotNull(editor.viewModelScope.coroutineContext[Job])

        pressBack()

        composeRule.waitUntil(5_000L) {
            (editor.state.value as? ProjectEditorUiState.Loaded)?.status is PersistenceStatus.Failed
        }
        composeRule.onNodeWithText("保存失败，重试").assertExists()
        composeRule.onNodeWithTag(EditorTestTags.CanvasInput).assertExists()
        assertTrue(job.isActive)
        assertTrue(repository.board.nodes.isEmpty())
        assertEquals("retained after failed exit", (editor.state.value as ProjectEditorUiState.Loaded).editorState.nodes.single().text)

        repository.failSaves = false
        pressBack()

        composeRule.waitUntil(5_000L) { !job.isActive }
        composeRule.onNodeWithContentDescription("项目 Navigation lifecycle").assertExists()
        assertEquals("retained after failed exit", repository.board.nodes.single().text)
    }

    @Test
    fun stoppingTheDestinationCommitsInlineDraftBeforeRequestingFlush() {
        setContent()
        createAndType("saved while going to background")

        composeRule.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        try {
            runBlocking {
                withTimeout(5_000L) {
                    while (repository.board.nodes.singleOrNull()?.text != "saved while going to background") {
                        delay(10L)
                    }
                }
            }
            assertTrue(requireNotNull(editors.single().viewModelScope.coroutineContext[Job]).isActive)
        } finally {
            composeRule.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        }
        composeRule.onNodeWithTag(EditorTestTags.node(1L)).assertExists()
        assertNull((editors.single().state.value as ProjectEditorUiState.Loaded).editorState.editingNodeId)
    }

    @Test
    fun restoringTheNavigationStateDoesNotPushTheInitialProjectTwice() {
        val restoration = StateRestorationTester(composeRule)
        setContent(restoration)
        composeRule.onNodeWithTag(EditorTestTags.CanvasInput).assertExists()

        restoration.emulateSavedInstanceStateRestore()
        composeRule.onNodeWithTag(EditorTestTags.CanvasInput).assertExists()
        pressBack()

        composeRule.onNodeWithContentDescription("项目 Navigation lifecycle").assertExists()
        composeRule.onNodeWithTag(EditorTestTags.CanvasInput).assertDoesNotExist()
    }

    @Test
    fun aNewDeepLinkToTheSameProjectOpensANewDestinationAfterExit() {
        setContent()
        pressBack()
        composeRule.onNodeWithContentDescription("项目 Navigation lifecycle").assertExists()

        composeRule.runOnIdle { deepLinkRequest.value = "new-intent-request" }

        composeRule.waitUntil(5_000L) {
            editors.size == 2 && editors.last().state.value is ProjectEditorUiState.Loaded
        }
        composeRule.onNodeWithTag(EditorTestTags.CanvasInput).assertExists()
    }

    @Test
    fun slowExitIgnoresRepeatedBackAndBlocksCanvasEditsUntilTheSinglePop() {
        val saveGate = CompletableDeferred<Unit>()
        repository.saveGate = saveGate
        setContent()
        createAndType("the complete draft before slow exit")
        val job = requireNotNull(editors.single().viewModelScope.coroutineContext[Job])

        pressBack()
        composeRule.waitUntil(5_000L) { repository.saveStarted.isCompleted }
        composeRule.onNodeWithText("正在保存…").assertExists()
        composeRule.onNodeWithTag(EditorTestTags.textEditor(1L)).assertDoesNotExist()

        composeRule.runOnIdle {
            repeat(3) { composeRule.activity.onBackPressedDispatcher.onBackPressed() }
        }
        composeRule.onNodeWithTag(EditorTestTags.CreateButton).performTouchInput { click() }
        composeRule.runOnIdle {
            val current = editors.single().state.value as ProjectEditorUiState.Loaded
            assertEquals(1, current.editorState.nodes.size)
            assertEquals("the complete draft before slow exit", current.editorState.nodes.single().text)
            assertTrue(job.isActive)
        }

        saveGate.complete(Unit)
        composeRule.waitUntil(5_000L) { !job.isActive }
        composeRule.onNodeWithContentDescription("项目 Navigation lifecycle").assertExists()
        assertEquals(1, repository.saveCount)
        assertEquals("the complete draft before slow exit", repository.board.nodes.single().text)
    }

    private fun setContent(restoration: StateRestorationTester? = null) {
        val application = composeRule.activity.application as Application
        val catalog = InMemoryCatalog(projectId)
        val homeViewModel = ProjectHomeViewModel(application, catalog).also { home = it }
        val content: @androidx.compose.runtime.Composable () -> Unit = {
            PlotCanvasDemoTheme(dynamicColor = false) {
                ProjectApp(
                    homeViewModel = homeViewModel,
                    initialProjectId = projectId,
                    initialProjectRequestKey = deepLinkRequest.value,
                    editorFor = { id, owner ->
                        val editor = ViewModelProvider(
                            owner,
                            ProjectEditorViewModel.Factory(application, id, repository),
                        ).get("editor-" + id.value, ProjectEditorViewModel::class.java)
                        if (editors.none { it === editor }) editors.add(editor)
                        editor
                    },
                    fileExchange = AndroidJuzhiFileExchange(application, repository, UnusedExchange),
                    recoveryService = ProjectRecoveryService(UnusedRecoveryStore, UnusedExchange),
                    onShareUri = {},
                )
            }
        }
        if (restoration == null) composeRule.setContent(content) else restoration.setContent(content)
        composeRule.onNodeWithTag(EditorTestTags.CanvasInput).assertExists()
    }

    private fun createAndType(text: String) {
        composeRule.onNodeWithTag(EditorTestTags.CreateButton).performClick()
        composeRule.onNodeWithTag(EditorTestTags.textEditor(1L)).performTextInput(text)
    }

    private fun pressBack() {
        composeRule.runOnIdle { composeRule.activity.onBackPressedDispatcher.onBackPressed() }
        composeRule.waitForIdle()
    }

    private class InMemoryRepository(private val projectId: ProjectId) : ProjectRepository {
        @Volatile
        var board = EditorState().toBoardSnapshot(BoardId("navigation-board"))
            private set
        @Volatile
        var loadCount = 0
            private set
        @Volatile
        var failSaves = false
        @Volatile
        var saveGate: CompletableDeferred<Unit>? = null
        val saveStarted = CompletableDeferred<Unit>()
        @Volatile
        var saveCount = 0
            private set

        override suspend fun loadProject(projectId: ProjectId): ProjectLoadResult {
            if (projectId != this.projectId) return ProjectLoadResult.NotFound
            loadCount++
            return ProjectLoadResult.Loaded(
                ProjectBoardSnapshot(
                    ProjectMetadata(projectId, "Navigation lifecycle", 0L, 0L, ProjectDeletionState.Active, 0L, 0L),
                    board,
                ),
            )
        }

        override suspend fun saveBoard(projectId: ProjectId, snapshot: BoardSnapshot, savedAtEpochMillis: Long): ProjectSaveResult {
            saveStarted.complete(Unit)
            saveGate?.await()
            if (failSaves) return ProjectSaveResult.Failure(IllegalStateException("test save failure"))
            board = snapshot
            saveCount++
            return ProjectSaveResult.Saved
        }
    }

    private class InMemoryCatalog(projectId: ProjectId) : ProjectCatalogRepository {
        private val cards = MutableStateFlow(listOf(ProjectCardSummary(projectId, "Navigation lifecycle", 0L, 0L, 0L, null)))
        override fun observeActiveProjects(sortMode: ProjectSortMode): Flow<List<ProjectCardSummary>> = cards
        override fun observeDeletedProjects(): Flow<List<ProjectCardSummary>> = MutableStateFlow(emptyList())
        override suspend fun loadSortMode(): ProjectSortMode = ProjectSortMode.RecentEdited
        override suspend fun saveSortMode(sortMode: ProjectSortMode): ProjectCatalogResult<Unit> = ProjectCatalogResult.Success(Unit)
        override suspend fun createProject(name: String, nowEpochMillis: Long): ProjectCatalogResult<ProjectId> = error("unused")
        override suspend fun renameProject(projectId: ProjectId, name: String): ProjectCatalogResult<Unit> = error("unused")
        override suspend fun writeThumbnailIfCurrent(projectId: ProjectId, revision: Long, png: ByteArray): ProjectCatalogResult<Unit> = error("unused")
        override suspend fun softDelete(projectIds: Set<ProjectId>): ProjectCatalogResult<Unit> = error("unused")
        override suspend fun restore(projectIds: Set<ProjectId>): ProjectCatalogResult<Unit> = error("unused")
        override suspend fun permanentlyDelete(projectIds: Set<ProjectId>): ProjectCatalogResult<Unit> = error("unused")
        override suspend fun updateManualOrder(projectIds: List<ProjectId>): ProjectCatalogResult<Unit> = error("unused")
    }

    private object UnusedExchange : ProjectExchangeRepository {
        override suspend fun importProject(value: JuzhiImportProject, importedAtEpochMillis: Long): ProjectImportResult = error("unused")
    }

    private object UnusedRecoveryStore : ProjectRecoveryStore {
        override suspend fun list(projectId: ProjectId): List<RecoveryCopySummary> = emptyList()
        override suspend fun listAll(): List<RecoveryCopySummary> = emptyList()
        override suspend fun read(projectId: ProjectId, copyId: RecoveryCopyId): RecoveryReadResult = RecoveryReadResult.NotFound
        override suspend fun write(snapshot: ProjectBoardSnapshot): RecoveryWriteResult = error("unused")
        override suspend fun export(projectId: ProjectId, copyId: RecoveryCopyId, output: OutputStream): RecoveryExportResult = error("unused")
        override suspend fun deleteCopies(projectIds: Set<ProjectId>) = Unit
    }
}
