package io.legado.app.help.storage

import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.io.IOException
import java.io.OutputStream

class BackupPublicationFailureTest {
    @Test fun overwriteFailurePreservesPreviousArchive() {
        withStore { source, target, store ->
            val failing = object : BackupPublication.Store<File> by store {
                override fun write(node: File): OutputStream = object : OutputStream() {
                    private val output = store.write(node)
                    override fun write(value: Int) { output.write(value); throw IOException("disk full") }
                    override fun close() = output.close()
                }
            }
            assertThrows(IOException::class.java) { BackupPublication.publish(source, target.name, failing) }
            assertEquals("old valid archive", target.readText())
        }
    }

    @Test fun createFailureKeepsPreviousArchive() {
        withStore { source, target, store ->
            val failing = object : BackupPublication.Store<File> by store {
                override fun create(name: String): File = throw IOException("provider create failed")
            }
            assertThrows(IOException::class.java) { BackupPublication.publish(source, target.name, failing) }
            assertEquals("old valid archive", target.readText())
        }
    }

    @Test fun publishRenameFailureRestoresOldName() {
        withStore { source, target, store ->
            val failing = object : BackupPublication.Store<File> by store {
                override fun renameNoReplace(node: File, name: String): File {
                    if (node.name.endsWith(".part")) throw IOException("provider rename failed")
                    return store.renameNoReplace(node, name)
                }
            }
            assertThrows(IOException::class.java) { BackupPublication.publish(source, target.name, failing) }
            assertEquals("old valid archive", target.readText())
        }
    }

    @Test fun verifiedCopyReplacesOldArchive() {
        withStore { source, target, store ->
            BackupPublication.publish(source, target.name, store)
            assertEquals(source.readText(), target.readText())
            assertEquals(2, target.parentFile!!.listFiles()!!.size)
        }
    }

    @Test fun concurrentTargetSurvivesFailedPublishAndOldArchiveRemainsRecoverable() {
        withStore { source, target, store ->
            val failing = object : BackupPublication.Store<File> by store {
                override fun renameNoReplace(node: File, name: String): File {
                    if (node.name.endsWith(".part")) {
                        target.writeText("concurrent archive")
                        throw IOException("publish collision")
                    }
                    return store.renameNoReplace(node, name)
                }
            }
            assertThrows(IOException::class.java) { BackupPublication.publish(source, target.name, failing) }
            assertEquals("concurrent archive", target.readText())
            val recovery = target.parentFile!!.listFiles()!!.single { it.name.contains(".recovery-") }
            assertTrue(recovery.name.endsWith(".zip"))
            assertEquals("old valid archive", recovery.readText())
            assertFalse(target.parentFile!!.listFiles()!!.any { it.name.endsWith(".part") })
        }
    }

    @Test fun fileStoreDoesNotReplaceTargetCreatedAfterOldArchiveMoved() {
        withStore { source, target, store ->
            val racing = object : BackupPublication.Store<File> by store {
                override fun renameNoReplace(node: File, name: String): File {
                    if (node.name.endsWith(".part")) target.writeText("concurrent archive")
                    return store.renameNoReplace(node, name)
                }
            }
            assertThrows(IOException::class.java) {
                BackupPublication.publish(source, target.name, racing)
            }
            assertEquals("concurrent archive", target.readText())
            val recovery = target.parentFile!!.listFiles()!!.single { it.name.contains(".recovery-") }
            assertEquals("old valid archive", recovery.readText())
            assertFalse(target.parentFile!!.listFiles()!!.any { it.name.endsWith(".part") })
        }
    }

    @Test fun cleanupFailureIsReportedWithoutFailingSuccessfulPublication() {
        withStore { source, target, store ->
            val failures = mutableListOf<Exception>()
            val failing = object : BackupPublication.Store<File> by store {
                override fun delete(node: File) {
                    if (node.name.contains(".recovery-")) throw IOException("cleanup denied")
                    store.delete(node)
                }
            }
            BackupPublication.publish(source, target.name, failing, failures::add)
            assertEquals(source.readText(), target.readText())
            assertEquals("cleanup denied", failures.single().message)
        }
    }

    private fun withStore(block: (File, File, BackupPublication.Store<File>) -> Unit) {
        val dir = kotlin.io.path.createTempDirectory("backup-publication").toFile()
        try {
            val source = File(dir, "source").apply { writeText("new complete archive") }
            val target = File(dir, "backup-latest.zip").apply { writeText("old valid archive") }
            block(source, target, BackupPublication.FileStore(dir))
        } finally { dir.deleteRecursively() }
    }
}
