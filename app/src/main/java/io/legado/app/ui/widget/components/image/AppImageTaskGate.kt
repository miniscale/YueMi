package io.legado.app.ui.widget.components.image

import java.util.concurrent.Executor
import kotlinx.coroutines.CompletableDeferred

/**
 * Tracks SSIV's complete worker runnables, including its outer decoder read lock and file init.
 * Closing only changes bookkeeping on Main; the owning file lease awaits all accepted work.
 * Late init callbacks may submit more tasks, which are discarded without throwing on Main.
 */
internal class AppImageTaskGate(private val executor: Executor) : Executor {
    private val lock = Any()
    private var closed = false
    private var pending = 0
    private val drained = CompletableDeferred<Unit>()

    override fun execute(command: Runnable) {
        synchronized(lock) {
            if (closed) return
            pending++
        }
        try {
            executor.execute {
                try { command.run() } finally { completed() }
            }
        } catch (error: java.util.concurrent.RejectedExecutionException) {
            completed()
            throw error
        }
    }

    fun close() {
        synchronized(lock) {
            closed = true
            if (pending == 0) drained.complete(Unit)
        }
    }

    suspend fun awaitDrained() { drained.await() }

    private fun completed() {
        synchronized(lock) {
            pending--
            if (closed && pending == 0) drained.complete(Unit)
        }
    }
}
