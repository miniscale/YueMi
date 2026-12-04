package io.legado.app.domain.model

import io.legado.app.domain.gateway.ReviewCardDraftGateway
import io.legado.app.domain.gateway.ReviewCardTestChapter
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import java.util.concurrent.atomic.AtomicLong

/** 每次测试持有一个修订号，因此即使不配合取消的解析器延迟返回，也不能在编辑后发布结果。 */
class ReviewCardDraftSession(private val gateway: ReviewCardDraftGateway) {
    private val version = AtomicLong()
    @Volatile private var running: Job? = null

    fun invalidate() {
        version.incrementAndGet()
        running?.cancel()
        running = null
    }

    /** 生命周期或上下文变化后显示已有预览时再次调用。 */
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
