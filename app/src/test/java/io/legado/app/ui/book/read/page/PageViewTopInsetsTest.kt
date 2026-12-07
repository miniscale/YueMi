package io.legado.app.ui.book.read.page

import org.junit.Assert.assertEquals
import org.junit.Test

/** 阅读页顶部安全区回归测试，覆盖小窗、分屏以及恢复全屏时的过渡状态。 */
class PageViewTopInsetsTest {

    @Test
    fun `全屏显示状态栏并在恢复过渡期使用稳定高度`() {
        assertEquals(108, resolveTopSystemBarHeight(false, false, 108, 108, 0))
        assertEquals(108, resolveTopSystemBarHeight(false, false, 0, 108, 0))
    }

    @Test
    fun `全屏隐藏状态栏时呼出菜单不改变正文占位`() {
        assertEquals(0, resolveTopSystemBarHeight(true, false, 0, 108, 0))
        assertEquals(0, resolveTopSystemBarHeight(true, false, 108, 108, 0))
        assertEquals(72, resolveTopSystemBarHeight(true, false, 108, 108, 72))
    }

    @Test
    fun `小窗标题栏不受全屏隐藏设置和稳定状态栏高度影响`() {
        assertEquals(72, resolveTopSystemBarHeight(false, true, 0, 108, 72))
        assertEquals(72, resolveTopSystemBarHeight(true, true, 0, 108, 72))
        assertEquals(108, resolveTopSystemBarHeight(false, true, 108, 108, 72))
    }

    @Test
    fun `分屏上窗及厂商小窗仍避让可见状态栏`() {
        assertEquals(108, resolveTopSystemBarHeight(false, true, 108, 108, 0))
        assertEquals(108, resolveTopSystemBarHeight(true, true, 108, 108, 0))
        assertEquals(72, resolveTopSystemBarHeight(true, true, 72, 108, 0))
    }

    @Test
    fun `分屏下窗和外置标题栏不保留多余顶部占位`() {
        assertEquals(0, resolveTopSystemBarHeight(false, true, 0, 108, 0))
        assertEquals(0, resolveTopSystemBarHeight(true, true, 0, 108, 0))
    }

    @Test
    fun `非法高度不产生负占位`() {
        assertEquals(0, resolveTopSystemBarHeight(false, false, -1, -2, -3))
        assertEquals(0, resolveTopSystemBarHeight(true, true, -1, 108, -3))
    }

    @Test
    fun `刘海只补足系统栏尚未避让的区域`() {
        assertEquals(96, resolveCutoutTopPadding(96, 0))
        assertEquals(0, resolveCutoutTopPadding(96, 108))
        assertEquals(24, resolveCutoutTopPadding(96, 72))
        assertEquals(0, resolveCutoutTopPadding(-10, 0))
        assertEquals(96, resolveCutoutTopPadding(96, -10))
    }
}
