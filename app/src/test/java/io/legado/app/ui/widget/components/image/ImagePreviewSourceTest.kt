package io.legado.app.ui.widget.components.image

import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class ImagePreviewSourceTest {
    @Test fun `source kinds preserve network data content file and plain paths`() {
        assertEquals(ImagePreviewSourceKind.NETWORK, imagePreviewSourceKind("https://a/image,headers"))
        assertEquals(ImagePreviewSourceKind.NETWORK, imagePreviewSourceKind("HTTP://a/image"))
        assertEquals(ImagePreviewSourceKind.DATA, imagePreviewSourceKind("data:image/png;base64,abc"))
        assertEquals(ImagePreviewSourceKind.CONTENT, imagePreviewSourceKind("content://provider/1"))
        assertEquals(ImagePreviewSourceKind.FILE_URI, imagePreviewSourceKind("file:///a%20b.png"))
        assertEquals(ImagePreviewSourceKind.LOCAL, imagePreviewSourceKind("/a b.png"))
        assertEquals(ImagePreviewSourceKind.LOCAL, imagePreviewSourceKind("C:/a.png"))
    }

    @Test fun `restarting the same borrowed path creates a distinct native session`() {
        val file = File("same-original")
        val beforeStop = AppImagePreviewSession(file, false)
        val afterStart = AppImagePreviewSession(file, false)
        assertEquals(beforeStop.file, afterStart.file)
        assertNotEquals(beforeStop, afterStart)
    }

    @Test fun `borrowed files survive close and owned files close only once`() {
        val borrowed = File.createTempFile("image-preview", ".bin")
        val owned = File.createTempFile("image-preview", ".bin")
        var closes = 0
        try {
            ImagePreviewFileLease(borrowed).close()
            assertTrue(borrowed.exists())
            val lease = ImagePreviewFileLease(owned) { closes++; owned.delete() }
            lease.close()
            lease.close()
            assertFalse(owned.exists())
            assertEquals(1, closes)
        } finally { borrowed.delete(); owned.delete() }
    }

    @Test fun `cancellation releases decoder before owned file and never touches next lease`() = runTest {
        val events = mutableListOf<String>()
        val first = ImagePreviewFileLease(File("first")) { events += "file" }
        val next = ImagePreviewFileLease(File("next")) { events += "next" }
        val job = launch {
            withImagePreviewLease(first, { events += "decoder" }) { awaitCancellation() }
        }
        runCurrent()
        job.cancelAndJoin()
        assertEquals(listOf("decoder", "file"), events)
        next.close()
        assertEquals(listOf("decoder", "file", "next"), events)
    }

    @Test fun `successful pin never reads or copies the original`() = runTest {
        val pinned = File.createTempFile("image-preview", ".bin")
        try {
            val missing = File(pinned.parentFile, "missing-${pinned.name}")
            pinImagePreviewFile(missing, pinned) { _, destination ->
                destination.writeText("linked")
                true
            }
            assertEquals("linked", pinned.readText())
        } finally { pinned.delete() }
    }

    @Test fun `unsupported pin copies original bytes without taking original ownership`() = runTest {
        val original = File.createTempFile("image-preview", ".gif")
        val pinned = File.createTempFile("image-preview", ".bin")
        val frames = "GIF89a-original-animation".toByteArray()
        original.writeBytes(frames)
        try {
            pinImagePreviewFile(original, pinned) { _, _ -> false }
            val lease = ImagePreviewFileLease(pinned) { pinned.delete() }
            withImagePreviewLease(lease, {}) { assertArrayEquals(frames, it.readBytes()) }
            assertTrue(original.exists())
            assertFalse(pinned.exists())
        } finally { original.delete(); pinned.delete() }
    }

    @Test fun `cancelled fallback closes its partial file before producer cleanup`() = runTest {
        val original = File.createTempFile("image-preview", ".bin")
        val pinned = File.createTempFile("image-preview", ".bin")
        original.writeBytes(ByteArray(16384))
        val events = mutableListOf<String>()
        try {
            val job = launch {
                val lease = ImagePreviewFileLease(pinned) { events += "file"; pinned.delete() }
                try {
                    withImagePreviewLease(lease, { events += "decoder" }) {
                        pinImagePreviewFile(original, pinned) { _, _ -> cancel(); false }
                        fail("Cancelled fallback must not publish a file")
                    }
                } catch (_: CancellationException) {
                    events += "cancelled"
                } finally { events += "request" }
            }
            job.join()
            assertEquals(listOf("decoder", "file", "cancelled", "request"), events)
            assertFalse(pinned.exists())
            assertTrue(original.exists())
        } finally { original.delete(); pinned.delete() }
    }

    @Test fun `decoder failure still closes owned file`() = runTest {
        var closed = false
        val lease = ImagePreviewFileLease(File("first")) { closed = true }
        try {
            withImagePreviewLease(lease, { error("decoder") }) { Unit }
            fail("Expected decoder error")
        } catch (_: IllegalStateException) { assertTrue(closed) }
    }
}
