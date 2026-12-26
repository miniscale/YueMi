package io.legado.app.help.book

import io.legado.app.constant.BookType
import io.legado.app.data.entities.Book
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Test

class SourceChangeSnapshotTest {

    @Test
    fun webFileSnapshotRetainsParsedDataWithoutSharingMutableInputs() {
        val urls = mutableListOf("a.epub", "b.txt")
        val book = Book(type = BookType.webFile, readConfig = Book.ReadConfig(reverseToc = true)).apply {
            infoHtml = "详情"
            tocHtml = "目录"
            downloadUrls = urls
        }

        val target = book.snapshotForSourceChange()
        urls.clear()
        book.readConfig?.reverseToc = false

        assertNotSame(book, target)
        assertEquals(BookType.webFile, target.type)
        assertEquals(listOf("a.epub", "b.txt"), target.downloadUrls)
        assertEquals("详情", target.infoHtml)
        assertEquals("目录", target.tocHtml)
        assertEquals(true, target.readConfig?.reverseToc)
    }

    @Test
    fun shelfMigrationUsesPreviousConfigAndTargetDownloadsWithEmptyToc() {
        val previous = Book(readConfig = Book.ReadConfig(dailyChapters = 7))
        val target = Book(type = BookType.webFile).apply { downloadUrls = listOf("new.epub") }

        val migrated = previous.snapshotForSourceChange().migrateTo(target.snapshotForSourceChange(), emptyList())

        assertEquals(listOf("new.epub"), migrated.downloadUrls)
        assertEquals(7, migrated.readConfig?.dailyChapters)
        assertNotSame(previous.readConfig, migrated.readConfig)
    }

    @Test
    fun snapshotKeepsAbsentValuesNull() {
        val snapshot = Book().snapshotForSourceChange()

        assertNull(snapshot.readConfig)
        assertNull(snapshot.downloadUrls)
        assertNull(snapshot.infoHtml)
        assertNull(snapshot.tocHtml)
    }
}
