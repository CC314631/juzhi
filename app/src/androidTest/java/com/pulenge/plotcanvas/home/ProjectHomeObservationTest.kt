package com.pulenge.plotcanvas.home

import android.app.Application
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewModelScope
import androidx.test.platform.app.InstrumentationRegistry
import com.pulenge.plotcanvas.persistence.ProjectCatalogRepository
import com.pulenge.plotcanvas.persistence.ProjectCatalogResult
import com.pulenge.plotcanvas.project.ProjectCardSummary
import com.pulenge.plotcanvas.project.ProjectId
import com.pulenge.plotcanvas.project.ProjectSortMode
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.InternalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Uses isolated flows and a ViewModelStore; never starts an Activity or opens the project database. */
class ProjectHomeObservationTest {
    @Test
    fun homeToTrashClearsOldRowsAndRejectsLateHomeCallback() = runBlocking {
        withHome { home, repository, _ ->
            onMain { home.observeHome() }
            awaitMain { repository.recent.activeCount == 1 }
            val previous = onMain {
                repository.recent.emit(listOf(card("home-a")))
                home.selectOnly(ProjectId("home-a"))
                repository.recent.latest.also {
                    home.observeTrash()
                    assertTrue(home.state.value.projects.isEmpty())
                    assertTrue(home.state.value.managementSelection.isEmpty())
                }
            }
            awaitMain { repository.trash.activeCount == 1 }
            onMain {
                repository.trash.emit(listOf(card("trash-a")))
                previous.emitLate(listOf(card("late-home")))
                assertEquals(listOf("trash-a"), home.projectIds())
                assertEquals(0, repository.activeHomeCount)
            }
        }
    }

    @Test
    fun trashToHomeClearsOldRowsAndRejectsLateTrashCallback() = runBlocking {
        withHome { home, repository, _ ->
            onMain { home.observeTrash() }
            awaitMain { repository.trash.activeCount == 1 }
            val previous = onMain {
                repository.trash.emit(listOf(card("trash-a")))
                home.selectOnly(ProjectId("trash-a"))
                repository.trash.latest.also {
                    home.observeHome()
                    assertTrue(home.state.value.projects.isEmpty())
                    assertTrue(home.state.value.managementSelection.isEmpty())
                }
            }
            awaitMain { repository.recent.activeCount == 1 }
            onMain {
                repository.recent.emit(listOf(card("home-a")))
                previous.emitLate(listOf(card("late-trash")))
                assertEquals(listOf("home-a"), home.projectIds())
                assertEquals(0, repository.trash.activeCount)
            }
        }
    }

    @Test
    fun observingSameHomeAgainKeepsRowsAndSelectionUntilRefresh() = runBlocking {
        withHome { home, repository, _ ->
            onMain { home.observeHome() }
            awaitMain { repository.recent.activeCount == 1 }
            onMain {
                repository.recent.emit(listOf(card("a"), card("b")))
                home.selectOnly(ProjectId("b"))
                home.observeHome()
                home.observeHome()
                assertEquals(listOf("a", "b"), home.projectIds())
                assertEquals(setOf(ProjectId("b")), home.state.value.managementSelection)
            }
            awaitMain { repository.recent.activeCount == 1 }
            onMain {
                repository.recent.emit(listOf(card("b", 2), card("a", 3)))
                assertEquals(listOf("b", "a"), home.projectIds())
                assertEquals(setOf(ProjectId("b")), home.state.value.managementSelection)
                assertEquals(2L, home.state.value.projects.first().thumbnailRevision)
            }
        }
    }

    @Test
    fun sameTrashReentryAndThumbnailRefreshKeepSurvivingSelections() = runBlocking {
        withHome { home, repository, _ ->
            onMain { home.observeTrash() }
            awaitMain { repository.trash.activeCount == 1 }
            onMain {
                repository.trash.emit(listOf(card("a"), card("b"), card("c")))
                home.toggleSelection(ProjectId("a"))
                home.toggleSelection(ProjectId("b"))
                home.observeTrash()
                assertEquals(listOf("a", "b", "c"), home.projectIds())
                assertEquals(setOf(ProjectId("a"), ProjectId("b")), home.state.value.managementSelection)
            }
            awaitMain { repository.trash.activeCount == 1 }
            onMain {
                repository.trash.emit(listOf(card("c", 2), card("b", 3)))
                assertEquals(listOf("c", "b"), home.projectIds())
                assertEquals(setOf(ProjectId("b")), home.state.value.managementSelection)
                repository.trash.emit(listOf(card("c", 4)))
                assertTrue(home.state.value.managementSelection.isEmpty())
            }
        }
    }

