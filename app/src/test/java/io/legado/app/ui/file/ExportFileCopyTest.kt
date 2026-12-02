package io.legado.app.ui.file

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.OutputStream
import java.util.concurrent.CancellationException

class ExportFileCopyTest {
    @Test
    fun missingSameTargetMustFailInsteadOfReportingSuccess() {
        val directory = java.nio.file.Files.createTempDirectory("export-missing").toFile()
        try {
            val source = java.io.File(directory, "missing.zip")
            for (target in listOf(source, java.io.File(directory, "./missing.zip"))) {
                assertThrows(java.io.FileNotFoundException::class.java) {
                    copyExportFile(source, target) {}
                }
            }
            assertFalse(source.exists())
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun directorySameTargetMustFailInsteadOfReportingSuccess() {
        val directory = java.nio.file.Files.createTempDirectory("export-directory").toFile()
        try {
            assertThrows(java.io.FileNotFoundException::class.java) {
                copyExportFile(directory, directory) {}
            }
            assertTrue(directory.isDirectory)
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun sameFileAndCanonicalAliasAreNotTruncated() {
        val directory = java.nio.file.Files.createTempDirectory("export-same").toFile()
        try {
            val source = java.io.File(directory, "book.zip").apply { writeText("original zip bytes") }
            copyExportFile(source, source) {}
            copyExportFile(source, java.io.File(directory, "./book.zip")) {}
            assertEquals("original zip bytes", source.readText())
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun snapshotSurvivesProviderDeletingSourceAndIsAlwaysRemoved() {
        val directory = java.nio.file.Files.createTempDirectory("export-snapshot").toFile()
        try {
            val source = java.io.File(directory, "source.zip").apply { writeText("zip contents") }
            val cache = java.io.File(directory, "cache").apply { mkdir() }
            withExportFileSnapshot(source, cache, {}) { snapshot ->
                assertTrue(source.delete()) // Simulate a SAF provider targeting the original file.
                copyExportFile(snapshot, source) {}
                assertEquals("zip contents", source.readText())
            }
            assertEquals(0, cache.listFiles()!!.size)
            assertThrows(IOException::class.java) {
                withExportFileSnapshot(source, cache, {}) { throw IOException("provider failed") }
            }
            assertEquals(0, cache.listFiles()!!.size)
            var destinationTouched = false
            var cancellationChecks = 0
            assertThrows(CancellationException::class.java) {
                withExportFileSnapshot(source, cache, {
                    if (++cancellationChecks == 3) throw CancellationException("cancel during copy")
                }) {
                    destinationTouched = true
                }
            }
            assertFalse(destinationTouched)
            assertThrows(CancellationException::class.java) {
                withExportFileSnapshot(source, cache, {}) { throw CancellationException("cancel during export") }
            }
            assertEquals("zip contents", source.readText())
            assertEquals(0, cache.listFiles()!!.size)
            assertThrows(IOException::class.java) {
                withExportFileSnapshot(java.io.File(directory, "missing"), cache, {}) {
                    destinationTouched = true
                }
            }
            assertFalse(destinationTouched)
            assertEquals(0, cache.listFiles()!!.size)
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun copiesInBoundedChunksAndClosesBothStreams() {
        val bytes = ByteArray(1024 * 1024 + 1) { it.toByte() }
        var inputClosed = false
        var outputClosed = false
        val input = object : ByteArrayInputStream(bytes) {
            override fun close() { inputClosed = true; super.close() }
        }
        val output = object : ByteArrayOutputStream() {
            override fun write(b: ByteArray, off: Int, len: Int) {
                assertTrue(len <= DEFAULT_BUFFER_SIZE)
                super.write(b, off, len)
            }
            override fun close() { outputClosed = true; super.close() }
        }
        copyExportStream(input, output) {}
        assertArrayEquals(bytes, output.toByteArray())
        assertTrue(inputClosed)
        assertTrue(outputClosed)
    }

    @Test
    fun closesStreamsOnFailureAndCancellation() {
        for (cancel in listOf(false, true)) {
            var inputClosed = false
            var outputClosed = false
            val input = object : ByteArrayInputStream(ByteArray(100)) {
                override fun close() { inputClosed = true }
            }
            val output = object : OutputStream() {
                override fun write(value: Int) { throw IOException("write failed") }
                override fun close() { outputClosed = true }
            }
            assertThrows(if (cancel) CancellationException::class.java else IOException::class.java) {
                copyExportStream(input, output) { if (cancel) throw CancellationException("cancelled") }
            }
            assertTrue(inputClosed)
            assertTrue(outputClosed)
        }
    }
}
