package io.legado.app.domain.model

import io.legado.app.domain.gateway.ReviewCardDraftGateway
import io.legado.app.domain.gateway.ReviewCardTestChapter
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import java.util.concurrent.atomic.AtomicLong

/** A test owns a revision, so even a late non-cooperative parser cannot publish after an edit. */
class ReviewCardDraftSession(private val gateway: ReviewCardDraftGateway) {
    private val version = AtomicLong()
    @Volatile private var running: Job? = null

    fun invalidate() {
        version.incrementAndGet()
        running?.cancel()
        running = null
    }

    /** Called again when an existing preview is displayed after a lifecycle/context change. */
    suspend fun isCurrent(result: ReviewCardResult): Boolean = gateway.isCurrent(result)

    suspend fun test(rules: ReviewCardRules, chapter: ReviewCardTestChapter): ReviewCardResult? {
        invalidate()
        val ticket = version.get()
        val job = currentCoroutineContext()[Job]
        running = job
        val snapshot = rules.copy(types = rules.types.toMap())
        return try {
            val result = gateway.test("draft:$ticket", snapshot, chapter.copy())
            if (version.get() == ticket && result.identity == "draft:$ticket" && gateway.isCurrent(result)) result else null
        } finally {
            if (version.get() == ticket) running = null
        }
    }
}
