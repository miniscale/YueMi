package io.legado.app.ui.book.read.page.provider

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 字重只刷画笔时要生成新排版，同批显式重排则不重复请求。 */
class LayoutStyleRefreshTest {
    @Test
    fun weightRefreshRequestsLayoutWhenInitialized() {
        assertTrue(layoutStyleNeedsReload(listOf(8, 9, 6), true))
        assertTrue(layoutStyleNeedsReload(listOf(8, 8, 9, 6), true))
    }

    @Test
    fun explicitReloadAndInitializationDoNotRequestDuplicateLayout() {
        assertFalse(layoutStyleNeedsReload(listOf(8, 5), true))
        assertFalse(layoutStyleNeedsReload(listOf(5, 8), true))
        assertFalse(layoutStyleNeedsReload(listOf(8, 9, 6), false))
        assertFalse(layoutStyleNeedsReload(listOf(9, 6), true))
    }
}