    @Test
    fun homeRefreshRemovesOnlySelectionIdsMissingFromNewRows() = runBlocking {
        withHome { home, repository, _ ->
            onMain { home.observeHome() }
            awaitMain { repository.recent.activeCount == 1 }
            onMain {
                repository.recent.emit(listOf(card("a"), card("b"), card("c")))
                home.toggleSelection(ProjectId("a"))
                home.toggleSelection(ProjectId("b"))
                repository.recent.emit(listOf(card("c", 2), card("b", 3)))
                assertEquals(setOf(ProjectId("b")), home.state.value.managementSelection)
                assertEquals(listOf("c", "b"), home.projectIds())
                repository.recent.emit(emptyList())
                assertTrue(home.state.value.managementSelection.isEmpty())
            }
        }
    }

    @Test
    fun changingPersistedSortWhileInTrashDoesNotStartHomeSubscription() = runBlocking {
        withHome { home, repository, _ ->
            onMain { home.observeTrash() }
            awaitMain { repository.trash.activeCount == 1 }
            onMain {
                repository.trash.emit(listOf(card("trash-a")))
                home.selectOnly(ProjectId("trash-a"))
                home.setSortMode(ProjectSortMode.Manual)
            }
            awaitMain { repository.savedModes == listOf(ProjectSortMode.Manual) }
            onMain {
                assertEquals(ProjectSortMode.Manual, home.state.value.sortMode)
                assertEquals(listOf("trash-a"), home.projectIds())
                assertEquals(setOf(ProjectId("trash-a")), home.state.value.managementSelection)
                assertEquals(0, repository.activeHomeCount)
                assertEquals(1, repository.trash.activeCount)
                home.observeHome()
            }
            awaitMain { repository.manual.activeCount == 1 }
            onMain {
                repository.manual.emit(listOf(card("manual-home")))
                assertEquals(listOf("manual-home"), home.projectIds())
                assertEquals(0, repository.trash.activeCount)
            }
        }
    }

    @Test
    fun pendingSortSaveCannotReopenHomeAfterSwitchingToTrash() = runBlocking {
        val repository = CatalogFake().apply { saveSortGate = CompletableDeferred() }
        withHome(repository) { home, _, _ ->
            onMain { home.setSortMode(ProjectSortMode.Manual) }
            withTimeout(5_000L) { repository.saveSortStarted.await() }
            onMain { home.observeTrash() }
            awaitMain { repository.trash.activeCount == 1 }
            onMain {
                repository.trash.emit(listOf(card("trash-a")))
                repository.saveSortGate?.complete(Unit)
            }
            // A cancelled obsolete save may not reach its return; the visible observer must still
            // remain the trash observer, whichever persistence scheduling strategy is used.
            delay(50L)
            onMain {
                assertEquals(listOf("trash-a"), home.projectIds())
                assertEquals(0, repository.activeHomeCount)
                assertEquals(1, repository.trash.activeCount)
            }
        }
    }

    @Test
    fun delayedLoadedSortCannotSwitchTrashBackToHome() = runBlocking {
        val repository = CatalogFake(loadedSort = null)
        withHome(repository) { home, _, _ ->
            withTimeout(5_000L) { repository.loadSortStarted.await() }
            onMain { home.observeTrash() }
            awaitMain { repository.trash.activeCount == 1 }
            onMain {
                repository.trash.emit(listOf(card("trash-a")))
                home.selectOnly(ProjectId("trash-a"))
                repository.completeLoadedSort(ProjectSortMode.Manual)
            }
            withTimeout(5_000L) { repository.loadSortReturned.await() }
            onMain {
                assertEquals(ProjectSortMode.Manual, home.state.value.sortMode)
                assertEquals(listOf("trash-a"), home.projectIds())
                assertEquals(setOf(ProjectId("trash-a")), home.state.value.managementSelection)
                assertEquals(0, repository.activeHomeCount)
                assertEquals(1, repository.trash.activeCount)
            }
        }
    }

