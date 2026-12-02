package io.legado.app.ui.main.homepage.modules

import android.graphics.drawable.Drawable
import android.text.TextUtils
import com.bumptech.glide.RequestBuilder
import com.bumptech.glide.load.DataSource
import com.bumptech.glide.load.engine.GlideException
import com.bumptech.glide.load.resource.bitmap.DownsampleStrategy
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import io.mockk.verify
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class WaterfallCoverRequestTest {
    @Before
    fun setUp() {
        // Glide validates option keys during DownsampleStrategy initialization on the JVM.
        mockkStatic(TextUtils::class)
        every { TextUtils.isEmpty(any()) } answers { firstArg<CharSequence?>().isNullOrEmpty() }
    }

    @After
    fun tearDown() {
        unmockkStatic(TextUtils::class)
    }

    @Test
    fun `display request keeps uncropped drawable and attaches listener`() {
        val request = mockk<RequestBuilder<Drawable>>()
        val listener = WaterfallCoverSizeListener { }
        every { request.dontTransform() } returns request
        every { request.downsample(DownsampleStrategy.CENTER_OUTSIDE) } returns request
        every { request.addListener(listener) } returns request

        assertSame(request, waterfallCoverRequestBuilder(request, listener))

        verify(exactly = 1) { request.dontTransform() }
        verify(exactly = 1) { request.downsample(DownsampleStrategy.CENTER_OUTSIDE) }
        verify(exactly = 1) { request.addListener(listener) }
    }

    @Test
    fun `other cover callers keep original request options`() {
        val request = mockk<RequestBuilder<Drawable>>()
        assertSame(request, waterfallCoverRequestBuilder(request, null))
        verify(exactly = 0) { request.dontTransform() }
        verify(exactly = 0) { request.downsample(any()) }
        verify(exactly = 0) { request.addListener(any()) }
    }

    @Test
    fun `landscape portrait and square report intrinsic ratio without consuming resource`() {
        val ratios = mutableListOf<Float>()
        val listener = WaterfallCoverSizeListener { ratios += it }
        for ((width, height) in listOf(400 to 200, 300 to 400, 200 to 200)) {
            assertFalse(listener.onResourceReady(drawable(width, height), "cover", null, DataSource.LOCAL, true))
        }
        assertEquals(listOf(2f, 0.75f, 1f), ratios)
    }

    @Test
    fun `invalid intrinsic sizes and failure leave default ratio unchanged`() {
        val ratios = mutableListOf<Float>()
        val listener = WaterfallCoverSizeListener { ratios += it }
        for ((width, height) in listOf(-1 to 100, 100 to -1, 0 to 100, 100 to 0)) {
            assertFalse(listener.onResourceReady(drawable(width, height), "cover", null, DataSource.LOCAL, true))
        }
        assertFalse(listener.onLoadFailed(GlideException("failed"), "cover", null, true))
        assertTrue(ratios.isEmpty())
    }

    @Test
    fun `background result sends only primitive ratio and closed channel rejects stale result`() = runTest {
        val updates = Channel<Float>(Channel.CONFLATED)
        val listener = WaterfallCoverSizeListener { updates.trySend(it) }
        withContext(Dispatchers.IO) {
            listener.onResourceReady(drawable(400, 200), "cover", null, DataSource.LOCAL, true)
        }
        assertEquals(2f, updates.receive(), 0f)
        updates.close()
        listener.onResourceReady(drawable(300, 400), "old-cover", null, DataSource.LOCAL, true)
        assertTrue(updates.tryReceive().isClosed)
    }

    private fun drawable(width: Int, height: Int) = mockk<Drawable>().also {
        every { it.intrinsicWidth } returns width
        every { it.intrinsicHeight } returns height
    }
}
