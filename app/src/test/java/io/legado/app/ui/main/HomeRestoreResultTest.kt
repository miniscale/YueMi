package io.legado.app.ui.main

import app.cash.turbine.test
import io.legado.app.help.storage.RestoreItemResult
import io.legado.app.help.storage.RestoreItemStatus
import io.legado.app.help.storage.RestorePolicy
import io.legado.app.help.storage.RestoreResult
import io.legado.app.help.storage.RestoreSession
import io.legado.app.help.storage.RestoreStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class HomeRestoreResultTest {
    private val session = RestoreSession("source", "digest", null, RestorePolicy.Merge)
    private val partial = RestoreResult(listOf(
        RestoreItemResult("good", RestoreItemStatus.Success),
        RestoreItemResult("bad", RestoreItemStatus.Failure, IllegalStateException("broken item")),
    ), session)

    @Test fun `部分结果保留原会话_重试只执行失败项`() = runTest {
        val fixture = fixture()
        fixture.state.start { partial }
        runCurrent()
        fixture.result.test {
            assertSame(partial, awaitItem())
            assertSame(session, fixture.result.value!!.session)
            assertEquals(listOf("bad"), fixture.result.value!!.retryKeys)
            assertEquals("broken item", fixture.result.value!!.items.last().error!!.message)
            cancelAndIgnoreRemainingEvents()
        }
        val previous = fixture.result.value!!
        val executed = mutableListOf<String>()
        fixture.state.start {
            RestoreResult.run(previous.retryKeys, previous) { executed += it }
        }
        runCurrent()
        fixture.result.test {
            val result = awaitItem()!!
            assertEquals(listOf("bad"), executed)
            assertEquals(RestoreStatus.Complete, result.status)
            assertSame(session, result.session)
        }
        assertTrue(fixture.errors.isEmpty())
    }

    @Test fun `进行中重复点击不启动第二次任务_完成后可再次恢复`() = runTest {
        val fixture = fixture()
        val gate = CompletableDeferred<RestoreResult>()
        fixture.state.start { gate.await() }
        fixture.state.start { error("duplicate action must not run") }
        runCurrent()
        assertEquals(1, fixture.jobs.size)
        gate.complete(partial)
        runCurrent()
        fixture.state.start { partial }
        runCurrent()
        assertEquals(2, fixture.jobs.size)
        fixture.result.test { assertSame(partial, awaitItem()) }
    }

    @Test fun `初次异常可见_重试异常保留前一结果并释放互斥`() = runTest {
        val fixture = fixture()
        val failure = IllegalStateException("download failed")
        fixture.state.start { throw failure }
        runCurrent()
        fixture.result.test {
            val result = awaitItem()!!
            assertEquals(RestoreStatus.Failed, result.status)
            assertSame(failure, result.items.single().error)
        }
        fixture.state.start { partial }
        runCurrent()
        fixture.state.start { error("retry failed") }
        runCurrent()
        fixture.result.test { assertSame(partial, awaitItem()) }
        assertEquals(2, fixture.errors.size)
        fixture.state.dismiss()
        fixture.result.test { assertEquals(null, awaitItem()) }
        fixture.state.start { partial }
        runCurrent()
        fixture.result.test { assertSame(partial, awaitItem()) }
    }

    @Test fun `取消不记业务错误_保留上次结果且能再次恢复`() = runTest {
        val fixture = fixture()
        fixture.state.start { partial }
        runCurrent()
        val gate = CompletableDeferred<RestoreResult>()
        fixture.state.start { gate.await() }
        runCurrent()
        fixture.jobs.last().cancel(CancellationException("cancel restore"))
        runCurrent()
        assertTrue(fixture.jobs.last().isCancelled)
        assertTrue(fixture.errors.isEmpty())
        fixture.result.test { assertSame(partial, awaitItem()) }
        fixture.state.start { partial }
        runCurrent()
        assertFalse(fixture.jobs.last().isCancelled)
        fixture.result.test { assertSame(partial, awaitItem()) }
    }

    private class Fixture(
        val state: HomeRestoreState,
        val result: MutableStateFlow<RestoreResult?>,
        val jobs: MutableList<Job>,
        val errors: MutableList<Exception>,
    )

    private fun TestScope.fixture(): Fixture {
        val result = MutableStateFlow<RestoreResult?>(null)
        val jobs = mutableListOf<Job>()
        val errors = mutableListOf<Exception>()
        val state = HomeRestoreState(
            launchTask = { task -> jobs += launch { task() } },
            publish = { result.value = it },
            reportError = { errors += it },
            mainDispatcher = StandardTestDispatcher(testScheduler),
        )
        return Fixture(state, result, jobs, errors)
    }
}