    @Test
    fun delayedLoadedSortCannotOverwriteNewUserChoice() = runBlocking {
        val repository = CatalogFake(loadedSort = null)
        withHome(repository) { home, _, _ ->
            withTimeout(5_000L) { repository.loadSortStarted.await() }
            onMain {
                home.observeHome()
                home.setSortMode(ProjectSortMode.Manual)
            }
            awaitMain { repository.manual.activeCount == 1 }
            onMain {
                repository.manual.emit(listOf(card("manual-home")))
                repository.completeLoadedSort(ProjectSortMode.RecentEdited)
            }
            withTimeout(5_000L) { repository.loadSortReturned.await() }
            onMain {
                assertEquals(ProjectSortMode.Manual, home.state.value.sortMode)
                assertEquals(listOf("manual-home"), home.projectIds())
                assertEquals(listOf(ProjectSortMode.Manual), repository.savedModes)
                assertEquals(1, repository.manual.activeCount)
                assertEquals(0, repository.recent.activeCount)
            }
        }
    }

    @Test
    fun clearingViewModelStoreCancelsAllCatalogObservers() = runBlocking {
        withHome { home, repository, store ->
            onMain { home.observeHome() }
            awaitMain { repository.recent.activeCount == 1 }
            onMain { home.observeTrash() }
            awaitMain { repository.trash.activeCount == 1 }
            val job = onMain { requireNotNull(home.viewModelScope.coroutineContext[Job]) }
            onMain { store.clear() }
            awaitMain { repository.activeHomeCount == 0 && repository.trash.activeCount == 0 }
            assertFalse(job.isActive)
            onMain { assertEquals(0, repository.mutations) }
        }
    }

    @Test
    fun changingHomeSortRejectsOldSortCallbackAndKeepsExistingSelection() = runBlocking {
        withHome { home, repository, _ ->
            onMain { home.observeHome() }
            awaitMain { repository.recent.activeCount == 1 }
            val previous = onMain {
                repository.recent.emit(listOf(card("a"), card("b")))
                home.selectOnly(ProjectId("b"))
                repository.recent.latest.also {
                    home.setSortMode(ProjectSortMode.Manual)
                    assertEquals(listOf("a", "b"), home.projectIds())
                    assertEquals(setOf(ProjectId("b")), home.state.value.managementSelection)
                }
            }
            awaitMain { repository.manual.activeCount == 1 }
            onMain {
                repository.manual.emit(listOf(card("b", 2), card("a", 3)))
                previous.emitLate(listOf(card("obsolete-recent-row")))
                assertEquals(listOf("b", "a"), home.projectIds())
                assertEquals(setOf(ProjectId("b")), home.state.value.managementSelection)
                assertEquals(ProjectSortMode.Manual, home.state.value.sortMode)
                assertEquals(0, repository.recent.activeCount)
                assertEquals(1, repository.manual.activeCount)
            }
        }
    }

    @Test
    fun selectionCallbacksFromPreviousPageCannotSelectForeignRows() = runBlocking {
        withHome { home, repository, _ ->
            onMain { home.observeHome() }
            awaitMain { repository.recent.activeCount == 1 }
            onMain {
                repository.recent.emit(listOf(card("home-a")))
                home.selectOnly(ProjectId("home-a"))
                home.observeTrash()
                home.toggleSelection(ProjectId("home-a"))
                home.selectOnly(ProjectId("home-a"))
                assertTrue(home.state.value.managementSelection.isEmpty())
            }
            awaitMain { repository.trash.activeCount == 1 }
            onMain {
                repository.trash.emit(listOf(card("trash-a")))
                home.selectOnly(ProjectId("trash-a"))
                home.toggleSelection(ProjectId("home-a"))
                home.selectOnly(ProjectId("home-a"))
                assertEquals(setOf(ProjectId("trash-a")), home.state.value.managementSelection)
                home.observeHome()
                home.toggleSelection(ProjectId("trash-a"))
                home.selectOnly(ProjectId("trash-a"))
                assertTrue(home.state.value.managementSelection.isEmpty())
            }
            awaitMain { repository.recent.activeCount == 1 }
            onMain {
                repository.recent.emit(listOf(card("home-a")))
                home.selectOnly(ProjectId("home-a"))
                home.toggleSelection(ProjectId("trash-a"))
                home.selectOnly(ProjectId("trash-a"))
                assertEquals(setOf(ProjectId("home-a")), home.state.value.managementSelection)
            }
        }
    }

