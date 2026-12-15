package io.legado.app.ui.book.read.paragraphReview

import io.legado.app.MainDispatcherRule
import io.legado.app.domain.gateway.ParagraphReviewGateway
import io.legado.app.domain.model.ParagraphReviewItem
import io.legado.app.domain.model.ParagraphReviewLocator
import io.legado.app.domain.model.ParagraphReviewPage
import io.legado.app.domain.model.ReviewFilter
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ParagraphReviewFavoriteViewModelTest {
    @get:Rule val main = MainDispatcherRule(StandardTestDispatcher())
    @get:Rule val temp = TemporaryFolder()

    private val file by lazy { File(temp.root, "private/paragraph_review_favorites.json") }

    private fun vm(gateway: ParagraphReviewGateway, now: Long = 1_000L) = ParagraphReviewViewModel(
        gateway = gateway,
        logError = { _, _ -> },
        favoriteIo = main.dispatcher,
        favoriteNow = { now },
    )

    private fun locator(
        paragraphId: String = "paragraph-a",
        bookName: String = "书名",
        chapterName: String = "章节名",
    ) = ParagraphReviewLocator(
        bookUrl = "book://one",
        sourceUrl = "source://one",
        chapterUrl = "chapter://one",
        chapterIndex = 3,
        paragraphId = paragraphId,
        bookName = bookName,
        chapterName = chapterName,
    )

    private fun review(id: String, content: String = "content $id") = ParagraphReviewItem(
        id = id,
        userId = "user",
        userName = "reader",
        content = content,
        likes = 2L,
        createdAt = "today",
    )

    private fun gateway(vararg items: ParagraphReviewItem) = FakeGateway().apply {
        pages = { _, _ -> page(items.toList(), more = false) }
    }

    @Test
    fun `toggle favorite binds the current locator key and reloads from a new owner instance`() =
        runTest(main.dispatcher) {
            val item = review("root")
            val first = vm(gateway(item))
            first.prepareFavorites(locator()) { ReviewFavoriteStore(file) }
            assertTrue(first.favoriteState.value.busy)
            runCurrent()
            assertFalse(first.favoriteState.value.busy)
            assertTrue(first.favoriteState.value.favorites.isEmpty())

            first.onAction(ParagraphReviewAction.ToggleFavorite(item))
            assertTrue(first.favoriteState.value.busy)
            assertTrue(first.favoriteState.value.favorites.isEmpty())
            runCurrent()

            val saved = first.favoriteState.value
            val favorite = saved.favorites.single()
            assertEquals(reviewFavoriteKey(locator(), item.id), favorite.key)
            assertEquals("书名", favorite.bookName)
            assertEquals("章节名", favorite.chapterName)
            assertEquals("被收藏的原文", favorite.quote)
            assertEquals(item.copy(replies = emptyList()), favorite.item)
            assertEquals(1_000L, favorite.savedAt)
            assertEquals(mapOf(reviewFavoriteIdentity(item.id, null) to favorite.key), saved.favoriteKeys)
            assertEquals(setOf(reviewFavoriteIdentity(item.id, null)), saved.favoriteIdentities)
            assertFalse(saved.busy)
            assertNull(saved.error)

            val second = vm(gateway(item))
            second.prepareFavorites(locator()) { ReviewFavoriteStore(file) }
            runCurrent()
            assertEquals(saved.favorites, second.favoriteState.value.favorites)
            assertEquals(
                mapOf(reviewFavoriteIdentity(item.id, null) to favorite.key),
                second.favoriteState.value.favoriteKeys,
            )

            second.onAction(ParagraphReviewAction.ToggleFavorite(item))
            runCurrent()
            assertTrue(second.favoriteState.value.favorites.isEmpty())
            assertTrue(second.favoriteState.value.favoriteKeys.isEmpty())
            assertEquals(emptyList<ReviewFavorite>(), ReviewFavoriteStore(file).load())
        }

    @Test
    fun `favorite ids bind to the favorite key and switching paragraph clears only visible selection`() =
        runTest(main.dispatcher) {
            val shared = review("shared")
            val firstLocator = locator("paragraph-a")
            val secondLocator = locator("paragraph-b", "另一本书", "另一章")
            val model = vm(gateway(shared))
            model.prepareFavorites(firstLocator) { ReviewFavoriteStore(file) }
            runCurrent()
            model.onAction(ParagraphReviewAction.ToggleFavorite(shared))
            runCurrent()
            val firstKey = reviewFavoriteKey(firstLocator, shared.id)
            assertEquals(
                mapOf(reviewFavoriteIdentity(shared.id, null) to firstKey),
                model.favoriteState.value.favoriteKeys,
            )

            model.prepareFavorites(secondLocator) { ReviewFavoriteStore(file) }
            assertEquals(emptyMap<String, String>(), model.favoriteState.value.favoriteKeys)
            assertEquals(listOf(firstKey), model.favoriteState.value.favorites.map { it.key })

            val secondItem = shared.copy(content = "另一段的同 ID 评论")
            model.onAction(ParagraphReviewAction.ToggleFavorite(secondItem))
            runCurrent()
            val secondKey = reviewFavoriteKey(secondLocator, secondItem.id)
            assertEquals(
                setOf(firstKey, secondKey),
                model.favoriteState.value.favorites.map { it.key }.toSet(),
            )
            assertEquals(
                mapOf(reviewFavoriteIdentity(shared.id, null) to secondKey),
                model.favoriteState.value.favoriteKeys,
            )

            model.onAction(ParagraphReviewAction.ShowFavorites)
            assertTrue(model.favoriteState.value.showList)
            model.switchParagraph(gateway(shared))
            val switched = model.favoriteState.value
            assertTrue(switched.favoriteKeys.isEmpty())
            assertFalse(switched.showList)
            assertEquals(2, switched.favorites.size)

            model.prepareFavorites(firstLocator) { ReviewFavoriteStore(file) }
            assertEquals(
                mapOf(reviewFavoriteIdentity(shared.id, null) to firstKey),
                model.favoriteState.value.favoriteKeys,
            )
        }

    @Test
    fun `same reply id under different roots collects and removes independently`() = runTest(main.dispatcher) {
        val reply = review("same-reply", "回复正文")
        val model = vm(gateway(reply))
        model.prepareFavorites(locator()) { ReviewFavoriteStore(file) }
        runCurrent()
        val locator = locator()

        model.onAction(ParagraphReviewAction.ToggleFavorite(reply.copy(content = "主评一"), rootId = "root-1"))
        runCurrent()
        val firstKey = reviewFavoriteKey(locator, reply.id, "root-1")
        val first = model.favoriteState.value
        assertEquals("root-1", first.favorites.single().rootId)
        assertEquals(firstKey, first.favorites.single().key)
        assertEquals(mapOf("reply:root-1:same-reply" to firstKey), first.favoriteKeys)

        model.onAction(ParagraphReviewAction.ToggleFavorite(reply.copy(content = "同 id 根评论")))
        runCurrent()
        val rootKey = reviewFavoriteKey(locator, reply.id)
        val withRoot = model.favoriteState.value
        assertEquals(2, withRoot.favorites.size)
        assertEquals(
            mapOf(
                "reply:root-1:same-reply" to firstKey,
                "root:same-reply" to rootKey,
            ),
            withRoot.favoriteKeys,
        )

        model.onAction(ParagraphReviewAction.ToggleFavorite(reply.copy(content = "主评二"), rootId = "root-2"))
        runCurrent()
        val secondKey = reviewFavoriteKey(locator, reply.id, "root-2")
        val all = model.favoriteState.value
        assertEquals(3, all.favorites.size)
        assertEquals(
            mapOf(
                "reply:root-1:same-reply" to firstKey,
                "root:same-reply" to rootKey,
                "reply:root-2:same-reply" to secondKey,
            ),
            all.favoriteKeys,
        )

        model.onAction(ParagraphReviewAction.ToggleFavorite(reply, rootId = "root-1"))
        runCurrent()
        val withoutFirst = model.favoriteState.value
        assertEquals(setOf(rootKey, secondKey), withoutFirst.favorites.map { it.key }.toSet())
        assertEquals(
            mapOf(
                "root:same-reply" to rootKey,
                "reply:root-2:same-reply" to secondKey,
            ),
            withoutFirst.favoriteKeys,
        )
        assertEquals(withoutFirst.favorites, ReviewFavoriteStore(file).load())

        val reloaded = vm(gateway(reply))
        reloaded.prepareFavorites(locator) { ReviewFavoriteStore(file) }
        runCurrent()
        assertEquals(withoutFirst.favorites, reloaded.favoriteState.value.favorites)
        assertEquals(withoutFirst.favoriteKeys, reloaded.favoriteState.value.favoriteKeys)
    }

    @Test
    fun `failed save keeps the previous favorite and exposes busy then capacity error`() = runTest(main.dispatcher) {
        val good = review("good")
        val oversized = review("oversized", "字".repeat(ReviewFavoriteLimits.MAX_CONTENT_CHARS + 1))
        val model = vm(gateway(good, oversized))
        model.prepareFavorites(locator()) { ReviewFavoriteStore(file) }
        runCurrent()
        model.onAction(ParagraphReviewAction.ToggleFavorite(good))
        runCurrent()
        val before = model.favoriteState.value

        model.onAction(ParagraphReviewAction.ToggleFavorite(oversized))
        assertTrue(model.favoriteState.value.busy)
        assertEquals(before.favorites, model.favoriteState.value.favorites)
        assertEquals(before.favoriteKeys, model.favoriteState.value.favoriteKeys)
        runCurrent()

        val failed = model.favoriteState.value
        assertFalse(failed.busy)
        assertEquals(ReviewFavoriteError.SAVE_LIMIT_EXCEEDED, failed.error)
        assertEquals(before.favorites, failed.favorites)
        assertEquals(before.favoriteKeys, failed.favoriteKeys)
        assertEquals(before.favorites, ReviewFavoriteStore(file).load())

        model.onAction(ParagraphReviewAction.DismissFavoriteError)
        assertNull(model.favoriteState.value.error)
        assertEquals(before.favorites, model.favoriteState.value.favorites)
    }

    @Test
    fun `failed dialog removal keeps the favorite and reports removal error`() = runTest(main.dispatcher) {
        val item = review("kept")
        val model = vm(gateway(item))
        model.prepareFavorites(locator()) { ReviewFavoriteStore(file) }
        runCurrent()
        model.onAction(ParagraphReviewAction.ToggleFavorite(item))
        runCurrent()
        val before = model.favoriteState.value
        assertTrue(file.delete())
        assertTrue(file.mkdirs())
        File(file, "blocks-replacement").writeText("occupied")

        model.onAction(ParagraphReviewAction.ShowFavorites)
        model.onAction(ParagraphReviewAction.RemoveFavorite(before.favorites.single()))
        assertTrue(model.favoriteState.value.busy)
        assertEquals(before.favorites, model.favoriteState.value.favorites)
        runCurrent()

        val failed = model.favoriteState.value
        assertFalse(failed.busy)
        assertEquals(ReviewFavoriteError.REMOVE_FAILED, failed.error)
        assertEquals(before.favorites, failed.favorites)
        assertEquals(before.favoriteKeys, failed.favoriteKeys)
        assertTrue(failed.showList)
    }

    @Test
    fun `dialog removal persists and dismissal waits while busy`() = runTest(main.dispatcher) {
        val item = review("removed")
        val model = vm(gateway(item))
        model.prepareFavorites(locator()) { ReviewFavoriteStore(file) }
        runCurrent()
        model.onAction(ParagraphReviewAction.ToggleFavorite(item))
        runCurrent()
        model.onAction(ParagraphReviewAction.ShowFavorites)
        val favorite = model.favoriteState.value.favorites.single()

        model.onAction(ParagraphReviewAction.RemoveFavorite(favorite))
        assertTrue(model.favoriteState.value.busy)
        model.onAction(ParagraphReviewAction.DismissFavorites)
        assertTrue(model.favoriteState.value.showList)
        runCurrent()

        val removed = model.favoriteState.value
        assertFalse(removed.busy)
        assertTrue(removed.showList)
        assertTrue(removed.favorites.isEmpty())
        assertTrue(removed.favoriteKeys.isEmpty())
        assertEquals(emptyList<ReviewFavorite>(), ReviewFavoriteStore(file).load())

        model.onAction(ParagraphReviewAction.DismissFavorites)
        assertFalse(model.favoriteState.value.showList)
    }

    private class FakeGateway : ParagraphReviewGateway {
        override var supportsLegacyFallback: Boolean = true
        var pages: suspend (Int, ReviewFilter) -> ParagraphReviewPage =
            { _, _ -> page(emptyList(), more = false) }
        override suspend fun loadPage(page: Int, filter: ReviewFilter) = pages(page, filter)
        override suspend fun loadReplies(root: ParagraphReviewItem, page: Int) =
            page(emptyList(), more = false)
    }

    private companion object {
        private fun page(items: List<ParagraphReviewItem>, number: Int = 0, more: Boolean = false) =
            ParagraphReviewPage(items, number, more, "key$number", "被收藏的原文", null, null, null)
    }
}
