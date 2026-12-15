package io.legado.app.help.book

import java.io.IOException
import org.junit.Assert.*
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.Rule

class OfflineTextTest {
    @get:Rule val dir = TemporaryFolder()

    @Test fun retryEmptyFileAfterFullDisk() {
        val target = dir.newFile("chapter.nb")
        assertFalse(target.usableChapter())
        val failure = IOException("full")
        assertSame(failure, runCatching { target.commitChapter { it.writeText("half"); throw failure } }.exceptionOrNull())
        assertFalse(target.usableChapter())
        target.commitChapter { it.writeText("complete") }
        assertTrue(target.usableChapter())
        assertEquals("complete", target.readText())
        assertEquals(1, dir.root.listFiles()!!.size)
    }
}
