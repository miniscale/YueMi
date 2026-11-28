package io.legado.app.ui.debug

import java.util.concurrent.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.fail
import org.junit.Test

class RegexTestEngineTest {
    @Test
    fun `replacement is literal and reuses case insensitive regex matches`() {
        val result = evaluateRegexTest(
            RegexTestRequest("Aa aA", "aa", "\$1\\path", ignoreCase = true)
        )
        assertEquals(2, result.matches.size)
        assertEquals("\$1\\path \$1\\path", result.replacedText)
    }

    @Test
    fun `literal search preserves case sensitive behavior`() {
        val result = evaluateRegexTest(
            RegexTestRequest("Aa aa", "aa", "X", useRegex = false, ignoreCase = true)
        )
        assertEquals(listOf(MatchResultData(3, 5, "aa")), result.matches)
        assertEquals("Aa X", result.replacedText)
    }

    @Test
    fun `groups and zero width matches preserve positions`() {
        val result = evaluateRegexTest(RegexTestRequest("ab", "(a)|(b)"))
        assertEquals(listOf("a", ""), result.matches[0].groups)
        assertEquals(listOf("", "b"), result.matches[1].groups)
        val empty = evaluateRegexTest(RegexTestRequest("ab", "(?=b)|$", "X"))
        assertEquals(listOf(1, 2), empty.matches.map { it.start })
        assertEquals("aXbX", empty.replacedText)
        assertNull(result.replacedText)
    }

    @Test
    fun `multiline and dot all options remain supported`() {
        assertEquals(2, evaluateRegexTest(RegexTestRequest("a\na", "^a", multiline = true)).matches.size)
        assertEquals("a\nb", evaluateRegexTest(RegexTestRequest("a\nb", "a.b", dotAll = true)).matches.single().value)
    }

    @Test
    fun `input pattern replacement and empty pattern are bounded`() {
        rejected { evaluateRegexTest(RegexTestRequest("a".repeat(MAX_DEBUG_REGEX_INPUT + 1), "a")) }
        rejected { evaluateRegexTest(RegexTestRequest("a", "a".repeat(MAX_DEBUG_REGEX_PATTERN + 1))) }
        rejected { evaluateRegexTest(RegexTestRequest("a", "a", "x".repeat(MAX_DEBUG_REGEX_REPLACEMENT + 1))) }
        rejected { findMatches("a", "", false, false, false, false) }
    }

    @Test
    fun `replacement expansion is rejected before allocating output`() {
        rejected {
            evaluateRegexTest(RegexTestRequest("a".repeat(1000), "a", "x".repeat(1000)))
        }
    }

    @Test
    fun `capture group count and aggregate characters are bounded`() {
        rejected { evaluateRegexTest(RegexTestRequest("a", "()".repeat(MAX_DEBUG_REGEX_GROUPS + 1))) }
        rejected {
            evaluateRegexTest(RegexTestRequest("a".repeat(2000), "(?=(.{1000}))"))
        }
    }

    @Test
    fun `cancellation propagates from work checks`() {
        try {
            evaluateRegexTest(RegexTestRequest("aaaa", "a")) { throw CancellationException("cancelled") }
            fail("Cancellation was swallowed")
        } catch (expected: CancellationException) {
            assertEquals("cancelled", expected.message)
        }
    }

    @Test
    fun `stack overflow becomes a recoverable regex error`() {
        try {
            evaluateRegexTest(RegexTestRequest("a", "a")) { throw StackOverflowError("regex stack") }
            fail("Stack overflow was not reported")
        } catch (expected: IllegalArgumentException) {
            assertEquals(true, expected.cause is StackOverflowError)
        }
    }

    @Test(expected = OutOfMemoryError::class)
    fun `other VM errors are not swallowed`() {
        evaluateRegexTest(RegexTestRequest("a", "a")) { throw OutOfMemoryError("test sentinel") }
    }

    private fun rejected(block: () -> Unit) {
        try {
            block()
            fail("Expected a bounded-input or bounded-output error")
        } catch (_: IllegalArgumentException) {
            // Never return a partial successful result.
        }
    }
}
