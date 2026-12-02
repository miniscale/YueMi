package io.legado.app.data.repository

import com.google.gson.Gson
import io.legado.app.data.entities.BookSource
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class ReviewCardSourceRevisionTest {
    private val gson = Gson()
    private val key = "https://example.test"
    private fun json(rule: String) = gson.toJson(gson.fromJson("""{"bookSourceUrl":"$key","ruleContent":{"content":"$rule"}}""", BookSource::class.java))

    @Test fun initiallyUnstoredSourceRemainsUsable() = runTest {
        val current = { _: String -> null as String? }
        val expected = ReviewCardSourceRevision.fingerprint(key, current)
        var requests = 0
        ReviewCardAuthGuard(expected) { ReviewCardSourceRevision.fingerprint(key, current) }.run { requests++ }
        assertEquals(1, requests)
    }

    @Test fun deletedStoredSourceRejectsBeforeAnyRequest() = runTest {
        var stored: String? = json("body")
        val current = { _: String -> stored }
        val expected = ReviewCardSourceRevision.fingerprint(key, current)
        stored = null
        var requests = 0
        try {
            ReviewCardAuthGuard(expected) { ReviewCardSourceRevision.fingerprint(key, current) }.run { requests++ }
            fail("Deleted source must invalidate the captured identity")
        } catch (_: ReviewCardContextChangedException) { }
        assertEquals(0, requests)
    }

    @Test fun externallyChangedSourceDropsLateResult() = runTest {
        var stored: String? = json("old body")
        val current = { _: String -> stored }
        val expected = ReviewCardSourceRevision.fingerprint(key, current)
        try {
            ReviewCardAuthGuard(expected) { ReviewCardSourceRevision.fingerprint(key, current) }.run {
                stored = json("new body")
                "old result"
            }
            fail("External rule changes must invalidate publication")
        } catch (_: ReviewCardContextChangedException) { }
    }
}
