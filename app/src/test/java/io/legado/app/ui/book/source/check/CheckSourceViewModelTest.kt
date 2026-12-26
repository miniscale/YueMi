package io.legado.app.ui.book.source.check

import android.app.Application
import app.cash.turbine.test
import io.legado.app.MainDispatcherRule
import io.legado.app.data.dao.CheckSourceItem
import io.legado.app.model.CheckSourceResultEvent
import io.mockk.mockk
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** 直接调用真实 ViewModel 的命令、服务确认与结果处理，隔离 Android 服务和数据库。 */
class CheckSourceViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule(StandardTestDispatcher())

    private val commands = mutableListOf<String>()
    private fun viewModel(readDebugResult: (CheckSourceItem) -> CheckResult? = { null }) = CheckSourceViewModel(
        application = mockk<Application>(relaxed = true),
        initializeFromDatabase = false,
        command = { action, _ -> commands += action },
        readDebugResult = readDebugResult,
        log = {}
    )

    private fun event(url: String, success: Boolean = true, time: Long = 100) =
        CheckSourceResultEvent(url, url, success, time, if (success) null else "超时", if (success) "NONE" else "TIMEOUT", time)

    private fun start(vm: CheckSourceViewModel) {
        vm.startCheck(listOf(CheckSourceItem("a", "a"), CheckSourceItem("b", "b")))
    }

    @Test
    fun `idle ticks do not poll sources and completion recovers only missing events`() = runTest(mainDispatcherRule.dispatcher) {
        val reads = mutableListOf<String>()
        val vm = viewModel { item ->
            reads += item.bookSourceUrl
            CheckResult(item.bookSourceUrl, item.bookSourceName, false, errorType = ErrorType.TIMEOUT)
        }
        try {
            vm.startCheck(List(1_000) { CheckSourceItem("$it", "$it") })
            vm.onCheckResult(event("0"))
            advanceTimeBy(3_000)
            runCurrent()
            assertEquals(0, reads.size)
            assertEquals(1, (vm.uiState.value as CheckSourceUIState.Checking).results.size)
            vm.onCheckPaused()
            vm.onCheckResult(event("1"))
            vm.onCheckResumed()
            for (id in 2..998) vm.onCheckResult(event("$id"))
            vm.onCheckComplete()
            val completed = vm.uiState.value as CheckSourceUIState.Completed
            assertEquals(listOf("999"), reads)
            assertEquals(999, completed.statistics.successCount)
            assertEquals(1, completed.statistics.timeoutCount)
            vm.onCheckResult(event("999"))
            assertEquals(1_000, (vm.uiState.value as CheckSourceUIState.Completed).statistics.successCount)
        } finally { vm.clearResults() }
    }

    @Test
    fun `progress fallback uses the first matching name and stop fills only remaining urls`() = runTest(mainDispatcherRule.dispatcher) {
        val reads = mutableListOf<String>()
        val vm = viewModel { item ->
            reads += item.bookSourceUrl
            CheckResult(item.bookSourceUrl, item.bookSourceName, true)
        }
        try {
            vm.startCheck(listOf(CheckSourceItem("a", "同名"), CheckSourceItem("b", "同名")))
            repeat(2) { vm.updateCheckMessage("同名 1/2") }
            vm.onCheckPaused()
            assertEquals("a", (vm.uiState.value as CheckSourceUIState.Paused).results.single().sourceUrl)
            vm.onCheckResult(event("a", false))
            vm.stopCheck()
            vm.onCheckComplete()
            assertEquals(listOf("a", "b"), reads)
            val completed = vm.uiState.value as CheckSourceUIState.Completed
            assertEquals(1, completed.statistics.successCount)
            assertEquals(1, completed.statistics.failedCount)
        } finally { vm.clearResults() }
    }

    @Test
    fun `repeated controls issue one command until service acknowledgement`() = runTest(mainDispatcherRule.dispatcher) {
        val vm = viewModel()
        try {
            vm.stopCheck()
            start(vm)
            repeat(2) { vm.pauseCheck() }
            vm.onCheckPaused()
            repeat(2) { vm.resumeCheck() }
            vm.onCheckResumed()
            vm.pauseCheck()
            assertEquals(listOf("start", "pause", "resume", "pause"), commands)
        } finally { vm.clearResults() }
    }

    @Test
    fun `notification pause permits direct stop and retains in flight results`() = runTest(mainDispatcherRule.dispatcher) {
        val vm = viewModel()
        try {
            start(vm)
            vm.uiState.test {
                assertTrue(awaitItem().canStop)
                vm.onCheckPaused()
                assertTrue((awaitItem() as CheckSourceUIState.Paused).canStop)
                vm.onCheckResult(event("a"))
                repeat(2) { vm.stopCheck() }
                val completed = awaitItem() as CheckSourceUIState.Completed
                assertTrue(!completed.canStop)
                assertEquals(listOf("a"), completed.results.map { it.sourceUrl })
                vm.onCheckResumed()
                vm.onCheckComplete()
                expectNoEvents()
                assertEquals(listOf("start", "stop"), commands)
            }
        } finally { vm.clearResults() }
    }

    @Test
    fun `pause and resume wait for service confirmation and completion flushes last batch`() = runTest(mainDispatcherRule.dispatcher) {
        val vm = viewModel()
        try {
            start(vm)
            vm.uiState.test {
                val initial = awaitItem()
                vm.onCheckResult(event("a"))
                vm.pauseCheck()
                assertSame(initial, vm.uiState.value)
                expectNoEvents()
                assertEquals("pause", commands.last())
                vm.onCheckPaused()
                val paused = awaitItem() as CheckSourceUIState.Paused
                assertEquals(listOf("a"), paused.results.map { it.sourceUrl })
                assertEquals(1, paused.statistics.totalCount)
                vm.onCheckResult(event("b", false))
                expectNoEvents()
                runCurrent()
                advanceTimeBy(300)
                runCurrent()
                val withInFlight = awaitItem() as CheckSourceUIState.Paused
                assertEquals(2, withInFlight.results.size)
                vm.resumeCheck()
                expectNoEvents()
                assertEquals("resume", commands.last())
                vm.onCheckResumed()
                assertTrue(awaitItem() is CheckSourceUIState.Checking)
                vm.onCheckResult(event("b", true, 300))
                expectNoEvents()
                vm.onCheckComplete()
                val completed = awaitItem() as CheckSourceUIState.Completed
                assertEquals(2, completed.statistics.totalCount)
                assertEquals(2, completed.statistics.successCount)
                assertEquals(200L, completed.statistics.avgRespondTime)
                assertEquals(2, vm.filteredResults.size)
                cancelAndIgnoreRemainingEvents()
            }
        } finally { vm.clearResults() }
    }

    @Test
    fun `burst results publish once and completion retains every result`() = runTest(mainDispatcherRule.dispatcher) {
        val vm = viewModel()
        try {
            vm.startCheck((0 until 1_000).map { index ->
                CheckSourceItem(bookSourceUrl = "$index", bookSourceName = "$index")
            })
            vm.uiState.test {
                awaitItem()
                repeat(1_000) { index ->
                    vm.onCheckResult(event("$index", index % 2 == 0, index.toLong()))
                }
                expectNoEvents()
                vm.onCheckComplete()
                val completed = awaitItem() as CheckSourceUIState.Completed
                assertEquals(1_000, completed.results.size)
                assertEquals(500, completed.statistics.successCount)
                assertEquals(500, completed.statistics.failedCount)
                assertEquals(500, completed.statistics.timeoutCount)
                assertEquals(499L, completed.statistics.avgRespondTime)
                assertEquals("999", completed.results.first().sourceUrl)
                expectNoEvents()
                cancelAndIgnoreRemainingEvents()
            }
        } finally { vm.clearResults() }
    }

    @Test
    fun `stop flushes pending filtered results and clean ticks retain the published snapshot`() = runTest(mainDispatcherRule.dispatcher) {
        val vm = viewModel()
        try {
            start(vm)
            vm.applyResultFilter(ResultFilter.FAILED)
            vm.onCheckResult(event("a", false))
            vm.onCheckResult(event("b"))
            runCurrent()
            advanceTimeBy(300)
            runCurrent()
            val published = vm.uiState.value as CheckSourceUIState.Checking
            vm.uiState.test {
                awaitItem()
                advanceTimeBy(600)
                runCurrent()
                expectNoEvents()
                assertSame(published.results, (vm.uiState.value as CheckSourceUIState.Checking).results)
                vm.onCheckResult(event("b", false, 400))
                expectNoEvents()
                vm.stopCheck()
                val stopped = awaitItem() as CheckSourceUIState.Completed
                assertEquals(2, stopped.results.size)
                assertEquals(2, stopped.statistics.failedCount)
                assertEquals(250L, stopped.statistics.avgRespondTime)
                assertEquals(2, vm.filteredResults.size)
                assertEquals("stop", commands.last())
                cancelAndIgnoreRemainingEvents()
            }
            vm.clearResults()
            assertEquals(CheckSourceUIState.Idle(), vm.uiState.value)
            start(vm)
            vm.onCheckComplete()
            assertEquals(0, (vm.uiState.value as CheckSourceUIState.Completed).statistics.totalCount)
        } finally { vm.clearResults() }
    }
}
