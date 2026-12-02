package io.legado.app.ui.debuglog.viewmodel

import android.app.Application
import androidx.lifecycle.viewModelScope
import io.legado.app.data.repository.debug.DebugEventCenter
import io.legado.app.data.repository.debug.FlowLogRecorder
import io.legado.app.data.repository.debug.RssExecutionRecorder
import io.legado.app.model.debug.*
import io.mockk.Runs
import io.mockk.clearMocks
import io.mockk.every
import io.mockk.just
import io.mockk.spyk
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkAll
import io.mockk.verify
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DebugLogViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val eventSignals = MutableSharedFlow<DebugEvent>(extraBufferCapacity = 1)
    private val flowSignals = MutableSharedFlow<List<FlowLogItem>>(extraBufferCapacity = 1)
    private val rssSignals = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    private val ruleSignals = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    private var events = emptyList<DebugEvent>()
    private var flows = emptyList<FlowLogItem>()
    private var rss = emptyList<RssExecutionRecord>()
    private var rules = emptyList<RssRuleExecutionRecord>()
    private lateinit var vm: DebugLogViewModel

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        mockkObject(DebugEventCenter, FlowLogRecorder, RssExecutionRecorder)
        every { DebugEventCenter.eventFlow } returns eventSignals
        every { DebugEventCenter.getRecentLogs(any()) } answers { events.take(firstArg()) }
        every { DebugEventCenter.clearSync() } answers { events = emptyList() }
        every { FlowLogRecorder.logs } returns flowSignals
        every { FlowLogRecorder.getCurrentLogs() } answers { flows }
        every { FlowLogRecorder.clear() } answers { flows = emptyList() }
        every { RssExecutionRecorder.recordsFlow } returns rssSignals
        every { RssExecutionRecorder.ruleRecordsFlow } returns ruleSignals
        every { RssExecutionRecorder.getCurrentRecords() } answers { rss }
        every { RssExecutionRecorder.getCurrentRuleRecords() } answers { rules }
        every { RssExecutionRecorder.clear() } answers { rss = emptyList(); rules = emptyList() }
        vm = DebugLogViewModel(mockk<Application>()) {}
    }

    @After
    fun tearDown() {
        vm.viewModelScope.cancel()
        Dispatchers.resetMain()
        unmockkAll()
    }

    @Test
    fun `refresh preserves flow selection and pause and bounds history`() = runTest(dispatcher) {
        val flow = flow()
        flows = listOf(flow)
        vm.refreshFlowLogs()
        vm.selectFlowLog(flow)
        vm.togglePause()
        events = List(600) { event(it.toString()) }
        vm.refreshLogs()
        assertEquals(500, vm.uiState.value.logs.size)
        assertEquals(flow, vm.uiState.value.selectedFlowLog)
        assertEquals(listOf(flow), vm.uiState.value.flowLogs)
        assertTrue(vm.uiState.value.isPaused)
    }

    @Test
    fun `paused streams freeze all four lists and resume loads current snapshots`() = runTest(dispatcher) {
        runCurrent()
        vm.togglePause()
        events = listOf(event("new"))
        flows = listOf(flow())
        rss = listOf(mockk())
        rules = listOf(mockk())
        eventSignals.emit(events.single())
        flowSignals.emit(flows)
        rssSignals.emit(Unit)
        ruleSignals.emit(Unit)
        advanceTimeBy(200)
        runCurrent()
        assertTrue(vm.uiState.value.logs.isEmpty())
        assertTrue(vm.uiState.value.flowLogs.isEmpty())
        assertTrue(vm.rssExecutionRecords.value.isEmpty())
        assertTrue(vm.rssRuleRecords.value.isEmpty())
        vm.togglePause()
        assertEquals(events, vm.uiState.value.logs)
        assertEquals(flows, vm.uiState.value.flowLogs)
        assertEquals(rss, vm.rssExecutionRecords.value)
        assertEquals(rules, vm.rssRuleRecords.value)
    }

    @Test
    fun `sampled notification recovers burst from center and clear discards queued snapshots`() = runTest(dispatcher) {
        runCurrent()
        events = List(500) { event(it.toString()) }
        eventSignals.emit(events.first())
        runCurrent()
        assertTrue(vm.uiState.value.logs.isEmpty())
        advanceTimeBy(101)
        runCurrent()
        assertEquals(events, vm.uiState.value.logs)
        val oldFlow = flow()
        flows = listOf(oldFlow)
        rules = listOf(mockk())
        rss = listOf(mockk())
        vm.refreshFlowLogs()
        vm.refreshRssRuleRecords()
        vm.refreshRssExecutionRecords()
        vm.selectFlowLog(oldFlow)
        flowSignals.emit(flows)
        ruleSignals.emit(Unit)
        rssSignals.emit(Unit)
        vm.togglePause()
        vm.clearLogs()
        advanceTimeBy(200)
        runCurrent()
        vm.refreshLogs()
        vm.refreshFlowLogs()
        assertTrue(vm.uiState.value.logs.isEmpty())
        assertTrue(vm.uiState.value.flowLogs.isEmpty())
        assertTrue(vm.rssRuleRecords.value.isEmpty())
        assertTrue(vm.rssExecutionRecords.value.isEmpty())
        assertNull(vm.uiState.value.selectedFlowLog)
        assertTrue(vm.uiState.value.isPaused)
        verify(exactly = 1) { FlowLogRecorder.clear() }
        vm.togglePause()
        advanceTimeBy(200)
        runCurrent()
        assertTrue(vm.uiState.value.flowLogs.isEmpty())
    }

    @Test(timeout = 5_000)
    fun `idle streams leave no recurring timer work`() = runTest(dispatcher) {
        runCurrent()
        val idleTime = currentTime
        advanceUntilIdle()
        assertEquals(idleTime, currentTime)
        verify(exactly = 2) { DebugEventCenter.getRecentLogs(any()) }
        verify(exactly = 1) { FlowLogRecorder.getCurrentLogs() }
        verify(exactly = 1) { RssExecutionRecorder.getCurrentRecords() }
        verify(exactly = 1) { RssExecutionRecorder.getCurrentRuleRecords() }
    }

    @Test
    fun `switching source categories while entity is selected loads the new source list`() {
        val model = spyk(vm)
        every { model.loadBookSources() } just Runs
        every { model.loadRssSources() } just Runs
        model.selectCategory(DebugCategory.SOURCE)
        model.selectSubCategory(SourceSubCategory.ENTITY)
        model.selectCategory(DebugCategory.RSS)
        assertEquals(SourceSubCategory.ENTITY, model.selectedSubCategory.value)
        verify(exactly = 1) { model.loadBookSources() }
        verify(exactly = 1) { model.loadRssSources() }
    }

    @Test
    fun `export uses detail subclass and flow stage even without UI collectors`() {
        events = listOf(event("keep").copy(category = DebugCategory.RULE,
            subCategory = SourceSubCategory.RULE, detail = "needle"), event("drop"))
        vm.refreshLogs()
        vm.selectCategory(DebugCategory.SOURCE)
        vm.selectSubCategory(SourceSubCategory.RULE)
        vm.setSearchQuery("NEEDLE")
        assertTrue(vm.exportFilteredLogs().contains("keep"))
        assertFalse(vm.exportFilteredLogs().contains("drop"))
        flows = listOf(flow().copy(detail = "needle"),
            flow().copy(message = "wrong stage", stage = FlowStage.NETWORK, detail = "needle"))
        vm.refreshFlowLogs()
        vm.selectSubCategory(SourceSubCategory.FLOW)
        vm.selectFlowStage(FlowStage.PARSE)
        assertTrue(vm.exportFilteredLogs().contains("flow message"))
        assertFalse(vm.exportFilteredLogs().contains("wrong stage"))
    }

    @Test
    fun `derived streams do no filtering or counting before their first subscriber`() = runTest(dispatcher) {
        mockkObject(DebugLogFilter)
        events = listOf(event("unobserved"))
        flows = listOf(flow())
        vm.refreshLogs()
        vm.refreshFlowLogs()
        vm.selectCategory(DebugCategory.SOURCE)
        vm.setSearchQuery("unobserved")
        runCurrent()
        verify(exactly = 0) { DebugLogFilter.events(any(), any(), any(), any()) }
        verify(exactly = 0) { DebugLogFilter.flows(any(), any(), any(), any()) }
        verify(exactly = 0) { DebugLogFilter.categoryCounts(any()) }
        assertTrue(vm.filteredLogs.value.isEmpty())
        assertTrue(vm.filteredFlowLogs.value.isEmpty())
        assertTrue(vm.categoryCounts.value.isEmpty())
    }

    @Test
    fun `derived streams stop release cached lists and resubscribe to the latest snapshot`() = runTest(dispatcher) {
        mockkObject(DebugLogFilter)
        events = listOf(event("old"))
        flows = listOf(flow())
        vm.refreshLogs()
        vm.refreshFlowLogs()
        val eventCollector = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.filteredLogs.collect {} }
        val countCollector = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.categoryCounts.collect {} }
        val flowCollector = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.filteredFlowLogs.collect {} }
        runCurrent()
        assertEquals(events, vm.filteredLogs.value)
        assertEquals(flows, vm.filteredFlowLogs.value)
        assertEquals(1, vm.categoryCounts.value[DebugCategory.ALL])
        eventCollector.cancel()
        countCollector.cancel()
        flowCollector.cancel()
        runCurrent()
        assertTrue(vm.filteredLogs.value.isEmpty())
        assertTrue(vm.filteredFlowLogs.value.isEmpty())
        assertTrue(vm.categoryCounts.value.isEmpty())
        clearMocks(DebugLogFilter, answers = false)
        events = listOf(event("latest").copy(category = DebugCategory.RULE), event("drop"))
        flows = listOf(flow().copy(message = "latest"), flow().copy(message = "drop"))
        vm.refreshLogs()
        vm.refreshFlowLogs()
        vm.selectCategory(DebugCategory.SOURCE)
        vm.selectFlowStage(FlowStage.PARSE)
        vm.setSearchQuery("latest")
        runCurrent()
        verify(exactly = 0) { DebugLogFilter.events(any(), any(), any(), any()) }
        verify(exactly = 0) { DebugLogFilter.flows(any(), any(), any(), any()) }
        verify(exactly = 0) { DebugLogFilter.categoryCounts(any()) }
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.filteredLogs.collect {} }
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.categoryCounts.collect {} }
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.filteredFlowLogs.collect {} }
        runCurrent()
        assertEquals(listOf(events.first()), vm.filteredLogs.value)
        assertEquals(listOf(flows.first()), vm.filteredFlowLogs.value)
        assertEquals(2, vm.categoryCounts.value[DebugCategory.ALL])
        assertEquals(1, vm.categoryCounts.value[DebugCategory.SOURCE])
        assertEquals(1, vm.categoryCounts.value[DebugCategory.RULE])
        verify(exactly = 1) { DebugLogFilter.events(any(), any(), any(), any()) }
        verify(exactly = 1) { DebugLogFilter.flows(any(), any(), any(), any()) }
        verify(exactly = 1) { DebugLogFilter.categoryCounts(any()) }
    }

    @Test
    fun `hidden panel unsubscribes all centers cancels queued refresh and restores latest history`() = runTest(dispatcher) {
        runCurrent()
        assertEquals(listOf(1, 1, 1, 1), centerSubscriptionCounts())
        events = listOf(event("queued"))
        eventSignals.emit(events.single())
        flowSignals.emit(emptyList())
        rssSignals.emit(Unit)
        ruleSignals.emit(Unit)
        runCurrent()
        vm.setUiActive(false)
        runCurrent()
        assertEquals(listOf(0, 0, 0, 0), centerSubscriptionCounts())
        clearMocks(DebugEventCenter, FlowLogRecorder, RssExecutionRecorder, answers = false)
        events = listOf(event("background"))
        flows = listOf(flow())
        rss = listOf(mockk())
        rules = listOf(mockk())
        eventSignals.emit(events.single())
        flowSignals.emit(flows)
        rssSignals.emit(Unit)
        ruleSignals.emit(Unit)
        advanceTimeBy(1_000)
        runCurrent()
        verify(exactly = 0) { DebugEventCenter.getRecentLogs(any()) }
        verify(exactly = 0) { FlowLogRecorder.getCurrentLogs() }
        verify(exactly = 0) { RssExecutionRecorder.getCurrentRecords() }
        verify(exactly = 0) { RssExecutionRecorder.getCurrentRuleRecords() }
        assertTrue(vm.uiState.value.logs.isEmpty())
        vm.setUiActive(true)
        runCurrent()
        assertEquals(listOf(1, 1, 1, 1), centerSubscriptionCounts())
        assertEquals(events, vm.uiState.value.logs)
        assertEquals(flows, vm.uiState.value.flowLogs)
        assertEquals(rss, vm.rssExecutionRecords.value)
        assertEquals(rules, vm.rssRuleRecords.value)
        assertFalse(vm.isPaused.value)
    }

    @Test
    fun `visibility changes preserve user pause until explicit resume`() = runTest(dispatcher) {
        runCurrent()
        vm.togglePause()
        vm.setUiActive(false)
        runCurrent()
        events = listOf(event("while paused"))
        flows = listOf(flow())
        rss = listOf(mockk())
        rules = listOf(mockk())
        vm.setUiActive(true)
        runCurrent()
        assertTrue(vm.isPaused.value)
        assertTrue(vm.uiState.value.isPaused)
        assertTrue(vm.uiState.value.logs.isEmpty())
        assertTrue(vm.uiState.value.flowLogs.isEmpty())
        assertTrue(vm.rssExecutionRecords.value.isEmpty())
        assertTrue(vm.rssRuleRecords.value.isEmpty())
        vm.togglePause()
        assertEquals(events, vm.uiState.value.logs)
        assertEquals(flows, vm.uiState.value.flowLogs)
        assertEquals(rss, vm.rssExecutionRecords.value)
        assertEquals(rules, vm.rssRuleRecords.value)
    }

    private fun centerSubscriptionCounts() = listOf(
        eventSignals.subscriptionCount.value,
        flowSignals.subscriptionCount.value,
        rssSignals.subscriptionCount.value,
        ruleSignals.subscriptionCount.value
    )

    private fun event(id: String) = DebugEvent(id = id, level = DebugLevel.INFO,
        category = DebugCategory.APP, message = id)

    private fun flow() = FlowLogItem(requestId = "request", sourceUrl = null, sourceName = null,
        stage = FlowStage.PARSE, operation = null, message = "flow message")
}
