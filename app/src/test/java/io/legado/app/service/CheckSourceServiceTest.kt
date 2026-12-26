package io.legado.app.service

import app.cash.turbine.test
import io.legado.app.constant.EventBus
import io.legado.app.constant.IntentAction
import io.legado.app.data.dao.mergeCheckSourceResult
import io.legado.app.data.entities.BookSource
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Test

class CheckSourceServiceTest {
    @Test
    fun `source batches load on demand and preserve selection order across boundaries`() = runTest {
        val ids = List(65) { "$it" }
        val queries = mutableListOf<Int>()
        val sources = checkSourceFlow(ids) { batch ->
            queries += batch.size
            batch.reversed().map { BookSource(bookSourceUrl = it) }
        }
        sources.take(1).test {
            assertEquals("0", awaitItem().bookSourceUrl)
            awaitComplete()
        }
        assertEquals(listOf(32), queries)
        queries.clear()
        sources.test {
            for (id in ids) assertEquals(id, awaitItem().bookSourceUrl)
            awaitComplete()
        }
        assertEquals(listOf(32, 32, 1), queries)
    }

    @Test
    fun `missing rows are skipped and repeated urls get independent mutable sources`() = runTest {
        checkSourceFlow(listOf("b", "missing", "a", "b")) {
            listOf(BookSource("a"), BookSource("b", mainJs = "script"))
        }.test {
            val first = awaitItem()
            assertEquals("b", first.bookSourceUrl)
            first.bookSourceGroup = "校验超时"
            assertEquals("a", awaitItem().bookSourceUrl)
            val repeated = awaitItem()
            assertNotSame(first, repeated)
            assertEquals("b", repeated.bookSourceUrl)
            assertEquals("script", repeated.mainJs)
            assertNull(repeated.bookSourceGroup)
            awaitComplete()
        }
    }

    @Test
    fun `check result merges only untouched fields into latest source`() {
        val beforeCheck = BookSource(
            bookSourceUrl = "url",
            bookSourceName = "预读名称",
            bookSourceGroup = "原分组",
            bookSourceComment = "原注释",
            respondTime = 180000L
        )
        val checked = beforeCheck.copy(
            bookSourceName = "校验期间旧名称",
            bookSourceGroup = "校验分组",
            bookSourceComment = "校验注释",
            respondTime = 120L
        )
        val current = beforeCheck.copy(
            bookSourceName = "用户新名称",
            bookSourceGroup = "用户新分组",
            enabled = false,
            respondTime = 240L
        )

        val merged = mergeCheckSourceResult(beforeCheck, checked, current)

        assertEquals("用户新名称", merged.bookSourceName)
        assertEquals("用户新分组", merged.bookSourceGroup)
        assertEquals("校验注释", merged.bookSourceComment)
        assertEquals(240L, merged.respondTime)
        assertEquals(false, merged.enabled)
        val edited = current.copy(bookSourceComment = "用户新注释")
        assertEquals("用户新注释", mergeCheckSourceResult(beforeCheck, checked, edited).bookSourceComment)
    }

    @Test
    fun `replaced rules must not inherit stale check results`() {
        val before = BookSource(bookSourceUrl = "url", mainJs = "old", respondTime = 100L)
        val checked = before.copy(bookSourceComment = "旧脚本异常", bookSourceGroup = "校验超时", respondTime = 500L)
        for (current in listOf(before.copy(mainJs = "new"), before.copy(searchUrl = "new"))) {
            val merged = mergeCheckSourceResult(before, checked, current)
            assertEquals(current.mainJs, merged.mainJs)
            assertEquals(current.searchUrl, merged.searchUrl)
            assertEquals(current.bookSourceGroup, merged.bookSourceGroup)
            assertEquals(current.bookSourceComment, merged.bookSourceComment)
            assertEquals(100L, merged.respondTime)
        }
    }

    @Test
    fun `check result updates fields that stayed unchanged during validation`() {
        val beforeCheck = BookSource(bookSourceGroup = null, bookSourceComment = null)
        val checked = beforeCheck.copy(
            bookSourceGroup = "校验超时",
            bookSourceComment = "// Error: timeout",
            respondTime = 50L
        )

        val merged = mergeCheckSourceResult(beforeCheck, checked, beforeCheck.copy())

        assertEquals("校验超时", merged.bookSourceGroup)
        assertEquals("// Error: timeout", merged.bookSourceComment)
        assertEquals(50L, merged.respondTime)
    }

    @Test
    fun `notification offers only the next valid control and acknowledges transitions once`() = runTest {
        val control = CheckSourceControl()
        assertEquals(IntentAction.pause, control.nextAction)
        assertNull(control.applyAction(IntentAction.resume))
        assertEquals(EventBus.CHECK_SOURCE_PAUSED, control.applyAction(IntentAction.pause))
        assertEquals(IntentAction.resume, control.nextAction)
        assertNull(control.applyAction(IntentAction.pause))
        val waiting = async(start = CoroutineStart.UNDISPATCHED) { control.awaitIfPaused() }
        assertFalse(waiting.isCompleted)
        assertEquals(EventBus.CHECK_SOURCE_RESUMED, control.applyAction(IntentAction.resume))
        waiting.await()
        assertEquals(IntentAction.pause, control.nextAction)
        assertNull(control.applyAction(IntentAction.resume))
    }
}
