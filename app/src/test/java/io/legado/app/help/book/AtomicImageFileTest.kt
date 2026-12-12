package io.legado.app.help.book

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.io.InputStream

class AtomicImageFileTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun readersKeepCompleteOldImageUntilNewImageIsReady() {
        val target = temp.newFile("image").apply { writeText("old") }
        val input = object : InputStream() {
            var read = false
            override fun read(): Int {
                assertEquals("old", target.readText())
                return if (read) -1 else 'N'.code.also { read = true }
            }
        }
        AtomicImageFile.write(target, input)
        assertEquals("N", target.readText())
        assertEquals(listOf("image"), temp.root.list()!!.toList())
    }

    @Test fun failedStreamPreservesOldImageAndRemovesStaging() {
        val target = temp.newFile("image").apply { writeText("old") }
        val input = object : InputStream() {
            override fun read(): Int = throw IOException("读取中断")
        }
        try {
            AtomicImageFile.write(target, input)
            error("应传播读取失败")
        } catch (_: IOException) {
            assertEquals("old", target.readText())
            assertEquals(1, temp.root.list()!!.size)
        }
    }

    @Test fun invalidDestinationDoesNotLeavePartialImage() {
        val target = File(temp.root, "parent/image")
        File(temp.root, "parent").writeText("not a directory")
        try {
            AtomicImageFile.write(target, "new".byteInputStream())
            error("应拒绝非法目标")
        } catch (_: IOException) {
            assertFalse(target.exists())
        }
    }
}
