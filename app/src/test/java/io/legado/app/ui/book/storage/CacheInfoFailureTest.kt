package io.legado.app.ui.book.storage

import app.cash.turbine.test
import io.legado.app.MainDispatcherRule
import io.legado.app.data.entities.Book
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class CacheInfoFailureTest {
    @get:Rule val main = MainDispatcherRule(StandardTestDispatcher())

    @Test
    fun `单书失败可见且重试只计算未完成项`() = runTest {
        var fail = true
        val calls = mutableListOf<String>()
        val vm = CacheManageViewModel(
            loadItemsOverride = { listOf(item("bad"), item("good"), item("third"), item("fourth"), item("next-batch")) },
            cacheInfoOverride = {
                calls.add(it.book.bookUrl)
                if (it.book.bookUrl == "bad" && fail) error("database unavailable")
                1 to 42L
            },
            ioDispatcher = StandardTestDispatcher(testScheduler),
            logFailure = { _, _ -> },
        )
        advanceUntilIdle()
        vm.uiState.test {
            val state = awaitItem()
            assertEquals("database unavailable", state.items[0].storageError)
            assertTrue(state.items[1].storageCalculated)
            assertTrue(state.items.last().storageCalculated)
            cancelAndIgnoreRemainingEvents()
        }
        fail = false
        vm.retryCacheInfo()
        advanceUntilIdle()
        assertTrue(vm.uiState.value.items.all { it.storageCalculated && it.storageError == null })
        assertEquals(1, calls.count { it == "good" })
    }

    @Test
    fun `取消不变为失败且旧模式不能覆盖新列表`() = runTest {
        val gate = CompletableDeferred<Unit>()
        val vm = CacheManageViewModel(
            loadItemsOverride = { listOf(item(it.name, it)) },
            cacheInfoOverride = {
                if (it.mode == CacheManageMode.BOOK) gate.await()
                2 to 20L
            },
            ioDispatcher = StandardTestDispatcher(testScheduler),
            logFailure = { _, _ -> fail("取消不得作为失败记录") },
        )
        runCurrent()
        vm.switchMode(CacheManageMode.AUDIO)
        gate.complete(Unit)
        advanceUntilIdle()
        assertEquals(CacheManageMode.AUDIO, vm.uiState.value.items.single().mode)
        assertNull(vm.uiState.value.items.single().storageError)
    }

    @Test
    fun `统计取消异常不记作单书失败`() = runTest {
        val vm = CacheManageViewModel(
            loadItemsOverride = { listOf(item("cancel")) },
            cacheInfoOverride = { throw CancellationException("cancel statistics") },
            ioDispatcher = StandardTestDispatcher(testScheduler),
            logFailure = { _, _ -> fail("取消不得记录为业务失败") },
        )
        advanceUntilIdle()
        assertNull(vm.uiState.value.items.single().storageError)
        assertFalse(vm.uiState.value.items.single().storageCalculated)
    }

    @Test
    fun `空搜索统计完成后向已有订阅者发布新列表快照`() = runTest {
        val gate = CompletableDeferred<Unit>()
        val vm = CacheManageViewModel(
            loadItemsOverride = { listOf(item("book")) },
            cacheInfoOverride = {
                gate.await()
                2 to 64L
            },
            ioDispatcher = StandardTestDispatcher(testScheduler),
            logFailure = { _, error -> fail("统计不应失败：${error.message}") },
        )
        runCurrent()

        vm.uiState.test {
            val initial = awaitItem()
            assertFalse(initial.items.single().storageCalculated)

            gate.complete(Unit)
            val updated = awaitItem()
            assertTrue(updated.items.single().storageCalculated)
            assertEquals(64L, updated.items.single().storageSizeBytes)
            assertFalse(initial.items.single().storageCalculated)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `同分类重新加载后旧统计不能覆盖新结果`() = runTest {
        val gate = CompletableDeferred<Unit>()
        var loads = 0
        val vm = CacheManageViewModel(
            loadItemsOverride = { listOf(item("version-${++loads}")) },
            cacheInfoOverride = {
                if (it.book.bookUrl == "version-1") {
                    kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) { gate.await() }
                    1 to 1L
                } else 2 to 2L
            },
            ioDispatcher = StandardTestDispatcher(testScheduler),
            logFailure = { _, _ -> fail("不应记录失败") },
        )
        runCurrent()
        vm.load()
        runCurrent()
        gate.complete(Unit)
        advanceUntilIdle()
        assertEquals("version-2", vm.uiState.value.items.single().book.bookUrl)
        assertEquals(2L, vm.uiState.value.items.single().storageSizeBytes)
    }

    private fun item(url: String, mode: CacheManageMode = CacheManageMode.BOOK) =
        CacheBookItem(Book(bookUrl = url), mode, 0, 2)
}
