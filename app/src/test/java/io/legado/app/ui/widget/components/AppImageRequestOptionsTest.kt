package io.legado.app.ui.widget.components

import android.graphics.Bitmap
import android.text.TextUtils
import androidx.compose.ui.Alignment
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.IntSize
import com.bumptech.glide.Priority
import com.bumptech.glide.load.resource.bitmap.CenterCrop
import com.bumptech.glide.load.resource.bitmap.CenterInside
import com.bumptech.glide.load.resource.bitmap.DownsampleStrategy
import com.bumptech.glide.load.resource.bitmap.FitCenter
import com.bumptech.glide.request.RequestOptions
import io.mockk.every
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class AppImageRequestOptionsTest {

    @Before
    fun setUp() {
        // 为本地 JVM 测试中 Glide 选项键校验所用的 Android TextUtils 提供替身。
        mockkStatic(TextUtils::class)
        every { TextUtils.isEmpty(any()) } answers { firstArg<CharSequence?>().isNullOrEmpty() }
    }

    @After
    fun tearDown() {
        unmockkStatic(TextUtils::class)
    }

    @Test
    fun `portrait priority preserves sampling and leaves other requests unchanged`() = runTest {
        val size = IntSize(108, 108)
        val portrait = appImageRequestOptions(ContentScale.Crop, size, priority = Priority.HIGH)
        val normal = appImageRequestOptions(ContentScale.Crop, size)

        assertEquals(Priority.HIGH, portrait.priority)
        assertEquals(108, portrait.overrideWidth)
        assertEquals(108, portrait.overrideHeight)
        assertEquals(normal.transformations, portrait.transformations)
        assertEquals(Priority.LOW, RequestOptions().priority(Priority.LOW).apply(normal).priority)
    }

    @Test
    fun `crop keeps the existing center crop transformation`() {
        val options = appImageRequestOptions(ContentScale.Crop, IntSize(320, 180))

        assertEquals(CenterCrop(), options.transformations[Bitmap::class.java])
        assertEquals(DownsampleStrategy.CENTER_OUTSIDE, options.options.get(DownsampleStrategy.OPTION))
    }

    @Test
    fun `top aligned crop leaves the full drawable and retains the measured request size`() {
        val options = RequestOptions().centerCrop().apply(
            appImageRequestOptions(ContentScale.Crop, IntSize(320, 180), Alignment.TopCenter)
        )

        assertTrue(options.transformations.isEmpty())
        assertFalse(options.isTransformationAllowed)
        assertEquals(DownsampleStrategy.CENTER_OUTSIDE, options.options.get(DownsampleStrategy.OPTION))
        assertEquals(320, options.overrideWidth)
        assertEquals(180, options.overrideHeight)
    }

    @Test
    fun `fit preserves the whole image with fit center`() {
        val options = appImageRequestOptions(ContentScale.Fit, IntSize(320, 180))

        assertEquals(FitCenter(), options.transformations[Bitmap::class.java])
        assertEquals(DownsampleStrategy.FIT_CENTER, options.options.get(DownsampleStrategy.OPTION))
    }

    @Test
    fun `inside avoids cropping and enlarging small images`() {
        val options = appImageRequestOptions(ContentScale.Inside, IntSize(320, 180))

        assertEquals(CenterInside(), options.transformations[Bitmap::class.java])
        assertEquals(DownsampleStrategy.CENTER_INSIDE, options.options.get(DownsampleStrategy.OPTION))
    }

    @Test
    fun `other scales clear inherited cropping so Compose can scale the whole image`() {
        val scales = listOf(ContentScale.None, ContentScale.FillBounds, ContentScale.FillWidth, ContentScale.FillHeight)

        scales.forEach { scale ->
            val options = RequestOptions().centerCrop()
                .apply(appImageRequestOptions(scale, IntSize(320, 180)))

            assertTrue("$scale must preserve the full image", options.transformations.isEmpty())
            assertFalse("$scale must disable inherited transformations", options.isTransformationAllowed)
        }
    }

    @Test
    fun `all scales retain the measured request dimensions`() {
        val scales = listOf(
            ContentScale.Crop, ContentScale.Fit, ContentScale.Inside, ContentScale.None,
            ContentScale.FillBounds, ContentScale.FillWidth, ContentScale.FillHeight,
        )

        scales.forEach { scale ->
            val options = appImageRequestOptions(scale, IntSize(320, 180))

            assertEquals("$scale width", 320, options.overrideWidth)
            assertEquals("$scale height", 180, options.overrideHeight)
        }
    }

    @Test
    fun `explicit request size stays stable when layout bounds change`() {
        val explicit = IntSize(320, 500)

        assertEquals(explicit, appImageRequestSize(IntSize(320, 70), explicit))
        assertEquals(explicit, appImageRequestSize(IntSize(320, 400), explicit))
    }

    @Test
    fun `missing explicit request size follows measured bounds`() {
        val measured = IntSize(320, 180)

        assertEquals(measured, appImageRequestSize(measured, null))
    }
}
