package io.legado.app.data.dao

import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class ReadHistoryDeletionTest {
    @Test
    fun `deletion keeps same-name other-author rows across all three tables`() = runTest {
        val statements = mockk<ReadRecordDao>()
        val first = "同名" to "甲"
        val second = "同名" to "乙"
        val summary = mutableSetOf(first, second)
        val details = mutableSetOf(first, second)
        val sessions = mutableSetOf(first, second)
        coEvery { statements.countHistoryByNameAndAuthor(any(), any()) } coAnswers {
            if ((firstArg<String>() to secondArg<String>()) in summary) 1 else 0
        }
        coEvery { statements.deleteByNameAndAuthor(any(), any()) } coAnswers {
            summary.remove(firstArg<String>() to secondArg<String>()); Unit
        }
        coEvery { statements.deleteHistoryDetailsByNameAndAuthor(any(), any()) } coAnswers {
            details.remove(firstArg<String>() to secondArg<String>()); Unit
        }
        coEvery { statements.deleteHistorySessionsByNameAndAuthor(any(), any()) } coAnswers {
            sessions.remove(firstArg<String>() to secondArg<String>()); Unit
        }
        val dao = object : ReadRecordDao by statements {
            override suspend fun deleteHistoryByNameAndAuthor(bookName: String, bookAuthor: String): Int =
                super<ReadRecordDao>.deleteHistoryByNameAndAuthor(bookName, bookAuthor)
        }
        assertEquals(1, dao.deleteHistoryByNameAndAuthor("同名", "甲"))
        assertEquals(setOf(second), summary)
        assertEquals(setOf(second), details)
        assertEquals(setOf(second), sessions)
        // 汇总缺失时仍需清除孤立明细，避免统计修复重建出已删除的作品。
        details.add(first); sessions.add(first)
        assertEquals(0, dao.deleteHistoryByNameAndAuthor("同名", "甲"))
        assertEquals(setOf(second), details)
        assertEquals(setOf(second), sessions)
    }
}
