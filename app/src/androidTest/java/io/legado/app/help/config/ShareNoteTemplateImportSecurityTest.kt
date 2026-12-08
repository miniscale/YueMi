package io.legado.app.help.config

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** 通过正式模板导入入口验证 ZIP 条目预算，归档内容均为小型空条目。 */
@RunWith(AndroidJUnit4::class)
class ShareNoteTemplateImportSecurityTest {
    @Test
    fun readTemplateHtmlRejectsOversizedLocalTemplate() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val archive = File(context.cacheDir, "share-template-html-budget.zip")
        var imported: ShareNoteTemplateManager.Entry? = null
        try {
            ZipOutputStream(archive.outputStream()).use { zip ->
                zip.putNextEntry(ZipEntry("template.html"))
                zip.write("<meta name=\"reeden-template-type\" content=\"note\"><meta name=\"reeden-template-name\" content=\"html budget test\">".toByteArray())
                zip.closeEntry()
            }
            imported = ShareNoteTemplateManager.importZip(archive)
            File(imported!!.localDir, "template.html").writeBytes(ByteArray(2 * 1024 * 1024))
            assertThrows(IllegalArgumentException::class.java) {
                ShareNoteTemplateManager.readTemplateHtml(imported!!)
            }
        } finally {
            imported?.let(ShareNoteTemplateManager::deleteLocal)
            archive.delete()
        }
    }

    @Test
    fun importZipRejectsTooManyEntriesBeforePublishingTemplate() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val archive = File(context.cacheDir, "share-template-entry-budget.zip")
        try {
            ZipOutputStream(archive.outputStream()).use { zip ->
                zip.putNextEntry(ZipEntry("template.html"))
                zip.write("<meta name=\"reeden-template-type\" content=\"note\"><meta name=\"reeden-template-name\" content=\"budget test\">".toByteArray())
                zip.closeEntry()
                repeat(1025) { index ->
                    zip.putNextEntry(ZipEntry("unused-$index"))
                    zip.closeEntry()
                }
            }
            assertThrows(IllegalArgumentException::class.java) {
                runBlocking { ShareNoteTemplateManager.importZip(archive) }
            }
        } finally {
            archive.delete()
        }
    }
}
