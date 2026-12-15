package io.legado.app.ui.book.read.paragraphReview

import app.cash.turbine.test
import io.legado.app.MainDispatcherRule
import io.legado.app.data.repository.ReviewCardContextChangedException
import io.legado.app.domain.gateway.ParagraphReviewGateway
import io.legado.app.domain.model.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class ParagraphReviewResumeTest {
    @get:Rule val main = MainDispatcherRule(StandardTestDispatcher())

    @Test fun `样式往返身份未变保留分页筛选回复且不取数`() = runTest(main.dispatcher) {
        val gateway = FakeGateway()
        val vm = ParagraphReviewViewModel(gateway) { _, _ -> }
        vm.revalidateDataIdentity("rule-account")
        runCurrent()
        vm.selectFilter(ReviewFilter.IMAGE); runCurrent()
        vm.loadMore(); runCurrent()
        vm.toggleReplies("root"); runCurrent()
        val before = vm.uiState.value
        val calls = gateway.calls.toList()
        vm.revalidateDataIdentity("rule-account"); runCurrent()
        assertSame(before, vm.uiState.value)
        assertEquals(calls, gateway.calls)
    }

    @Test fun `规则账号变化取消旧主回复请求并从当前筛选第零页重载`() = runTest(main.dispatcher) {
        val gateway = FakeGateway()
        val vm = ParagraphReviewViewModel(gateway) { _, _ -> }
        vm.revalidateDataIdentity("old")
        runCurrent()
        val epoch = vm.uiState.value.dataEpoch
        vm.selectFilter(ReviewFilter.AUDIO); runCurrent()
        var pageCancelled = false
        var replyCancelled = false
        gateway.pages = { _, _ -> try { awaitCancellation() } finally { pageCancelled = true } }
        gateway.replies = { try { awaitCancellation() } finally { replyCancelled = true } }
        vm.loadMore(); vm.toggleReplies("root"); runCurrent()
        gateway.pages = { n, _ -> page("new", n) }
        vm.revalidateDataIdentity("new"); runCurrent()
        assertTrue(pageCancelled); assertTrue(replyCancelled)
        assertEquals(ReviewFilter.AUDIO, vm.uiState.value.filter)
        assertEquals(0, vm.uiState.value.page)
        assertEquals(listOf("new"), vm.uiState.value.items.map { it.id })
        assertTrue(vm.uiState.value.replies.isEmpty())
        assertEquals(0 to ReviewFilter.AUDIO, gateway.calls.last())
        vm.selectFilter(ReviewFilter.ALL); runCurrent()
        vm.uiState.test {
            val state = awaitItem()
            assertEquals(epoch + 1, state.dataEpoch)
            assertEquals("new", state.items.single().id)
        }
        assertEquals(0 to ReviewFilter.ALL, gateway.calls.last())
    }

    @Test fun `快速切回原分类拒绝旧请求迟到的结果和失效信号`() = runTest(main.dispatcher) {
        val gateway = FakeGateway()
        val vm = ParagraphReviewViewModel(gateway) { _, _ -> }
        vm.revalidateDataIdentity("account"); runCurrent()
        // 模拟不配合取消的书源，在新分类已经切回以后才返回旧结果。
        gateway.pages = { n, _ ->
            try { awaitCancellation() } catch (_: CancellationException) { page("late", n) }
        }
        gateway.replies = {
            try { awaitCancellation() } catch (_: CancellationException) { throw ReviewCardContextChangedException() }
        }
        vm.loadMore(); vm.toggleReplies("root"); runCurrent()
        vm.selectFilter(ReviewFilter.IMAGE)
        vm.selectFilter(ReviewFilter.ALL)
        runCurrent()
        vm.uiState.test {
            val state = awaitItem()
            assertNull(state.error)
            assertEquals(0, state.page)
            assertEquals("root", state.items.single().id)
            assertFalse(state.replies.getValue("root").loading)
        }
        gateway.pages = { n, _ -> page("next", n) }
        vm.loadMore(); runCurrent()
        assertEquals(listOf("root", "next"), vm.uiState.value.items.map { it.id })
    }

    @Test fun `失效身份清除旧数据且不再请求下一页`() = runTest(main.dispatcher) {
        val gateway = FakeGateway()
        val vm = ParagraphReviewViewModel(gateway) { _, _ -> }
        vm.revalidateDataIdentity("old"); runCurrent()
        val calls = gateway.calls.toList()
        vm.revalidateDataIdentity(null); vm.retry(); runCurrent()
        vm.selectFilter(ReviewFilter.IMAGE); runCurrent()
        assertEquals(ReviewFilter.IMAGE, vm.uiState.value.filter)
        assertTrue(vm.uiState.value.items.isEmpty())
        assertFalse(vm.uiState.value.hasMore)
        assertEquals(calls, gateway.calls)
    }

    @Test fun `首次身份无效取消初始化请求且不接受旧结果`() = runTest(main.dispatcher) {
        var cancelled = false
        val gateway = FakeGateway().apply {
            pages = { _, _ -> try { awaitCancellation() } finally { cancelled = true } }
        }
        val vm = ParagraphReviewViewModel(gateway) { _, _ -> }
        runCurrent()
        vm.revalidateDataIdentity(null); runCurrent()
        assertTrue(cancelled)
        assertTrue(vm.uiState.value.items.isEmpty())
        assertFalse(vm.uiState.value.loading)
        assertFalse(vm.uiState.value.hasMore)
    }

    @Test fun `切段后丢弃旧分类和迟到回复且只请求新段首页`() = runTest(main.dispatcher) {
        val old = FakeGateway()
        val next = FakeGateway().apply { pages = { n, filter -> page("new-$filter", n) } }
        val vm = ParagraphReviewViewModel(old) { _, _ -> }
        vm.revalidateDataIdentity("same-chapter"); runCurrent()
        vm.selectFilter(ReviewFilter.IMAGE); runCurrent()
        old.replies = {
            try { awaitCancellation() } catch (_: CancellationException) { page("late", 0) }
        }
        vm.toggleReplies("root"); runCurrent()
        vm.onAction(ParagraphReviewAction.PreviewImage("old-image"))
        val epoch = vm.uiState.value.dataEpoch
        vm.switchParagraph(next); runCurrent()
        vm.revalidateDataIdentity("same-chapter"); runCurrent()
        val state = vm.uiState.value
        assertEquals(epoch + 1, state.dataEpoch)
        assertEquals(listOf(0 to ReviewFilter.ALL), next.calls)
        assertEquals("new-ALL", state.items.single().id)
        assertNull(state.previewImage)
        assertTrue(state.replies.isEmpty())
        vm.selectFilter(ReviewFilter.IMAGE); runCurrent()
        assertEquals("new-IMAGE", vm.uiState.value.items.single().id)
    }

    @Test fun `切段后网络失败留在面板可重试且不自动退回网页`() = runTest(main.dispatcher) {
        val vm = ParagraphReviewViewModel(FakeGateway()) { _, _ -> }
        runCurrent()
        val next = FakeGateway().apply { pages = { _, _ -> error("offline") } }
        vm.events.test {
            vm.switchParagraph(next); runCurrent()
            assertEquals(ParagraphReviewError.LOAD_FAILED, vm.uiState.value.error)
            expectNoEvents()
            next.pages = { n, _ -> page("recovered", n) }
            vm.retry(); runCurrent()
            assertEquals("recovered", vm.uiState.value.items.single().id)
        }
    }

    private class FakeGateway : ParagraphReviewGateway {
        override val supportsLegacyFallback = true
        val calls = mutableListOf<Pair<Int, ReviewFilter>>()
        var pages: suspend (Int, ReviewFilter) -> ParagraphReviewPage = { n, _ -> page(if (n == 0) "root" else "next", n) }
        var replies: suspend () -> ParagraphReviewPage = { page("reply", 0) }
        override suspend fun loadPage(page: Int, filter: ReviewFilter): ParagraphReviewPage {
            calls += page to filter
            return pages(page, filter)
        }
        override suspend fun loadReplies(root: ParagraphReviewItem, page: Int) = replies()
    }
    companion object {
        private fun page(id: String, number: Int) = ParagraphReviewPage(listOf(ParagraphReviewItem(id)), number, true, "$id:$number")
    }
}
