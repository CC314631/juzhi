package com.pulenge.plotcanvas.home

import android.os.Build
import androidx.activity.BackEventCompat
import androidx.activity.ComponentActivity
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.pulenge.plotcanvas.persistence.ProjectCatalogRepository
import com.pulenge.plotcanvas.persistence.ProjectCatalogResult
import com.pulenge.plotcanvas.project.ProjectCardSummary
import com.pulenge.plotcanvas.project.ProjectId
import com.pulenge.plotcanvas.project.ProjectSortMode
import com.pulenge.plotcanvas.ui.theme.PlotCanvasDemoTheme
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

/**
 * Real Navigation + real list screens, but an isolated fake catalog and no project database.
 * Dispatcher events exercise AndroidX predictive routing, not an OEM's physical edge recognizer.
 * An instrumentation initialization stall is not a passing test or a product assertion failure.
 */
class ProjectHomeNavigationTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val store = ViewModelStore()
    private val repository = CatalogFake()
    private lateinit var home: ProjectHomeViewModel
    private lateinit var navController: NavHostController

    @After
    fun clearIsolatedViewModel() {
        composeRule.runOnUiThread { store.clear() }
    }

    @Test
    fun toolbarReturnRestoresHomeCardsRatherThanTrashCards() {
        setContent()
        openTrash()

        composeRule.onNodeWithText("返回").performClick()

        assertHome()
    }

    @Test
    fun systemBackRestoresHomeSourceWithoutRecomposingItsEntryFromScratch() {
        setContent()
        openTrash()

        composeRule.runOnUiThread { composeRule.activity.onBackPressedDispatcher.onBackPressed() }

        assertHome()
    }

    @Test
    fun returningHomeKeepsItsCachedCardsWhileTheFreshQueryIsDelayed() {
        setContent()
        openTrash()
        val refresh = CompletableDeferred<Unit>()
        composeRule.runOnUiThread { repository.homeRefreshGate = refresh }
        try {
            composeRule.onNodeWithText("返回").performClick()
            composeRule.waitForIdle()
            composeRule.runOnIdle {
                assertEquals(HomeRoute, navController.currentBackStackEntry?.destination?.route)
                assertEquals(null, home.state.value.listPage)
            }
            card(HomePageTag, HomeName).assertIsDisplayed().assertIsNotEnabled()
            card(HomePageTag, TrashBName).assertDoesNotExist()
            composeRule.onNodeWithText("正在加载项目…").assertDoesNotExist()

            refresh.complete(Unit)
            assertHome()
            card(HomePageTag, HomeName).assertIsEnabled()
        } finally {
            refresh.complete(Unit)
        }
    }

    @Test
    fun repeatedToolbarAndSystemReturnsNeverLeaveTrashRowsUnderHomeTitle() {
        setContent()
        repeat(4) { round ->
            openTrash()
            composeRule.runOnUiThread {
                repository.trash.value = repository.trash.value.map { it.copy(thumbnailRevision = round + 1L) }
            }
            assertTrash()
            if (round % 2 == 0) {
                composeRule.onNodeWithText("返回").performClick()
            } else {
                composeRule.runOnUiThread { composeRule.activity.onBackPressedDispatcher.onBackPressed() }
            }
            assertHome()
        }
    }

    @Test
    fun cancelledPredictiveBackKeepsTrashRouteRowsAndObserver() {
        assumeTrue("Predictive Navigation regression requires Android 14+", Build.VERSION.SDK_INT >= 34)
        setContent()
        openTrash()

        beginPredictiveBack()
        composeRule.runOnUiThread {
            composeRule.activity.onBackPressedDispatcher.dispatchOnBackProgressed(backEvent(0.65f))
        }
        composeRule.waitForIdle()
        composeRule.runOnUiThread {
            composeRule.activity.onBackPressedDispatcher.dispatchOnBackCancelled()
        }

        assertTrash()
        composeRule.runOnUiThread {
            repository.trash.value = repository.trash.value.map { it.copy(thumbnailRevision = 42L) }
        }
        assertTrash()
        composeRule.runOnIdle {
            assertEquals(setOf(42L), home.state.value.projects.map { it.thumbnailRevision }.toSet())
        }
    }

    @Test
    fun committedPredictiveBackSwitchesToHomeSource() {
        assumeTrue("Predictive Navigation regression requires Android 14+", Build.VERSION.SDK_INT >= 34)
        setContent()
        openTrash()

        beginPredictiveBack()
        composeRule.runOnUiThread {
            composeRule.activity.onBackPressedDispatcher.dispatchOnBackProgressed(backEvent(0.8f))
        }
        composeRule.waitForIdle()
        composeRule.runOnUiThread { composeRule.activity.onBackPressedDispatcher.onBackPressed() }

        assertHome()
    }

    @Test
    fun overlappingTransitionDestinationsNeverRenderTheOtherPagesRows() {
        setContent()
        composeRule.mainClock.autoAdvance = false
        try {
            composeRule.runOnUiThread { navController.navigate(TrashRoute) }
            composeRule.mainClock.advanceTimeBy(96L)
            composeRule.waitForIdle()
            composeRule.waitUntil(5_000L) { home.state.value.listPage == ProjectListPage.Trash }

            // Both actual NavHost destinations are alive during this paused fade transition.
            composeRule.onNodeWithTag(HomePageTag, useUnmergedTree = true).assertExists()
            composeRule.onNodeWithTag(TrashPageTag, useUnmergedTree = true).assertExists()
            card(HomePageTag, TrashBName).assertDoesNotExist()
            card(HomePageTag, TrashCName).assertDoesNotExist()
            card(TrashPageTag, HomeName).assertDoesNotExist()
            card(TrashPageTag, TrashBName).assertExists()
            card(HomePageTag, HomeName).assertExists().assertIsNotEnabled()
            composeRule.onNodeWithText("正在加载项目…").assertDoesNotExist()

            composeRule.mainClock.advanceTimeBy(600L)
            composeRule.waitForIdle()
            composeRule.runOnUiThread { navController.popBackStack() }
            composeRule.mainClock.advanceTimeBy(96L)
            composeRule.waitForIdle()
            composeRule.waitUntil(5_000L) { home.state.value.listPage == ProjectListPage.Home }

            composeRule.onNodeWithTag(HomePageTag, useUnmergedTree = true).assertExists()
            composeRule.onNodeWithTag(TrashPageTag, useUnmergedTree = true).assertExists()
            card(HomePageTag, TrashBName).assertDoesNotExist()
            card(TrashPageTag, HomeName).assertDoesNotExist()
            card(HomePageTag, HomeName).assertExists()
            card(TrashPageTag, TrashBName).assertExists().assertIsNotEnabled()
            composeRule.onNodeWithText("正在加载项目…").assertDoesNotExist()
        } finally {
            composeRule.mainClock.autoAdvance = true
            composeRule.mainClock.advanceTimeBy(600L)
            composeRule.waitForIdle()
        }
        assertHome()
    }

    private fun setContent() {
        composeRule.runOnUiThread {
            home = ViewModelProvider(
                store,
                ProjectHomeViewModel.Factory(composeRule.activity.application, repository),
            )[ProjectHomeViewModel::class.java]
        }
        composeRule.setContent {
            PlotCanvasDemoTheme(dynamicColor = false) {
                val controller = rememberNavController()
                SideEffect { navController = controller }
                ObserveProjectListDestination(controller, home)
                NavHost(
                    navController = controller,
                    startDestination = HomeRoute,
                    enterTransition = { fadeIn(tween(400)) },
                    exitTransition = { fadeOut(tween(400)) },
                    popEnterTransition = { fadeIn(tween(400)) },
                    popExitTransition = { fadeOut(tween(400)) },
                ) {
                    composable(HomeRoute) {
                        Box(Modifier.fillMaxSize().testTag(HomePageTag)) {
                            ProjectHomeScreen(
                                viewModel = home,
                                inTrash = false,
                                onOpen = { error("This test never opens a project.") },
                                onOpenTrash = { controller.navigate(TrashRoute) },
                                onLeaveTrash = {},
                                onImport = {},
                                onOpenRecovery = {},
                                onExport = {},
                                onShare = {},
                            )
                        }
                    }
                    composable(TrashRoute) {
                        Box(Modifier.fillMaxSize().testTag(TrashPageTag)) {
                            ProjectHomeScreen(
                                viewModel = home,
                                inTrash = true,
                                onOpen = { error("A trash card must not open an editor.") },
                                onOpenTrash = {},
                                onLeaveTrash = { controller.popBackStack() },
                                onImport = {},
                                onOpenRecovery = {},
                                onExport = {},
                                onShare = {},
                            )
                        }
                    }
                }
            }
        }
        assertHome()
    }

    private fun openTrash() {
        composeRule.onNodeWithText("回收站").performClick()
        assertTrash()
    }

    private fun assertHome() {
        composeRule.waitForIdle()
        composeRule.waitUntil(5_000L) {
            home.state.value.listPage == ProjectListPage.Home &&
                home.state.value.projects.map { it.id }.toSet() == setOf(HomeId)
        }
        composeRule.runOnIdle { assertEquals(HomeRoute, navController.currentBackStackEntry?.destination?.route) }
        card(HomePageTag, HomeName).assertIsDisplayed()
        card(HomePageTag, TrashBName).assertDoesNotExist()
        card(HomePageTag, TrashCName).assertDoesNotExist()
    }

    private fun assertTrash() {
        composeRule.waitForIdle()
        composeRule.waitUntil(5_000L) {
            home.state.value.listPage == ProjectListPage.Trash &&
                home.state.value.projects.map { it.id }.toSet() == setOf(TrashBId, TrashCId)
        }
        composeRule.runOnIdle { assertEquals(TrashRoute, navController.currentBackStackEntry?.destination?.route) }
        card(TrashPageTag, TrashBName).assertIsDisplayed()
        card(TrashPageTag, TrashCName).assertIsDisplayed()
        card(TrashPageTag, HomeName).assertDoesNotExist()
    }

    private fun beginPredictiveBack() {
        composeRule.runOnUiThread {
            composeRule.activity.onBackPressedDispatcher.dispatchOnBackStarted(backEvent(0f))
        }
        composeRule.waitForIdle()
    }

    private fun backEvent(progress: Float) = BackEventCompat(
        touchX = progress * 300f,
        touchY = 600f,
        progress = progress,
        swipeEdge = BackEventCompat.EDGE_LEFT,
    )

    private fun card(pageTag: String, name: String) = composeRule.onNode(
        hasContentDescription("项目 $name") and hasAnyAncestor(hasTestTag(pageTag)),
        useUnmergedTree = true,
    )

    private class CatalogFake : ProjectCatalogRepository {
        var homeRefreshGate: CompletableDeferred<Unit>? = null
        val active = MutableStateFlow(listOf(ProjectCardSummary(HomeId, HomeName, 1L, 0L, 0L, null)))
        val trash = MutableStateFlow(
            listOf(
                ProjectCardSummary(TrashBId, TrashBName, 2L, 1L, 0L, null),
                ProjectCardSummary(TrashCId, TrashCName, 3L, 2L, 0L, null),
            ),
        )

        override fun observeActiveProjects(sortMode: ProjectSortMode): Flow<List<ProjectCardSummary>> = flow {
            homeRefreshGate?.await()
            emitAll(active)
        }
        override fun observeDeletedProjects(): Flow<List<ProjectCardSummary>> = trash
        override suspend fun loadSortMode(): ProjectSortMode = ProjectSortMode.RecentEdited
        override suspend fun saveSortMode(sortMode: ProjectSortMode): ProjectCatalogResult<Unit> = ProjectCatalogResult.Success(Unit)
        override suspend fun createProject(name: String, nowEpochMillis: Long): ProjectCatalogResult<ProjectId> = unexpectedMutation()
        override suspend fun renameProject(projectId: ProjectId, name: String): ProjectCatalogResult<Unit> = unexpectedMutation()
        override suspend fun writeThumbnailIfCurrent(projectId: ProjectId, revision: Long, png: ByteArray): ProjectCatalogResult<Unit> = unexpectedMutation()
        override suspend fun softDelete(projectIds: Set<ProjectId>): ProjectCatalogResult<Unit> = unexpectedMutation()
        override suspend fun restore(projectIds: Set<ProjectId>): ProjectCatalogResult<Unit> = unexpectedMutation()
        override suspend fun permanentlyDelete(projectIds: Set<ProjectId>): ProjectCatalogResult<Unit> = unexpectedMutation()
        override suspend fun updateManualOrder(projectIds: List<ProjectId>): ProjectCatalogResult<Unit> = unexpectedMutation()
        private fun unexpectedMutation(): Nothing = error("Navigation regression tests must not modify projects.")
    }

    companion object {
        private const val HomeRoute = "home"
        private const val TrashRoute = "trash"
        private const val HomePageTag = "navigation_home_page"
        private const val TrashPageTag = "navigation_trash_page"
        private val HomeId = ProjectId("navigation-active-a")
        private val TrashBId = ProjectId("navigation-trash-b")
        private val TrashCId = ProjectId("navigation-trash-c")
        private const val HomeName = "Active A"
        private const val TrashBName = "Trash B"
        private const val TrashCName = "Trash C"
    }
}
