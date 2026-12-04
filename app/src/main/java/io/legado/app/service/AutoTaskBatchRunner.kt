package io.legado.app.service

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.util.concurrent.atomic.AtomicInteger

/** 执行有限批次，并严格限制同时执行的操作数量。 */
internal object AutoTaskBatchRunner {

    suspend fun <T> run(
        items: List<T>,
        maxConcurrency: Int,
        action: suspend (T) -> Unit,
    ) {
        require(maxConcurrency > 0) { "maxConcurrency must be positive" }
        if (items.isEmpty()) return
        val nextIndex = AtomicInteger()
        coroutineScope {
            List(minOf(maxConcurrency, items.size)) {
                async(Dispatchers.IO) {
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val index = nextIndex.getAndIncrement()
                        if (index >= items.size) break
                        action(items[index])
                    }
                }
            }.awaitAll()
        }
    }
}