    @Test
    fun lateCallbackAfterViewModelStoreClearedCannotChangePublishedState() = runBlocking {
        withHome { home, repository, store ->
            onMain { home.observeTrash() }
            awaitMain { repository.trash.activeCount == 1 }
            val previous = onMain {
                repository.trash.emit(listOf(card("trash-a")))
                home.selectOnly(ProjectId("trash-a"))
                repository.trash.latest
            }
            val beforeClear = onMain { home.state.value }
            onMain { store.clear() }
            awaitMain { repository.activeHomeCount == 0 && repository.trash.activeCount == 0 }
            onMain {
                previous.emitLate(listOf(card("late-row-after-clear")))
                assertEquals(beforeClear, home.state.value)
                assertEquals(0, repository.mutations)
            }
        }
    }

    @Test
    fun listPageTracksAcceptedRowsAndStaysNullUntilTheNewPageEmits() = runBlocking {
        withHome { home, repository, _ ->
            onMain { home.observeHome() }
            awaitMain { repository.recent.activeCount == 1 }
            val oldHome = onMain {
                assertNull(home.state.value.listPage)
                repository.recent.emit(listOf(card("home-a")))
                assertEquals(ProjectListPage.Home, home.state.value.listPage)
                home.selectOnly(ProjectId("home-a"))
                repository.recent.latest.also {
                    home.observeTrash()
                    assertNull(home.state.value.listPage)
                    assertTrue(home.state.value.projects.isEmpty())
                    assertTrue(home.state.value.managementSelection.isEmpty())
                    it.emitLate(listOf(card("obsolete-home")))
                    assertNull(home.state.value.listPage)
                    assertTrue(home.state.value.projects.isEmpty())
                }
            }
            awaitMain { repository.trash.activeCount == 1 }
            val oldTrash = onMain {
                repository.trash.emit(listOf(card("trash-a")))
                assertEquals(ProjectListPage.Trash, home.state.value.listPage)
                assertEquals(listOf("trash-a"), home.projectIds())
                oldHome.emitLate(listOf(card("obsolete-home")))
                assertEquals(ProjectListPage.Trash, home.state.value.listPage)
                assertEquals(listOf("trash-a"), home.projectIds())
                home.selectOnly(ProjectId("trash-a"))
                repository.trash.latest.also {
                    home.observeHome()
                    assertNull(home.state.value.listPage)
                    assertTrue(home.state.value.projects.isEmpty())
                    assertTrue(home.state.value.managementSelection.isEmpty())
                    it.emitLate(listOf(card("obsolete-trash")))
                    assertNull(home.state.value.listPage)
                    assertTrue(home.state.value.projects.isEmpty())
                }
            }
            awaitMain { repository.recent.activeCount == 1 }
            onMain {
                repository.recent.emit(listOf(card("home-b")))
                oldTrash.emitLate(listOf(card("obsolete-trash")))
                assertEquals(ProjectListPage.Home, home.state.value.listPage)
                assertEquals(listOf("home-b"), home.projectIds())
                assertTrue(home.state.value.managementSelection.isEmpty())
            }
        }
    }

    @Test
    fun returningPageImmediatelyHasItsOwnPreviewButWaitsForFreshRowsToEnableSelection() = runBlocking {
        withHome { home, repository, _ ->
            onMain { home.observeHome() }
            awaitMain { repository.recent.activeCount == 1 }
            onMain {
                assertNull(home.state.value.projectsFor(ProjectListPage.Home))
                assertNull(home.state.value.projectsFor(ProjectListPage.Trash))
                repository.recent.emit(listOf(card("home-a", 1), card("home-b", 2)))
                home.selectOnly(ProjectId("home-b"))
                home.observeTrash()
                assertEquals(listOf("home-a", "home-b"), home.cachedIds(ProjectListPage.Home))
                assertNull(home.state.value.projectsFor(ProjectListPage.Trash))
            }
            awaitMain { repository.trash.activeCount == 1 }
            onMain {
                repository.trash.emit(listOf(card("trash-a")))
                home.selectOnly(ProjectId("trash-a"))
                home.observeHome()
                // The destination can draw its last correct cards before Room's first result,
                // without making those preview cards eligible for management operations.
                assertEquals(listOf("home-a", "home-b"), home.cachedIds(ProjectListPage.Home))
                assertEquals(listOf("trash-a"), home.cachedIds(ProjectListPage.Trash))
                assertTrue(home.state.value.projects.isEmpty())
                assertNull(home.state.value.listPage)
                assertTrue(home.state.value.managementSelection.isEmpty())
                home.selectOnly(ProjectId("home-b"))
                assertTrue(home.state.value.managementSelection.isEmpty())
            }
            awaitMain { repository.recent.activeCount == 1 }
            onMain {
                repository.recent.emit(listOf(card("home-b", 3), card("home-a", 4)))
                assertEquals(ProjectListPage.Home, home.state.value.listPage)
                assertEquals(listOf("home-b", "home-a"), home.cachedIds(ProjectListPage.Home))
                assertEquals(3L, home.state.value.projectsFor(ProjectListPage.Home)?.first()?.thumbnailRevision)
                assertTrue(home.state.value.managementSelection.isEmpty())
            }
        }
    }

