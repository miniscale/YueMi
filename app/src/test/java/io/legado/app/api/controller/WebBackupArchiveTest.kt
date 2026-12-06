package io.legado.app.api.controller

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

class WebBackupArchiveTest {
    private fun archive(dir: File, value: String): File = File.createTempFile("backup-", ".zip", dir).also {
        ZipOutputStream(it.outputStream()).use { zip ->
            zip.putNextEntry(ZipEntry("payload"))
            zip.write(value.toByteArray())
            zip.closeEntry()
        }
    }

    @Test
    fun completedAThenStartedBBeforeOpeningAIsStable() {
        val dir = Files.createTempDirectory("backup-test").toFile()
        try {
            val a = WebBackupArchive()
            a.retain()
            a.retain()
            val fileA = archive(dir, "A")
            a.complete(fileA)
            val bStarted = CountDownLatch(1)
            val failure = AtomicReference<Throwable?>()
            val thread = Thread {
                try {
                    val b = WebBackupArchive()
                    b.retain()
                    b.complete(archive(dir, "B"))
                    bStarted.countDown()
                    b.openStream().use { stream ->
                        val zip = ZipInputStream(stream)
                        assertEquals("payload", zip.nextEntry.name)
                        assertEquals("B", zip.readBytes().toString(Charsets.UTF_8))
                    }
                } catch (error: Throwable) {
                    failure.set(error)
                    bStarted.countDown()
                }
            }
            thread.start()
            assertTrue(bStarted.await(5, TimeUnit.SECONDS))
            repeat(2) {
                a.openStream().use { stream ->
                    val zip = ZipInputStream(stream)
                    assertEquals("payload", zip.nextEntry.name)
                    assertEquals("A", zip.readBytes().toString(Charsets.UTF_8))
                }
                assertEquals(it == 0, fileA.exists())
            }
            thread.join(5000)
            assertFalse(thread.isAlive)
            failure.get()?.let { throw AssertionError("任务 B 失败", it) }
            assertTrue(dir.listFiles()!!.isEmpty())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun timedOutWaiterAndCancelledResponseReleaseFiles() {
        val dir = Files.createTempDirectory("backup-test").toFile()
        try {
            val timedOut = WebBackupArchive()
            timedOut.retain()
            timedOut.release()
            val abandoned = archive(dir, "timeout")
            timedOut.complete(abandoned)
            assertFalse(abandoned.exists())
            val cancelled = WebBackupArchive()
            cancelled.retain()
            val file = archive(dir, "cancel")
            cancelled.complete(file)
            val stream = cancelled.openStream()
            stream.close()
            stream.close()
            assertFalse(file.exists())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun openFailureAndFailedTaskReleaseTheirReservations() {
        val dir = Files.createTempDirectory("backup-test").toFile()
        try {
            val task = WebBackupArchive()
            task.retain()
            task.complete(File(dir, "missing.zip"))
            assertThrows(IllegalStateException::class.java) { task.openStream() }
            task.release()
            val failed = WebBackupArchive()
            failed.retain()
            failed.complete(null)
            failed.release()
            assertTrue(dir.listFiles()!!.isEmpty())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun responseExceptionAndOneTimedOutWaiterDoNotLeakOrDeleteAnotherResponse() {
        val dir = Files.createTempDirectory("backup-test").toFile()
        try {
            val task = WebBackupArchive()
            repeat(3) { task.retain() }
            task.release()
            val file = archive(dir, "shared")
            task.complete(file)
            assertThrows(IOException::class.java) {
                task.openStream().use { throw IOException("模拟响应发送失败") }
            }
            assertTrue(file.exists())
            task.openStream().use { assertTrue(it.read() >= 0) }
            assertFalse(file.exists())
        } finally {
            dir.deleteRecursively()
        }
    }
}
