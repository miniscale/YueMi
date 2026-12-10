package io.legado.app.model.localBook

import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.util.UUID

/** 使用应用专属临时目录验证文件目标边界；不替代HTTP认证与SAF Provider测试。 */
class AuditUploadBoundaryAndroidTest {
    @Test
    fun traversalRejectsBeforeWriteAndLegalOverwriteStaysInsideRoot() {
        val base = File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir, "audit-upload-${UUID.randomUUID()}").apply { mkdirs() }
        val root = File(base, "books").apply { mkdirs() }
        val outside = File(base, "outside.txt").apply { writeText("unchanged") }
        try {
            for (name in listOf("../outside.txt", "..\\outside.txt", "/outside.txt", "C:outside.txt", ".", "..", "", "bad\u0000.txt")) {
                assertNotNull(name, runCatching { BookFileTarget.resolve(root, name).writeText("tamper") }.exceptionOrNull())
                assertEquals("unchanged", outside.readText())
            }
            val legal = BookFileTarget.resolve(root, "正常书名.txt")
            legal.writeText("first")
            BookFileTarget.resolve(root, "正常书名.txt").writeText("second")
            assertEquals(root.canonicalFile, legal.canonicalFile.parentFile)
            assertEquals("second", legal.readText())
            assertEquals(1, root.listFiles()!!.size)
        } finally { base.deleteRecursively() }
    }
}
