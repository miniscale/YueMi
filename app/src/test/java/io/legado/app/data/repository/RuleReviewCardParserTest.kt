package io.legado.app.data.repository

import io.legado.app.domain.model.ReviewCardTypeRule
import io.legado.app.model.NativeReviewCard
import org.junit.Assert.*
import org.junit.Test

class RuleReviewCardParserTest {
    private val rule = ReviewCardTypeRule("rule", "rows", "payload", "index", "site")
    private fun parser(index: String = "2", payload: String = """{"v":1,"kind":"godReview","text":"complete text","paragraphId":"site-999"}""") =
        RuleReviewCardParser({ listOf("row") }) { _, key -> when (key) {
            "payload" -> payload
            "index" -> index
            "site" -> "site-999"
            else -> error("Unknown field")
        } }

    @Test fun siteIdentityNeverBecomesPosition() {
        val card = parser().parse("godReview", rule).single()
        assertEquals(2, card.paragraphIndex)
        assertEquals("site-999", card.siteParagraphId)
        assertEquals("complete text", (NativeReviewCard.parse(card.source) as NativeReviewCard.Review).text)
    }

    @Test fun fractionalPositionRejectedRatherThanRounded() {
        assertThrows(IllegalArgumentException::class.java) { parser("1.5").parse("godReview", rule) }
    }

    @Test fun rhinoWholeNumberAccepted() {
        assertEquals(2, parser("2.0").parse("godReview", rule).single().paragraphIndex)
    }

    @Test fun unsupportedVersionAndMismatchedKindAreRejected() {
        assertThrows(IllegalArgumentException::class.java) {
            parser(payload = """{"v":2,"kind":"godReview","text":"x","paragraphId":"1"}""").parse("godReview", rule)
        }
        assertThrows(IllegalArgumentException::class.java) { parser().parse("authorReview", rule) }
    }

    @Test fun chapterCardsHaveNoParagraphAnchor() {
        val card = parser(payload = """{"v":1,"kind":"chapterSay","totalCount":0,"reviews":[]}""")
            .parse("chapterSay", rule.copy(paragraphIndexRule = "")).single()
        assertNull(card.paragraphIndex)
    }

    @Test fun excessiveListIsRejectedWhole() {
        val parser = RuleReviewCardParser({ List(101) { "row" } }) { _, _ -> error("must reject first") }
        assertThrows(IllegalArgumentException::class.java) { parser.parse("godReview", rule) }
    }
}
