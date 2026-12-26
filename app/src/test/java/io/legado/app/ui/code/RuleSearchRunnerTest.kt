package io.legado.app.ui.code

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class RuleSearchRunnerTest {
    @Test
    fun imeReplacesDebounceAndOnlySearchesOnce() = runTest {
        val calls = mutableListOf<String>()
        val runner = RuleSearchRunner(this, { calls.add(it); it }, {}, {})
        runner.submit("  same  ", 300)
        advanceTimeBy(100)
        runner.submit("same")
        runCurrent()
        assertEquals(listOf("same"), calls)
        advanceTimeBy(400)
        assertEquals(listOf("same"), calls)
    }

    @Test
    fun clearingInputRejectsLateImeResult() = runTest {
        val events = mutableListOf<String>()
        val finish = CompletableDeferred<Unit>()
        val runner = RuleSearchRunner(this, { query ->
            events.add("start:$query")
            withContext(NonCancellable) { finish.await() }
            query
        }, { events.add(it) }, { events.add("clear") })
        runner.submit("old")
        runCurrent()
        runner.submit("  ", 300)
        finish.complete(Unit)
        runCurrent()
        assertEquals(listOf("start:old", "clear"), events)
    }

    @Test
    fun repeatedQueryDoesNotAcceptResultFromEarlierRequest() = runTest {
        val results = mutableListOf<String>()
        val finish = CompletableDeferred<Unit>()
        var calls = 0
        val runner = RuleSearchRunner(this, { query ->
            val id = ++calls
            if (id == 1) withContext(NonCancellable) { finish.await() }
            "$query:$id"
        }, { results.add(it) }, {})
        runner.submit("a", 300)
        advanceTimeBy(301)
        runner.submit("b", 300)
        runner.submit("a")
        runCurrent()
        finish.complete(Unit)
        runCurrent()
        assertEquals(listOf("a:2"), results)
    }
}