    @Test
    fun readingHomePreviewDuringPredictiveReturnDoesNotStealTrashSubscriptionOrSelection() = runBlocking {
        withHome { home, repository, _ ->
            onMain { home.observeHome() }
            awaitMain { repository.recent.activeCount == 1 }
            onMain {
                repository.recent.emit(listOf(card("home-a")))
                home.observeTrash()
            }
            awaitMain { repository.trash.activeCount == 1 }
            onMain {
                repository.trash.emit(listOf(card("trash-a")))
                home.selectOnly(ProjectId("trash-a"))
                val beforePreview = home.state.value
                repeat(3) {
                    assertEquals(listOf("home-a"), home.cachedIds(ProjectListPage.Home))
                    assertEquals(listOf("trash-a"), home.cachedIds(ProjectListPage.Trash))
                }
                assertEquals(beforePreview, home.state.value)
                assertEquals(ProjectListPage.Trash, home.state.value.listPage)
                assertEquals(setOf(ProjectId("trash-a")), home.state.value.managementSelection)
                assertEquals(0, repository.activeHomeCount)
                assertEquals(1, repository.trash.activeCount)
            }
        }
    }

    @Test
    fun loadedEmptyPageCacheStaysDistinctFromNeverLoadedAfterSwitchingAwayAndBack() = runBlocking {
        withHome { home, repository, _ ->
            onMain { home.observeHome() }
            awaitMain { repository.recent.activeCount == 1 }
            onMain {
                repository.recent.emit(emptyList())
                assertEquals(emptyList<ProjectCardSummary>(), home.state.value.projectsFor(ProjectListPage.Home))
                assertNull(home.state.value.projectsFor(ProjectListPage.Trash))
                home.observeTrash()
            }
            awaitMain { repository.trash.activeCount == 1 }
            onMain {
                repository.trash.emit(listOf(card("trash-a")))
                home.observeHome()
                assertNull(home.state.value.listPage)
                assertEquals(emptyList<ProjectCardSummary>(), home.state.value.projectsFor(ProjectListPage.Home))
                assertEquals(listOf("trash-a"), home.cachedIds(ProjectListPage.Trash))
            }
        }
    }

    @Test
    fun obsoletePageCallbacksCannotRewriteEitherCachedPreview() = runBlocking {
        withHome { home, repository, _ ->
            onMain { home.observeHome() }
            awaitMain { repository.recent.activeCount == 1 }
            val obsoleteHome = onMain {
                repository.recent.emit(listOf(card("home-a")))
                repository.recent.latest.also { home.observeTrash() }
            }
            awaitMain { repository.trash.activeCount == 1 }
            val obsoleteTrash = onMain {
                repository.trash.emit(listOf(card("trash-a")))
                repository.trash.latest.also { home.observeHome() }
            }
            awaitMain { repository.recent.activeCount == 1 }
            onMain {
                val beforeFreshRows = home.state.value
                obsoleteHome.emitLate(listOf(card("trash-a", 99), card("obsolete-home")))
                obsoleteTrash.emitLate(listOf(card("home-a", 99), card("obsolete-trash")))
                assertEquals(beforeFreshRows, home.state.value)
                repository.recent.emit(listOf(card("home-b", 3)))
                val afterFreshRows = home.state.value
                obsoleteHome.emitLate(emptyList())
                obsoleteTrash.emitLate(listOf(card("home-b", 99)))
                assertEquals(afterFreshRows, home.state.value)
                assertEquals(listOf("home-b"), home.cachedIds(ProjectListPage.Home))
                assertEquals(listOf("trash-a"), home.cachedIds(ProjectListPage.Trash))
            }
        }
    }

