package io.legado.app.model

import io.legado.app.domain.model.ParagraphReviewLocator
import org.junit.Assert.*
import org.junit.Test

class ParagraphReviewHostRebindTest {
    private val locator = ParagraphReviewLocator("book", "source", "chapter", 3, "7")

    private class Host(var activeLocator: ParagraphReviewLocator?) : ParagraphReviewLegacyHost {
        var opened = 0
        override fun isParagraphReviewContextActive(locator: ParagraphReviewLocator) = activeLocator == locator
        override fun openLegacyParagraphReview(locator: ParagraphReviewLocator): Boolean {
            opened++
            return isParagraphReviewContextActive(locator)
        }
    }

    @Test fun `recreated reader replaces destroyed reader under the retained token`() {
        val original = Host(locator)
        val cache = ParagraphReviewTokenCache<ParagraphReviewDestination>()
        val token = cache.put(ParagraphReviewDestination(locator, original))
        cache.retain(token)
        cache.release(token, keepForRecreation = true)
        original.activeLocator = null
        val recreated = Host(locator)
        val destination = checkNotNull(cache.retain(token))
        assertTrue(destination.rebind(recreated))
        assertTrue(destination.openLegacy())
        assertEquals(0, original.opened)
        assertEquals(1, recreated.opened)
        cache.release(token)
        assertNull(cache.peek(token))
    }

    @Test fun `rebind rejects different book source chapter and paragraph without replacing current host`() {
        val original = Host(locator)
        val destination = ParagraphReviewDestination(locator, original)
        listOf(
            locator.copy(bookUrl = "other"), locator.copy(sourceUrl = "other"),
            locator.copy(chapterUrl = "other"), locator.copy(chapterIndex = 4),
            locator.copy(paragraphId = "8"), null,
        ).forEach { wrongContext ->
            val wrong = Host(wrongContext)
            assertFalse(destination.rebind(wrong))
            assertTrue(destination.openLegacy())
            assertEquals(0, wrong.opened)
        }
        assertEquals(6, original.opened)
    }

    @Test fun `legacy action is not invoked after rebound reader closes or changes chapter`() {
        val destination = ParagraphReviewDestination(locator, Host(null))
        val recreated = Host(locator)
        assertTrue(destination.rebind(recreated))
        recreated.activeLocator = null
        assertFalse(destination.openLegacy())
        assertEquals(0, recreated.opened)
    }
}
