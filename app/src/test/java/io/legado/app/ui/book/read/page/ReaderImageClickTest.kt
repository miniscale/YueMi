package io.legado.app.ui.book.read.page

import com.google.gson.JsonParser
import io.legado.app.model.ParagraphReviewNavigator
import io.legado.app.ui.book.read.page.provider.readerImageClick
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReaderImageClickTest {
    @Test
    fun `paragraph action survives image layout and reaches native interception`() {
        val src = """data:image/svg+xml;base64,PHN2Zy8+,{"nativeReview":"qidian-paragraph-v1","paragraphId":"7","pclick":"showBrowser(7)"}"""
        val options = JsonParser.parseString(src.substring(src.lastIndexOf(",{") + 1))
            .asJsonObject.entrySet().associate { it.key to it.value.asString }
        val events = mutableListOf<String>()
        assertTrue(dispatchReaderImageClick(readerImageClick(options), { action ->
            assertEquals("showBrowser(7)", ParagraphReviewNavigator.matchingClick(src, action))
            events += "paragraph"
        }) {
            events += "preview"
            true
        })
        assertEquals(listOf("paragraph"), events)
    }

    @Test
    fun `paragraph action takes precedence over image action`() {
        assertEquals("paragraph()", readerImageClick(
            mapOf("pclick" to "paragraph()", "click" to "image()"),
        ))
    }

    @Test
    fun `blank paragraph action falls back to image action`() {
        assertEquals("image()", readerImageClick(
            mapOf("pclick" to " ", "click" to "image()"),
        ))
        assertEquals("image()", readerImageClick(mapOf("click" to "image()")))
    }

    @Test
    fun `image without actions keeps preview available`() {
        assertNull(readerImageClick(emptyMap()))
        assertNull(readerImageClick(mapOf("pclick" to " ", "click" to "")))
    }

    @Test
    fun `plain illustration opens preview`() {
        val events = mutableListOf<String>()
        assertTrue(dispatchReaderImageClick(null, { events += "script" }) {
            events += "preview"
            true
        })
        assertEquals(listOf("preview"), events)
    }

    @Test
    fun `media action takes precedence over preview`() {
        val events = mutableListOf<String>()
        assertTrue(dispatchReaderImageClick("playMidpageMedia()", { events += it }) {
            events += "preview"
            true
        })
        assertEquals(listOf("playMidpageMedia()"), events)
    }

    @Test
    fun `blank action is treated as a plain illustration`() {
        val events = mutableListOf<String>()
        assertTrue(dispatchReaderImageClick(" ", { events += "script" }) {
            events += "preview"
            true
        })
        assertEquals(listOf("preview"), events)
    }

    @Test
    fun `missing preview host does not consume tap`() {
        assertFalse(dispatchReaderImageClick(null, {}) { false })
    }
}
