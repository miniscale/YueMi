package io.legado.app.ui.debug

import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Owns the current Ping job on the UI thread. Cancelling invalidates ownership before an
 * uninterruptible network call returns, so an older job cannot finish a newer UI session.
 */
internal class PingTaskSession {
    private var job: Job? = null

    fun cancel() {
        val previous = job
        job = null
        previous?.cancel()
    }

    fun launch(scope: CoroutineScope, block: suspend CoroutineScope.() -> Unit) {
        cancel()
        // Register ownership before execution, including scopes with immediate dispatch.
        val next = scope.launch(start = CoroutineStart.LAZY, block = block)
        job = next
        next.start()
    }

    fun isCurrent(context: CoroutineContext): Boolean {
        val current = job
        return current != null && current.isActive && context[Job] === current
    }
}
