package io.legado.app.help.config

import java.io.File
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ReadConfigFileStoreTest {
    @get:Rule
    val folder = TemporaryFolder()

    @Test
    fun secondStagingWriteFailureDoesNotTouchEitherOriginal() {
        val directory = folder.newFolder()
        seed(directory)
        File(directory, "shareReadConfig.json.new").mkdir()
        assertThrows(IOException::class.java) {
            store(directory).save("new-read", "new-share")
        }
        assertPair(directory, "old-read", "old-share")
    }

    @Test
    fun stagingFailurePreservesBothFiles() {
        assertFailurePreservesPair("staged")
    }

    @Test
    fun secondPublicationFailureRestoresBothFiles() {
        assertFailurePreservesPair("firstPublished")
    }

    @Test
    fun interruptedPublicationIsRecoveredByNewStore() {
        val directory = folder.newFolder()
        seed(directory)
        val store = store(directory) { phase ->
            if (phase == "firstPublished") throw InterruptedSave()
        }
        assertThrows(InterruptedSave::class.java) { store.save("new-read", "new-share") }
        store(directory).recover()
        assertPair(directory, "old-read", "old-share")
    }

    @Test
    fun interruptedFirstSaveRestoresAbsenceOfBothFiles() {
        val directory = folder.newFolder()
        val store = store(directory) { phase ->
            if (phase == "firstPublished") throw InterruptedSave()
        }
        assertThrows(InterruptedSave::class.java) { store.save("new-read", "new-share") }
        store(directory).recover()
        assertEquals(false, File(directory, "readConfig.json").exists())
        assertEquals(false, File(directory, "shareReadConfig.json").exists())
    }

    @Test
    fun successfulSavePublishesPairAndSurvivesRecovery() {
        val directory = folder.newFolder()
        seed(directory)
        store(directory).save("new-read", "new-share")
        store(directory).recover()
        assertPair(directory, "new-read", "new-share")
    }

    private fun assertFailurePreservesPair(failingPhase: String) {
        val directory = folder.newFolder()
        seed(directory)
        val store = store(directory) { phase ->
            if (phase == failingPhase) throw IOException("Injected $phase failure")
        }
        assertThrows(IOException::class.java) { store.save("new-read", "new-share") }
        assertPair(directory, "old-read", "old-share")
        store(directory).recover()
        assertPair(directory, "old-read", "old-share")
    }

    // Windows 的 File.renameTo 不覆盖已有文件；用 JVM 原子移动适配相同的发布契约。
    private fun store(directory: File, checkpoint: (String) -> Unit = {}) = ReadConfigFileStore(
        directory,
        replace = { source, target ->
            java.nio.file.Files.move(
                source.toPath(), target.toPath(),
                java.nio.file.StandardCopyOption.ATOMIC_MOVE,
                java.nio.file.StandardCopyOption.REPLACE_EXISTING,
            )
        },
        checkpoint = checkpoint,
    )

    private fun seed(directory: File) {
        File(directory, "readConfig.json").writeText("old-read")
        File(directory, "shareReadConfig.json").writeText("old-share")
    }

    private fun assertPair(directory: File, read: String, share: String) {
        assertEquals(read, File(directory, "readConfig.json").readText())
        assertEquals(share, File(directory, "shareReadConfig.json").readText())
    }

    private class InterruptedSave : Error()
}
