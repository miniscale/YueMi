package io.legado.app.ui.book.readRecord

import io.legado.app.domain.model.ReadTimelineRecord
import io.legado.app.domain.model.mergeTimelineSessions
import org.junit.Assert.assertEquals
import org.junit.Test

class ReadRecordTimelineTest {
    @Test
    fun mergeRetainsEveryOriginalIdAndLatestChapter() {
        val first = session(1, 1_000, 2_000)
        val second = session(2, 3_000, 4_000).copy(durChapterTitle = "第二章")
        val merged = mergeTimelineSessions(listOf(second, first)).single()

        assertEquals(listOf(1L, 2L), merged.members.map { it.id })
        assertEquals(listOf(first, second), merged.members)
        assertEquals(1_000L, merged.startTime)
        assertEquals(4_000L, merged.endTime)
        assertEquals("第二章", merged.durChapterTitle)
        assertEquals(20L, merged.session.words)
        assertEquals("device", merged.members.first().deviceId)
        assertEquals("book", merged.members.first().bookName)
        assertEquals("author", merged.members.first().bookAuthor)
        assertEquals(2_000L, merged.members.first().endTime)
        assertEquals(10L, merged.members.first().words)
    }

    @Test
    fun mergeKeepsDeviceAuthorAndGapBoundaries() {
        val first = session(1, 1_000, 2_000)
        val remote = session(2, 3_000, 4_000).copy(deviceId = "other")
        val author = session(3, 5_000, 6_000).copy(bookAuthor = "other")
        val later = session(4, 2_000_000, 2_001_000)

        assertEquals(4, mergeTimelineSessions(listOf(first, remote, author, later)).size)
    }

    @Test
    fun overlappingSessionsRetainExactIds() {
        val first = session(1, 1_000, 5_000)
        val second = session(2, 2_000, 3_000)
        val merged = mergeTimelineSessions(listOf(first, second)).single()
        assertEquals(listOf(1L, 2L), merged.members.map { it.id })
        assertEquals(5_000L, merged.endTime)
    }

    private fun session(id: Long, start: Long, end: Long) = ReadTimelineRecord(
        id = id,
        deviceId = "device",
        bookName = "book",
        bookAuthor = "author",
        startTime = start,
        endTime = end,
        words = 10,
    )
}
