package io.legado.app.ui.book.read.paragraphReview

import com.google.gson.JsonArray
import com.google.gson.JsonNull
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.JsonPrimitive
import io.legado.app.domain.model.ParagraphReviewBadge
import io.legado.app.domain.model.ParagraphReviewContext
import io.legado.app.domain.model.ParagraphReviewItem
import io.legado.app.domain.model.ParagraphReviewLocator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ReviewFavoriteTest {
    private val locator = ParagraphReviewLocator(
        bookUrl = "book://source/book?from=reader",
        sourceUrl = "source://source-key",
        chapterUrl = "chapter://chapter-7",
        chapterIndex = 7,
        paragraphId = "paragraph-42",
        context = ParagraphReviewContext("book-id", "chapter-id", "paragraph-42"),
        legacySrc = "legacy-src",
        legacyClick = "legacy-click",
    )
    private val item = ParagraphReviewItem(
        id = "comment-9",
        userId = "user-1",
        userName = "读者甲",
        avatar = "https://img.example/avatar.png",
        content = "正文\n\"第二行\"",
        imageUrl = "https://img.example/comment.png",
        audioUrl = "https://audio.example/comment.mp3",
        audioSeconds = 12,
        likes = 34L,
        replyCount = 2,
        createdAt = "2026-12-15T12:00:00Z",
        location = "第三章",
        badges = listOf("热心读者"),
        replies = listOf(ParagraphReviewItem(id = "reply-1", userName = "回复者", content = "嵌套回复不应落盘")),
        avatarFrame = "https://img.example/frame.png",
        badgeDetails = listOf(ParagraphReviewBadge("勋章", "https://img.example/badge.png", "徽章说明", true)),
        floor = 3L,
        isGod = true,
        authorLiked = true,
        authorName = "本书作者",
        replyToName = "被回复者",
        replyToId = "user-0",
    )

    private fun favorite(now: Long = 1_700_000_000_000L) =
        makeReviewFavorite(locator, "书\n名", "第七章·重逢", " 原文引用\n第二行 ", item, now)

    @Test
    fun `key identifies locator and item but ignores transient navigation fields`() {
        val base = reviewFavoriteKey(locator, item.id)
        assertTrue(base.matches(Regex("rf1:[0-9a-f]{64}")))
        assertEquals(base, reviewFavoriteKey(locator, item.id, rootId = null))
        val withoutNavigation = locator.copy(context = null, legacySrc = "另一个来源", legacyClick = "")
        assertEquals(base, reviewFavoriteKey(withoutNavigation, item.id))
        val firstReply = reviewFavoriteKey(locator, item.id, rootId = "root-1")
        val secondReply = reviewFavoriteKey(locator, item.id, rootId = "root-2")
        assertNotEquals(base, firstReply)
        assertNotEquals(firstReply, secondReply)
        val variants = listOf(
            locator.copy(bookUrl = "book://other"),
            locator.copy(sourceUrl = "source://other"),
            locator.copy(chapterUrl = "chapter://other"),
            locator.copy(chapterIndex = 8),
            locator.copy(paragraphId = "paragraph-other"),
        ).map { reviewFavoriteKey(it, item.id) } + reviewFavoriteKey(locator, "comment-other")
        assertEquals(variants.size + 1, (variants + base).toSet().size)
        val left = locator.copy(sourceUrl = "a|b", bookUrl = "c")
        val right = locator.copy(sourceUrl = "a", bookUrl = "b|c")
        assertNotEquals(reviewFavoriteKey(left, item.id), reviewFavoriteKey(right, item.id))
    }

    @Test
    fun `root key keeps the legacy v1 fingerprint`() {
        val legacyLocator = ParagraphReviewLocator(
            bookUrl = "book://one",
            sourceUrl = "source://one",
            chapterUrl = "chapter://one",
            chapterIndex = 3,
            paragraphId = "paragraph-a",
        )
        assertEquals(
            "rf1:f472501f7fa20646cab6267be1b97bcd894911f12b0a2cabab6082e8d16625ee",
            reviewFavoriteKey(legacyLocator, "root"),
        )
    }

    @Test
    fun `favorite identity matches the lazy list row identity`() {
        val root = ParagraphReviewListEntry.Root(item, false, false, ParagraphReviewCardSegment.SINGLE)
        val reply = ParagraphReviewListEntry.Reply(
            rootId = "root-1",
            rootIsGod = false,
            item = item,
            expanded = true,
            hasToggle = false,
            segment = ParagraphReviewCardSegment.LAST,
        )
        assertEquals(root.key, reviewFavoriteIdentity(item.id, null))
        assertEquals(reply.key, reviewFavoriteIdentity(item.id, "root-1"))
        assertNotEquals(
            reviewFavoriteIdentity(item.id, null),
            reviewFavoriteIdentity(item.id, "root-1"),
        )
    }

    @Test
    fun `snapshot keeps all display fields and omits nested replies without mutating input`() {
        val snapshot = favorite()
        assertEquals(reviewFavoriteKey(locator, item.id), snapshot.key)
        assertEquals(locator.sourceUrl, snapshot.sourceUrl)
        assertEquals(locator.bookUrl, snapshot.bookUrl)
        assertEquals("书\n名", snapshot.bookName)
        assertEquals(locator.chapterUrl, snapshot.chapterUrl)
        assertEquals(locator.chapterIndex, snapshot.chapterIndex)
        assertEquals("第七章·重逢", snapshot.chapterName)
        assertEquals(locator.paragraphId, snapshot.paragraphId)
        assertEquals(" 原文引用\n第二行 ", snapshot.quote)
        assertEquals(1_700_000_000_000L, snapshot.savedAt)
        assertNull(snapshot.rootId)
        assertEquals(item.copy(replies = emptyList()), snapshot.item)
        assertTrue(snapshot.item.replies.isEmpty())
        assertEquals(2, snapshot.item.replyCount)
        assertEquals(listOf("reply-1"), item.replies.map { it.id })
    }

    @Test
    fun `snapshot detaches mutable badge lists from the caller`() {
        val badges = mutableListOf("旧徽章")
        val details = mutableListOf(ParagraphReviewBadge("旧勋章"))
        val mutableItem = item.copy(replies = emptyList(), badges = badges, badgeDetails = details)
        val snapshot = makeReviewFavorite(locator, "书名", "章节", "引用", mutableItem, 10L)
        badges += "后加的徽章"
        details.clear()
        assertEquals(listOf("旧徽章"), snapshot.item.badges)
        assertEquals(listOf(ParagraphReviewBadge("旧勋章")), snapshot.item.badgeDetails)
    }

    @Test
    fun `codec round trips unicode snapshot and never persists nested reply bodies`() {
        val snapshot = favorite()
        val withNested = snapshot.copy(item = item)
        val encoded = ReviewFavoriteCodec.encode(listOf(withNested))
        assertEquals(listOf(snapshot), ReviewFavoriteCodec.decode(encoded))
        assertFalse(encoded.contains("嵌套回复不应落盘"))
        val root = JsonParser.parseString(encoded).asJsonObject
        assertEquals(1, root.get("version").asInt)
        val saved = root.getAsJsonArray("favorites").single().asJsonObject
        assertEquals(0, saved.getAsJsonObject("item").getAsJsonArray("replies").size())
    }

    @Test
    fun `codec persists reply root and accepts legacy entries without rootId`() {
        val replyItem = item.copy(id = "reply-9", content = "回复正文")
        val replyFavorite = makeReviewFavorite(
            locator = locator,
            bookName = "书名",
            chapterName = "章节",
            quote = "引用",
            item = replyItem,
            now = 100L,
            rootId = "root-7",
        )
        assertEquals("root-7", replyFavorite.rootId)
        assertEquals(reviewFavoriteKey(locator, "reply-9", "root-7"), replyFavorite.key)
        val replyRoot = JsonParser.parseString(ReviewFavoriteCodec.encode(listOf(replyFavorite))).asJsonObject
        val replyJson = replyRoot.getAsJsonArray("favorites").single().asJsonObject
        assertEquals("root-7", replyJson.get("rootId").asString)
        assertEquals(listOf(replyFavorite), ReviewFavoriteCodec.decode(replyRoot.toString()))

        val rootFavorite = favorite()
        val legacyRoot = JsonParser.parseString(ReviewFavoriteCodec.encode(listOf(rootFavorite))).asJsonObject
        val legacyEntry = legacyRoot.getAsJsonArray("favorites").single().asJsonObject
        legacyEntry.remove("rootId")
        val decoded = ReviewFavoriteCodec.decode(legacyRoot.toString())
        assertEquals(listOf(rootFavorite), decoded)
        assertNull(decoded.single().rootId)
    }

    @Test
    fun `codec tolerates corrupt data skips bad entries and deduplicates by key`() {
        assertEquals(emptyList<ReviewFavorite>(), ReviewFavoriteCodec.decode(null))
        assertEquals(emptyList<ReviewFavorite>(), ReviewFavoriteCodec.decode(""))
        assertEquals(emptyList<ReviewFavorite>(), ReviewFavoriteCodec.decode("{broken"))
        assertEquals(emptyList<ReviewFavorite>(), ReviewFavoriteCodec.decode("[]"))
        assertEquals(emptyList<ReviewFavorite>(), ReviewFavoriteCodec.decode("{\"version\":2,\"favorites\":[]}"))
        assertEquals(emptyList<ReviewFavorite>(), ReviewFavoriteCodec.decode("{\"version\":1,\"favorites\":{}}"))

        val snapshot = favorite()
        val root = JsonParser.parseString(ReviewFavoriteCodec.encode(listOf(snapshot))).asJsonObject
        val entries = root.getAsJsonArray("favorites")
        entries.add(JsonPrimitive("broken"))
        entries.add(JsonNull.INSTANCE)
        entries.add(JsonParser.parseString(entries.first().toString()).asJsonObject.apply {
            addProperty("savedAt", -1L)
        })
        entries.add(JsonParser.parseString(entries.first().toString()).asJsonObject.apply {
            addProperty("bookUrl", 42)
        })
        entries.add(JsonParser.parseString(entries.first().toString()).asJsonObject.apply {
            addProperty("savedAt", 2L)
            getAsJsonObject("item").addProperty("userName", "更新后的读者")
            getAsJsonObject("item").add("replies", JsonArray().apply {
                add(JsonObject().apply { addProperty("content", "被篡改的回复") })
            })
        })
        val decoded = ReviewFavoriteCodec.decode(root.toString())
        assertEquals(1, decoded.size)
        assertEquals("更新后的读者", decoded.single().item.userName)
        assertEquals(2L, decoded.single().savedAt)
        assertTrue(decoded.single().item.replies.isEmpty())
    }

    @Test
    fun `codec rejects oversized updates but accepts the exact field boundary`() {
        val snapshot = favorite()
        val exact = snapshot.copy(
            item = snapshot.item.copy(content = "字".repeat(ReviewFavoriteLimits.MAX_CONTENT_CHARS)),
        )
        assertEquals(exact, ReviewFavoriteCodec.decode(ReviewFavoriteCodec.encode(listOf(exact))).single())

        val tooLong = snapshot.copy(
            item = snapshot.item.copy(content = "字".repeat(ReviewFavoriteLimits.MAX_CONTENT_CHARS + 1)),
        )
        assertThrows(ReviewFavoriteLimitException::class.java) {
            ReviewFavoriteCodec.encode(listOf(tooLong))
        }
        val tooMany = (0..ReviewFavoriteLimits.MAX_FAVORITES).map { snapshot.copy(key = "key-$it") }
        assertThrows(ReviewFavoriteLimitException::class.java) {
            ReviewFavoriteCodec.encode(tooMany)
        }
        val oversized = "x".repeat(ReviewFavoriteLimits.MAX_SERIALIZED_BYTES + 1)
        assertEquals(emptyList<ReviewFavorite>(), ReviewFavoriteCodec.decode(oversized))
        assertThrows(IllegalArgumentException::class.java) {
            ReviewFavoriteCodec.encode(listOf(snapshot.copy(sourceUrl = "")))
        }
        assertThrows(IllegalArgumentException::class.java) {
            ReviewFavoriteCodec.encode(listOf(snapshot.copy(item = snapshot.item.copy(id = " "))))
        }
    }

    @Test
    fun `codec aligns with protocol text media tag and badge maxima`() {
        assertEquals(32_000, ReviewFavoriteLimits.MAX_TEXT_CHARS)
        assertEquals(8_192, ReviewFavoriteLimits.MAX_URL_CHARS)
        assertEquals(20, ReviewFavoriteLimits.MAX_TAG_COUNT)
        assertEquals(100, ReviewFavoriteLimits.MAX_TAG_CHARS)
        assertEquals(32, ReviewFavoriteLimits.MAX_BADGE_COUNT)
        assertEquals(ReviewFavoriteLimits.MAX_TEXT_CHARS, ReviewFavoriteLimits.MAX_QUOTE_CHARS)
        assertEquals(ReviewFavoriteLimits.MAX_TEXT_CHARS, ReviewFavoriteLimits.MAX_CONTENT_CHARS)
        assertTrue(ReviewFavoriteLimits.MAX_FAVORITES > 500)
        assertTrue(ReviewFavoriteLimits.MAX_SERIALIZED_BYTES > 4 * 1024 * 1024)

        val maxText = "字".repeat(ReviewFavoriteLimits.MAX_TEXT_CHARS)
        val prefix = "https://example.org/"
        val maxUrl = prefix + "a".repeat(ReviewFavoriteLimits.MAX_URL_CHARS - prefix.length)
        val maxTag = "标".repeat(ReviewFavoriteLimits.MAX_TAG_CHARS)
        val details = List(ReviewFavoriteLimits.MAX_BADGE_COUNT) { index ->
            ParagraphReviewBadge(
                name = if (index == 0) maxText else "徽章$index",
                imageUrl = maxUrl,
                description = if (index == 1) maxText else "说明$index",
                highlighted = index % 2 == 0,
            )
        }
        val maxItem = item.copy(
            userId = maxText,
            userName = maxText,
            avatar = maxUrl,
            content = maxText,
            imageUrl = maxUrl,
            audioUrl = maxUrl,
            createdAt = maxText,
            location = maxText,
            badges = List(ReviewFavoriteLimits.MAX_TAG_COUNT) { maxTag },
            replies = emptyList(),
            avatarFrame = maxUrl,
            badgeDetails = details,
            authorName = maxText,
            replyToName = maxText,
            replyToId = maxText,
        )
        val maximum = makeReviewFavorite(
            locator = locator,
            bookName = maxText,
            chapterName = maxText,
            quote = maxText,
            item = maxItem,
            now = 200L,
            rootId = "root-max",
        )
        val encoded = ReviewFavoriteCodec.encode(listOf(maximum))
        assertEquals(listOf(maximum), ReviewFavoriteCodec.decode(encoded))

        val tooLongUrl = maxUrl + "a"
        assertThrows(ReviewFavoriteLimitException::class.java) {
            ReviewFavoriteCodec.encode(listOf(maximum.copy(item = maximum.item.copy(imageUrl = tooLongUrl))))
        }
        assertThrows(ReviewFavoriteLimitException::class.java) {
            ReviewFavoriteCodec.encode(listOf(maximum.copy(item = maximum.item.copy(
                badges = List(ReviewFavoriteLimits.MAX_TAG_COUNT + 1) { maxTag },
            ))))
        }
        assertThrows(ReviewFavoriteLimitException::class.java) {
            ReviewFavoriteCodec.encode(listOf(maximum.copy(item = maximum.item.copy(
                badges = listOf(maxTag + "标"),
            ))))
        }
        assertThrows(ReviewFavoriteLimitException::class.java) {
            ReviewFavoriteCodec.encode(listOf(maximum.copy(item = maximum.item.copy(
                badgeDetails = details + ParagraphReviewBadge("额外徽章"),
            ))))
        }
        assertThrows(ReviewFavoriteLimitException::class.java) {
            ReviewFavoriteCodec.encode(listOf(maximum.copy(item = maximum.item.copy(
                badgeDetails = listOf(ParagraphReviewBadge("徽章", description = maxText + "字")),
            ))))
        }
    }
}
