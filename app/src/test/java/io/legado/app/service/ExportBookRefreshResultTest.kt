package io.legado.app.service

import io.legado.app.data.entities.Book
import org.junit.Assert.assertSame
import org.junit.Test

class ExportBookRefreshResultTest {
    @Test
    fun chapterRefreshKeepsOriginalWhenUnchangedAndUsesParsedBookWhenUpdated() {
        val original = Book(bookUrl = "book", name = "旧书名", totalChapterNum = 1)
        val parsed = original.copy(name = "新书名", totalChapterNum = 2)

        assertSame(original, chapterRefreshResult(original, null))
        assertSame(parsed, chapterRefreshResult(original, parsed))
    }
}
