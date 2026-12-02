package io.legado.app.model.localBook

import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.mockk.every
import io.mockk.mockkObject
import io.mockk.unmockkObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayInputStream

class TextFileBufferTest {
    private val boundary = 8 * 1024 * 1024
    private val bytes = ByteArray(boundary + 256) { ('a'.code + it % 26).toByte() }
    private val book = Book(bookUrl = "buffer-test", charset = "UTF-8")
    private lateinit var parser: TextFile

    @Before
    fun setUp() {
        mockkObject(LocalBook)
        every { LocalBook.getBookInputStream(book) } answers { ByteArrayInputStream(bytes) }
        parser = TextFile(book)
    }

    @After
    fun tearDown() {
        unmockkObject(LocalBook)
    }

    @Test
    fun `chapter starts exactly at previous buffer end`() {
        assertContent(0, 100)
        assertContent(boundary, boundary + 100)
    }

    @Test
    fun `chapter ends exactly at next buffer start`() {
        assertContent(boundary, boundary + 100)
        assertContent(boundary - 100, boundary)
    }

    @Test
    fun `crossing chapters and repeated cache hits return exact bytes`() {
        assertContent(0, 100)
        assertContent(boundary - 100, boundary + 100)
        assertContent(200, 300)
        assertContent(boundary + 100, boundary + 200)
        assertContent(boundary - 100, boundary + 100)
    }

    private fun assertContent(start: Int, end: Int) {
        val chapter = BookChapter(start = start.toLong(), end = end.toLong())
        assertEquals(String(bytes, start, end - start, Charsets.UTF_8), parser.getContent(chapter))
    }
}
