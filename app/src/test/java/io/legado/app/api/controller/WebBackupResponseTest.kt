package io.legado.app.api.controller

import fi.iki.elonen.NanoHTTPD
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.File
import java.nio.file.Files

class WebBackupResponseTest {
    @Test
    fun downloadHeadersAndRepeatedResponseClosePreserveOwnership() {
        val dir = Files.createTempDirectory("response-test").toFile()
        try {
            val file = File(dir, "backup.zip").apply { writeText("archive") }
            val task = WebBackupArchive()
            task.retain()
            task.complete(file)
            val response = task.createDownloadResponse()
            assertEquals(NanoHTTPD.Response.Status.OK, response.status)
            assertEquals("application/zip", response.mimeType)
            assertEquals("attachment; filename=\"backup.zip\"", response.getHeader("Content-Disposition"))
            assertEquals("archive", response.data.readBytes().toString(Charsets.UTF_8))
            response.close()
            response.close()
            assertFalse(file.exists())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun openFailureReleasesReferenceExactlyOnce() {
        val dir = Files.createTempDirectory("response-test").toFile()
        try {
            val task = WebBackupArchive()
            task.retain()
            task.complete(File(dir, "missing.zip"))
            assertThrows(IllegalStateException::class.java) { task.createDownloadResponse() }
            assertThrows(IllegalStateException::class.java) { task.release() }
        } finally {
            dir.deleteRecursively()
        }
    }
}
