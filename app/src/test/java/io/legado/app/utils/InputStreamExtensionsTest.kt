package io.legado.app.utils

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InputStreamExtensionsTest {

    @Test
    fun `json probe handles short reads and unknown stream length`() {
        val data = ("[\"" + "x".repeat(500) + "\"]").toByteArray()
        val stream = object : java.io.ByteArrayInputStream(data) {
            override fun available() = 0
            override fun read(b: ByteArray, off: Int, len: Int) = super.read(b, off, minOf(len, 7))
        }
        assertTrue(stream.isJson())
        assertFalse(("[" + "x".repeat(126) + "]junk").byteInputStream().isJson())
    }

    @Test
    fun `isJson detects small and large json files`() {
        assertTrue("{\"a\":1}".byteInputStream().isJson())
        assertTrue("[{\"bookSourceUrl\":\"https://x\"}]".byteInputStream().isJson())
        val large = "[" + "{\"a\":\"${"x".repeat(300)}\"},".repeat(20).dropLast(1) + "]"
        assertTrue(large.byteInputStream().isJson())
        assertFalse("hello".byteInputStream().isJson())
        assertFalse("".byteInputStream().isJson())
    }
}
