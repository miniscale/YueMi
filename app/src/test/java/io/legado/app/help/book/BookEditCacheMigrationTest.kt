package io.legado.app.help.book

import java.io.File
import java.io.IOException
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class BookEditCacheMigrationTest {
    @get:Rule
    val folder = TemporaryFolder()

    @Test
    fun renameAndCompensationPreserveChapter() {
        val source = folder.newFolder("old")
        File(source, "chapter.txt").writeText("offline")
        val target = File(folder.root, "new")
        val undo = BookEditCacheMigration.move(source, target)
        assertFalse(source.exists())
        assertEquals("offline", File(target, "chapter.txt").readText())
        undo()
        assertFalse(target.exists())
        assertEquals("offline", File(source, "chapter.txt").readText())
    }

    @Test
    fun existingTargetIsNeverOverwritten() {
        val source = folder.newFolder("old")
        val target = folder.newFolder("new")
        File(source, "chapter.txt").writeText("old chapter")
        File(target, "chapter.txt").writeText("other chapter")
        assertThrows(IOException::class.java) { BookEditCacheMigration.move(source, target) }
        assertEquals("old chapter", File(source, "chapter.txt").readText())
        assertEquals("other chapter", File(target, "chapter.txt").readText())
    }

    @Test
    fun invalidationFailureRestoresSourceBeforeRethrow() {
        val source = folder.newFolder("old")
        val target = File(folder.root, "new")
        File(source, "chapter.txt").writeText("offline")
        var calls = 0
        assertThrows(IOException::class.java) {
            BookEditCacheMigration.move(source, target, invalidate = {
                if (calls++ == 0) throw IOException("injected invalidation failure")
            })
        }
        assertFalse(target.exists())
        assertEquals("offline", File(source, "chapter.txt").readText())
    }

    @Test
    fun releaseFailureDoesNotMoveSource() {
        val source = folder.newFolder("old")
        val target = File(folder.root, "new")
        assertThrows(IOException::class.java) {
            BookEditCacheMigration.move(source, target, release = { throw IOException("release failed") })
        }
        assertTrue(source.exists())
        assertFalse(target.exists())
    }

    @Test
    fun absentCacheAndUnchangedNameAreNoOps() {
        val source = File(folder.root, "absent")
        val target = File(folder.root, "new")
        BookEditCacheMigration.move(source, target)()
        BookEditCacheMigration.move(source, source)()
        assertFalse(source.exists())
        assertFalse(target.exists())
    }
}
