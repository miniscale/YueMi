package io.legado.app.model

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class NativeReviewAvatarBudgetTest {
    @Test
    fun `cards share waiting time but body layout does not consume budget`() = runTest {
        val budget = NativeReviewAvatarBudget { testScheduler.currentTime }
        assertEquals("first", budget.await { delay(700); "first" })
        delay(10_000)
        var closed = false
        assertNull(budget.await { try { delay(700); "second" } finally { closed = true } })
        assertTrue(closed)
        assertEquals(11_200L, testScheduler.currentTime)
        var called = false
        assertNull(budget.await { called = true; "third" })
        assertTrue(!called)
        assertEquals(11_200L, testScheduler.currentTime)
    }

    @Test
    fun `parent timeout is propagated rather than treated as avatar budget expiry`() = runTest {
        val budget = NativeReviewAvatarBudget { testScheduler.currentTime }
        var cancelled = false
        try {
            withTimeout(100) { budget.await { delay(1_000) } }
        } catch (_: CancellationException) { cancelled = true }
        assertTrue(cancelled)
        assertEquals(100L, testScheduler.currentTime)
    }
}
