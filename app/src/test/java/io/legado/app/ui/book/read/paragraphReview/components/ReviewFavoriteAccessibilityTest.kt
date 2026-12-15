package io.legado.app.ui.book.read.paragraphReview.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ReviewFavoriteAccessibilityTest {
    @Test
    fun `excerpt normalizes whitespace and truncates by code points`() {
        assertEquals(
            "第一行 第二行 结尾",
            favoriteContextExcerpt("  第一行\n\t第二行 \u0000  结尾  ", maxCodePoints = 24),
        )
        assertEquals("读者甲", favoriteContextExcerpt("读者甲", maxCodePoints = 24))
        assertEquals("", favoriteContextExcerpt(" \n\t\u0000 ", maxCodePoints = 24))

        val surrogateText = "甲😀乙丙丁戊己庚"
        assertEquals("甲😀乙丙丁戊…", favoriteContextExcerpt(surrogateText, maxCodePoints = 6))
        assertFalse(favoriteContextExcerpt(surrogateText, maxCodePoints = 6).contains('\uFFFD'))
    }

    @Test
    fun `card context distinguishes same-author entries with floor or excerpt`() {
        val noText = "此段评没有文字内容"
        val withFloor = favoriteCardContext(
            author = "读者甲",
            content = "第一条正文比较长需要保留开头便于辨认".repeat(2),
            floorLabel = "3楼",
            noTextLabel = noText,
        )
        val withoutFloor = favoriteCardContext(
            author = "读者甲",
            content = "第二条正文",
            floorLabel = null,
            noTextLabel = noText,
        )
        assertTrue(withFloor.contains("读者甲"))
        assertTrue(withFloor.contains("3楼"))
        assertTrue(withFloor.contains("第一条正文"))
        assertTrue(withFloor.endsWith("…"))
        assertNotEquals(withFloor, withoutFloor)
        assertEquals("读者甲 · 3楼", favoriteCardContext("读者甲", " \n ", "3楼", noText))
        assertEquals("读者甲 · 此段评没有文字内容", favoriteCardContext("读者甲", "", null, noText))
    }

    @Test
    fun `dialog context adds book and chapter for same author and content`() {
        val noText = "此段评没有文字内容"
        val first = favoriteDialogContext(
            author = "读者甲",
            book = "第一本书",
            chapter = "第一章",
            content = "同样的一句正文",
            floorLabel = null,
            noTextLabel = noText,
        )
        val otherBook = favoriteDialogContext(
            author = "读者甲",
            book = "第二本书",
            chapter = "第一章",
            content = "同样的一句正文",
            floorLabel = null,
            noTextLabel = noText,
        )
        val otherFloor = favoriteDialogContext(
            author = "读者甲",
            book = "第一本书",
            chapter = "第一章",
            content = "同样的一句正文",
            floorLabel = "4楼",
            noTextLabel = noText,
        )
        assertTrue(first.contains("读者甲"))
        assertTrue(first.contains("第一本书"))
        assertTrue(first.contains("第一章"))
        assertTrue(first.contains("同样的一句正文"))
        assertNotEquals(first, otherBook)
        assertNotEquals(first, otherFloor)
        assertEquals("读者甲 · 书 · 章 · 此段评没有文字内容", favoriteDialogContext(
            author = "读者甲",
            book = "书",
            chapter = "章",
            content = " ",
            floorLabel = null,
            noTextLabel = noText,
        ))
    }

    @Test
    fun `long author book chapter and floor each stay bounded`() {
        val context = favoriteDialogContext(
            author = "很长的作者名".repeat(4),
            book = "很长的书名".repeat(4),
            chapter = "很长的章节名".repeat(4),
            content = "很长的评论正文".repeat(4),
            floorLabel = "1234567890楼".repeat(3),
            noTextLabel = "此段评没有文字内容",
            maxCodePoints = 6,
        )
        val parts = context.split(" · ")
        assertEquals(5, parts.size)
        assertTrue(parts.all { it.endsWith("…") })
        assertTrue(parts.all { it.length <= 7 })
    }
}
