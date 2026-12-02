package io.legado.app.data.repository

import io.legado.app.domain.gateway.ReviewCardDraftGateway
import io.legado.app.domain.gateway.ReviewCardTestChapter
import io.legado.app.domain.model.ReviewCardDraftSession
import io.legado.app.domain.model.ReviewCardResult
import io.legado.app.domain.model.ReviewCardRules
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.*
import org.junit.Test

class ReviewCardDraftSessionTest {
    @Test fun draftAndChapterChangesRejectLateUncancellableResult() = runTest {
        val pending = CompletableDeferred<Unit>()
        val session = ReviewCardDraftSession(ReviewCardDraftGateway { id, _, _ ->
            withContext(NonCancellable) { pending.await() }
            ReviewCardResult(id, emptyList(), emptyList())
        })
        val first = async { session.test(ReviewCardRules(), ReviewCardTestChapter(chapterUrl = "old")) }
        runCurrent()
        session.invalidate()
        pending.complete(Unit)
        runCurrent()
        assertTrue(first.isCancelled || first.await() == null)
    }

    @Test fun accountChangedBeforePublicationRejectsResult() = runTest {
        var epoch = "a"
        val gateway = object : ReviewCardDraftGateway {
            override suspend fun test(identity: String, rules: ReviewCardRules, chapter: ReviewCardTestChapter): ReviewCardResult {
                epoch = "b"
                return ReviewCardResult(identity, emptyList(), emptyList(), contextFingerprint = "a")
            }
            override suspend fun isCurrent(result: ReviewCardResult) = result.contextFingerprint == epoch
        }
        assertNull(ReviewCardDraftSession(gateway).test(ReviewCardRules(), ReviewCardTestChapter()))
    }

    @Test fun accountChangedAfterCompletionCannotRedisplayCachedResult() = runTest {
        var epoch = "a"
        var requests = 0
        val gateway = object : ReviewCardDraftGateway {
            override suspend fun test(identity: String, rules: ReviewCardRules, chapter: ReviewCardTestChapter): ReviewCardResult {
                requests++
                return ReviewCardResult(identity, emptyList(), emptyList(), contextFingerprint = epoch)
            }
            override suspend fun isCurrent(result: ReviewCardResult) = result.contextFingerprint == epoch
        }
        val session = ReviewCardDraftSession(gateway)
        val result = session.test(ReviewCardRules(), ReviewCardTestChapter())!!
        epoch = "b"
        assertFalse(session.isCurrent(result))
        assertEquals(1, requests)
    }

    @Test fun successReturnsOnlyCapturedDraftIdentity() = runTest {
        var captured = ""
        val session = ReviewCardDraftSession(ReviewCardDraftGateway { id, _, chapter ->
            captured = chapter.chapterUrl
            ReviewCardResult(id, emptyList(), emptyList())
        })
        val result = session.test(ReviewCardRules(), ReviewCardTestChapter(chapterUrl = "draft-chapter"))
        assertNotNull(result)
        assertEquals("draft-chapter", captured)
    }
}
