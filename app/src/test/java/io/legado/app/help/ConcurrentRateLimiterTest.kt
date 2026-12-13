package io.legado.app.help

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ConcurrentRateLimiterTest {
    @Test
    fun `valid positive rates include the full Int range`() {
        listOf(null, "", "  ", "1", "1500", "20/60000", "2147483647", "1/2147483647")
            .forEach { assertTrue("合法并发率：$it", ConcurrentRateLimiter.isValidRate(it)) }
    }

    @Test
    fun `oversized numeric input is rejected without throwing`() {
        listOf("2147483648", "1/2147483648", "2147483648/1", "9".repeat(1000))
            .forEach { assertFalse("超出范围：$it", ConcurrentRateLimiter.isValidRate(it)) }
    }

    @Test
    fun `invalid formats and nonpositive values remain rejected`() {
        listOf("0", "-1", "1/0", "0/1", "1/-1", "1/2/3", "1.5", "abc", " 1", "1 ")
            .forEach { assertFalse("非法并发率：$it", ConcurrentRateLimiter.isValidRate(it)) }
    }
}
