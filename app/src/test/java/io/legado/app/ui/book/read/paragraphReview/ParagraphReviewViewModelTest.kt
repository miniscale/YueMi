package io.legado.app.ui.book.read.paragraphReview

import app.cash.turbine.test
import io.legado.app.MainDispatcherRule
import io.legado.app.data.repository.ReviewCardContextChangedException
import io.legado.app.domain.gateway.ParagraphReviewGateway
import io.legado.app.domain.model.ParagraphReviewItem
import io.legado.app.domain.model.ParagraphReviewPage
import io.legado.app.domain.model.ReviewFilter
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class ParagraphReviewViewModelTest {
    @get:Rule val main = MainDispatcherRule(StandardTestDispatcher())

    @Test fun `手势关闭保留右滑和下拉方向`() = runTest(main.dispatcher) {
        val gateway = FakeGateway().apply { pages = { _, _ -> page(emptyList(), more = false) } }
        val vm = ParagraphReviewViewModel(gateway) { _, _ -> }
        runCurrent()
        vm.events.test {
            vm.onAction(ParagraphReviewAction.Dismiss(ParagraphReviewDismiss.RIGHT))
            assertEquals(ParagraphReviewEvent.Dismiss(ParagraphReviewDismiss.RIGHT), awaitItem())
            vm.onAction(ParagraphReviewAction.Dismiss(ParagraphReviewDismiss.DOWN))
            assertEquals(ParagraphReviewEvent.Dismiss(ParagraphReviewDismiss.DOWN), awaitItem())
            expectNoEvents()
        }
    }

    @Test fun `选择关闭时长不重载段评也不发送返回事件`() = runTest(main.dispatcher) {
        val gateway = FakeGateway().apply { pages = { _, _ -> page(emptyList(), more = false) } }
        val vm = ParagraphReviewViewModel(gateway) { _, _ -> }
        runCurrent()
        val before = vm.uiState.value
        vm.events.test {
            vm.onAction(ParagraphReviewAction.ShowCloseDuration(true))
            assertTrue(vm.uiState.value.showCloseDuration)
            vm.onAction(ParagraphReviewAction.ShowCloseDuration(false))
            assertEquals(before, vm.uiState.value)
            assertEquals(listOf(0), gateway.calls)
            expectNoEvents()
        }
    }

    @Test fun `章节总览显隐即时进入UiState并可关闭`() = runTest(main.dispatcher) {
        val gateway = FakeGateway().apply { pages = { _, _ -> page(emptyList(), more = false) } }
        val vm = ParagraphReviewViewModel(gateway) { _, _ -> }
        runCurrent()

        vm.events.test {
            vm.onAction(ParagraphReviewAction.ShowChapterOverview)
            assertTrue(vm.uiState.value.showChapterOverview)
            vm.onAction(ParagraphReviewAction.DismissChapterOverview)
            assertFalse(vm.uiState.value.showChapterOverview)
            assertEquals(listOf(0), gateway.calls)
            expectNoEvents()
        }
    }

    @Test fun `总览打开时返回只关闭总览再返回才关闭段评`() = runTest(main.dispatcher) {
        val gateway = FakeGateway()
        val vm = ParagraphReviewViewModel(gateway) { _, _ -> }
        runCurrent()
        vm.onAction(ParagraphReviewAction.ShowChapterOverview)

        vm.events.test {
            vm.onAction(ParagraphReviewAction.Back)
            assertFalse(vm.uiState.value.showChapterOverview)
            expectNoEvents()
            vm.onAction(ParagraphReviewAction.Back)
            assertEquals(ParagraphReviewEvent.Back, awaitItem())
            assertEquals(listOf(0), gateway.calls)
        }
    }

    @Test fun `切换分类并恢复缓存不会复活已关闭总览`() = runTest(main.dispatcher) {
        val gateway = FakeGateway().apply { pages = { _, filter -> page(listOf(review(filter.wireValue)), more = false) } }
        val vm = ParagraphReviewViewModel(gateway) { _, _ -> }
        runCurrent()
        vm.onAction(ParagraphReviewAction.ShowChapterOverview)
        vm.selectFilter(ReviewFilter.IMAGE)
        assertFalse(vm.uiState.value.showChapterOverview)
        runCurrent()
        vm.selectFilter(ReviewFilter.ALL)
        assertFalse(vm.uiState.value.showChapterOverview)
        vm.onAction(ParagraphReviewAction.ShowChapterOverview)
        vm.onAction(ParagraphReviewAction.DismissChapterOverview)
        vm.selectFilter(ReviewFilter.IMAGE)
        vm.selectFilter(ReviewFilter.ALL)
        assertFalse(vm.uiState.value.showChapterOverview)
        assertEquals(listOf(0, 0), gateway.calls)
    }

    @Test fun `身份改变或失效清除总览且失效后不能重开`() = runTest(main.dispatcher) {
        val vm = ParagraphReviewViewModel(FakeGateway()) { _, _ -> }
        vm.revalidateDataIdentity("original")
        runCurrent()
        vm.onAction(ParagraphReviewAction.ShowChapterOverview)
        assertTrue(vm.uiState.value.showChapterOverview)
        vm.revalidateDataIdentity("new-identity")
        assertFalse(vm.uiState.value.showChapterOverview)
        runCurrent()
        vm.onAction(ParagraphReviewAction.ShowChapterOverview)
        assertTrue(vm.uiState.value.showChapterOverview)
        vm.revalidateDataIdentity(null)
        vm.onAction(ParagraphReviewAction.ShowChapterOverview)
        assertFalse(vm.uiState.value.showChapterOverview)
    }

    @Test fun `切段立即清除总览且首屏未就绪不能打开`() = runTest(main.dispatcher) {
        val vm = ParagraphReviewViewModel(FakeGateway()) { _, _ -> }
        vm.onAction(ParagraphReviewAction.ShowChapterOverview)
        assertFalse(vm.uiState.value.showChapterOverview)
        runCurrent()
        vm.onAction(ParagraphReviewAction.ShowChapterOverview)
        assertTrue(vm.uiState.value.showChapterOverview)

        val pending = CompletableDeferred<ParagraphReviewPage>()
        vm.switchParagraph(FakeGateway().apply { pages = { _, _ -> pending.await() } })
        assertFalse(vm.uiState.value.showChapterOverview)
        vm.onAction(ParagraphReviewAction.ShowChapterOverview)
        assertFalse(vm.uiState.value.showChapterOverview)
        pending.complete(page(emptyList(), more = false))
        runCurrent()
    }

    @Test fun `切换筛选取消旧请求并只展示新筛选`() = runTest(main.dispatcher) {
        var cancelled = false
        val gateway = FakeGateway()
        gateway.pages = { _, filter ->
            if (filter == ReviewFilter.ALL) {
                try { awaitCancellation() } finally { cancelled = true }
            }
            page(listOf(review("image")))
        }
        val vm = ParagraphReviewViewModel(gateway) { _, _ -> }
        runCurrent()
        vm.selectFilter(ReviewFilter.IMAGE)
        runCurrent()
        vm.uiState.test {
            val state = awaitItem()
            assertTrue(cancelled)
            assertEquals(ReviewFilter.IMAGE, state.filter)
            assertEquals(listOf("image"), state.items.map { it.id })
        }
    }

    @Test fun `分页重复点击只请求一次并按ID去重`() = runTest(main.dispatcher) {
        val pending = CompletableDeferred<ParagraphReviewPage>()
        val gateway = FakeGateway()
        gateway.pages = { number, _ -> if (number == 0) page(listOf(review("a"))) else pending.await() }
        val vm = ParagraphReviewViewModel(gateway) { _, _ -> }
        runCurrent()
        vm.loadMore(); vm.loadMore()
        runCurrent()
        pending.complete(page(listOf(review("a"), review("b")), 1, false))
        runCurrent()
        vm.uiState.test { assertEquals(listOf("a", "b"), awaitItem().items.map { it.id }) }
        assertEquals(listOf(0, 1), gateway.calls)
    }

    @Test fun `首屏空数据完成加载且没有下一页`() = runTest(main.dispatcher) {
        val gateway = FakeGateway().apply { pages = { _, _ -> page(emptyList(), more = false) } }
        val vm = ParagraphReviewViewModel(gateway) { _, _ -> }
        runCurrent()
        vm.uiState.test {
            val state = awaitItem()
            assertFalse(state.loading); assertFalse(state.hasMore)
            assertTrue(state.items.isEmpty()); assertNull(state.error)
        }
    }

    @Test fun `首屏错误可以重试且记录原异常`() = runTest(main.dispatcher) {
        val error = IllegalStateException("network")
        var logged: Throwable? = null
        val gateway = FakeGateway().apply { pages = { _, _ -> throw error } }
        val vm = ParagraphReviewViewModel(gateway) { _, throwable -> logged = throwable }
        runCurrent()
        vm.uiState.test { assertNotNull(awaitItem().error) }
        assertSame(error, logged)
        gateway.pages = { _, _ -> page(listOf(review("ok"))) }
        vm.retry(); runCurrent()
        vm.uiState.test { assertEquals("ok", awaitItem().items.single().id) }
    }

    @Test fun `回复失败保留主列表并支持重试分页和收起`() = runTest(main.dispatcher) {
        val root = review("root")
        val gateway = FakeGateway().apply {
            pages = { _, _ -> page(listOf(root)) }
            replies = { _, _ -> error("reply failure") }
        }
        val vm = ParagraphReviewViewModel(gateway) { _, _ -> }
        runCurrent()
        vm.toggleReplies("root"); runCurrent()
        vm.uiState.test {
            val state = awaitItem()
            assertEquals(listOf(root), state.items)
            assertNotNull(state.replies.getValue("root").error)
        }
        gateway.replies = { _, n -> page(listOf(review(if (n == 0) "r1" else "r2")), n, n == 0) }
        vm.loadReplies("root"); runCurrent()
        vm.loadReplies("root"); runCurrent()
        vm.toggleReplies("root")
        vm.uiState.test {
            val replies = awaitItem().replies.getValue("root")
            assertFalse(replies.expanded)
            assertEquals(listOf("r1", "r2"), replies.items.map { it.id })
        }
    }

    @Test fun `重复页key终止主列表分页`() = runTest(main.dispatcher) {
        val gateway = FakeGateway().apply {
            pages = { n, _ -> page(listOf(review("item$n")), n).copy(pageKey = "same") }
        }
        val vm = ParagraphReviewViewModel(gateway) { _, _ -> }
        runCurrent()
        vm.loadMore(); runCurrent()
        vm.loadMore(); runCurrent()
        vm.uiState.test { assertFalse(awaitItem().hasMore) }
        assertEquals(listOf(0, 1), gateway.calls)
    }

    @Test fun `没有新增ID终止主列表与回复分页`() = runTest(main.dispatcher) {
        val gateway = FakeGateway().apply {
            pages = { n, _ -> page(listOf(review("root")), n) }
            replies = { _, n -> page(listOf(review("reply")), n) }
        }
        val vm = ParagraphReviewViewModel(gateway) { _, _ -> }
        runCurrent()
        vm.loadMore(); runCurrent()
        vm.toggleReplies("root"); runCurrent()
        vm.loadReplies("root"); runCurrent()
        vm.uiState.test {
            val state = awaitItem()
            assertFalse(state.hasMore)
            assertFalse(state.replies.getValue("root").hasMore)
            assertEquals(1, state.replies.getValue("root").items.size)
        }
    }

    @Test fun `重复页key终止回复分页`() = runTest(main.dispatcher) {
        val gateway = FakeGateway().apply {
            pages = { _, _ -> page(listOf(review("root"))) }
            replies = { _, n -> page(listOf(review("reply$n")), n).copy(pageKey = "same") }
        }
        val vm = ParagraphReviewViewModel(gateway) { _, _ -> }
        runCurrent()
        vm.toggleReplies("root"); runCurrent()
        vm.loadReplies("root"); runCurrent()
        vm.uiState.test { assertFalse(awaitItem().replies.getValue("root").hasMore) }
    }

    @Test fun `导航事件在订阅前保留`() = runTest(main.dispatcher) {
        val vm = ParagraphReviewViewModel(FakeGateway()) { _, _ -> }
        vm.openLegacy()
        vm.events.test { assertEquals(ParagraphReviewEvent.OpenLegacy, awaitItem()) }
    }

    @Test fun `媒体筛选首屏和中间空页后仍可加载图片`() = runTest(main.dispatcher) {
        val gateway = FakeGateway().apply {
            pages = { n, _ -> page(if (n == 1 || n == 3) listOf(review("image$n").copy(imageUrl = "https://example.org/$n.jpg")) else emptyList(), n, n < 3) }
        }
        val vm = ParagraphReviewViewModel(gateway) { _, _ -> }
        runCurrent()
        vm.selectFilter(ReviewFilter.IMAGE); runCurrent()
        for (n in 1..3) {
            assertTrue(vm.uiState.value.hasMore)
            vm.loadMore(); runCurrent()
        }
        vm.uiState.test {
            val state = awaitItem()
            assertEquals(listOf("image1", "image3"), state.items.map { it.id })
            assertEquals(3, state.page)
            assertFalse(state.hasMore)
        }
    }

    @Test fun `回复首屏和中间空页后仍可加载配音`() = runTest(main.dispatcher) {
        val gateway = FakeGateway().apply {
            pages = { _, _ -> page(listOf(review("root")), more = false) }
            replies = { _, n -> page(if (n == 1 || n == 3) listOf(review("audio$n").copy(audioUrl = "https://example.org/$n.mp3")) else emptyList(), n, n < 3) }
        }
        val vm = ParagraphReviewViewModel(gateway) { _, _ -> }
        runCurrent()
        vm.toggleReplies("root"); runCurrent()
        for (n in 1..3) {
            assertTrue(vm.uiState.value.replies.getValue("root").hasMore)
            vm.loadReplies("root"); runCurrent()
        }
        vm.uiState.test {
            val replies = awaitItem().replies.getValue("root")
            assertEquals(listOf("audio1", "audio3"), replies.items.map { it.id })
            assertFalse(replies.hasMore)
        }
    }

    @Test fun `非相邻重复空页key终止主列表和回复`() = runTest(main.dispatcher) {
        val gateway = FakeGateway().apply {
            pages = { n, _ -> page(if (n == 0) listOf(review("root")) else emptyList(), n).copy(pageKey = if (n == 1) "middle" else "start") }
            replies = { _, n -> page(emptyList(), n).copy(pageKey = if (n == 1) "middle" else "start") }
        }
        val vm = ParagraphReviewViewModel(gateway) { _, _ -> }
        runCurrent()
        repeat(2) { vm.loadMore(); runCurrent() }
        vm.toggleReplies("root"); runCurrent()
        repeat(2) { vm.loadReplies("root"); runCurrent() }
        vm.uiState.test {
            val state = awaitItem()
            assertFalse(state.hasMore)
            assertFalse(state.replies.getValue("root").hasMore)
            assertEquals(2, state.replies.getValue("root").page)
        }
        vm.loadMore(); runCurrent()
        assertEquals(listOf(0, 1, 2), gateway.calls)
    }

    @Test fun `空白key空页终止主列表与回复`() = runTest(main.dispatcher) {
        val gateway = FakeGateway().apply {
            pages = { n, _ -> page(if (n == 0) listOf(review("root")) else emptyList(), n).copy(pageKey = if (n == 0) "root" else "") }
            replies = { _, n -> page(emptyList(), n).copy(pageKey = "   ") }
        }
        val vm = ParagraphReviewViewModel(gateway) { _, _ -> }
        runCurrent()
        vm.loadMore(); runCurrent()
        vm.toggleReplies("root"); runCurrent()
        vm.uiState.test {
            val state = awaitItem()
            assertFalse(state.hasMore)
            assertFalse(state.replies.getValue("root").hasMore)
        }
    }

    @Test fun `不同筛选隔离主列表与回复已见key`() = runTest(main.dispatcher) {
        val gateway = FakeGateway().apply {
            pages = { _, _ -> page(listOf(review("root"))) }
            replies = { _, n -> page(emptyList(), n) }
        }
        val vm = ParagraphReviewViewModel(gateway) { _, _ -> }
        runCurrent()
        vm.toggleReplies("root"); runCurrent()
        vm.selectFilter(ReviewFilter.AUDIO); runCurrent()
        assertTrue(vm.uiState.value.hasMore)
        vm.toggleReplies("root"); runCurrent()
        assertTrue(vm.uiState.value.replies.getValue("root").hasMore)
    }

    @Test fun `切回分类恢复主评回复引用和去重进度且不恢复弹层`() = runTest(main.dispatcher) {
        val gateway = FakeGateway().apply {
            pages = { n, filter ->
                page(listOf(review("root"), review("$filter$n")), n)
                    .copy(pageKey = "key${n % 2}", quote = filter.wireValue)
            }
            replies = { _, n -> page(listOf(review("r$n")), n).copy(pageKey = "key${n % 2}") }
        }
        val vm = ParagraphReviewViewModel(gateway) { _, _ -> }
        runCurrent()
        vm.loadMore(); vm.toggleReplies("root"); runCurrent()
        vm.loadReplies("root"); runCurrent()
        vm.onAction(ParagraphReviewAction.ToggleQuote)
        val all = vm.uiState.value
        vm.onAction(ParagraphReviewAction.PreviewImage("image"))
        vm.onAction(ParagraphReviewAction.ShowCloseDuration(true))
        vm.selectFilter(ReviewFilter.IMAGE); runCurrent()
        assertFalse(vm.uiState.value.quoteExpanded)
        assertTrue(vm.uiState.value.replies.isEmpty())
        vm.toggleReplies("root"); runCurrent()
        vm.selectFilter(ReviewFilter.ALL); runCurrent()
        vm.uiState.test { assertEquals(all, awaitItem()) }
        assertEquals(listOf(0, 1, 0), gateway.calls)
        vm.loadMore(); vm.loadReplies("root"); runCurrent()
        vm.uiState.test {
            val state = awaitItem()
            assertEquals(listOf("root", "ALL0", "ALL1", "ALL2"), state.items.map { it.id })
            assertFalse(state.hasMore)
            val replies = state.replies.getValue("root")
            assertEquals(listOf("r0", "r1", "r2"), replies.items.map { it.id })
            assertFalse(replies.hasMore)
        }
    }

    @Test fun `切换取消在途分页和回复且切回可以接续`() = runTest(main.dispatcher) {
        var cancelled = 0
        val gateway = FakeGateway().apply {
            pages = { n, _ ->
                if (n == 1) try { awaitCancellation() } finally { cancelled++ }
                page(listOf(review("root")))
            }
            replies = { _, _ -> try { awaitCancellation() } finally { cancelled++ } }
        }
        val vm = ParagraphReviewViewModel(gateway) { _, _ -> }
        runCurrent()
        vm.loadMore(); vm.toggleReplies("root"); runCurrent()
        vm.selectFilter(ReviewFilter.AUDIO); runCurrent()
        vm.selectFilter(ReviewFilter.ALL); runCurrent()
        assertEquals(2, cancelled)
        vm.uiState.test {
            val state = awaitItem()
            assertFalse(state.loading)
            assertTrue(state.replies.getValue("root").expanded)
            assertFalse(state.replies.getValue("root").loading)
        }
        gateway.pages = { n, _ -> page(listOf(review("next")), n) }
        gateway.replies = { _, n -> page(listOf(review("reply")), n) }
        vm.loadMore(); vm.loadReplies("root"); runCurrent()
        assertEquals(listOf(0, 1, 0, 1), gateway.calls)
        assertEquals(0, vm.uiState.value.replies.getValue("root").page)
    }

    @Test fun `一键收起当前分类全部回复且再次展开复用已加载页`() = runTest(main.dispatcher) {
        var replyCalls = 0
        val gateway = FakeGateway().apply {
            pages = { _, _ -> page(listOf(review("a"), review("b"))) }
            replies = { root, n -> replyCalls++; page(listOf(review("${root.id}$n")), n) }
        }
        val vm = ParagraphReviewViewModel(gateway) { _, _ -> }
        runCurrent()
        vm.toggleReplies("a"); vm.toggleReplies("b"); runCurrent()
        vm.onAction(ParagraphReviewAction.CollapseAll)
        vm.uiState.test { assertTrue(awaitItem().replies.values.none { it.expanded }) }
        vm.toggleReplies("a"); runCurrent()
        assertEquals("a0", vm.uiState.value.replies.getValue("a").items.single().id)
        assertEquals(2, replyCalls)
    }

    @Test fun `空分类允许显式重试和切回重取且首屏失败可恢复`() = runTest(main.dispatcher) {
        var attempts = 0
        val gateway = FakeGateway().apply {
            pages = { _, filter ->
                if (filter == ReviewFilter.ALL) page(listOf(review("root"))) else when (++attempts) {
                    1, 2 -> page(emptyList(), more = false)
                    3 -> error("network")
                    else -> page(listOf(review("new")))
                }
            }
        }
        val vm = ParagraphReviewViewModel(gateway) { _, _ -> }
        runCurrent()
        vm.selectFilter(ReviewFilter.IMAGE); runCurrent()
        vm.retry(); runCurrent()
        assertEquals(2, attempts)
        vm.selectFilter(ReviewFilter.ALL); vm.selectFilter(ReviewFilter.IMAGE); runCurrent()
        assertEquals(ParagraphReviewError.LOAD_FAILED, vm.uiState.value.error)
        vm.selectFilter(ReviewFilter.ALL); vm.selectFilter(ReviewFilter.IMAGE); runCurrent()
        vm.uiState.test { assertEquals("new", awaitItem().items.single().id) }
        assertEquals(listOf(0, 0, 0, 0, 0), gateway.calls)
    }

    @Test fun `分类总数不会覆盖全部总数且缺失计数回退当前分类total`() = runTest(main.dispatcher) {
        val gateway = FakeGateway().apply {
            pages = { n, filter ->
                page(listOf(review(filter.wireValue)), n, false).copy(total = when (filter) {
                    ReviewFilter.ALL -> 41L
                    ReviewFilter.IMAGE -> 2L
                    ReviewFilter.AUDIO -> 1L
                })
            }
        }
        val vm = ParagraphReviewViewModel(gateway) { _, _ -> }
        runCurrent()
        vm.selectFilter(ReviewFilter.IMAGE); runCurrent()
        assertEquals(41L, vm.uiState.value.total)
        assertEquals(2L, vm.uiState.value.imageCount)
        vm.selectFilter(ReviewFilter.AUDIO); runCurrent()
        vm.selectFilter(ReviewFilter.ALL); runCurrent()
        vm.uiState.test {
            val state = awaitItem()
            assertEquals(41L, state.total)
            assertEquals(2L, state.imageCount)
            assertEquals(1L, state.audioCount)
        }
    }

    @Test fun `显式分类计数包括零优先于分类total`() = runTest(main.dispatcher) {
        val gateway = FakeGateway().apply {
            pages = { n, filter ->
                page(emptyList(), n, false).copy(
                    total = if (filter == ReviewFilter.ALL) 41L else 9L,
                    imageCount = 0L,
                    audioCount = 1L,
                )
            }
        }
        val vm = ParagraphReviewViewModel(gateway) { _, _ -> }
        runCurrent()
        vm.selectFilter(ReviewFilter.IMAGE); runCurrent()
        vm.selectFilter(ReviewFilter.AUDIO); runCurrent()
        vm.uiState.test {
            val state = awaitItem()
            assertEquals(41L, state.total)
            assertEquals(0L, state.imageCount)
            assertEquals(1L, state.audioCount)
        }
    }

    @Test fun `图片预览和徽章详情互斥且可关闭`() = runTest(main.dispatcher) {
        val vm = ParagraphReviewViewModel(FakeGateway()) { _, _ -> }
        runCurrent()
        val badge = io.legado.app.domain.model.ParagraphReviewBadge(name = "reader")
        vm.onAction(ParagraphReviewAction.ShowBadge(badge))
        vm.uiState.test { assertEquals(badge, awaitItem().selectedBadge) }
        vm.onAction(ParagraphReviewAction.PreviewImage("https://example.org/image.jpg"))
        vm.uiState.test {
            val state = awaitItem()
            assertNull(state.selectedBadge)
            assertEquals("https://example.org/image.jpg", state.previewImage)
        }
        vm.onAction(ParagraphReviewAction.ShowBadge(badge))
        vm.uiState.test {
            val state = awaitItem()
            assertNull(state.previewImage)
            assertEquals(badge, state.selectedBadge)
        }
        vm.onAction(ParagraphReviewAction.DismissBadge)
        vm.uiState.test { assertNull(awaitItem().selectedBadge) }
        vm.onAction(ParagraphReviewAction.PreviewImage("https://example.org/another.jpg"))
        vm.onAction(ParagraphReviewAction.DismissImage)
        vm.uiState.test {
            val state = awaitItem()
            assertNull(state.selectedBadge)
            assertNull(state.previewImage)
        }
    }

    @Test fun `引用可展开收起且切换分类清空临时弹层状态`() = runTest(main.dispatcher) {
        val vm = ParagraphReviewViewModel(FakeGateway()) { _, _ -> }
        runCurrent()
        vm.onAction(ParagraphReviewAction.ToggleQuote)
        vm.uiState.test { assertTrue(awaitItem().quoteExpanded) }
        vm.onAction(ParagraphReviewAction.ToggleQuote)
        vm.uiState.test { assertFalse(awaitItem().quoteExpanded) }
        vm.onAction(ParagraphReviewAction.ToggleQuote)
        vm.onAction(ParagraphReviewAction.ShowBadge(io.legado.app.domain.model.ParagraphReviewBadge(name = "reader")))
        vm.selectFilter(ReviewFilter.IMAGE)
        runCurrent()
        vm.uiState.test {
            val state = awaitItem()
            assertFalse(state.quoteExpanded)
            assertNull(state.selectedBadge)
            assertNull(state.previewImage)
        }
        vm.onAction(ParagraphReviewAction.PreviewImage("https://example.org/image.jpg"))
        vm.selectFilter(ReviewFilter.AUDIO)
        runCurrent()
        vm.uiState.test { assertNull(awaitItem().previewImage) }
    }

    @Test fun `gateway child cancellation leaves page retryable without legacy fallback`() = runTest(main.dispatcher) {
        val gateway = FakeGateway().apply {
            pages = { _, _ -> throw kotlinx.coroutines.CancellationException("child request cancelled") }
        }
        val vm = ParagraphReviewViewModel(gateway) { _, _ -> }
        runCurrent()
        assertFalse(vm.uiState.value.loading)
        assertNotNull(vm.uiState.value.error)
        vm.events.test { expectNoEvents() }
        gateway.pages = { _, _ -> page(listOf(review("recovered")), more = false) }
        vm.retry(); runCurrent()
        assertEquals("recovered", vm.uiState.value.items.single().id)
    }

    @Test fun `gateway child cancellation leaves replies retryable`() = runTest(main.dispatcher) {
        val gateway = FakeGateway().apply {
            pages = { _, _ -> page(listOf(review("root")), more = false) }
            replies = { _, _ -> throw kotlinx.coroutines.CancellationException("child request cancelled") }
        }
        val vm = ParagraphReviewViewModel(gateway) { _, _ -> }
        runCurrent()
        vm.toggleReplies("root"); runCurrent()
        assertFalse(vm.uiState.value.replies.getValue("root").loading)
        assertNotNull(vm.uiState.value.replies.getValue("root").error)
        gateway.replies = { _, n -> page(listOf(review("reply")), n, false) }
        vm.loadReplies("root"); runCurrent()
        assertEquals("reply", vm.uiState.value.replies.getValue("root").items.single().id)
    }

    @Test fun `duplicate page keeps the published item snapshot and first occurrence`() = runTest(main.dispatcher) {
        val first = review("root").copy(content = "first")
        val gateway = FakeGateway().apply {
            pages = { n, _ -> page(listOf(if (n == 0) first else first.copy(content = "duplicate")), n) }
        }
        val vm = ParagraphReviewViewModel(gateway) { _, _ -> }
        runCurrent()
        val snapshot = vm.uiState.value.items
        vm.loadMore(); runCurrent()
        assertSame(snapshot, vm.uiState.value.items)
        assertEquals("first", snapshot.single().content)
        assertFalse(vm.uiState.value.hasMore)
    }

    @Test fun `reply pagination retains preview first values and old snapshots`() = runTest(main.dispatcher) {
        val preview = review("preview").copy(content = "inline")
        val gateway = FakeGateway().apply {
            pages = { _, _ -> page(listOf(review("root").copy(replies = listOf(preview, preview))), more = false) }
            replies = { _, n -> page(if (n == 0) listOf(preview.copy(content = "loaded"), review("new")) else listOf(review("new")), n) }
        }
        val vm = ParagraphReviewViewModel(gateway) { _, _ -> }
        runCurrent()
        vm.toggleReplies("root")
        val previewSnapshot = vm.uiState.value.replies.getValue("root").items
        runCurrent()
        val loadedSnapshot = vm.uiState.value.replies.getValue("root").items
        vm.loadReplies("root"); runCurrent()
        assertSame(loadedSnapshot, vm.uiState.value.replies.getValue("root").items)
        assertEquals(listOf("preview"), previewSnapshot.map { it.id })
        assertEquals(listOf("preview", "new"), loadedSnapshot.map { it.id })
        assertEquals("inline", loadedSnapshot.first().content)
    }

    @Test fun `incremental merge matches distinct first occurrences across many pages without mutating snapshots`() {
        val accumulator = ParagraphReviewItemAccumulator()
        var expected = emptyList<ParagraphReviewItem>()
        repeat(40) { page ->
            val incoming = (page * 20 until page * 20 + 30).map { review("item$it").copy(content = "page$page") }
            val snapshot = accumulator.items
            val previousIds = snapshot.map { it.id }
            expected = (expected + incoming).distinctBy { it.id }
            assertEquals(expected, accumulator.append(incoming))
            assertEquals(previousIds, snapshot.map { it.id })
        }
        val last = accumulator.items
        assertSame(last, accumulator.append(emptyList()))
        assertSame(last, accumulator.append(last))
    }

    @Test fun `源身份变化首屏失败不自动回退旧源`() = runTest(main.dispatcher) {
        val gateway = FakeGateway().apply {
            supportsLegacyFallback = true
            pages = { _, _ -> throw ReviewCardContextChangedException() }
        }
        val vm = ParagraphReviewViewModel(gateway) { _, _ -> }
        vm.events.test {
            runCurrent()
            assertEquals(ParagraphReviewError.CONTEXT_INVALID, vm.uiState.value.error)
            vm.retry(); vm.openLegacy(); runCurrent()
            assertEquals(listOf(0), gateway.calls)
            expectNoEvents()
        }
    }

    @Test fun `回复身份失效清空所有分类并锁定旧数据直到重新核验`() = runTest(main.dispatcher) {
        val gateway = FakeGateway().apply {
            pages = { _, _ -> page(listOf(review("old"))).copy(total = 12L) }
            replies = { _, _ -> throw ReviewCardContextChangedException() }
        }
        val vm = ParagraphReviewViewModel(gateway) { _, _ -> }
        vm.revalidateDataIdentity("old"); runCurrent()
        val epoch = vm.uiState.value.dataEpoch
        vm.selectFilter(ReviewFilter.IMAGE); runCurrent()
        assertEquals(epoch, vm.uiState.value.dataEpoch)
        vm.toggleReplies("old"); runCurrent()
        vm.uiState.test {
            val state = awaitItem()
            assertEquals(ParagraphReviewError.CONTEXT_INVALID, state.error)
            assertEquals(epoch + 1, state.dataEpoch)
            assertTrue(state.items.isEmpty() && state.replies.isEmpty())
            assertTrue(state.quote.isEmpty())
            assertNull(state.total); assertNull(state.imageCount)
            assertFalse(state.supportsLegacyFallback)
        }
        vm.revalidateDataIdentity(null)
        vm.selectFilter(ReviewFilter.ALL); vm.retry(); runCurrent()
        assertEquals(epoch + 1, vm.uiState.value.dataEpoch)
        assertEquals(ParagraphReviewError.CONTEXT_INVALID, vm.uiState.value.error)
        assertTrue(vm.uiState.value.items.isEmpty())
        assertEquals(listOf(0, 0), gateway.calls)
        gateway.pages = { _, _ -> page(listOf(review("new"))) }
        vm.revalidateDataIdentity("new"); runCurrent()
        assertEquals(epoch + 2, vm.uiState.value.dataEpoch)
        assertEquals("new", vm.uiState.value.items.single().id)
        vm.selectFilter(ReviewFilter.IMAGE); runCurrent()
        assertEquals("new", vm.uiState.value.items.single().id)
    }

    @Test fun `通用规则首屏失败保留重试且不回退旧页面`() = runTest(main.dispatcher) {
        val gateway = FakeGateway().apply {
            supportsLegacyFallback = false
            pages = { _, _ -> error("network") }
        }
        val vm = ParagraphReviewViewModel(gateway) { _, _ -> }
        vm.events.test {
            runCurrent()
            assertNotNull(vm.uiState.value.error)
            assertFalse(vm.uiState.value.supportsLegacyFallback)
            expectNoEvents()
            vm.openLegacy()
            expectNoEvents()
            gateway.pages = { _, _ -> page(listOf(review("ok")), more = false) }
            vm.retry()
            runCurrent()
            assertEquals("ok", vm.uiState.value.items.single().id)
            vm.selectFilter(ReviewFilter.IMAGE)
            assertFalse(vm.uiState.value.supportsLegacyFallback)
        }
    }

    private class FakeGateway : ParagraphReviewGateway {
        override var supportsLegacyFallback: Boolean = true
        val calls = mutableListOf<Int>()
        var pages: suspend (Int, ReviewFilter) -> ParagraphReviewPage = { _, _ -> page(emptyList(), more = false) }
        var replies: suspend (ParagraphReviewItem, Int) -> ParagraphReviewPage = { _, n -> page(emptyList(), n, false) }
        override suspend fun loadPage(page: Int, filter: ReviewFilter): ParagraphReviewPage {
            calls += page
            return pages(page, filter)
        }
        override suspend fun loadReplies(root: ParagraphReviewItem, page: Int) = replies(root, page)
    }

    companion object {
        private fun review(id: String) = ParagraphReviewItem(id, "user", "reader", null, "content", null, null, 0, 2, 2, "today", "", emptyList(), emptyList())
        private fun page(items: List<ParagraphReviewItem>, number: Int = 0, more: Boolean = true) =
            ParagraphReviewPage(items, number, more, "key$number", "quote", null, null, null)
    }
}
