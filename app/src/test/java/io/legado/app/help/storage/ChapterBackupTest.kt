package io.legado.app.help.storage

import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.utils.GSON
import io.legado.app.utils.writeToOutputStream
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.IOException

class ChapterBackupTest {
    @get:Rule val folder = TemporaryFolder()
    private val target get() = folder.root.resolve("bookChapter.json")
    private val books = listOf(Book(bookUrl = "b"), Book(bookUrl = "a"))

    @Test fun writesEachBookBeforeLoadingNextWithOriginalArrayEncoding() = runTest {
        val first = BookChapter(url = "1", bookUrl = "b", index = 2, title = "卷一<&>\n", isVolume = true)
        val next = BookChapter(url = "2", bookUrl = "b", index = 5, title = "第二章", start = 42L)
        val last = BookChapter(url = "3", bookUrl = "a", index = 0, title = "末章", variable = "{}")
        val expected = ByteArrayOutputStream().also {
            GSON.writeToOutputStream(it, listOf(first, next, last))
        }.toByteArray()
        val order = mutableListOf<String>()
        val count = writeChapterBackup(target, listOf(Book(bookUrl = "empty")) + books) { url ->
            order += url
            when (url) {
                "empty" -> emptyList()
                "b" -> listOf(first, next)
                else -> {
                    // 若聚齐全部书后才序列化，前一本已交付的对象会被这次修改污染。
                    next.title = "不应写入"
                    listOf(last)
                }
            }
        }

        assertEquals(listOf("empty", "b", "a"), order)
        assertEquals(3, count)
        assertArrayEquals(expected, target.readBytes())
        assertEquals(listOf(target), folder.root.listFiles()!!.toList())
    }

    @Test fun noChaptersDoesNotCreateAnyFile() = runTest {
        assertEquals(0, writeChapterBackup(target, emptyList()) { error("不应查询") })
        assertEquals(0, writeChapterBackup(target, books) { emptyList() })
        assertTrue(folder.root.listFiles()!!.isEmpty())
    }

    @Test fun failedSecondBookLeavesNoPartialArray() = runTest {
        val failure = runCatching {
            writeChapterBackup(target, books) { url ->
                if (url == "a") throw IOException("读取失败")
                listOf(BookChapter(bookUrl = url))
            }
        }.exceptionOrNull()

        assertTrue(failure is IOException)
        assertTrue(folder.root.listFiles()!!.isEmpty())
    }

    @Test fun cancellationDuringChapterStopsIterationAndCleansUp() = runTest {
        var readPastCancellation = false
        val job = launch {
            writeChapterBackup(target, books) { url ->
                object : AbstractList<BookChapter>() {
                    override val size = 3
                    override fun get(index: Int): BookChapter {
                        if (index == 1) cancel()
                        if (index > 1 || url == "a") readPastCancellation = true
                        return BookChapter(bookUrl = url, index = index)
                    }
                }
            }
        }
        job.join()

        assertTrue(job.isCancelled)
        assertFalse(readPastCancellation)
        assertTrue(folder.root.listFiles()!!.isEmpty())
    }
}
