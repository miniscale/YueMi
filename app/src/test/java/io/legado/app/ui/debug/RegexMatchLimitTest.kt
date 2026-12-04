package io.legado.app.ui.debug

import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test

class RegexMatchLimitTest {
    @Test
    fun `exact limit still returns all matches`() {
        for (useRegex in listOf(false, true)) {
            val matches = findMatches("a".repeat(MAX_DEBUG_REGEX_MATCHES), "a",
                useRegex, false, false, false)
            assertEquals(MAX_DEBUG_REGEX_MATCHES, matches.size)
        }
    }

    @Test
    fun `excess matches fail rather than return incomplete success`() {
        for (useRegex in listOf(false, true)) {
            try {
                findMatches("a".repeat(MAX_DEBUG_REGEX_MATCHES + 1), "a",
                    useRegex, false, false, false)
                fail("Excess matches accepted: regex=$useRegex")
            } catch (_: IllegalArgumentException) {
                // 预期抛出异常，避免将截断后的匹配数量作为成功结果返回。
            }
        }
    }

    @Test
    fun `zero width regex matches obey same limit`() {
        try {
            findMatches("a".repeat(MAX_DEBUG_REGEX_MATCHES), "(?=a)|$",
                true, false, false, false)
            fail("Excess zero width matches accepted")
        } catch (_: IllegalArgumentException) {
            // 包括末尾的空匹配。
        }
    }
}
