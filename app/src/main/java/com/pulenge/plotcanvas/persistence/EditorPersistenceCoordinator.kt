package com.pulenge.plotcanvas.persistence

import com.pulenge.plotcanvas.editor.EditorState
import com.pulenge.plotcanvas.project.BoardId
import com.pulenge.plotcanvas.project.BoardSnapshot
import com.pulenge.plotcanvas.project.CanvasAppearance
import com.pulenge.plotcanvas.project.ProjectId
import com.pulenge.plotcanvas.project.toBoardSnapshot
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

sealed interface PersistenceStatus {
    data object Saved : PersistenceStatus
    data object Saving : PersistenceStatus
    data class Failed(val cause: Throwable?) : PersistenceStatus
}

class EditorPersistenceCoordinator(
    private val scope: CoroutineScope,
    private val repository: ProjectRepository,
    private val projectId: ProjectId,
    initialSnapshot: BoardSnapshot,
    initialEditorState: EditorState,
    private val nowEpochMillis: () -> Long,
    private val onStatus: (PersistenceStatus) -> Unit,
    private val debounceMillis: Long = 350L,
    private val snapshotDispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val snapshotFactory: (EditorState, BoardId, CanvasAppearance) -> BoardSnapshot =
        { editorState, boardId, appearance ->
            editorState.toBoardSnapshot(boardId, appearance)
        },
) {
    private class SaveRequest(
        val editorState: EditorState,
        val canvasAppearance: CanvasAppearance,
    ) {
        fun hasSamePersistedContent(other: SaveRequest): Boolean {
            if (this === other) return true
            val state = editorState
            val otherState = other.editorState
            return canvasAppearance == other.canvasAppearance &&
                state.canvasTransform == otherState.canvasTransform &&
                state.nextNodeIdValue == otherState.nextNodeIdValue &&
                state.nextEdgeIdValue == otherState.nextEdgeIdValue &&
                (state.nodes === otherState.nodes || state.nodes == otherState.nodes) &&
                (state.edges === otherState.edges || state.edges == otherState.edges)
        }
    }

    private val boardId: BoardId = initialSnapshot.boardId
    private val requests = Channel<SaveRequest>(Channel.CONFLATED)
    private var latestRequest = SaveRequest(initialEditorState, initialSnapshot.canvasAppearance)
    private var lastPersistedRequest = latestRequest
    private var debounceJob: Job? = null
    private var retryJob: Job? = null
    private val writeMutex = Mutex()
    @Volatile private var acceptingRequests = true
    @Volatile private var abandoned = false

    init {
        scope.launch {
            for (request in requests) persist(request)
        }
    }

    /**
     * Stores only immutable references on the caller thread. Full snapshot construction and graph
     * validation happen once, after coalescing, on [snapshotDispatcher].
     */
    fun submit(
        editorState: EditorState,
        canvasAppearance: CanvasAppearance,
    ) {
        if (!acceptingRequests) return
        val request = SaveRequest(editorState, canvasAppearance)
        // Selection and focus never enter BoardSnapshot. Keep the pending request untouched so
        // UI-only changes neither restart its debounce nor invalidate an in-flight snapshot.
        if (request.hasSamePersistedContent(latestRequest)) return
        latestRequest = request
        debounceJob?.cancel()
        debounceJob = scope.launch {
            delay(debounceMillis)
            if (acceptingRequests) requests.trySend(latestRequest)
        }
    }

    fun flush() {
        if (!acceptingRequests) return
        debounceJob?.cancel()
        requests.trySend(latestRequest)
    }

    /** Finishes the latest queued state before a user-initiated editor exit. */
    suspend fun flushAndAwait(): Boolean {
        if (!acceptingRequests) return false
        debounceJob?.cancel()
        while (true) {
            if (!acceptingRequests) return false
            val target = latestRequest
            persist(target)
            if (!acceptingRequests) return false
            if (target.hasSamePersistedContent(latestRequest)) {
                return lastPersistedRequest.hasSamePersistedContent(target)
            }
        }
    }

    fun retryNow() {
        if (acceptingRequests) requests.trySend(latestRequest)
    }

    fun close() {
        acceptingRequests = false
        debounceJob?.cancel()
        retryJob?.cancel()
        requests.close()
    }

    /**
     * Stops this editor session permanently and drops work that has not reached the repository.
     * An already-started save is allowed to finish; awaiting the mutex prevents navigation from
     * leaving a write behind. Previously successful saves are not rolled back or deleted.
     */
    suspend fun abandonAndAwaitIdle() {
        abandoned = true
        close()
        requests.cancel()
        writeMutex.withLock { }
    }

    private suspend fun persist(request: SaveRequest) = writeMutex.withLock {
        if (abandoned) return@withLock
        val target = latestRequest
        if (!request.hasSamePersistedContent(target)) {
            requests.trySend(target)
            return@withLock
        }
        if (target.hasSamePersistedContent(lastPersistedRequest)) return@withLock

        val snapshot = try {
            withContext(snapshotDispatcher) {
                snapshotFactory(target.editorState, boardId, target.canvasAppearance)
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            failed(error)
            return@withLock
        }
        if (abandoned) return@withLock
        if (!target.hasSamePersistedContent(latestRequest)) {
            requests.trySend(latestRequest)
            return@withLock
        }

        onStatus(PersistenceStatus.Saving)
        if (abandoned) return@withLock
        when (val result = repository.saveBoard(projectId, snapshot, nowEpochMillis())) {
            ProjectSaveResult.Saved -> {
                lastPersistedRequest = target
                if (!abandoned) {
                    onStatus(PersistenceStatus.Saved)
                    if (acceptingRequests && !latestRequest.hasSamePersistedContent(target)) requests.trySend(latestRequest)
                }
            }
            ProjectSaveResult.NotFound -> failed(null)
            is ProjectSaveResult.Failure -> failed(result.cause)
        }
    }

    private fun failed(cause: Throwable?) {
        if (abandoned) return
        onStatus(PersistenceStatus.Failed(cause))
        retryJob?.cancel()
        if (!acceptingRequests) return
        retryJob = scope.launch {
            delay(2_000L)
            if (acceptingRequests && !latestRequest.hasSamePersistedContent(lastPersistedRequest)) {
                requests.trySend(latestRequest)
            }
        }
    }
}
