package io.legado.app.help.coroutine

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
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.TimeoutException

/** 超时和父取消都必须按实际获取情况归还许可，不能泄漏或重复释放。 */
@OptIn(ExperimentalCoroutinesApi::class)
class CoroutinePermitTest {
    @Test
    fun `own timeout releases acquired permit exactly once`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val semaphore = Semaphore(1)
        var errors = 0
        var cleanups = 0
        val task = Coroutine.async(this, dispatcher, CoroutineStart.LAZY, dispatcher, semaphore) {
            delay(200)
        }.timeout(100).onError {
            assertTrue(it is TimeoutException)
            errors++
        }.onFinally { cleanups++ }
        task.start()
        runCurrent()
        assertEquals(0, semaphore.availablePermits)
        advanceUntilIdle()
        assertTrue(task.isCompleted)
        assertEquals(1, errors)
        assertEquals(1, cleanups)
        assertEquals(1, semaphore.availablePermits)
    }

    @Test
    fun `active parent cancellation releases permit without business error`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val parent = Job(coroutineContext[Job])
        val scope = CoroutineScope(coroutineContext + parent)
        val semaphore = Semaphore(1)
        var errors = 0
        var successes = 0
        val task = Coroutine.async(scope, dispatcher, CoroutineStart.LAZY, dispatcher, semaphore) {
            delay(200)
        }.timeout(100).onError { errors++ }.onSuccess { successes++ }
        task.start()
        runCurrent()
        assertEquals(0, semaphore.availablePermits)
        parent.cancel()
        advanceUntilIdle()
        assertTrue(task.isCancelled)
        assertTrue(task.isCompleted)
        assertEquals(0, errors)
        assertEquals(0, successes)
        assertEquals(1, semaphore.availablePermits)
    }

    @Test
    fun `waiting cancellation does not release unacquired permit`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val parent = Job(coroutineContext[Job])
        val scope = CoroutineScope(coroutineContext + parent)
        val semaphore = Semaphore(1)
        semaphore.acquire()
        var executed = false
        var errors = 0
        val task = Coroutine.async(scope, dispatcher, CoroutineStart.LAZY, dispatcher, semaphore) {
            executed = true
        }.onError { errors++ }
        task.start()
        runCurrent()
        parent.cancel()
        advanceUntilIdle()
        assertTrue(task.isCancelled)
        assertTrue(task.isCompleted)
        assertFalse(executed)
        assertEquals(0, errors)
        assertEquals(0, semaphore.availablePermits)
        semaphore.release()
        assertEquals(1, semaphore.availablePermits)
    }
}
