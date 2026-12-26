package io.legado.app.ui.book.import.local

import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import io.legado.app.model.localBook.processLocalFiles
import io.legado.app.utils.FileDoc
import io.legado.app.utils.delete
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ImportBookBatchTest {
    @Test
    fun `导入中一项抛错不影响后项 成功项上架且保留失败和后来勾选的项`() {
        val failed = book("same.txt")
        val imported = book("same.txt")
        val extra = book("extra.txt")
        val items = mutableListOf(failed, imported, extra)
        val selected = linkedSetOf(failed, imported)
        val error = SecurityException("无法读取文件信息")
        val result = processLocalFiles(selected.toList()) {
            if (it == failed) throw error
            true
        }
        selected.add(extra)
        selected.removeAll(result.succeeded)
        items.applySuccessfulBooks(result.succeeded, delete = false)

        assertEquals(listOf(failed to error), result.failures)
        assertEquals(setOf(imported), result.succeeded)
        assertEquals(listOf(false, true, false), items.map { it.isOnBookShelf })
        assertEquals(setOf(failed, extra), selected)
        assertTrue(imported in result.succeeded)
    }

    @Test
    fun `文档拒绝删除和抛出异常均留在列表 可继续处理其余文件并重试`() {
        val refused = documentBook(false)
        val denied = documentBook(true)
        val deleted = documentBook(true)
        val items = mutableListOf(refused, denied, deleted)
        val result = processLocalFiles(items) {
            if (it === denied) throw SecurityException()
            it.file.delete()
        }
        items.applySuccessfulBooks(result.succeeded, delete = true)

        assertEquals(listOf(refused, denied), items)
        assertEquals(items, result.failures.map { it.first })
        assertEquals(setOf(deleted), result.succeeded)
        val retry = processLocalFiles(items) { true }
        items.applySuccessfulBooks(retry.succeeded, delete = true)
        assertTrue(items.isEmpty())
    }

    @Test
    fun `全部失败无成功项且原列表不变`() {
        val items = mutableListOf(book("empty.txt"))
        val result = processLocalFiles(items) { throw IllegalStateException() }
        assertTrue(result.succeeded.isEmpty())
        assertEquals(1, result.failures.size)
        items.applySuccessfulBooks(result.succeeded, delete = false)
        assertFalse(items.single().isOnBookShelf)
    }

    @Test
    fun `取消直接上抛 不再处理下一个文件`() {
        val cancellation = CancellationException("cancel")
        val visited = mutableListOf<Int>()
        val thrown = assertThrows(CancellationException::class.java) {
            processLocalFiles(listOf(1, 2, 3)) {
                visited.add(it)
                if (it == 2) throw cancellation
                true
            }
        }
        assertSame(cancellation, thrown)
        assertEquals(listOf(1, 2), visited)
    }

    private fun book(name: String) = ImportBook(FileDoc(name, false, 1, 0, mockk<Uri>()), false)

    private fun documentBook(deleteResult: Boolean): ImportBook {
        val doc = mockk<DocumentFile>()
        every { doc.delete() } returns deleteResult
        val file = mockk<FileDoc>()
        every { file.asFile() } returns null
        every { file.asDocumentFile() } returns doc
        return ImportBook(file, false)
    }
}