    @Test
    fun acceptedPageRowsRemoveMovedIdsFromOppositePreviewWithoutInventingTargetRows() = runBlocking {
        withHome { home, repository, _ ->
            onMain { home.observeHome() }
            awaitMain { repository.recent.activeCount == 1 }
            onMain {
                repository.recent.emit(listOf(card("moved"), card("home-b"), card("home-c")))
                home.observeTrash()
            }
            awaitMain { repository.trash.activeCount == 1 }
            onMain {
                repository.trash.emit(listOf(card("trash-a"), card("moved", 2)))
                assertEquals(listOf("home-b", "home-c"), home.cachedIds(ProjectListPage.Home))
                assertEquals(listOf("trash-a", "moved"), home.cachedIds(ProjectListPage.Trash))
                home.observeHome()
            }
            awaitMain { repository.recent.activeCount == 1 }
            onMain {
                repository.recent.emit(listOf(card("moved", 3), card("home-c", 4)))
                assertEquals(listOf("moved", "home-c"), home.cachedIds(ProjectListPage.Home))
                assertEquals(listOf("trash-a"), home.cachedIds(ProjectListPage.Trash))
                assertEquals(listOf("moved", "home-c"), home.projectIds())
            }
        }
    }

    @Test
    fun successfulMembershipOperationsRemoveSourcePreviewButKeepFreshTargetRows() = runBlocking {
        val repository = CatalogFake().apply { membershipResult = ProjectCatalogResult.Success(Unit) }
        withHome(repository) { home, _, _ ->
            onMain { home.observeHome() }
            awaitMain { repository.recent.activeCount == 1 }
            val delete = onMain {
                repository.recent.emit(listOf(card("moved"), card("home-b")))
                home.selectOnly(ProjectId("moved"))
                repository.membershipGate = CompletableDeferred()
                home.deleteSelected()
            }
            awaitMain { repository.membershipCalls.size == 1 }
            onMain { home.observeTrash() }
            awaitMain { repository.trash.activeCount == 1 }
            onMain {
                // Room can publish the destination before the repository call returns.
                repository.trash.emit(listOf(card("moved", 2), card("trash-a")))
                repository.membershipGate?.complete(Unit)
            }
            delete.join()
            val restore = onMain {
                assertEquals(listOf("home-b"), home.cachedIds(ProjectListPage.Home))
                assertEquals(listOf("moved", "trash-a"), home.cachedIds(ProjectListPage.Trash))
                assertEquals(listOf("moved", "trash-a"), home.projectIds())
                home.selectOnly(ProjectId("moved"))
                repository.membershipGate = CompletableDeferred()
                home.restoreSelected()
            }
            awaitMain { repository.membershipCalls.size == 2 }
            onMain { home.observeHome() }
            awaitMain { repository.recent.activeCount == 1 }
            onMain {
                repository.recent.emit(listOf(card("home-b"), card("moved", 3)))
                repository.membershipGate?.complete(Unit)
            }
            restore.join()
            onMain {
                assertEquals(listOf("home-b", "moved"), home.cachedIds(ProjectListPage.Home))
                assertEquals(listOf("trash-a"), home.cachedIds(ProjectListPage.Trash))
                assertEquals(listOf("home-b", "moved"), home.projectIds())
                home.observeTrash()
            }
            awaitMain { repository.trash.activeCount == 1 }
            val permanentlyDelete = onMain {
                repository.trash.emit(listOf(card("trash-a")))
                home.selectOnly(ProjectId("trash-a"))
                repository.membershipGate = null
                home.permanentlyDeleteSelected()
            }
            permanentlyDelete.join()
            onMain {
                assertEquals(listOf("home-b", "moved"), home.cachedIds(ProjectListPage.Home))
                assertEquals(emptyList<ProjectCardSummary>(), home.state.value.projectsFor(ProjectListPage.Trash))
                assertTrue(home.state.value.projects.isEmpty())
                assertTrue(home.state.value.managementSelection.isEmpty())
                assertEquals(
                    listOf(
                        "delete" to setOf(ProjectId("moved")),
                        "restore" to setOf(ProjectId("moved")),
                        "permanent" to setOf(ProjectId("trash-a")),
                    ),
                    repository.membershipCalls,
                )
            }
        }
    }

