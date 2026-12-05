package io.legado.app.service

import me.ag2s.epublib.domain.EpubBook
import me.ag2s.epublib.domain.Resource
import org.junit.Before
import org.kxml2.io.KXmlSerializer
import org.xmlpull.v1.XmlPullParserFactory
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.FileNotFoundException
import java.io.IOException
import java.util.concurrent.CancellationException

class EpubExportResourcesTest {
    @Before
    fun useJvmXmlSerializer() {
        // 测试依赖提供真实 XML 工厂，避免对工厂字节码插桩破坏其内部状态。
        assertTrue(XmlPullParserFactory.newInstance().newSerializer() is KXmlSerializer)
    }

    @Test
    fun creatingAssetDoesNotOpenSource() {
        var opens = 0
        val resource = EpubExportResources.lazyResource("Styles/main.css") {
            opens++
            ByteArrayInputStream(byteArrayOf(7))
        }
        assertEquals(0, opens)
        assertEquals("Styles/main.css", resource.href)
        assertEquals("text/css", resource.mediaType.name)
        resource.inputStream.use { assertEquals(7, it.read()) }
        assertEquals(1, opens)
        assertFalse(resource.isInitialized)
    }

    @Test
    fun revokedPermissionAndMissingSourcePropagate() {
        listOf(SecurityException("revoked"), FileNotFoundException("gone")).forEach { failure ->
            var deleted = false
            val book = EpubBook()
            book.resources.add(EpubExportResources.lazyResource("Images/a.png") { throw failure })
            val actual = failureOf {
                EpubExportResources.write(book, openOutput = { ByteArrayOutputStream() },
                    deleteOutput = { deleted = true; true }, checkActive = {})
            }
            assertSame(failure, actual)
            assertTrue(deleted)
        }
    }

    @Test
    fun cancelledWriteClosesSourceAndDeletesPartialOutput() {
        var deleted = false
        var closed = false
        var copying = false
        val book = EpubBook()
        book.resources.add(EpubExportResources.lazyResource("Images/a.png") {
            copying = true
            object : ByteArrayInputStream(ByteArray(32768)) {
                override fun close() { closed = true }
            }
        })
        val failure = CancellationException("cancel export")
        val actual = failureOf {
            EpubExportResources.write(book, openOutput = { ByteArrayOutputStream() },
                deleteOutput = { deleted = true; true }, checkActive = { if (copying) throw failure })
        }
        assertSame(failure, actual)
        assertTrue(closed)
        assertTrue(deleted)
    }

    @Test
    fun closeFailureDeletesPartialOutput() {
        var deleted = false
        val failure = IOException("close failed")
        val output = object : ByteArrayOutputStream() {
            override fun close() { throw failure }
        }
        val actual = failureOf {
            EpubExportResources.write(EpubBook(), openOutput = { output },
                deleteOutput = { deleted = true; true }, checkActive = {})
        }
        assertSame(failure, actual)
        assertTrue(deleted)
    }

    @Test
    fun cleanupFailureIsSuppressed() {
        val failure = IOException("open failed")
        val cleanup = IOException("delete failed")
        val actual = failureOf {
            EpubExportResources.write(EpubBook(), openOutput = { throw failure },
                deleteOutput = { throw cleanup }, checkActive = {})
        }
        assertSame(failure, actual)
        assertTrue(actual.suppressed.contains(cleanup))
    }

    @Test
    fun cleanupRefusalIsSuppressed() {
        val failure = IOException("source failed")
        val actual = failureOf {
            EpubExportResources.write(EpubBook(), openOutput = { throw failure },
                deleteOutput = { false }, checkActive = {})
        }
        assertSame(failure, actual)
        assertTrue(actual.suppressed.singleOrNull() is IOException)
        assertTrue(actual.suppressed.single().message!!.contains("不完整"))
    }

    @Test
    fun successfulWriteKeepsOutput() {
        var deleted = false
        var closed = false
        val output = object : ByteArrayOutputStream() {
            override fun close() { closed = true }
        }
        val book = EpubBook()
        book.addSection("正文", Resource(
            "<html xmlns=\"http://www.w3.org/1999/xhtml\"><body>正文</body></html>".toByteArray(),
            "Text/chapter.html",
        ))
        EpubExportResources.write(book, openOutput = { output },
            deleteOutput = { deleted = true; true }, checkActive = {})
        assertFalse(deleted)
        assertTrue(closed)
        assertTrue(output.size() > 0)

        val entries = linkedMapOf<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(output.toByteArray())).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                entries[entry.name] = zip.readBytes()
            }
        }
        val xmlFactory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
            // NCX 带外部 DTD；测试只校验本地 XML，不访问网络。
            setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false)
        }
        val opf = xmlFactory.newDocumentBuilder().parse(
            ByteArrayInputStream(checkNotNull(entries["OEBPS/content.opf"])),
        )
        assertEquals("package", opf.documentElement.localName)
        val items = opf.getElementsByTagNameNS("http://www.idpf.org/2007/opf", "item")
        assertTrue((0 until items.length).any { index ->
            items.item(index).attributes.getNamedItem("href").nodeValue == "Text/chapter.html"
        })
        val ncx = xmlFactory.newDocumentBuilder().parse(
            ByteArrayInputStream(checkNotNull(entries["OEBPS/toc.ncx"])),
        )
        assertEquals("ncx", ncx.documentElement.localName)
        val contents = ncx.getElementsByTagNameNS("http://www.daisy.org/z3986/2005/ncx/", "content")
        assertEquals(1, contents.length)
        assertEquals("Text/chapter.html", contents.item(0).attributes.getNamedItem("src").nodeValue)
        assertTrue(entries.containsKey("OEBPS/Text/chapter.html"))
    }

    private fun failureOf(block: () -> Unit): Throwable {
        try {
            block()
        } catch (failure: Throwable) {
            return failure
        }
        throw AssertionError("Expected export to fail")
    }
}
