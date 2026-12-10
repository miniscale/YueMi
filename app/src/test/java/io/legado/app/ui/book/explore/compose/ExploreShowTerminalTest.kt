package io.legado.app.ui.book.explore.compose

import io.legado.app.ui.book.explore.ExploreShowViewModel
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 验证错误到显式重试的状态迁移，不依赖 Android 时钟和资源。 */
class ExploreShowTerminalTest {
    private val viewModel = mockk<ExploreShowViewModel>()
    private val actions = ExploreShowActions(
        onBackClick = {}, onPagePick = { _, _ -> }, onColumnPick = { _, _ -> },
        onAddAllToShelfClick = {}, onShowBlockRuleClick = {}, onShowBookInfo = {},
        addToShelf = {}, persistLayoutMode = {}, persistColumnGrid = {},
        persistColumnWaterfall = {}, persistShowCategoryTab = {}, persistPreloadMode = {},
        persistShowBlockProgress = {},
    )
    private val args = ExploreShowInitArgs("发现", "", EXPLORE_LAYOUT_GRID, 4, 4, true, 0, false)

    @Test
    fun `首屏失败终止loading且显式重试走恢复入口`() = runTest {
        every { viewModel.retryExplore() } returns Unit
        val controller = ExploreShowController(viewModel, actions, args, this)
        controller.onFooterError("初始化失败")
        assertFalse(controller.footer.isLoading)
        assertTrue(controller.footer.isError)
        assertFalse(controller.footer.hasMore)
        controller.requestLoadNext(forceLoad = true)
        assertTrue(controller.footer.isLoading)
        assertFalse(controller.footer.isError)
        verify(exactly = 1) { viewModel.retryExplore() }
        verify(exactly = 0) { viewModel.explore() }
    }

    @Test
    fun `失败状态不会由视口自动重试`() = runTest {
        val controller = ExploreShowController(viewModel, actions, args.copy(layoutMode = EXPLORE_LAYOUT_LIST), this)
        controller.onFooterError("请求失败")
        controller.reportViewport(0, 0, 0, 0)
        assertTrue(controller.footer.isError)
        assertFalse(controller.footer.isLoading)
        verify(exactly = 0) { viewModel.explore() }
    }

    @Test
    fun `成功结果清除残留错误并恢复分页`() = runTest {
        val controller = ExploreShowController(viewModel, actions, args, this)
        controller.onFooterError("请求失败")
        // 单条无平台依赖数据；控制器只能访问 origin 和 bookUrl。
        val book = mockk<io.legado.app.data.entities.SearchBook>()
        every { book.origin } returns "source"
        every { book.bookUrl } returns "book"
        controller.upData(listOf(book))
        assertFalse(controller.footer.isError)
        assertFalse(controller.footer.isLoading)
        assertTrue(controller.footer.hasMore)
    }
}
