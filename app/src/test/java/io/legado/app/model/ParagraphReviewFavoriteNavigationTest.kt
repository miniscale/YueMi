package io.legado.app.model

import io.legado.app.domain.model.ParagraphReviewLocator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ParagraphReviewFavoriteNavigationTest {
    @Test
    fun `locator names are optional snapshots and paragraph switching preserves them`() {
        val plain = ParagraphReviewLocator("book", "source", "chapter", 1, "2")
        assertEquals("", plain.bookName)
        assertEquals("", plain.chapterName)

        val named = plain.copy(bookName = "书\n名", chapterName = "章·节")
        assertEquals(plain.diagnosticContext("load"), named.diagnosticContext("load"))
        val host = object : ParagraphReviewLegacyHost {
            override fun isParagraphReviewContextActive(locator: ParagraphReviewLocator) = true
            override fun openLegacyParagraphReview(locator: ParagraphReviewLocator) = true
        }
        val destination = ParagraphReviewDestination(named, host)
        val entry = ChapterReviewEntry(
            "8",
            """dp:9,{"nativeReview":"qidian-paragraph-v1","paragraphId":"8","click":"showBrowser(8)"}""",
            "showBrowser(8)",
            9L,
            "",
        )
        val moved = destination.moveTo(named, entry)
        assertEquals("书\n名", moved?.bookName)
        assertEquals("章·节", moved?.chapterName)
        assertEquals("8", moved?.paragraphId)
        assertNull(destination.moveTo(named, entry))
    }
}
