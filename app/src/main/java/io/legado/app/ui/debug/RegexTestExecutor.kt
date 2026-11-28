package io.legado.app.ui.debug

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext

private const val REGEX_SLOT_RETRY_MS = 100L

/**
 * A single non-queuing worker slot for regex debug screens.
 *
 * Cancelling withContext does not terminate native ICU. Keep the slot until the actual work
 * returns, even after its caller was cancelled. New effects only wait cancellably for a slot;
 * they never dispatch additional native work while an earlier invocation is still running.
 */
internal class RegexTestExecutor(
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default
) {
    private val slot = Mutex()

    suspend fun <T> execute(block: (checkCancellation: () -> Unit) -> T): T {
        currentCoroutineContext().ensureActive()
        while (!slot.tryLock()) {
            delay(REGEX_SLOT_RETRY_MS)
        }
        try {
            return withContext(dispatcher) {
                val context = currentCoroutineContext()
                context.ensureActive()
                block { context.ensureActive() }
            }
        } finally {
            slot.unlock()
        }
    }
}

// Shared across compositions and page instances, so navigation cannot accumulate native workers.
internal val sharedRegexTestExecutor = RegexTestExecutor()
