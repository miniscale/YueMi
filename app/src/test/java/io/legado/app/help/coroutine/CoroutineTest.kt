package io.legado.app.help.coroutine

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.TimeoutException

@OptIn(ExperimentalCoroutinesApi::class)
class CoroutineTest {
    @Test
    fun `own timeout restores semaphore permit and runs finally once without success`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val semaphore = Semaphore(1)
        var entered = false
        var failure: Throwable? = null
        var errors = 0
        var successes = 0
        var cleanups = 0
        val task = Coroutine.async(this, dispatcher, CoroutineStart.LAZY, dispatcher, semaphore) {
            entered = true
            delay(200)
            "late"
        }.timeout(100).onSuccess { successes++ }.onError { failure = it; errors++ }
            .onFinally { cleanups++ }
        task.start()
        runCurrent()
        assertTrue(entered)
        assertEquals(0, semaphore.availablePermits)
        advanceUntilIdle()
        assertTrue(task.isCompleted)
        assertFalse(task.isCancelled)
        assertTrue(failure is TimeoutException)
        assertEquals(1, errors)
        assertEquals(0, successes)
        assertEquals(1, cleanups)
        assertEquals(1, semaphore.availablePermits)
        assertTrue(semaphore.tryAcquire())
        semaphore.release()
    }

    @Test
    fun `active parent scope cancellation restores permit and remains cancellation without error`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val parent = Job(coroutineContext[Job])
        val parentScope = CoroutineScope(coroutineContext + parent)
        val semaphore = Semaphore(1)
        var entered = false
        var errors = 0
        var successes = 0
        var cleanups = 0
        var completion: Throwable? = null
        val task = Coroutine.async(parentScope, dispatcher, CoroutineStart.LAZY, dispatcher, semaphore) {
            entered = true
            delay(200)
            "late"
        }.timeout(1000).onSuccess { successes++ }.onError { errors++ }
            // 只断言不挂起的收尾计数；不承诺取消后还能完成挂起清理。
            .onFinally { cleanups++ }
        task.invokeOnCompletion { completion = it }
        task.start()
        runCurrent()
        assertTrue(entered)
        assertEquals(0, semaphore.availablePermits)
        assertTrue(parent.isActive)
        parentScope.cancel()
        advanceUntilIdle()
        assertTrue(parent.isCancelled)
        assertTrue(task.isCompleted)
        assertTrue(task.isCancelled)
        assertTrue(completion is CancellationException)
        assertEquals(0, errors)
        assertEquals(0, successes)
        assertEquals(1, cleanups)
        assertEquals(1, semaphore.availablePermits)
        assertTrue(semaphore.tryAcquire())
        semaphore.release()
    }

    @Test
    fun `own timeout is an error and runs finally exactly once`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        var failure: Throwable? = null
        var successes = 0
        var cleanups = 0
        val task = Coroutine.async(this, dispatcher, CoroutineStart.LAZY, dispatcher) {
            delay(200)
            "late"
        }.timeout(100).onSuccess { successes++ }.onError { failure = it }
            .onFinally { cleanups++ }
        task.start()
        advanceUntilIdle()
        assertTrue(failure is TimeoutException)
        assertEquals(0, successes)
        assertEquals(1, cleanups)
        assertFalse(task.isCancelled)
    }

    @Test
    fun `parent timeout remains cancellation and never reports task error`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        var errors = 0
        var successes = 0
        var task: Coroutine<String>? = null
        try {
            withTimeout(50) {
                task = Coroutine.async(this, dispatcher, CoroutineStart.LAZY, dispatcher) {
                    delay(200)
                    "late"
                }.timeout(100).onError { errors++ }.onSuccess { successes++ }
                task.start()
                delay(300)
            }
        } catch (_: kotlinx.coroutines.TimeoutCancellationException) {
            // 父作用域的超时必须保持取消语义。
        }
        advanceUntilIdle()
        assertTrue(task!!.isCancelled)
        assertEquals(0, errors)
        assertEquals(0, successes)
    }

    @Test
    fun `nullable success is not mistaken for timeout`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        var delivered = false
        val task = Coroutine.async<String?>(this, dispatcher, CoroutineStart.LAZY, dispatcher) {
            null
        }.timeout(100).onSuccess { assertNull(it); delivered = true }
        task.start()
        advanceUntilIdle()
        assertTrue(delivered)
    }
}
