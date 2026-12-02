package io.legado.app.ui.book.read.paragraphReview.components

import android.content.Context
import android.graphics.drawable.Animatable
import android.graphics.drawable.Drawable
import android.text.TextUtils
import android.widget.ImageView
import com.bumptech.glide.Glide
import com.bumptech.glide.load.Transformation
import com.bumptech.glide.load.resource.SimpleResource
import com.bumptech.glide.load.resource.bitmap.DownsampleStrategy
import com.bumptech.glide.load.resource.gif.GifOptions
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import io.mockk.verify
import io.mockk.verifyOrder
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.After
import org.junit.Before
import org.junit.Test
import java.security.MessageDigest

class ParagraphReviewAvatarFrameTest {
    @Before
    fun setUp() {
        // Glide validates option keys through TextUtils even in local JVM tests.
        mockkStatic(TextUtils::class)
        every { TextUtils.isEmpty(any()) } answers { firstArg<CharSequence?>().isNullOrEmpty() }
    }

    @After
    fun tearDown() {
        unmockkStatic(TextUtils::class)
    }

    @Test
    fun `separate frame instances cannot share active animated resources but reuse disk cache`() = runTest {
        val firstInstance = Any()
        val first = paragraphReviewFrameRequestOptions(96, firstInstance)
        val sameInstance = paragraphReviewFrameRequestOptions(96, firstInstance)
        val second = paragraphReviewFrameRequestOptions(96, Any())
        // EngineKey includes Options equality for both active resources and in-flight jobs.
        assertEquals(first.options, sameInstance.options)
        assertNotEquals(first.options, second.options)
        val firstDigest = MessageDigest.getInstance("SHA-256")
        val secondDigest = MessageDigest.getInstance("SHA-256")
        first.options.updateDiskCacheKey(firstDigest)
        second.options.updateDiskCacheKey(secondDigest)
        assertArrayEquals(firstDigest.digest(), secondDigest.digest())
    }

    @Test
    fun `frame requests sample fixed pixels without requiring bitmap conversion`() = runTest {
        val options = paragraphReviewFrameRequestOptions(96, Any())
        assertEquals(96, options.overrideWidth)
        assertEquals(96, options.overrideHeight)
        assertSame(DownsampleStrategy.FIT_CENTER, options.options.get(DownsampleStrategy.OPTION))
        assertTrue(options.isTransformationAllowed)
        assertFalse(options.isTransformationRequired)
    }

    @Test
    fun `frame requests preserve GIF animation decoding`() = runTest {
        val options = paragraphReviewFrameRequestOptions(96, Any())
        assertEquals(false, options.options.get(GifOptions.DISABLE_ANIMATION))
    }

    @Test
    @Suppress("UNCHECKED_CAST")
    fun `animated drawables survive fit transform as the original resource`() = runTest {
        val options = paragraphReviewFrameRequestOptions(96, Any())
        val drawable = animatedDrawable()
        every { drawable.current } returns drawable
        val resource = SimpleResource(drawable)
        val context = mockk<Context>()
        val glide = mockk<Glide>()
        every { glide.bitmapPool } returns mockk()
        mockkStatic(Glide::class)
        try {
            every { Glide.get(context) } returns glide
            val transformation = options.transformations[Drawable::class.java] as Transformation<Drawable>
            assertSame(resource, transformation.transform(context, resource, 96, 96))
            verify(exactly = 0) { drawable.draw(any()) }
        } finally {
            unmockkStatic(Glide::class)
        }
    }

    @Test
    fun `same URL and pixel size retain request across playback changes`() = runTest {
        val request = ParagraphReviewFrameRequestState()
        assertTrue(request.update("frame.gif", 96))
        assertFalse(request.update("frame.gif", 96))
        assertTrue(request.update("frame.gif", 120))
        assertTrue(request.update("other.gif", 120))
        request.reset()
        assertTrue(request.update("other.gif", 120))
    }

