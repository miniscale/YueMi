package io.legado.app.ui.debug

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RegexAutoPreviewGuardTest {
    @Test
    fun `nested unbounded repetitions require explicit execution`() {
        for (pattern in listOf("(a+)+$", "(?:a*){2,}", "((ab)+c)*", "(a{1,})+")) {
            assertTrue(pattern, requiresExplicitRegexTest(pattern))
        }
    }

    @Test
    fun `escapes character classes and simple repetitions remain automatic`() {
        for (pattern in listOf("a+", "(ab)+", "[()+*]+", "\\(a+\\)", "\\Q(a+)+\\E", "a{1,3}")) {
            assertFalse(pattern, requiresExplicitRegexTest(pattern))
        }
    }
}
