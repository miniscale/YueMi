package io.legado.app.model.localBook

import android.util.Log
import io.mockk.every
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import me.ag2s.epublib.domain.LazyResource
import me.ag2s.epublib.domain.LazyResourceProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.After
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream

class EpubResourceContentTest {
    @Before
    fun setUp() {
        mockkStatic(Log::class)
        every { Log.d(any<String>(), any<String>()) } returns 0
    }

    @After
    fun tearDown() {
        unmockkStatic(Log::class)
    }

    @Test
    fun `reading body and title leaves lazy resources unloaded and closes streams`() {
        val html = "<html><head><title>章节标题</title></head><body><p>正文内容</p></body></html>"
        val bytes = html.toByteArray(Charsets.UTF_8)
        var opened = 0
        var closed = 0
        val provider = LazyResourceProvider {
            opened++
            object : ByteArrayInputStream(bytes) {
                override fun close() {
                    closed++
                    super.close()
                }
            }
        }
        val resources = List(20) { LazyResource(provider, bytes.size.toLong(), "chapter$it.xhtml") }

        resources.forEach { resource ->
            repeat(2) {
                val document = EpubFile.parseResource(resource, Charsets.UTF_8)
                assertEquals("章节标题", document.title())
                assertEquals("正文内容", document.body().text())
                assertFalse(resource.isInitialized)
            }
        }
        assertEquals(40, opened)
        assertEquals(opened, closed)
    }

    @Test
    fun `configured charset keeps priority over conflicting html meta charset`() {
        val html = "<html><head><meta charset='UTF-8'><title>标题</title></head><body>正文</body></html>"
        val charset = charset("GB18030")
        val bytes = html.toByteArray(charset)
        val resource = LazyResource(LazyResourceProvider { ByteArrayInputStream(bytes) }, "chapter.xhtml")

        val document = EpubFile.parseResource(resource, charset)

        assertEquals("标题", document.title())
        assertEquals("正文", document.body().text())
        assertFalse(resource.isInitialized)
    }

    @Test
    fun `stream closes when reading fails without initializing resource`() {
        var closed = false
        val resource = LazyResource(LazyResourceProvider {
            object : InputStream() {
                override fun read(): Int = throw IOException("broken resource")
                override fun close() { closed = true }
            }
        }, "broken.xhtml")
        try {
            EpubFile.parseResource(resource, Charsets.UTF_8)
            fail("Expected resource read failure")
        } catch (expected: IOException) {
            assertEquals("broken resource", expected.message)
        }
        assertTrue(closed)
        assertFalse(resource.isInitialized)
    }
}
