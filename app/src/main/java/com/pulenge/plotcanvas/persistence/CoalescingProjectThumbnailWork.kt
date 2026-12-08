package com.pulenge.plotcanvas.persistence

import com.pulenge.plotcanvas.project.BoardSnapshot
import com.pulenge.plotcanvas.project.ProjectId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch

internal data class ThumbnailWorkRequest(
    val projectId: ProjectId,
    val revision: Long,
    val snapshot: BoardSnapshot,
)

/** Keeps at most one pending thumbnail snapshot per project and processes work serially. */
internal class CoalescingProjectThumbnailWork(
    scope: CoroutineScope,
    private val process: suspend (ThumbnailWorkRequest) -> Unit,
) {
    private val lock = Any()
    private val pending = LinkedHashMap<ProjectId, ThumbnailWorkRequest>()
    private val wakeups = Channel<Unit>(Channel.CONFLATED)

    init {
        scope.launch {
            for (ignored in wakeups) {
                while (true) {
                    val request = synchronized(lock) {
                        val first = pending.entries.firstOrNull() ?: return@synchronized null
                        pending.remove(first.key)
                    } ?: break
                    try {
                        process(request)
                    } catch (error: CancellationException) {
                        throw error
                    } catch (_: Exception) {
                        // A derived thumbnail may fail without disabling later project work.
                    }
                }
            }
        }
    }

    fun schedule(request: ThumbnailWorkRequest) {
        synchronized(lock) { pending[request.projectId] = request }
        wakeups.trySend(Unit)
    }
}