    @Test
    fun successfulMembershipOperationsRemoveStaleSourceRowsBeforeAnyRefresh() = runBlocking {
        val repository = CatalogFake().apply { membershipResult = ProjectCatalogResult.Success(Unit) }
        withHome(repository) { home, _, _ ->
            onMain { home.observeHome() }
            awaitMain { repository.recent.activeCount == 1 }
            onMain {
                repository.recent.emit(listOf(card("moved"), card("home-b")))
                home.selectOnly(ProjectId("moved"))
            }
            onMain { home.deleteSelected() }.join()
            onMain {
                assertEquals(listOf("home-b"), home.projectIds())
                assertEquals(listOf("home-b"), home.cachedIds(ProjectListPage.Home))
                assertNull(home.state.value.projectsFor(ProjectListPage.Trash))
                assertTrue(home.state.value.managementSelection.isEmpty())
                home.observeTrash()
            }
            awaitMain { repository.trash.activeCount == 1 }
            onMain {
                repository.trash.emit(listOf(card("moved"), card("trash-a")))
                home.selectOnly(ProjectId("moved"))
            }
            onMain { home.restoreSelected() }.join()
            onMain {
                assertEquals(listOf("trash-a"), home.projectIds())
                assertEquals(listOf("trash-a"), home.cachedIds(ProjectListPage.Trash))
                assertEquals(listOf("home-b"), home.cachedIds(ProjectListPage.Home))
                assertTrue(home.state.value.managementSelection.isEmpty())
                home.selectOnly(ProjectId("trash-a"))
            }
            onMain { home.permanentlyDeleteSelected() }.join()
            onMain {
                assertTrue(home.state.value.projects.isEmpty())
                assertEquals(emptyList<ProjectCardSummary>(), home.state.value.projectsFor(ProjectListPage.Trash))
                assertEquals(listOf("home-b"), home.cachedIds(ProjectListPage.Home))
                assertTrue(home.state.value.managementSelection.isEmpty())
            }
        }
    }

    @Test
    fun failedMembershipOperationsKeepBothPreviewsAndCurrentSelection() = runBlocking {
        val repository = CatalogFake().apply {
            membershipResult = ProjectCatalogResult.Failure(IllegalStateException("isolated failure"))
        }
        withHome(repository) { home, _, _ ->
            onMain { home.observeHome() }
            awaitMain { repository.recent.activeCount == 1 }
            onMain {
                repository.recent.emit(listOf(card("home-a")))
                home.observeTrash()
            }
            awaitMain { repository.trash.activeCount == 1 }
            onMain {
                repository.trash.emit(listOf(card("trash-a")))
                home.selectOnly(ProjectId("trash-a"))
            }
            val beforeFailure = onMain { home.state.value }
            onMain { home.restoreSelected() }.join()
            onMain {
                assertEquals(beforeFailure, home.state.value.copy(message = beforeFailure.message))
            }
            onMain { home.permanentlyDeleteSelected() }.join()
            onMain {
                assertEquals(beforeFailure, home.state.value.copy(message = beforeFailure.message))
                home.observeHome()
            }
            awaitMain { repository.recent.activeCount == 1 }
            onMain {
                repository.recent.emit(listOf(card("home-a")))
                home.selectOnly(ProjectId("home-a"))
            }
            val beforeDeleteFailure = onMain { home.state.value }
            onMain { home.deleteSelected() }.join()
            onMain {
                assertEquals(beforeDeleteFailure, home.state.value.copy(message = beforeDeleteFailure.message))
                assertEquals(3, repository.mutations)
            }
        }
    }

    private suspend fun withHome(
        repository: CatalogFake = CatalogFake(),
        block: suspend (ProjectHomeViewModel, CatalogFake, ViewModelStore) -> Unit,
    ) {
        val store = ViewModelStore()
        val home = onMain {
            val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as Application
            ViewModelProvider(store, ProjectHomeViewModel.Factory(app, repository))[ProjectHomeViewModel::class.java]
        }
        try {
            block(home, repository, store)
        } finally {
            repository.saveSortGate?.complete(Unit)
            onMain { store.clear() }
        }
    }

    private suspend fun awaitMain(predicate: () -> Boolean) {
        withTimeout(5_000L) {
            while (!onMain { predicate() }) delay(10L)
        }
    }

    private suspend fun <T> onMain(block: suspend () -> T): T = withContext(Dispatchers.Main) { block() }

    private fun ProjectHomeViewModel.projectIds() = state.value.projects.map { it.id.value }

    private fun ProjectHomeViewModel.cachedIds(page: ProjectListPage) =
        state.value.projectsFor(page)?.map { it.id.value }

