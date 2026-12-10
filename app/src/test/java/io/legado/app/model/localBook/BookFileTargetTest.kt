package io.legado.app.model.localBook

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class BookFileTargetTest {
    @get:Rule
    val folder = TemporaryFolder()

    @Test
    fun invalidNamesAreRejectedBeforeAnyFileIsTouched() {
        val root = folder.newFolder("books")
        val outside = folder.newFile("outside.txt").apply { writeText("original") }
        val names = listOf("", " ", ".", "..", "../outside.txt", "sub/book.txt",
            "sub\\book.txt", "/outside.txt", "C:\\outside.txt", "C:outside.txt", "a\u0000.txt",
            "a\n.txt", "a\u007f.txt", "a\u0085.txt")
        for (name in names) {
            assertThrows("Must reject filename", IllegalArgumentException::class.java) {
                BookFileTarget.resolve(root, name)
            }
        }
        assertEquals("original", outside.readText())
        assertEquals(0, root.listFiles()!!.size)
    }

    @Test
    fun ordinaryNamesPreserveSpellingAndExistingOverwrite() {
        val root = folder.newFolder("books")
        val name = "中文 book (1).txt"
        val target = BookFileTarget.resolve(root, name)
        assertEquals(File(root.canonicalFile, name), target)
        assertFalse(target.exists())
        target.writeText("long original content")
        BookFileTarget.resolve(root, name).outputStream().use { it.write("new".toByteArray()) }
        assertEquals("new", target.readText())
    }

    @Test
    fun canonicalTargetOutsideRootIsRejected() {
        val root = folder.newFolder("books")
        val outside = folder.newFile("outside.txt").apply { writeText("original") }
        // 用可控 File 替身模拟 canonical 解析后的符号链接目标，不依赖 Windows 链接权限。
        val redirectedTarget = object : File(root, "book.txt") {
            override fun getCanonicalFile(): File = outside.canonicalFile
        }
        assertThrows(SecurityException::class.java) {
            BookFileTarget.requireChild(root.canonicalFile, redirectedTarget)
        }
        assertEquals("original", outside.readText())
    }

    @Test
    fun canonicalRootAliasIsAllowed() {
        val root = folder.newFolder("books")
        val alias = File(root, "../books")
        assertEquals(File(root.canonicalFile, "book.txt"), BookFileTarget.resolve(alias, "book.txt"))
    }
}
