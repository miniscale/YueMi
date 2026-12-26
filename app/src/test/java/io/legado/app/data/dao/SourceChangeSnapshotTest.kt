package io.legado.app.data.dao

import io.legado.app.data.entities.Book
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SourceChangeSnapshotTest {
    @Test
    fun sourceChangeRequiresBothTocVersionAndMappedProgress() {
        val previous = Book(bookUrl = "old", durChapterTime = 100)
        assertTrue(previous.copy().matchesSourceChangeSnapshot(previous))
        for (changed in listOf(
            previous.copy(durChapterIndex = 1), previous.copy(durChapterPos = 9),
            previous.copy(durChapterTime = 101), previous.copy(totalChapterNum = 4),
            previous.copy(origin = "another"),
        )) {
            assertFalse(changed.matchesSourceChangeSnapshot(previous))
        }
    }
}
