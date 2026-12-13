package io.legado.app.help.book

import android.content.Context
import android.graphics.BitmapFactory
import io.legado.app.constant.BookType
import io.legado.app.data.entities.Book
import io.legado.app.model.analyzeRule.AnalyzeUrl
import io.legado.app.utils.ImageUtils
import io.legado.app.utils.SvgUtils
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkConstructor
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import splitties.init.appCtx
import java.io.File

/** 验证真实缓存入口对旧坏图、文本失败缓存和托管图片的处理。 */
class BookImageCacheTest {
    @get:Rule val temp = TemporaryFolder()
    private val book = Book(bookUrl = "image-book", name = "漫画", type = BookType.image)
    private val src = "https://example.org/image.jpg"
    private val image = byteArrayOf(1, 2, 3)
    private lateinit var dir: File
    private lateinit var target: File

    @Before fun setUp() {
        dir = temp.newFolder("book")
        target = File(dir, "images/image.jpg").apply { parentFile!!.mkdirs() }
        val context = mockk<Context>(relaxed = true)
        mockkStatic("splitties.init.AppCtxKt")
        every { appCtx } returns context
        every { context.getExternalFilesDir(any()) } returns dir
        every { context.filesDir } returns dir
        mockkObject(BookHelp, ImageUtils, SvgUtils)
        every { BookHelp.getCacheDir(any()) } returns dir
        every { BookHelp.getImage(any(), src) } returns target
        mockkStatic(BitmapFactory::class)
        every { BitmapFactory.decodeByteArray(any(), any(), any(), any()) } answers {
            val bytes = firstArg<ByteArray>()
            val options = arg<BitmapFactory.Options>(3)
            val valid = bytes.contentEquals(image)
            options.outWidth = if (valid) 10 else -1
            options.outHeight = if (valid) 20 else -1
            null
        }
        every { BitmapFactory.decodeFile(any(), any()) } answers {
            val bytes = File(firstArg<String>()).readBytes()
            val options = secondArg<BitmapFactory.Options>()
            val valid = bytes.contentEquals(image)
            options.outWidth = if (valid) 10 else -1
            options.outHeight = if (valid) 20 else -1
            null
        }
        every { SvgUtils.getSize(any<java.io.InputStream>()) } returns null
        every { SvgUtils.getSize(any<String>()) } returns null
        mockkConstructor(AnalyzeUrl::class)
        every { anyConstructed<AnalyzeUrl>().urlNoQuery } returns "data:image/mock;base64,AQID"
        coEvery { anyConstructed<AnalyzeUrl>().getByteArrayAwait() } returns image
        every { ImageUtils.decode(src, any<ByteArray>(), false, null, any()) } answers { secondArg() }
    }

    @After fun tearDown() = unmockkAll()

    @Test fun `old nonempty manga error file is replaced by a valid download`() = runTest {
        target.writeText("<html>expired image</html>")
        BookHelp.saveImage(null, book, src)
        assertArrayEquals(image, target.readBytes())
        coVerify(exactly = 1) { anyConstructed<AnalyzeUrl>().getByteArrayAwait() }
    }

    @Test fun `text error cache is retained without another request`() = runTest {
        target.writeText("<html>expired image</html>")
        BookHelp.saveImage(null, book.copy(type = BookType.text), src)
        assertEquals("<html>expired image</html>", target.readText())
        coVerify(exactly = 0) { anyConstructed<AnalyzeUrl>().getByteArrayAwait() }
    }

    @Test fun `empty text error cache is retained without another request`() = runTest {
        target.writeBytes(byteArrayOf())
        BookHelp.saveImage(null, book.copy(type = BookType.text), src)
        assertEquals(0L, target.length())
        coVerify(exactly = 0) { anyConstructed<AnalyzeUrl>().getByteArrayAwait() }
    }

    @Test fun `explicit retry replaces a cached image whose bounds pass inspection`() = runTest {
        target.writeBytes(image)
        BookHelp.saveImage(null, book, src, forceReload = true)
        assertArrayEquals(image, target.readBytes())
        coVerify(exactly = 1) { anyConstructed<AnalyzeUrl>().getByteArrayAwait() }
    }

    @Test fun `failed explicit retry preserves the previous file for another attempt`() = runTest {
        target.writeBytes(image)
        every { ImageUtils.decode(src, any<ByteArray>(), false, null, any()) } returns null
        assertNull(BookHelp.saveImage(null, book, src, forceReload = true))
        assertArrayEquals(image, target.readBytes())
        coVerify(exactly = 1) { anyConstructed<AnalyzeUrl>().getByteArrayAwait() }
    }

    @Test fun `managed image is reused without writing a traditional shadow`() = runTest {
        val source = temp.newFile().apply { writeBytes(image) }
        val entry = ManagedChapterCache.publish(dir, ManagedChapterCache.Kind.IMAGE,
            target.name, source, ManagedChapterCache.Metadata())!!
        BookHelp.saveImage(null, book, src)
        assertFalse(target.exists())
        assertArrayEquals(image, entry.file.readBytes())
        coVerify(exactly = 0) { anyConstructed<AnalyzeUrl>().getByteArrayAwait() }
    }
}