    private fun card(id: String, revision: Long = 0L) =
        ProjectCardSummary(ProjectId(id), "项目 $id", revision, 0L, revision, null)

    /** Can replay a callback already dispatched by an obsolete subscription after its cancellation. */
    @OptIn(InternalCoroutinesApi::class)
    private class ProbeFlow : Flow<List<ProjectCardSummary>> {
        private val subscriptions = mutableListOf<Subscription>()
        val activeCount get() = subscriptions.count { it.active }
        val latest get() = subscriptions.last()

        override suspend fun collect(collector: FlowCollector<List<ProjectCardSummary>>) {
            val subscription = Subscription(collector)
            subscriptions += subscription
            try {
                awaitCancellation()
            } finally {
                subscription.active = false
            }
        }

        suspend fun emit(rows: List<ProjectCardSummary>) {
            subscriptions.filter { it.active }.forEach { it.emitLate(rows) }
        }

        class Subscription(private val collector: FlowCollector<List<ProjectCardSummary>>) {
            var active = true
            suspend fun emitLate(rows: List<ProjectCardSummary>) { collector.emit(rows) }
        }
    }

    private class CatalogFake(loadedSort: ProjectSortMode? = ProjectSortMode.RecentEdited) : ProjectCatalogRepository {
        val recent = ProbeFlow()
        val manual = ProbeFlow()
        val trash = ProbeFlow()
        val activeHomeCount get() = recent.activeCount + manual.activeCount
        val savedModes = mutableListOf<ProjectSortMode>()
        val loadSortStarted = CompletableDeferred<Unit>()
        val loadSortReturned = CompletableDeferred<Unit>()
        val saveSortStarted = CompletableDeferred<Unit>()
        var saveSortGate: CompletableDeferred<Unit>? = null
        var membershipResult: ProjectCatalogResult<Unit>? = null
        var membershipGate: CompletableDeferred<Unit>? = null
        val membershipCalls = mutableListOf<Pair<String, Set<ProjectId>>>()
        private val loadedSortGate = CompletableDeferred<ProjectSortMode>().apply {
            loadedSort?.let { complete(it) }
        }
        var mutations = 0
            private set

        fun completeLoadedSort(mode: ProjectSortMode) { loadedSortGate.complete(mode) }

        override fun observeActiveProjects(sortMode: ProjectSortMode): Flow<List<ProjectCardSummary>> =
            if (sortMode == ProjectSortMode.Manual) manual else recent

        override fun observeDeletedProjects(): Flow<List<ProjectCardSummary>> = trash

        override suspend fun loadSortMode(): ProjectSortMode {
            loadSortStarted.complete(Unit)
            return loadedSortGate.await().also { loadSortReturned.complete(Unit) }
        }

        override suspend fun saveSortMode(sortMode: ProjectSortMode): ProjectCatalogResult<Unit> {
            savedModes += sortMode
            saveSortStarted.complete(Unit)
            saveSortGate?.await()
            return ProjectCatalogResult.Success(Unit)
        }

        override suspend fun createProject(name: String, nowEpochMillis: Long): ProjectCatalogResult<ProjectId> =
            error("Observation tests must not create projects.")
        override suspend fun renameProject(projectId: ProjectId, name: String): ProjectCatalogResult<Unit> = unexpectedMutation()
        override suspend fun writeThumbnailIfCurrent(projectId: ProjectId, revision: Long, png: ByteArray): ProjectCatalogResult<Unit> = unexpectedMutation()
        override suspend fun softDelete(projectIds: Set<ProjectId>): ProjectCatalogResult<Unit> =
            membershipMutation("delete", projectIds)
        override suspend fun restore(projectIds: Set<ProjectId>): ProjectCatalogResult<Unit> =
            membershipMutation("restore", projectIds)
        override suspend fun permanentlyDelete(projectIds: Set<ProjectId>): ProjectCatalogResult<Unit> =
            membershipMutation("permanent", projectIds)
        override suspend fun updateManualOrder(projectIds: List<ProjectId>): ProjectCatalogResult<Unit> = unexpectedMutation()

        private suspend fun membershipMutation(kind: String, projectIds: Set<ProjectId>): ProjectCatalogResult<Unit> {
            val result = membershipResult ?: unexpectedMutation()
            mutations++
            membershipCalls += kind to projectIds.toSet()
            membershipGate?.await()
            return result
        }

        private fun unexpectedMutation(): Nothing {
            mutations++
            error("Observation tests must not modify projects.")
        }
    }
}
