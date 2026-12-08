package com.pulenge.plotcanvas.home

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.pulenge.plotcanvas.persistence.ProjectCatalogRepository
import com.pulenge.plotcanvas.persistence.ProjectCatalogResult
import com.pulenge.plotcanvas.project.ProjectCardSummary
import com.pulenge.plotcanvas.project.ProjectId
import com.pulenge.plotcanvas.project.ProjectSortMode
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

enum class ProjectListPage {
    Home,
    Trash,
}

data class ProjectHomeUiState(
    val projects: List<ProjectCardSummary> = emptyList(),
    val sortMode: ProjectSortMode = ProjectSortMode.RecentEdited,
    val managementSelection: Set<ProjectId> = emptySet(),
    val message: String? = null,
    val listPage: ProjectListPage? = null,
    val homeProjects: List<ProjectCardSummary>? = null,
    val trashProjects: List<ProjectCardSummary>? = null,
) {
    // Presentation-only snapshots: null means not loaded, while an empty list is a loaded page.
    fun projectsFor(page: ProjectListPage): List<ProjectCardSummary>? = when (page) {
        ProjectListPage.Home -> homeProjects
        ProjectListPage.Trash -> trashProjects
    }
}

class ProjectHomeViewModel(
    application: Application,
    private val repository: ProjectCatalogRepository,
) : AndroidViewModel(application) {
    private val mutableState = MutableStateFlow(ProjectHomeUiState())
    val state: StateFlow<ProjectHomeUiState> = mutableState.asStateFlow()
    private val mutableOpenRequests = MutableSharedFlow<ProjectId>()
    val openRequests = mutableOpenRequests.asSharedFlow()
    private sealed interface Listing {
        data class Home(val sortMode: ProjectSortMode) : Listing
        data object Trash : Listing
    }

    private var listing: Listing? = null
    private var listJob: Job? = null
    private var listGeneration = 0L
    private var sortSaveJob: Job? = null
    private var userChangedSort = false

    init {
        viewModelScope.launch {
            val savedSortMode = repository.loadSortMode()
            if (!userChangedSort) setSortMode(savedSortMode, persist = false)
        }
    }

    fun observeTrash() = observeProjects(Listing.Trash)

    fun observeHome() = observeProjects(Listing.Home(mutableState.value.sortMode))

    fun setSortMode(sortMode: ProjectSortMode, persist: Boolean = true) {
        if (persist) {
            userChangedSort = true
            sortSaveJob?.cancel()
            sortSaveJob = viewModelScope.launch { repository.saveSortMode(sortMode) }
        }
        mutableState.value = mutableState.value.copy(sortMode = sortMode)
        // Preference loading or an in-flight preference save must not switch a visible trash page.
        if (listing != Listing.Trash) observeHome()
    }

    private fun observeProjects(requested: Listing) {
        if (listing == requested && listJob?.isActive == true) return
        val changedPage = (listing == Listing.Trash) != (requested == Listing.Trash)
        listing = requested
        val generation = ++listGeneration
        listJob?.cancel()
        if (changedPage) {
            mutableState.value = mutableState.value.copy(
                projects = emptyList(),
                managementSelection = emptySet(),
                listPage = null,
            )
        }
        listJob = viewModelScope.launch {
            val projects = when (requested) {
                is Listing.Home -> repository.observeActiveProjects(requested.sortMode)
                Listing.Trash -> repository.observeDeletedProjects()
            }
            projects.collect { rows ->
                // Cancellation does not invalidate a callback that was already dispatched.
                if (generation != listGeneration || !viewModelScope.isActive) return@collect
                val current = mutableState.value
                val visibleIds = rows.mapTo(HashSet(rows.size)) { it.id }
                val page = if (requested == Listing.Trash) ProjectListPage.Trash else ProjectListPage.Home
                mutableState.value = current.copy(
                    projects = rows,
                    managementSelection = current.managementSelection.intersect(visibleIds),
                    listPage = page,
                    homeProjects = if (page == ProjectListPage.Home) rows
                        else current.homeProjects?.filterNot { it.id in visibleIds },
                    trashProjects = if (page == ProjectListPage.Trash) rows
                        else current.trashProjects?.filterNot { it.id in visibleIds },
                )
            }
        }
    }

    fun create(name: String) = viewModelScope.launch {
        when (val result = repository.createProject(name, System.currentTimeMillis())) {
            is ProjectCatalogResult.Success -> mutableOpenRequests.emit(result.value)
            is ProjectCatalogResult.InvalidName -> show(result.message)
            is ProjectCatalogResult.NotFound -> show("无法创建项目。")
            is ProjectCatalogResult.Failure -> show("创建项目失败。")
        }
    }

    fun rename(projectId: ProjectId, name: String) = perform { repository.renameProject(projectId, name) }
    fun deleteSelected() = removeSelected(setOf(ProjectListPage.Home), repository::softDelete)
    fun restoreSelected() = removeSelected(setOf(ProjectListPage.Trash), repository::restore)
    fun permanentlyDeleteSelected() = removeSelected(ProjectListPage.entries.toSet(), repository::permanentlyDelete)

    private fun removeSelected(
        sourcePages: Set<ProjectListPage>,
        block: suspend (Set<ProjectId>) -> ProjectCatalogResult<Unit>,
    ): Job {
        val ids = mutableState.value.managementSelection
        return viewModelScope.launch {
            val result = block(ids)
            if (result is ProjectCatalogResult.Success) {
                val current = mutableState.value
                // Remove only known source rows. A destination emission may already have arrived.
                mutableState.value = current.copy(
                    projects = if (current.listPage in sourcePages) current.projects.filterNot { it.id in ids }
                        else current.projects,
                    homeProjects = if (ProjectListPage.Home in sourcePages) current.homeProjects?.filterNot { it.id in ids }
                        else current.homeProjects,
                    trashProjects = if (ProjectListPage.Trash in sourcePages) current.trashProjects?.filterNot { it.id in ids }
                        else current.trashProjects,
                )
            }
            perform(result)
        }
    }

    fun move(projectId: ProjectId, delta: Int) {
        val current = mutableState.value.projects.map { it.id }.toMutableList()
        val index = current.indexOf(projectId)
        val target = index + delta
        if (index !in current.indices || target !in current.indices) return
        current[index] = current[target].also { current[target] = current[index] }
        perform { repository.updateManualOrder(current) }
    }

    fun toggleSelection(projectId: ProjectId) {
        if (mutableState.value.projects.none { it.id == projectId }) return
        val selection = mutableState.value.managementSelection.toMutableSet()
        if (!selection.add(projectId)) selection.remove(projectId)
        mutableState.value = mutableState.value.copy(managementSelection = selection)
    }

    fun selectOnly(projectId: ProjectId) {
        if (mutableState.value.projects.none { it.id == projectId }) return
        mutableState.value = mutableState.value.copy(managementSelection = setOf(projectId))
    }

    fun selectAll() {
        mutableState.value = mutableState.value.copy(managementSelection = mutableState.value.projects.map { it.id }.toSet())
    }

    fun clearManagement() {
        mutableState.value = mutableState.value.copy(managementSelection = emptySet())
    }

    private fun perform(result: ProjectCatalogResult<Unit>) {
        when (result) {
            is ProjectCatalogResult.Success -> mutableState.value = mutableState.value.copy(managementSelection = emptySet())
            is ProjectCatalogResult.InvalidName -> show(result.message)
            is ProjectCatalogResult.NotFound -> show("目标项目已不存在。")
            is ProjectCatalogResult.Failure -> show("操作失败，请重试。")
        }
    }

    private fun perform(block: suspend () -> ProjectCatalogResult<Unit>) = viewModelScope.launch { perform(block()) }

    fun reportMessage(message: String) = show(message)

    fun clearMessage() { mutableState.value = mutableState.value.copy(message = null) }

    private fun show(message: String) {
        mutableState.value = mutableState.value.copy(message = message)
    }

    class Factory(
        private val application: Application,
        private val repository: ProjectCatalogRepository,
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T =
            ProjectHomeViewModel(application, repository) as T
    }
}
