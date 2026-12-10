package io.legado.app.help.http

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.zip.Deflater
import java.util.zip.DeflaterOutputStream

class DeflateInputStreamTest {
    @Test
    fun decodesStandardZlibFixture() {
        val bytes = "789ccb48cdc9c90700062c0215".chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        assertEquals("hello", deflateInputStream(bytes.inputStream()).use { it.reader().readText() })
    }

    @Test
    fun preservesRawAndWrappedDeflate() {
        for (raw in listOf(false, true)) {
            val deflater = Deflater(6, raw)
            val output = ByteArrayOutputStream()
            try {
                DeflaterOutputStream(output, deflater).use { it.write("中文 hello".toByteArray()) }
            } finally {
                deflater.end()
            }
            assertEquals("中文 hello", deflateInputStream(output.toByteArray().inputStream()).use {
                it.reader(Charsets.UTF_8).readText()
            })
        }
    }

    @Test
    fun corruptedInputStillFails() {
        assertThrows(IOException::class.java) {
            deflateInputStream(byteArrayOf(0x78, 0x9c.toByte(), 0xff.toByte()).inputStream()).use {
                it.readBytes()
            }
        }
    }
}
