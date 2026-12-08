package com.pulenge.plotcanvas.recovery

import com.pulenge.plotcanvas.project.ProjectBoardSnapshot
import com.pulenge.plotcanvas.project.ProjectId
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class CoalescingProjectRecoveryScheduler(
    private val scope: CoroutineScope,
    private val store: ProjectRecoveryStore,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
) : ProjectRecoveryScheduler, ProjectRecoveryCleaner {
    private data class Worker(
        val requests: Channel<ProjectBoardSnapshot>,
        val job: Job,
    )

    private val lock = Any()
    private val workers = mutableMapOf<String, Worker>()
    private val permanentlyDeletedProjectIds = mutableSetOf<String>()

    override fun schedule(snapshot: ProjectBoardSnapshot) {
        val projectId = snapshot.project.id.value
        val worker = synchronized(lock) {
            if (projectId in permanentlyDeletedProjectIds) return
            workers.getOrPut(projectId, ::newWorker)
        }
        worker.requests.trySend(snapshot)
    }

    override suspend fun deleteCopies(projectIds: Set<ProjectId>) = withContext(NonCancellable) {
        val removedWorkers = synchronized(lock) {
            projectIds.mapNotNull { projectId ->
                permanentlyDeletedProjectIds += projectId.value
                workers.remove(projectId.value)
            }
        }
        removedWorkers.forEach { worker ->
            worker.requests.close()
            worker.job.cancelAndJoin()
        }
        store.deleteCopies(projectIds)
    }

    private fun newWorker(): Worker {
        val requests = Channel<ProjectBoardSnapshot>(Channel.CONFLATED)
        val job = scope.launch(dispatcher) {
            for (request in requests) store.write(request)
        }
        return Worker(requests, job)
    }
}
