package io.legado.app.ui.book.read.paragraphReview

import io.legado.app.help.config.ParagraphReviewMotion
import org.junit.Assert.assertEquals
import org.junit.Test

class ParagraphReviewMotionTest {
    @Test fun `关闭时长按毫秒保存且未知值回退到默认档`() {
        listOf(0, 150, 300, 450).forEach { ms ->
            assertEquals(ms, ParagraphReviewMotion.normalizeCloseMs(ms))
        }
        assertEquals(150, ParagraphReviewMotion.normalizeCloseMs(-1))
        assertEquals(150, ParagraphReviewMotion.normalizeCloseMs(Int.MAX_VALUE))
    }

    @Test fun `打开时长独立于关闭设置且无动画模式直接到终点`() {
        assertEquals(300L, ParagraphReviewMotion.durationMs(true, true, 0))
        assertEquals(0L, ParagraphReviewMotion.durationMs(false, true, 0))
        assertEquals(450L, ParagraphReviewMotion.durationMs(false, true, 450))
        assertEquals(0L, ParagraphReviewMotion.durationMs(true, false, 150))
        assertEquals(0L, ParagraphReviewMotion.durationMs(false, false, 450))
    }
}
