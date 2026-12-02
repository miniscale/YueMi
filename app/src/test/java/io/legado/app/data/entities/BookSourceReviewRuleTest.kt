package io.legado.app.data.entities

import io.legado.app.data.entities.rule.ReviewRule
import io.legado.app.utils.GSON
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNull
import org.junit.Test

class BookSourceReviewRuleTest {

    private val converters = BookSource.Converters()

    @Test
    fun `obsolete generic fields are ignored while legacy fields and cardRules survive`() {
        val rule = converters.stringToReviewRule(
            """{"enabled":true,"reviewSummaryUrl":"obsolete-summary","detailListRule":"obsolete-detail","replyContentRule":"obsolete-reply","reviewUrl":"legacy-url","cardRules":{"chapterUrl":"cards-url"}}"""
        )!!
        val exported = GSON.toJsonTree(rule).asJsonObject

        assertEquals("legacy-url", rule.reviewUrl)
        assertEquals("cards-url", rule.cardRules?.chapterUrl)
        listOf("enabled", "reviewSummaryUrl", "detailListRule", "replyContentRule").forEach {
            assertFalse("Obsolete generic rule must not be exported: $it", exported.has(it))
        }
    }

    @Test
    fun `review rule converter round trips every review field`() {
        val rule = ReviewRule(
            reviewUrl = "legacy-url",
            avatarRule = "legacy-avatar",
            contentRule = "legacy-content",
            postTimeRule = "legacy-time",
            reviewQuoteUrl = "legacy-quote",
            voteUpUrl = "legacy-up",
            voteDownUrl = "legacy-down",
            postReviewUrl = "legacy-post",
            postQuoteUrl = "legacy-reply",
            deleteUrl = "legacy-delete",
            cardRules = io.legado.app.data.entities.rule.ReviewCardRule(chapterUrl = "cards-url")
        )

        val serialized = converters.reviewRuleToString(rule)
        val restored = converters.stringToReviewRule(serialized)

        assertEquals(rule, restored)
    }

    @Test
    fun `review rule converter reads legacy fields`() {
        val restored = converters.stringToReviewRule(
            """{"reviewUrl":"legacy-url","avatarRule":"legacy-avatar","contentRule":"legacy-content","postTimeRule":"legacy-time","reviewQuoteUrl":"legacy-quote","voteUpUrl":"legacy-up","voteDownUrl":"legacy-down","postReviewUrl":"legacy-post","postQuoteUrl":"legacy-reply","deleteUrl":"legacy-delete"}"""
        )

        assertNotNull(restored)
        assertEquals("legacy-url", restored!!.reviewUrl)
        assertEquals("legacy-avatar", restored.avatarRule)
        assertEquals("legacy-content", restored.contentRule)
        assertEquals("legacy-time", restored.postTimeRule)
        assertEquals("legacy-quote", restored.reviewQuoteUrl)
        assertEquals("legacy-up", restored.voteUpUrl)
        assertEquals("legacy-down", restored.voteDownUrl)
        assertEquals("legacy-post", restored.postReviewUrl)
        assertEquals("legacy-reply", restored.postQuoteUrl)
        assertEquals("legacy-delete", restored.deleteUrl)
    }

    @Test
    fun `book source json import and export preserves review rules`() {
        val source = BookSource(
            bookSourceUrl = "https://source.test",
            bookSourceName = "source",
            ruleReview = ReviewRule(
                reviewUrl = "legacy-url",
                cardRules = io.legado.app.data.entities.rule.ReviewCardRule(chapterUrl = "cards-url")
            )
        )

        val exported = GSON.toJson(source)
        val imported = GSON.fromJson(exported, BookSource::class.java)

        assertEquals(source.ruleReview, imported.ruleReview)
        assertEquals(source.ruleReview, converters.stringToReviewRule(converters.reviewRuleToString(source.ruleReview)))
    }

    @Test
    fun `book source equality detects review rule changes`() {
        val baseline = BookSource(bookSourceUrl = "https://source.test")
        val changed = baseline.copy(ruleReview = ReviewRule(reviewUrl = "legacy-url"))

        assertFalse(baseline.equal(changed))
        assertTrue(changed.equal(changed.copy()))
    }

    @Test
    fun `nullable converter stores null as json null`() {
        assertEquals("null", converters.reviewRuleToString(null))
        assertNull(converters.stringToReviewRule("null"))
    }
}
