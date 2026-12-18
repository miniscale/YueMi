package io.legado.app.ui.book.readRecord

import android.content.Context
import android.content.SharedPreferences
import androidx.preference.PreferenceManager
import io.legado.app.MainDispatcherRule
import io.legado.app.constant.AppLog
import io.legado.app.constant.PreferKey
import io.legado.app.data.repository.ReadRecordRepository
import io.legado.app.domain.gateway.ReadRecordMetadataGateway
import io.legado.app.domain.model.ReadDetailPage
import io.legado.app.domain.model.ReadDetailRow
import io.legado.app.domain.model.RecordSelection
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.unmockkObject
import io.mockk.unmockkStatic
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger
import splitties.init.appCtx

@OptIn(ExperimentalCoroutinesApi::class)
class ReadRecordViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule(StandardTestDispatcher())

    private lateinit var appContext: Context
    private lateinit var preferences: SharedPreferences

    @Before
    fun setUpAndroidPreferencesAndLogging() {
        appContext = mockk(relaxed = true)
        preferences = mockk(relaxed = true)
        mockkStatic("splitties.init.AppCtxKt")
        every { appCtx } returns appContext
        mockkStatic(PreferenceManager::class)
        every { PreferenceManager.getDefaultSharedPreferences(appContext) } returns preferences
        every { preferences.getBoolean(any(), any()) } answers { secondArg() }
        every { preferences.getString(any(), any()) } answers { secondArg() }
        every { preferences.getInt(any(), any()) } answers { secondArg() }
        every { preferences.getLong(any(), any()) } answers { secondArg() }
        every { preferences.getInt(PreferKey.readRecordRepairVersion, any()) } returns ReadRecordRepository.CURRENT_REPAIR_VERSION
        mockkObject(AppLog)
        every { AppLog.put(any(), any(), any(), any(), any()) } returns Unit
    }

    @After
    fun tearDownAndroidPreferencesAndLogging() {
        mainDispatcherRule.dispatcher.scheduler.runCurrent()
        unmockkObject(AppLog)
        unmockkStatic(PreferenceManager::class)
        unmockkStatic("splitties.init.AppCtxKt")
    }

    @Test
    fun `aggregate select all retries failed selection and includes unloaded identities`() = runTest(mainDispatcherRule.dispatcher) {
        val loaded = ReadDetailRow("device", "Loaded", "Author", "2026-05-03", 10L)
        val repository = repositoryMock(loaded)
        val unloadedSelection = RecordSelection.Day("remote", "Unloaded", "Author", "2026-05-03")
        val selected = setOf(loaded.selection, unloadedSelection)
        val selectionCalls = AtomicInteger()
        coEvery { repository.getDetailSelection("", null) } coAnswers {
            if (selectionCalls.incrementAndGet() == 1) {
                throw IllegalStateException("selection failed")
            }
            selected
        }
        val viewModel = newViewModel(repository)
        backgroundScope.launch { viewModel.uiState.collect() }
        awaitUiState(viewModel) { it.aggregateRows == listOf(loaded) }

        viewModel.selectAllRecords(DisplayMode.AGGREGATE)
        awaitUiState(viewModel) { it.aggregateError == "selection failed" }
        assertEquals(1, selectionCalls.get())

        viewModel.retryAggregateDetails()
        awaitUiState(viewModel) { it.selectedRecords == selected }

        assertEquals(2, selectionCalls.get())
        assertEquals(selected, viewModel.uiState.value.selectedRecords)
        assertTrue(unloadedSelection in viewModel.uiState.value.selectedRecords)
    }

    @Test
    fun `aggregate selection retry survives observer recovery`() = runTest(mainDispatcherRule.dispatcher) {
        val loaded = ReadDetailRow("device", "Loaded", "Author", "2026-05-03", 10L)
        val repository = repositoryMock(loaded)
        val observerCalls = AtomicInteger()
        val selectionCalls = AtomicInteger()
        val selected = setOf(loaded.selection)
        every { repository.observeDetailChanges() } answers {
            flow {
                if (observerCalls.incrementAndGet() == 1) {
                    throw IllegalStateException("observer failed")
                }
                awaitCancellation()
            }
        }
        coEvery { repository.getDetailSelection("", null) } coAnswers {
            if (selectionCalls.incrementAndGet() == 1) {
                throw IllegalStateException("selection failed")
            }
            selected
        }
        val viewModel = newViewModel(repository)
        backgroundScope.launch { viewModel.uiState.collect() }
        awaitUiState(viewModel) { it.aggregateRows == listOf(loaded) }

        viewModel.selectAllRecords(DisplayMode.AGGREGATE)
        awaitUiState(viewModel) { it.aggregateError == "selection failed" }
        assertEquals(1, observerCalls.get())
        assertEquals(1, selectionCalls.get())

        viewModel.retryAggregateDetails()
        awaitUiState(viewModel) { it.selectedRecords == selected }

        assertEquals(2, observerCalls.get())
        assertEquals(2, selectionCalls.get())
        assertEquals(selected, viewModel.uiState.value.selectedRecords)
    }

    @Test
    fun `aggregate selection retry is invalidated by selection and filter changes`() = runTest(mainDispatcherRule.dispatcher) {
        val loaded = ReadDetailRow("device", "Loaded", "Author", "2026-05-03", 10L)
        val repository = repositoryMock(loaded)
        val selectionCalls = AtomicInteger()
        coEvery { repository.getDetailSelection(any(), any()) } coAnswers {
            selectionCalls.incrementAndGet()
            throw IllegalStateException("selection failed")
        }
        val viewModel = newViewModel(repository)
        backgroundScope.launch { viewModel.uiState.collect() }
        awaitUiState(viewModel) { it.aggregateRows == listOf(loaded) }

        viewModel.selectAllRecords(DisplayMode.AGGREGATE)
        awaitUiState(viewModel) { it.aggregateError == "selection failed" }
        viewModel.enterSelectionMode(loaded)
        viewModel.retryAggregateDetails()
        awaitUiState(viewModel) { it.aggregateError == null && it.selectedRecords == setOf(loaded.selection) }
        assertEquals(1, selectionCalls.get())

        viewModel.exitSelectionMode()
        awaitUiState(viewModel) { it.aggregateError == null && it.selectedRecords.isEmpty() }
        viewModel.selectAllRecords(DisplayMode.AGGREGATE)
        awaitUiState(viewModel) { it.aggregateError == "selection failed" }
        viewModel.setSearchKey("changed")
        viewModel.retryAggregateDetails()
        awaitUiState(viewModel) { it.searchKey == "changed" }
        assertEquals(2, selectionCalls.get())
    }

    @Test
    fun `detail invalidation clears in-flight aggregate selection`() = runTest(mainDispatcherRule.dispatcher) {
        val loaded = ReadDetailRow("device", "Loaded", "Author", "2026-05-03", 10L)
        val repository = repositoryMock(loaded)
        val detailChanges = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
        val selectionStarted = CompletableDeferred<Unit>()
        val releaseSelection = CompletableDeferred<Unit>()
        val staleSelection = setOf(loaded.selection)
        every { repository.observeDetailChanges() } returns detailChanges
        coEvery { repository.getDetailSelection(any(), any()) } coAnswers {
            withContext(NonCancellable) {
                selectionStarted.complete(Unit)
                releaseSelection.await()
                staleSelection
            }
        }
        val viewModel = newViewModel(repository)
        backgroundScope.launch { viewModel.uiState.collect() }
        awaitUiState(viewModel) { it.aggregateRows == listOf(loaded) }

        viewModel.selectAllRecords(DisplayMode.AGGREGATE)
        mainDispatcherRule.dispatcher.scheduler.runCurrent()
        withContext(Dispatchers.Default.limitedParallelism(1)) {
            withTimeout(5_000) { selectionStarted.await() }
        }

        detailChanges.emit(Unit)
        awaitUiState(viewModel) { !it.isSelectionMode && it.selectedRecords.isEmpty() }

        releaseSelection.complete(Unit)
        mainDispatcherRule.dispatcher.scheduler.advanceUntilIdle()
        assertTrue(viewModel.uiState.value.selectedRecords.isEmpty())
    }

    @Test
    fun `user cancel stops in-flight aggregate selection query`() = runTest(mainDispatcherRule.dispatcher) {
        val loaded = ReadDetailRow("device", "Loaded", "Author", "2026-05-03", 10L)
        val repository = repositoryMock(loaded)
        val selectionStarted = CompletableDeferred<Unit>()
        val selectionCancelled = CompletableDeferred<Unit>()
        coEvery { repository.getDetailSelection(any(), any()) } coAnswers {
            try {
                selectionStarted.complete(Unit)
                awaitCancellation()
            } catch (error: CancellationException) {
                selectionCancelled.complete(Unit)
                throw error
            }
        }
        val viewModel = newViewModel(repository)
        backgroundScope.launch { viewModel.uiState.collect() }
        awaitUiState(viewModel) { it.aggregateRows == listOf(loaded) }

        viewModel.selectAllRecords(DisplayMode.AGGREGATE)
        mainDispatcherRule.dispatcher.scheduler.runCurrent()
        withContext(Dispatchers.Default.limitedParallelism(1)) {
            withTimeout(5_000) { selectionStarted.await() }
        }

        viewModel.exitSelectionMode()
        withContext(Dispatchers.Default.limitedParallelism(1)) {
            withTimeout(5_000) { selectionCancelled.await() }
        }
        assertTrue(viewModel.uiState.value.selectedRecords.isEmpty())
    }

    @Test
    fun `pause stops in-flight aggregate selection query`() = runTest(mainDispatcherRule.dispatcher) {
        val loaded = ReadDetailRow("device", "Loaded", "Author", "2026-05-03", 10L)
        val repository = repositoryMock(loaded)
        val selectionStarted = CompletableDeferred<Unit>()
        val selectionCancelled = CompletableDeferred<Unit>()
        coEvery { repository.getDetailSelection(any(), any()) } coAnswers {
            try {
                selectionStarted.complete(Unit)
                awaitCancellation()
            } catch (error: CancellationException) {
                selectionCancelled.complete(Unit)
                throw error
            }
        }
        val viewModel = newViewModel(repository)
        backgroundScope.launch { viewModel.uiState.collect() }
        awaitUiState(viewModel) { it.aggregateRows == listOf(loaded) }

        viewModel.selectAllRecords(DisplayMode.AGGREGATE)
        mainDispatcherRule.dispatcher.scheduler.runCurrent()
        withContext(Dispatchers.Default.limitedParallelism(1)) {
            withTimeout(5_000) { selectionStarted.await() }
        }

        viewModel.onPause()
        withContext(Dispatchers.Default.limitedParallelism(1)) {
            withTimeout(5_000) { selectionCancelled.await() }
        }
        assertTrue(viewModel.uiState.value.selectedRecords.isEmpty())
    }

    @Test
    fun `observers are idempotent and follow resumed lifecycle`() = runTest(mainDispatcherRule.dispatcher) {
        val repository = repositoryMock(ReadDetailRow("device", "Loaded", "Author", "2026-05-03", 10L))
        val detailStarts = AtomicInteger()
        val sessionStarts = AtomicInteger()
        val detailStops = AtomicInteger()
        val sessionStops = AtomicInteger()
        every { repository.observeDetailChanges() } returns flow {
            detailStarts.incrementAndGet()
            try {
                awaitCancellation()
            } finally {
                detailStops.incrementAndGet()
            }
        }
        every { repository.observeSessionChanges() } returns flow {
            sessionStarts.incrementAndGet()
            try {
                awaitCancellation()
            } finally {
                sessionStops.incrementAndGet()
            }
        }
        val viewModel = ReadRecordViewModel(
            repository = repository,
            bookRepository = mockk<ReadRecordMetadataGateway>(relaxed = true),
            initialDisplayMode = DisplayMode.AGGREGATE,
        )

        viewModel.onResume()
        viewModel.onResume()
        mainDispatcherRule.dispatcher.scheduler.runCurrent()
        assertEquals(1, detailStarts.get())
        assertEquals(1, sessionStarts.get())

        viewModel.onPause()
        viewModel.onPause()
        mainDispatcherRule.dispatcher.scheduler.runCurrent()
        assertEquals(1, detailStops.get())
        assertEquals(1, sessionStops.get())

        viewModel.onResume()
        mainDispatcherRule.dispatcher.scheduler.runCurrent()
        assertEquals(2, detailStarts.get())
        assertEquals(2, sessionStarts.get())
        viewModel.onPause()
        mainDispatcherRule.dispatcher.scheduler.runCurrent()
    }

    // 在真实调度器上计时，显式推进 Main 测试队列，等待最终发布的 UI 状态。
    private suspend fun awaitUiState(
        viewModel: ReadRecordViewModel,
        predicate: (ReadRecordUiState) -> Boolean,
    ): ReadRecordUiState = withContext(Dispatchers.Default.limitedParallelism(1)) {
        withTimeout(5_000) {
            while (true) {
                val state = viewModel.uiState.value
                if (predicate(state)) return@withTimeout state
                withContext(mainDispatcherRule.dispatcher) {
                    mainDispatcherRule.dispatcher.scheduler.runCurrent()
                }
                delay(1)
            }
            @Suppress("UNREACHABLE_CODE")
            error("超时前未达到预期的阅读记录状态")
        }
    }

    private fun newViewModel(
        repository: ReadRecordRepository,
    ): ReadRecordViewModel = ReadRecordViewModel(
        repository = repository,
        bookRepository = mockk<ReadRecordMetadataGateway>(relaxed = true),
        initialDisplayMode = DisplayMode.AGGREGATE,
    ).also { it.onResume() }

    private fun repositoryMock(loaded: ReadDetailRow): ReadRecordRepository = mockk<ReadRecordRepository>().also { repository ->
        every { repository.observeSessionChanges() } returns emptyFlow()
        every { repository.observeDetailChanges() } returns emptyFlow()
        every { repository.getTotalReadTime() } returns flowOf(0L)
        every { repository.getDailyStats() } returns flowOf(emptyList())
        every { repository.getReadTimeByDate(any()) } returns flowOf(0L)
        every { repository.getBookCountByDate(any()) } returns flowOf(0)
        every { repository.getRecordsWithDetailTime(any()) } returns flowOf(emptyList())
        every { repository.getRecordsByDate(any(), any()) } returns flowOf(emptyList())
        coEvery { repository.loadDetailsPage(any(), any(), any(), any()) } returns ReadDetailPage(
            rows = listOf(loaded),
            dayTotals = mapOf(loaded.date to loaded.readTime),
        )
    }
}
