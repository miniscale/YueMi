package io.legado.app.data.repository

import io.legado.app.domain.model.ReviewCardPlacement
import io.legado.app.domain.model.ReviewCardRequest
import io.legado.app.domain.model.ReviewCardRules
import io.legado.app.domain.model.ReviewCardTypeRule
import io.legado.app.model.ReaderReviewCards
import kotlinx.coroutines.test.runTest
import org.apache.commons.text.StringEscapeUtils
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.URL

class ReviewCardChapterNormalizerTest {
    @Test
    fun adjacentHtmlParagraphsKeepSecondOrdinaryAnchorWithoutResegmentation() = runTest {
        val content = normalize("<p>甲</p><p>乙</p>")
        val snapshot = ReaderReviewCards.snapshotFromContent(content)
        assertEquals(listOf("甲", "乙"), snapshot.paragraphs.filter(String::isNotBlank))
        assertEquals(2, snapshot.paragraphCount)
        val expected = ReviewCardPlacement("godReview", "card", 2)
        val repository = RuleReviewCardRepository(parse = { _, _, _, _ -> listOf(expected) })
        val result = repository.load(ReviewCardRequest("test", "raw", "https://example.org/ch/1",
            snapshot.paragraphCount, ReviewCardRules(types = mapOf("godReview" to
                ReviewCardTypeRule("rule", "list", "payload", "index"))), visibleKinds = setOf("godReview")))
        assertEquals(listOf(expected), result.cards)
        assertEquals("success", result.diagnostics.single().status)
    }

    @Test
    fun lazyDataSrcCardIsPreservedAsImageAndDoesNotConsumeParagraphIndex() {
        val carrier = "data:image/svg+xml;base64,PHN2Zy8+"
        val content = normalize("<p>甲</p><img data-src='$carrier'><p>乙</p>")
        assertTrue(content.contains("<img src=\"$carrier\">"))
        assertFalse(content.contains("data-src="))
        assertEquals(2, ReaderReviewCards.snapshotFromContent(content).paragraphCount)
    }

    @Test
    fun extractBeforeUnescapeKeepsEscapedMarkupLiteral() {
        val content = normalize("<p>&lt;p&gt;字面标签&lt;/p&gt; &amp; 文本</p>")
        assertEquals(listOf("<p>字面标签</p> & 文本"),
            content.lineSequence().map(String::trim).filter(String::isNotEmpty).toList())
    }

    @Test
    fun specialHtmlUsesTheSameProtectionAsReader() {
        val special = "<usehtml><p>原样 &amp; 保留</p></usehtml>"
        val content = ReviewCardChapterNormalizer.normalize(
            redirectUrl = URL("https://example.org/ch/1"), isText = true,
            keepBlankLine = false, adaptSpecialStyle = true,
            extract = { unescape -> assertFalse(unescape); "<p>甲</p>$special<p>乙</p>" })
        assertTrue(content.contains(special))
        assertEquals(2, ReaderReviewCards.snapshotFromContent(content).paragraphCount)
    }

    private fun normalize(raw: String): String = ReviewCardChapterNormalizer.normalize(
        redirectUrl = URL("https://example.org/ch/1"), isText = true,
        keepBlankLine = false, adaptSpecialStyle = false,
        extract = { unescape -> if (unescape) StringEscapeUtils.unescapeHtml4(raw) else raw })
}
