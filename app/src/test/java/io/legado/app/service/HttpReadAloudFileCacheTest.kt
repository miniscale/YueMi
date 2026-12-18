package io.legado.app.service

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream

class HttpReadAloudFileCacheTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test
    fun `publishes complete content only after closing input`() = runTest {
        val target = File(temporaryFolder.root, "speech.mp3")
        val bytes = byteArrayOf(1, 2, 3, 4)
        val input = TrackingInputStream(ByteArrayInputStream(bytes))
        var publishedAfterClose = false
        var temporaryName = ""

        val result = HttpReadAloudFileCache.writeAtomically(target, input) { temporary, destination ->
            publishedAfterClose = input.closed
            temporaryName = temporary.name
            temporary.renameTo(destination)
        }

        assertEquals(target, result)
        assertTrue(publishedAfterClose)
        assertFalse(temporaryName.endsWith(".mp3"))
        assertArrayEquals(bytes, target.readBytes())
        assertEquals(listOf("speech.mp3"), temporaryFolder.root.list()?.toList())
    }

    @Test
    fun `copy failure leaves no reusable cache and removes staging file`() = runTest {
        val target = File(temporaryFolder.root, "speech.mp3")
        val input = object : InputStream() {
            private var firstRead = true
            var closed = false

            override fun read(): Int = throw IOException("read failed")

            override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                if (firstRead) {
                    firstRead = false
                    buffer[offset] = 1
                    buffer[offset + 1] = 2
                    return 2
                }
                throw IOException("read failed after prefix")
            }

            override fun close() {
                closed = true
            }
        }

        val failure = runCatching {
            HttpReadAloudFileCache.writeAtomically(target, input)
        }.exceptionOrNull()

        assertTrue(failure is IOException)
        assertTrue(input.closed)
        assertFalse(HttpReadAloudFileCache.isReusable(target))
        assertEquals(emptyList<String>(), temporaryFolder.root.list()?.toList())
    }

    @Test
    fun `empty input is rejected and staging file is removed`() = runTest {
        val target = File(temporaryFolder.root, "speech.mp3")
        val input = TrackingInputStream(ByteArrayInputStream(byteArrayOf()))

        val failure = runCatching {
            HttpReadAloudFileCache.writeAtomically(target, input)
        }.exceptionOrNull()

        assertTrue(failure is IOException)
        assertTrue(input.closed)
        assertFalse(target.exists())
        assertFalse(HttpReadAloudFileCache.isReusable(target))
        assertEquals(emptyList<String>(), temporaryFolder.root.list()?.toList())
    }

    @Test
    fun `input close failure prevents publication and removes staging file`() = runTest {
        val target = File(temporaryFolder.root, "speech.mp3")
        val input = object : ByteArrayInputStream(byteArrayOf(1, 2, 3)) {
            override fun close() {
                throw IOException("close failed")
            }
        }

        val failure = runCatching {
            HttpReadAloudFileCache.writeAtomically(target, input)
        }.exceptionOrNull()

        assertTrue(failure is IOException)
        assertFalse(target.exists())
        assertFalse(HttpReadAloudFileCache.isReusable(target))
        assertEquals(emptyList<String>(), temporaryFolder.root.list()?.toList())
    }

    @Test
    fun `publish failure removes staging file and does not create target`() = runTest {
        val target = File(temporaryFolder.root, "speech.mp3")
        val input = TrackingInputStream(ByteArrayInputStream(byteArrayOf(1, 2, 3)))

        val failure = runCatching {
            HttpReadAloudFileCache.writeAtomically(target, input) { _, _ -> false }
        }.exceptionOrNull()

        assertTrue(failure is IOException)
        assertTrue(input.closed)
        assertFalse(target.exists())
        assertFalse(HttpReadAloudFileCache.isReusable(target))
        assertEquals(emptyList<String>(), temporaryFolder.root.list()?.toList())
    }

    @Test
    fun `existing nonempty cache is retained and input is closed`() = runTest {
        val target = File(temporaryFolder.root, "speech.mp3").apply { writeBytes(byteArrayOf(5, 6)) }
        val original = target.readBytes()
        val input = TrackingInputStream(ByteArrayInputStream(byteArrayOf(1, 2, 3)))

        val result = HttpReadAloudFileCache.writeAtomically(target, input) { _, _ ->
            throw AssertionError("existing complete cache must not be replaced")
        }

        assertEquals(target, result)
        assertTrue(input.closed)
        assertTrue(HttpReadAloudFileCache.isReusable(target))
        assertArrayEquals(original, target.readBytes())
        assertEquals(listOf("speech.mp3"), temporaryFolder.root.list()?.toList())
    }

    @Test
    fun `cancellation during copy removes staging file`() = runTest {
        val target = File(temporaryFolder.root, "speech.mp3")
        val input = object : InputStream() {
            var closed = false

            override fun read(): Int = throw CancellationException("cancelled")

            override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
                throw CancellationException("cancelled")

            override fun close() {
                closed = true
            }
        }

        val failure = runCatching {
            HttpReadAloudFileCache.writeAtomically(target, input)
        }.exceptionOrNull()

        assertTrue(failure is CancellationException)
        assertTrue(input.closed)
        assertFalse(target.exists())
        assertFalse(HttpReadAloudFileCache.isReusable(target))
        assertEquals(emptyList<String>(), temporaryFolder.root.list()?.toList())
    }

    @Test
    fun `zero length legacy cache is not reusable`() {
        val target = File(temporaryFolder.root, "speech.mp3").apply { createNewFile() }

        assertFalse(HttpReadAloudFileCache.isReusable(target))
    }

    @Test
    fun `default publisher replaces zero length legacy file`() = runTest {
        val target = File(temporaryFolder.root, "speech.mp3").apply { createNewFile() }
        val bytes = byteArrayOf(1, 2, 3)
        val input = TrackingInputStream(ByteArrayInputStream(bytes))

        HttpReadAloudFileCache.writeAtomically(target, input)

        assertTrue(input.closed)
        assertTrue(HttpReadAloudFileCache.isReusable(target))
        assertArrayEquals(bytes, target.readBytes())
        assertEquals(listOf("speech.mp3"), temporaryFolder.root.list()?.toList())
    }

    @Test
    fun `copy failure preserves existing nonempty cache`() = runTest {
        val target = File(temporaryFolder.root, "speech.mp3").apply { writeBytes(byteArrayOf(9, 8)) }
        val input = object : ByteArrayInputStream(byteArrayOf(1, 2, 3)) {
            override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                throw IOException("copy failed")
            }
        }

        val failure = runCatching {
            HttpReadAloudFileCache.writeAtomically(target, input)
        }.exceptionOrNull()

        assertTrue(failure is IOException)
        assertArrayEquals(byteArrayOf(9, 8), target.readBytes())
        assertEquals(listOf("speech.mp3"), temporaryFolder.root.list()?.toList())
    }

    @Test
    fun `publisher exception removes temporary file`() = runTest {
        val target = File(temporaryFolder.root, "speech.mp3")
        val input = TrackingInputStream(ByteArrayInputStream(byteArrayOf(1, 2, 3)))

        val failure = runCatching {
            HttpReadAloudFileCache.writeAtomically(target, input) { _, _ ->
                throw IOException("atomic move failed")
            }
        }.exceptionOrNull()

        assertTrue(failure is IOException)
        assertTrue(input.closed)
        assertFalse(target.exists())
        assertEquals(emptyList<String>(), temporaryFolder.root.list()?.toList())
    }

    @Test
    fun `staging cleanup failure is reported without masking copy failure`() = runTest {
        val target = File(temporaryFolder.root, "speech.mp3")
        val input = ByteArrayInputStream(byteArrayOf(1, 2, 3))
        var retainedTemporary: File? = null
        val reported = mutableListOf<File>()

        val failure = runCatching {
            HttpReadAloudFileCache.writeAtomically(
                target = target,
                inputStream = input,
                deleteTemporary = { file ->
                    retainedTemporary = file
                    false
                },
                onCleanupFailure = reported::add,
                publish = { _, _ -> throw IOException("copy publish failure") },
            )
        }.exceptionOrNull()

        assertTrue(failure is IOException)
        assertEquals("copy publish failure", failure?.message)
        assertEquals(listOf(retainedTemporary), reported)
        assertTrue(retainedTemporary?.exists() == true)
        assertFalse(target.exists())
    }

    @Test
    fun `cancelled job at end of copy prevents publication`() = runTest {
        val target = File(temporaryFolder.root, "speech.mp3")
        val job = Job()
        val input = object : ByteArrayInputStream(byteArrayOf(1, 2, 3)) {
            var closed = false

            override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                val count = super.read(buffer, offset, length)
                if (count < 0) job.cancel()
                return count
            }

            override fun close() {
                closed = true
                super.close()
            }
        }

        val failure = runCatching {
            withContext(job) {
                HttpReadAloudFileCache.writeAtomically(target, input)
            }
        }.exceptionOrNull()

        assertTrue(failure is CancellationException)
        assertTrue(input.closed)
        assertFalse(target.exists())
        assertEquals(emptyList<String>(), temporaryFolder.root.list()?.toList())
    }

    private class TrackingInputStream(input: InputStream) : InputStream() {
        private val delegate = input
        var closed = false

        override fun read(): Int = delegate.read()

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
            delegate.read(buffer, offset, length)

        override fun close() {
            closed = true
            delegate.close()
        }
    }
}
