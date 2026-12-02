package io.legado.app.ui.config.navigationbar

import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files

class NavigationBarIconDraftTest {
    @Test
    fun cancelPreservesSavedBytesAndRejectsLateResult() = withDirectory { dir ->
        val saved = File(dir, "homepage_normal.png").apply { writeText("original") }
        val draft = NavigationBarIconDraft()
        val session = draft.begin()
        val replacement = copyNavigationBarIcon(dir, "png") { "new".byteInputStream() }
        assertTrue(draft.accept(session, replacement))
        draft.finish()
        assertEquals("original", saved.readText())
        assertFalse(replacement.exists())
        val late = copyNavigationBarIcon(dir, "png") { "late".byteInputStream() }
        draft.begin()
        assertFalse(draft.accept(session, late))
        assertFalse(late.exists())
    }

    @Test
    fun saveKeepsOnlyReferencedAssetsAndNextCancelCannotDeleteThem() = withDirectory { dir ->
        val draft = NavigationBarIconDraft()
        val session = draft.begin()
        val first = copyNavigationBarIcon(dir, "svg") { "first".byteInputStream() }
        val second = copyNavigationBarIcon(dir, "svg") { "second".byteInputStream() }
        assertNotEquals(first, second)
        draft.accept(session, first)
        draft.accept(session, second)
        assertTrue(draft.prepareSave(setOf(second.absolutePath)).persist { })
        draft.begin()
        draft.finish()
        assertFalse(first.exists())
        assertEquals("second", second.readText())
    }

    @Test
    fun copyFailureRemovesPartialFileAndPreservesExistingFile() = withDirectory { dir ->
        val original = File(dir, "homepage_normal.png").apply { writeText("original") }
        assertThrows(IOException::class.java) {
            copyNavigationBarIcon(dir, "png") {
                object : InputStream() {
                    var reads = 0
                    override fun read(): Int {
                        if (++reads > 4) throw IOException("provider failed")
                        return 1
                    }
                }
            }
        }
        assertEquals(listOf(original), dir.listFiles()!!.toList())
        assertEquals("original", original.readText())
    }

    @Test
    fun destroyBeforeSaveStartsCleansFilesAndNeverWrites() = withDirectory { dir ->
        val original = File(dir, "saved.png").apply { writeText("original") }
        val draft = NavigationBarIconDraft()
        val session = draft.begin()
        val selected = copyNavigationBarIcon(dir, "png") { "new".byteInputStream() }
        draft.accept(session, selected)
        val save = draft.prepareSave(setOf(selected.absolutePath))
        assertNull(draft.session)
        draft.close()
        assertFalse(selected.exists())
        assertFalse(save.persist { fail("a destroyed queued save must not write") })
        assertEquals("original", original.readText())
    }

    @Test
    fun failedPersistenceCleansOwnedAssetsAndRejectsLateSelection() = withDirectory { dir ->
        val original = File(dir, "saved.png").apply { writeText("original") }
        val draft = NavigationBarIconDraft()
        val session = draft.begin()
        val selected = copyNavigationBarIcon(dir, "png") { "new".byteInputStream() }
        draft.accept(session, selected)
        val save = draft.prepareSave(setOf(selected.absolutePath))
        assertTrue(selected.exists())
        assertThrows(IOException::class.java) { save.persist { throw IOException("save failed") } }
        assertFalse(selected.exists())
        assertEquals("original", original.readText())
        val late = copyNavigationBarIcon(dir, "png") { "late".byteInputStream() }
        assertFalse(draft.accept(session, late))
        assertFalse(late.exists())
        draft.close()
    }

    @Test
    fun cancellationDuringSaveCleansAssetsEvenAfterDestroy() = withDirectory { dir ->
        val draft = NavigationBarIconDraft()
        val session = draft.begin()
        val selected = copyNavigationBarIcon(dir, "png") { "new".byteInputStream() }
        draft.accept(session, selected)
        val save = draft.prepareSave(setOf(selected.absolutePath))
        assertThrows(java.util.concurrent.CancellationException::class.java) {
            save.persist {
                draft.close()
                assertTrue(selected.exists())
                throw java.util.concurrent.CancellationException("cancelled")
            }
        }
        assertFalse(selected.exists())
    }

    @Test
    fun destroyDuringSuccessfulWriteKeepsCommittedFile() = withDirectory { dir ->
        val draft = NavigationBarIconDraft()
        val session = draft.begin()
        val selected = copyNavigationBarIcon(dir, "png") { "new".byteInputStream() }
        draft.accept(session, selected)
        val save = draft.prepareSave(setOf(selected.absolutePath))
        assertTrue(save.persist {
            draft.close()
            assertTrue("an in-progress write still owns its file", selected.exists())
        })
        assertTrue("durable references must stay valid after destruction", selected.exists())
        assertFalse(save.persist { fail("a save can only write once") })
    }

    private fun withDirectory(block: (File) -> Unit) {
        val dir = Files.createTempDirectory("navbar-draft").toFile()
        try { block(dir) } finally { dir.deleteRecursively() }
    }
}
