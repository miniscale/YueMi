package io.legado.app.ui.book.read.paragraphReview

import io.legado.app.domain.model.ParagraphReviewItem
import io.legado.app.domain.model.ParagraphReviewLocator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.nio.file.Files

class ReviewFavoriteStoreTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val locator = ParagraphReviewLocator(
        bookUrl = "book://one",
        sourceUrl = "source://one",
        chapterUrl = "chapter://one",
        chapterIndex = 2,
        paragraphId = "paragraph-3",
    )

    private fun favorite(id: String, now: Long) = makeReviewFavorite(
        locator = locator,
        bookName = "测试书籍",
        chapterName = "第二章",
        quote = "被引用的段落",
        item = ParagraphReviewItem(
            id = id,
            userName = "读者$id",
            content = "评论 $id\n第二行",
            imageUrl = "https://img.example/$id.png",
            audioUrl = "https://audio.example/$id.mp3",
            replies = listOf(ParagraphReviewItem(id = "nested", content = "不落盘的回复")),
        ),
        now = now,
    )

    private fun file() = File(temp.root, "private/paragraph_review_favorites.json")

    @Test
    fun `saved snapshots reload from a new store instance and deletion persists`() {
        val file = file()
        val first = favorite("first", 100L)
        val second = favorite("second", 200L)
        ReviewFavoriteStore(file).save(listOf(second, first))
        assertEquals(listOf(second, first), ReviewFavoriteStore(file).load())

        val remaining = second.copy(item = second.item.copy(content = "修改后的评论"))
        ReviewFavoriteStore(file).save(listOf(remaining))
        assertEquals(listOf(remaining), ReviewFavoriteStore(file).load())
        assertTrue(ReviewFavoriteStore(file).load().single().item.replies.isEmpty())
        assertTrue(file.readText().contains("修改后的评论"))
        assertEquals(false, file.readText().contains("不落盘的回复"))
    }

    @Test
    fun `corrupt file and stale staging are ignored then repaired by the next save`() {
        val file = file()
        file.parentFile!!.mkdirs()
        Files.write(file.toPath(), "{truncated".toByteArray(Charsets.UTF_8))
        val stale = File(file.parentFile, ".review-favorites-stale.tmp").apply { writeText("{stale") }
        val store = ReviewFavoriteStore(file)
        assertTrue(store.load().isEmpty())

        val saved = favorite("repaired", 300L)
        store.save(listOf(saved))
        assertEquals(listOf(saved), ReviewFavoriteStore(file).load())
        assertEquals(
            listOf(stale.name),
            file.parentFile!!.listFiles().orEmpty().filter { it.name.endsWith(".tmp") }.map { it.name },
        )
    }

    @Test
    fun `invalid update is rejected without replacing the last good snapshot`() {
        val file = file()
        val saved = favorite("kept", 400L)
        val store = ReviewFavoriteStore(file)
        store.save(listOf(saved))
        val tooLarge = saved.copy(
            item = saved.item.copy(content = "字".repeat(ReviewFavoriteLimits.MAX_CONTENT_CHARS + 1)),
        )
        assertThrows(IllegalArgumentException::class.java) {
            store.save(listOf(tooLarge))
        }
        assertEquals(listOf(saved), ReviewFavoriteStore(file).load())
    }

    @Test
    fun `save failure propagates and removes its staging file`() {
        val target = File(temp.root, "blocked.json")
        assertTrue(target.mkdirs())
        File(target, "child").writeText("prevents replacing the directory")
        val store = ReviewFavoriteStore(target)
        assertThrows(IOException::class.java) {
            store.save(listOf(favorite("failed", 500L)))
        }
        assertTrue(target.listFiles().orEmpty().none { it.name.startsWith(".review-favorites-") })

        val parentBlocker = File(temp.root, "regular-file").apply { writeText("not a directory") }
        assertThrows(IOException::class.java) {
            ReviewFavoriteStore(File(parentBlocker, "review_favorites.json")).save(listOf(favorite("failed", 600L)))
        }
    }
}
