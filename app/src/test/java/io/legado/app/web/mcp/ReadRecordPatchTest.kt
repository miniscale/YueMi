package io.legado.app.web.mcp

import com.google.gson.JsonParser
import io.legado.app.data.dao.ReadRecordDao
import io.legado.app.data.entities.readRecord.ReadRecord
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ReadRecordPatchTest {
    @Test
    fun `patch reads after transaction acquisition and preserves the latest accumulated time`() = runTest {
        val dao = mockk<ReadRecordDao>()
        var inTransaction = false
        var latest = ReadRecord(deviceId = "d", bookName = "n", bookAuthor = "a", readTime = 100)
        coEvery { dao.getReadRecord("d", "n", "a") } coAnswers {
            assertTrue(inTransaction)
            latest
        }
        coEvery { dao.insert(any()) } coAnswers {
            assertTrue(inTransaction)
            latest = firstArg<Array<ReadRecord>>().single()
        }
        val arguments = JsonParser.parseString("""{"record":{"device_id":"d","book_name":"n","book_author":"a","dur_chapter_title":"新章"}}""").asJsonObject
        BookshelfMcpTools.upsertReadRecord(arguments, dao, { block ->
            // 模拟等待数据库写锁时，阅读器已经提交了新的累计时长。
            latest = latest.copy(readTime = 200)
            inTransaction = true
            try { block() } finally { inTransaction = false }
        }, { "d" })
        assertEquals(200L, latest.readTime)
        assertEquals("新章", latest.durChapterTitle)
    }
}
