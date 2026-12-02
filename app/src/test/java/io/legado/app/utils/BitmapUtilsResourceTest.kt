package io.legado.app.utils

import android.content.Context
import android.content.res.AssetManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.IOException

class BitmapUtilsResourceTest {
    @After
    fun tearDown() = unmockkAll()

    @Test
    fun `small background sampling never reads outside bitmap`() {
        mockkStatic(android.graphics.Color::class)
        every { android.graphics.Color.red(any()) } returns 10
        every { android.graphics.Color.green(any()) } returns 20
        every { android.graphics.Color.blue(any()) } returns 30
        every { android.graphics.Color.rgb(13, 23, 33) } returns 123
        for ((width, height) in listOf(1 to 1, 2 to 3, 49 to 49, 100 to 100)) {
            val bitmap = mockk<Bitmap>()
            every { bitmap.width } returns width
            every { bitmap.height } returns height
            every { bitmap.getPixel(any(), any()) } answers {
                check(firstArg<Int>() in 0 until width && secondArg<Int>() in 0 until height)
                0
            }
            assertEquals(123, bitmap.getMeanColor())
        }
    }

    @Test
    fun `asset decode closes both passes on success and failure`() {
        mockkStatic(BitmapFactory::class)
        val context = mockk<Context>()
        val assets = mockk<AssetManager>()
        every { context.assets } returns assets
        for (failDecode in listOf(false, true)) {
            var opened = 0
            var closed = 0
            every { assets.open("wallpaper") } answers {
                opened++
                object : ByteArrayInputStream(byteArrayOf()) {
                    override fun close() { closed++; super.close() }
                }
            }
            every { BitmapFactory.decodeStream(any(), any(), any()) } answers {
                val options = thirdArg<BitmapFactory.Options>()
                if (options.inJustDecodeBounds) {
                    options.outWidth = 100
                    options.outHeight = 100
                    null
                } else {
                    if (failDecode) throw IOException("decode failed")
                    mockk<Bitmap>()
                }
            }
            try {
                BitmapUtils.decodeAssetsBitmap(context, "wallpaper", 50, 50)
                assertTrue(!failDecode)
            } catch (expected: IOException) {
                assertTrue(failDecode)
            }
            assertEquals(2, opened)
            assertEquals(opened, closed)
        }
    }
}