    @Test
    fun `scroll defers new frame decoding until idle without reloading completed frames`() = runTest {
        val request = ParagraphReviewFrameRequestState()
        request.update("frame.gif", 96)
        repeat(100) { assertFalse(request.takePendingRequest(loadAllowed = false)) }
        assertFalse(request.update("frame.gif", 96))
        assertTrue(request.takePendingRequest(loadAllowed = true))
        assertFalse(request.takePendingRequest(loadAllowed = true))
        assertFalse(request.takePendingRequest(loadAllowed = false))
        request.update("other.gif", 96)
        assertFalse(request.takePendingRequest(loadAllowed = false))
        request.reset()
        assertFalse(request.takePendingRequest(loadAllowed = true))
        request.update("other.gif", 96)
        assertTrue(request.takePendingRequest(loadAllowed = true))
    }

    @Test
    fun `inactive resource ready stops after Glide automatic start and retains image`() = runTest {
        val view = mockk<ImageView>(relaxed = true)
        val drawable = animatedDrawable()
        val target = ParagraphReviewFrameTarget(view)
        target.onResourceReady(drawable, null)
        verifyOrder {
            view.setImageDrawable(drawable)
            (drawable as Animatable).start()
            (drawable as Animatable).stop()
        }
        verify(exactly = 0) { view.setImageDrawable(null) }
    }

    @Test
    fun `Glide lifecycle start cannot bypass disabled playback`() = runTest {
        val target = ParagraphReviewFrameTarget(mockk(relaxed = true))
        val drawable = animatedDrawable()
        target.onResourceReady(drawable, null)
        target.onStart()
        verifyOrder {
            (drawable as Animatable).start()
            (drawable as Animatable).stop()
            (drawable as Animatable).start()
            (drawable as Animatable).stop()
        }
    }

    @Test
    fun `pause resumes same drawable without replacing resource`() = runTest {
        val view = mockk<ImageView>(relaxed = true)
        val target = ParagraphReviewFrameTarget(view)
        val drawable = animatedDrawable()
        target.onResourceReady(drawable, null)
        target.setPlaybackAllowed(true)
        target.setPlaybackAllowed(false)
        target.setPlaybackAllowed(true)
        verify(exactly = 1) { view.setImageDrawable(drawable) }
        verify(exactly = 0) { view.setImageDrawable(null) }
        verify(exactly = 3) { (drawable as Animatable).start() }
        verify(exactly = 2) { (drawable as Animatable).stop() }
    }

    @Test
    fun `unrelated updates do not restart a running animation`() = runTest {
        val target = ParagraphReviewFrameTarget(mockk(relaxed = true))
        val drawable = animatedDrawable()
        target.setPlaybackAllowed(true)
        target.onResourceReady(drawable, null)
        target.setPlaybackAllowed(true)
        target.setPlaybackAllowed(true)
        verify(exactly = 1) { (drawable as Animatable).start() }
        verify(exactly = 0) { (drawable as Animatable).stop() }
    }

    @Test
    fun `clear releases resource so subsequent enable cannot restart it`() = runTest {
        val target = ParagraphReviewFrameTarget(mockk(relaxed = true))
        val drawable = animatedDrawable()
        target.setPlaybackAllowed(true)
        target.onResourceReady(drawable, null)
        target.onLoadCleared(null)
        target.setPlaybackAllowed(false)
        target.setPlaybackAllowed(true)
        verify(exactly = 1) { (drawable as Animatable).start() }
        verify(exactly = 1) { (drawable as Animatable).stop() }
    }

    private fun animatedDrawable(): Drawable {
        val drawable = mockk<Drawable>(relaxed = true, moreInterfaces = arrayOf(Animatable::class))
        val animation = drawable as Animatable
        var running = false
        every { animation.isRunning } answers { running }
        every { animation.start() } answers { running = true }
        every { animation.stop() } answers { running = false }
        return drawable
    }
}
