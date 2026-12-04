package io.legado.app.utils.compress

import android.os.ParcelFileDescriptor
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import me.ag2s.base.PfdHelper
import me.ag2s.epublib.util.zip.AndroidZipFile
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.InputStream
import java.io.RandomAccessFile
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class AndroidZipFileShortReadTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test
    fun `partial stream advances by actual bytes and stops at its boundary`() = withShortReads { pfd ->
        val type = Class.forName("me.ag2s.epublib.util.zip.AndroidZipFile\$PartialInputStream")
        val constructor = type.getDeclaredConstructor(
            ParcelFileDescriptor::class.java, Long::class.javaPrimitiveType, Long::class.javaPrimitiveType
        ).apply { isAccessible = true }
        val stream = constructor.newInstance(pfd, 2L, 8L) as InputStream
        val buffer = ByteArray(8)
        assertEquals(3, stream.read(buffer, 0, 8))
        assertEquals(5, stream.available())
        assertArrayEquals(byteArrayOf(2, 3, 4), buffer.copyOf(3))
        assertArrayEquals(byteArrayOf(5, 6, 7, 8, 9), stream.readBytes())
        assertEquals(-1, stream.read(buffer, 0, 8))
    }

    @Test
    fun `stored and deflated entries survive repeated short reads`() {
        for (method in listOf(ZipEntry.STORED, ZipEntry.DEFLATED)) {
            val payload = ByteArray(4096) { (it * 31).toByte() }
            val file = temporaryFolder.newFile()
            ZipOutputStream(file.outputStream()).use { output ->
                for (name in listOf("first.txt", "second.txt")) {
                    val entry = ZipEntry(name).apply {
                        this.method = method
                        if (method == ZipEntry.STORED) {
                            size = payload.size.toLong()
                            compressedSize = size
                            crc = CRC32().apply { update(payload) }.value
                        }
                    }
                    output.putNextEntry(entry)
                    output.write(payload)
                    output.closeEntry()
                }
            }
            withShortReads(file) { pfd ->
                val zip = AndroidZipFile(pfd, file.path)
                for (name in listOf("first.txt", "second.txt")) {
                    zip.getInputStream(zip.getEntry(name)).use { input ->
                        assertArrayEquals(payload, input.readBytes())
                        assertEquals(-1, input.read())
                    }
                }
            }
        }
    }

    // 仅替换描述符 IO，ZIP 解析与分段流均执行生产实现。
    private fun withShortReads(
        file: java.io.File = temporaryFolder.newFile().apply { writeBytes(ByteArray(16) { it.toByte() }) },
        test: (ParcelFileDescriptor) -> Unit
    ) {
        val pfd = mockk<ParcelFileDescriptor>()
        RandomAccessFile(file, "r").use { source ->
            mockkStatic(PfdHelper::class)
            try {
                every { PfdHelper.seek(pfd, any()) } answers { source.seek(secondArg()) }
                every { PfdHelper.length(pfd) } answers { source.length() }
                every { PfdHelper.getFilePointer(pfd) } answers { source.filePointer }
                every { PfdHelper.read(pfd, any(), any(), any()) } answers {
                    source.read(secondArg<ByteArray>(), thirdArg(), minOf(arg<Int>(3), 3))
                }
                test(pfd)
            } finally {
                unmockkStatic(PfdHelper::class)
            }
        }
    }
}
