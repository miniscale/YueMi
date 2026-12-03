package io.legado.app.model

import io.legado.app.domain.model.ParagraphReviewContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class ParagraphReviewCapabilityTest {
    @Test fun `disabled absent malformed and mismatched contexts never open native surface`() = runTest {
        for (json in listOf(null, "null", "false", "{}", """{"version":1,"bookId":"1","chapterId":"2","paragraphId":"0"}""")) {
            var opened = false
            var fallback = false
            ParagraphReviewCapability.route(
                paragraphId = "-1",
                evaluate = { json },
                isActive = { true },
                openNative = { opened = true; true },
                openLegacy = { fallback = true },
            )
            assertFalse(opened)
            assertTrue(fallback)
        }
    }

    @Test fun `valid title context is resolved before native navigation with original identity`() = runTest {
        val events = mutableListOf<String>()
        ParagraphReviewCapability.route("-1", {
            events.add("gate")
            """{"version":1,"bookId":"1","chapterId":"2","paragraphId":"-1"}"""
        }, { true }, {
            events.add("open")
            assertEquals(ParagraphReviewContext("1", "2", "-1"), it)
            true
        }, { fail("Unexpected legacy fallback") })
        assertEquals(listOf("gate", "open"), events)
    }

    @Test fun `changed reader and cancellation cannot navigate or fall back`() = runTest {
        ParagraphReviewCapability.route("-1", { "null" }, { false },
            { fail("Stale native open"); false }, { fail("Stale fallback") })
        try {
            ParagraphReviewCapability.route("-1", { throw CancellationException() }, { true },
                { fail("Cancelled native open"); false }, { fail("Cancelled fallback") })
            fail("Cancellation swallowed")
        } catch (_: CancellationException) { }
    }
}
