package io.legado.app.model

import io.legado.app.model.NativeReviewCard.AuthorSay
import io.legado.app.model.NativeReviewCard.Card
import io.legado.app.model.NativeReviewCard.ChapterReview
import io.legado.app.model.NativeReviewCard.ChapterSay
import io.legado.app.model.NativeReviewCard.Group
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class NativeReviewPaginationTest {
    private val chapter = ChapterSay(120, listOf(30, 40, 50).map {
        ChapterReview("读者$it", "评论$it", "今天", it.toLong(), "头像$it")
    })

    private fun pages(remaining: Int, height: Int = 140, card: Card = chapter) =
        paginateReviewCard(card, remaining, height) { part, limit ->
            val size = 20 + when (part) {
                is ChapterSay -> part.reviews.sumOf { it.agreeAmount.toInt() }
                is AuthorSay -> part.text.count { it.isLetter() } * 20 + part.groups.size * 35 +
                    (if (part.footer.isNotBlank()) 10 else 0)
                is NativeReviewCard.Review -> 100
            }
            if (size <= limit) part to size else null
        }

    @Test fun exactFitKeepsOriginalAndShortTailNeverLeavesHeaderAlone() {
        for (remaining in listOf(0, 49, 140)) assertSame(chapter, pages(remaining)!!.single())
        val empty = chapter.copy(reviews = emptyList())
        assertSame(empty, pages(10, card = empty)!!.single())
        val review = NativeReviewCard.Review("authorReview", "摘要", "1")
        assertSame(review, pages(50, card = review)!!.single())
    }

    @Test fun largestCompletePrefixKeepsTotalAndOriginalOrder() {
        for ((remaining, count) in listOf(50 to 1, 89 to 1, 90 to 2, 139 to 2)) {
            val parts = pages(remaining)!!.map { it as ChapterSay }
            assertEquals(listOf(count, 3 - count), parts.map { it.reviews.size })
            assertEquals(listOf(120L, 120L), parts.map { it.totalCount })
            assertEquals(chapter.reviews, parts.flatMap { it.reviews })
        }
    }

    @Test fun supportsSeveralPagesOrRejectsAllWhenOneReviewCannotFit() {
        assertEquals(listOf(1, 1, 1), pages(49, 70)!!.map { (it as ChapterSay).reviews.size })
        assertNull(pages(50, 69))
    }

    @Test fun rejectsIncompleteContinuationWithoutPublishingThePrefix() {
        val result = paginateReviewCard(chapter, 50, 140) { part, _ ->
            when (part) {
                chapter -> part to 140
                chapter.copy(reviews = chapter.reviews.take(1)) -> part to 50
                else -> null
            }
        }
        assertSame(chapter, result!!.single())
    }

    @Test fun longAuthorTextRetainsIndentationAndFallsBackBeyondPageBudget() {
        val author = AuthorSay("作者", "", "  甲\r\n　乙\n\n 丙", emptyList(), 0, "")
        val parts = pages(40, 60, author)!!.map { (it as AuthorSay).text }
        assertEquals(listOf("  甲", "　乙\n\n 丙"), parts)
        assertNull(pages(40, 40, author.copy(text = "段\n".repeat(1000))))
        assertNull(pages(40, 40, author.copy(text = "超长单段")))
    }

    @Test fun authorKeepsGroupsTogetherAndOnlyLastPartHasFooterAndReplies() {
        val group = Group("群名", "说明", "123", "链接")
        val author = AuthorSay("作者", "头像", "甲\n\n乙\r\n丙", listOf(group), 9, "页尾")
        val parts = pages(60, 80, author)!!.map { it as AuthorSay }
        assertEquals(listOf("甲\n\n乙", "丙", ""), parts.map { it.text })
        assertEquals(listOf(group), parts.flatMap { it.groups })
        assertEquals(listOf(0L, 0L, 9L), parts.map { it.replyCount })
        assertEquals(listOf("", "", "页尾"), parts.map { it.footer })
        assertSame(author, pages(39, 140, author)!!.single())
    }
}
