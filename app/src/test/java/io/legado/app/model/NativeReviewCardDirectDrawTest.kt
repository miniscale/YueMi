package io.legado.app.model

import android.graphics.Canvas
import android.graphics.RectF
import android.util.Size
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NativeReviewCardDirectDrawTest {
    private val size = mockk<Size> {
        every { width } returns 100
        every { height } returns 50
    }
    private val destination = mockk<RectF> {
        every { width() } returns 200f
        every { height() } returns 150f
    }.apply {
        left = 10f
        top = 20f
        right = 210f
        bottom = 170f
    }
    private val canvas = mockk<Canvas>(relaxed = true) {
        every { save() } returns 7
    }

    @Test
    fun `direct drawing scales and restores canvas without allocating bitmap`() {
        val draw = mockk<(Canvas) -> Unit>(relaxed = true)
        val plan = NativeReviewCardRenderer.Prepared(size, "direct", allocateBitmap = { _, _ ->
            error("Direct drawing must not allocate a full card bitmap")
        }, draw = draw)
        assertTrue(plan.drawTo(canvas, destination, false))
        verify(exactly = 1) { canvas.translate(10f, 20f) }
        verify(exactly = 1) { canvas.scale(2f, 3f) }
        verify(exactly = 1) { draw(canvas) }
        verify(exactly = 1) { canvas.restoreToCount(7) }
    }

    @Test
    fun `failed drawing restores canvas before propagating exception`() {
        val plan = NativeReviewCardRenderer.Prepared(size, "throws") {
            it.save()
            error("draw failure")
        }
        try {
            plan.drawTo(canvas, destination, false)
            error("Expected drawing failure")
        } catch (expected: IllegalStateException) {
            assertTrue(expected.message == "draw failure")
        }
        verify(exactly = 1) { canvas.restoreToCount(7) }
    }

    @Test
    fun `invalid snapshot returns false before touching canvas and can use measured placeholder`() {
        val fallback = NativeReviewCardRenderer.Prepared(size, "placeholder") { }
        val plan = NativeReviewCardRenderer.Prepared(size, "expired", isValid = { false },
            placeholderFallback = fallback) { error("Expired snapshot must not draw") }
        assertFalse(plan.drawTo(canvas, destination, false))
        verify(exactly = 0) { canvas.save() }
        assertTrue(plan.drawTo(canvas, destination, true))
        verify(exactly = 1) { canvas.restoreToCount(7) }
    }
}
