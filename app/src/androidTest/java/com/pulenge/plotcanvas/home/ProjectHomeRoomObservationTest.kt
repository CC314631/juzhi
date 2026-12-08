package com.pulenge.plotcanvas.home

import android.app.Application
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import com.pulenge.plotcanvas.persistence.ProjectCatalogRepository
import com.pulenge.plotcanvas.persistence.ProjectCatalogResult
import com.pulenge.plotcanvas.persistence.room.PlotCanvasDatabase
import com.pulenge.plotcanvas.persistence.room.RoomProjectCatalogRepository
import com.pulenge.plotcanvas.project.ProjectCardSummary
import com.pulenge.plotcanvas.project.ProjectId
import com.pulenge.plotcanvas.project.ProjectSortMode
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Real Room invalidation, but only an isolated in-memory database; no Activity or production DB. */
class ProjectHomeRoomObservationTest {
    @Test
    fun roomInvalidationsPreserveTrashSelectionAndRespectCurrentPage() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val database = Room.inMemoryDatabaseBuilder(context, PlotCanvasDatabase::class.java).build()
        val store = ViewModelStore()
        val repository = RoomProjectCatalogRepository(database)
        val observed = ObservedCatalog(repository)
        try {
            val activeA = created(repository.createProject("Active A", 1L))
            val trashB = created(repository.createProject("Trash B", 2L))
            val trashC = created(repository.createProject("Trash C", 3L))
            assertSuccess(repository.softDelete(setOf(trashB, trashC)))
            val home = onMain {
                ViewModelProvider(
                    store,
                    ProjectHomeViewModel.Factory(context.applicationContext as Application, observed),
                )[ProjectHomeViewModel::class.java].also { it.observeTrash() }
            }
            awaitMain {
                home.visibleIds() == setOf(trashB, trashC) && observed.trashCompleted.get() > 0
            }
            onMain {
                home.toggleSelection(trashB)
                home.toggleSelection(trashC)
            }

            var beforeRefresh = observed.trashCompleted.get()
            assertSuccess(repository.renameProject(activeA, "Active A renamed"))
            // The visible rows are unchanged. Wait for a real Room query AND its VM callback,
            // rather than accepting a synchronous assertion before invalidation has been handled.
            // A fresh marker in this isolated DB also excludes a pre-write query finishing late.
            val firstMarker = byteArrayOf(10)
            assertSuccess(repository.writeThumbnailIfCurrent(trashB, 0L, firstMarker))
            awaitMain {
                observed.trashCompleted.get() > beforeRefresh && home.hasThumbnail(trashB, firstMarker)
            }
            onMain {
                assertEquals(setOf(trashB, trashC), home.visibleIds())
                assertEquals(setOf(trashB, trashC), home.state.value.managementSelection)
                assertEquals(0, observed.activeHome.get())
                assertEquals(1, observed.activeTrash.get())
            }

            beforeRefresh = observed.trashCompleted.get()
            assertSuccess(repository.writeThumbnailIfCurrent(activeA, 0L, byteArrayOf(1, 2, 3)))
            val secondMarker = byteArrayOf(20)
            assertSuccess(repository.writeThumbnailIfCurrent(trashB, 0L, secondMarker))
            awaitMain {
                observed.trashCompleted.get() > beforeRefresh && home.hasThumbnail(trashB, secondMarker)
            }
            onMain {
                assertEquals(setOf(trashB, trashC), home.visibleIds())
                assertEquals(setOf(trashB, trashC), home.state.value.managementSelection)
            }

            beforeRefresh = observed.trashCompleted.get()
            assertSuccess(repository.restore(setOf(trashB)))
            awaitMain {
                observed.trashCompleted.get() > beforeRefresh && home.visibleIds() == setOf(trashC)
            }
            onMain {
                assertEquals(setOf(trashC), home.state.value.managementSelection)
                home.observeHome()
            }
            awaitMain {
                home.visibleIds() == setOf(activeA, trashB) && observed.homeCompleted.get() > 0 &&
                    observed.activeTrash.get() == 0
            }
            onMain {
                assertTrue(home.state.value.managementSelection.isEmpty())
                assertEquals("Active A renamed", home.state.value.projects.single { it.id == activeA }.name)
                home.selectOnly(activeA)
            }

            val homeBeforeRefresh = observed.homeCompleted.get()
            assertSuccess(repository.writeThumbnailIfCurrent(trashC, 0L, byteArrayOf(4, 5, 6)))
            val homeMarker = byteArrayOf(30)
            assertSuccess(repository.writeThumbnailIfCurrent(activeA, 0L, homeMarker))
            awaitMain {
                observed.homeCompleted.get() > homeBeforeRefresh && home.hasThumbnail(activeA, homeMarker)
            }
            onMain {
                assertEquals(setOf(activeA, trashB), home.visibleIds())
                assertEquals(setOf(activeA), home.state.value.managementSelection)
                assertEquals(1, observed.activeHome.get())
                assertEquals(0, observed.activeTrash.get())
            }
        } finally {
            try {
                onMain { store.clear() }
                awaitMain { observed.activeHome.get() == 0 && observed.activeTrash.get() == 0 }
            } finally {
                database.close()
            }
        }
    }

    private fun created(result: ProjectCatalogResult<ProjectId>): ProjectId = when (result) {
        is ProjectCatalogResult.Success -> result.value
        else -> error("Could not create an isolated Room test project: $result")
    }

    private fun assertSuccess(result: ProjectCatalogResult<Unit>) {
        assertTrue("Expected successful isolated Room operation, got $result", result is ProjectCatalogResult.Success)
    }

    private fun ProjectHomeViewModel.visibleIds(): Set<ProjectId> = state.value.projects.mapTo(HashSet()) { it.id }

    private fun ProjectHomeViewModel.hasThumbnail(projectId: ProjectId, bytes: ByteArray): Boolean =
        state.value.projects.singleOrNull { it.id == projectId }?.thumbnailPng?.contentEquals(bytes) == true

    private suspend fun awaitMain(predicate: () -> Boolean) {
        withTimeout(10_000L) {
            while (!onMain { predicate() }) delay(10L)
        }
    }

    private suspend fun <T> onMain(block: suspend () -> T): T = withContext(Dispatchers.Main) { block() }

    /** Delegates every operation to the real repository, only observing completed flow callbacks. */
    private class ObservedCatalog(private val delegate: ProjectCatalogRepository) : ProjectCatalogRepository by delegate {
        val homeCompleted = AtomicInteger()
        val trashCompleted = AtomicInteger()
        val activeHome = AtomicInteger()
        val activeTrash = AtomicInteger()

        override fun observeActiveProjects(sortMode: ProjectSortMode): Flow<List<ProjectCardSummary>> =
            observe(delegate.observeActiveProjects(sortMode), homeCompleted, activeHome)

        override fun observeDeletedProjects(): Flow<List<ProjectCardSummary>> =
            observe(delegate.observeDeletedProjects(), trashCompleted, activeTrash)

        private fun observe(
            source: Flow<List<ProjectCardSummary>>,
            completed: AtomicInteger,
            active: AtomicInteger,
        ): Flow<List<ProjectCardSummary>> = flow {
            active.incrementAndGet()
            try {
                source.collect { rows ->
                    emit(rows)
                    completed.incrementAndGet()
                }
            } finally {
                active.decrementAndGet()
            }
        }
    }
}
