package io.legado.app.ui.config.review

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.view.View
import android.widget.FrameLayout
import androidx.test.platform.app.InstrumentationRegistry
import io.legado.app.help.config.NativeReviewCardDrafts
import io.legado.app.help.config.NativeReviewCardSettings
import java.io.File
import java.util.concurrent.ExecutionException
import java.util.concurrent.FutureTask
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 预览控制必须仅作用于编辑器，并复用实际卡片测量。 */
class NativeReviewCardPreviewViewTest {
    @Test
    fun nightPreviewIsReversibleWithoutChangingDraftOrApplicationTheme() {
        val bitmaps = mutableListOf<Bitmap>()
        try {
            val (day, night, dayAgain) = onMain {
                val context = InstrumentationRegistry.getInstrumentation().targetContext
                val mode = context.resources.configuration.uiMode
                val snapshot = NativeReviewCardSettings.Snapshot(revision = 12)
                val draft = NativeReviewCardDrafts.Draft(snapshot, selectedType = "authorSay")
                val preview = NativeReviewCardPreviewView(context).apply { setDraft(draft) }
                preview.setPreviewMode(night = false, chapterHasReviews = true)
                val day = render(preview).also { bitmaps.add(it) }
                preview.setPreviewMode(night = true, chapterHasReviews = true)
                val night = render(preview).also { bitmaps.add(it) }
                preview.setPreviewMode(night = false, chapterHasReviews = true)
                val dayAgain = render(preview).also { bitmaps.add(it) }
                assertFalse(draft.isDirty)
                assertEquals(snapshot, draft.value)
                assertEquals(mode, context.resources.configuration.uiMode)
                Triple(day, night, dayAgain)
            }
            assertFalse("Night mode must affect the local preview", day.sameAs(night))
            assertTrue("Returning to day mode must preserve the original geometry and pixels", day.sameAs(dayAgain))
        } finally { bitmaps.forEach { it.recycle() } }
    }

    @Test
    fun chapterEmptyAndPopulatedPreviewsUseDistinctOriginalLayoutsEvenWhenHidden() = onMain {
        val snapshot = NativeReviewCardSettings.Snapshot(showTypes = emptySet())
        val draft = NativeReviewCardDrafts.Draft(snapshot, selectedType = "chapterSay")
        val preview = NativeReviewCardPreviewView(InstrumentationRegistry.getInstrumentation().targetContext)
        preview.setDraft(draft)
        preview.setPreviewMode(night = false, chapterHasReviews = false)
        val compact = render(preview)
        preview.setPreviewMode(night = false, chapterHasReviews = true)
        val populated = render(preview)
        try {
            assertTrue("A non-empty chapter sample must include the list below the compact header", populated.height > compact.height)
            assertTrue(preview.contentDescription.toString().contains("隐藏"))
            assertFalse(draft.isDirty)
            assertEquals(emptySet<String>(), draft.value.showTypes)
        } finally { compact.recycle(); populated.recycle() }
    }

    @Test
    fun allFourTypesPreviewWhileHiddenWithoutChangingTheirDrafts() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val mode = onMain { context.resources.configuration.uiMode }
        val snapshot = NativeReviewCardSettings.Snapshot(showTypes = emptySet())
        val output = File(context.cacheDir, "native-review-card-verification").apply { check(isDirectory || mkdirs()) }
        for (kind in listOf("godReview", "authorReview", "authorSay", "chapterSay")) {
            val draft = NativeReviewCardDrafts.Draft(snapshot, selectedType = kind)
            val preview = onMain { NativeReviewCardPreviewView(context).apply { setDraft(draft) } }
            for (night in listOf(false, true)) {
                val bitmap = onMain {
                    preview.setPreviewMode(night = night, chapterHasReviews = true)
                    render(preview)
                }
                try {
                    onMain {
                        assertTrue(preview.contentDescription.toString().contains("隐藏"))
                        assertFalse(draft.isDirty)
                        assertEquals(snapshot, draft.value)
                    }
                    val filename = kind + if (night) "-night.png" else "-day.png"
                    File(output, filename).outputStream().use { stream ->
                        assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream))
                    }
                } finally { bitmap.recycle() }
            }
        }
        onMain { assertEquals(mode, context.resources.configuration.uiMode) }
    }

    @Test
    fun previewLeavesPixelsOutsideTheCardTransparentInBothModes() = onMain {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val snapshot = NativeReviewCardSettings.Snapshot()
        for (kind in listOf("godReview", "authorReview", "authorSay", "chapterSay")) {
            val draft = NativeReviewCardDrafts.Draft(snapshot, selectedType = kind)
            val preview = NativeReviewCardPreviewView(context).apply { setDraft(draft) }
            for (night in listOf(false, true)) {
                preview.setPreviewMode(night = night, chapterHasReviews = true)
                val bitmap = render(preview)
                try {
                    val corners = listOf(0 to 0, bitmap.width - 1 to 0,
                        0 to bitmap.height - 1, bitmap.width - 1 to bitmap.height - 1)
                    for ((x, y) in corners) {
                        assertEquals("$kind night=$night outside pixel ($x, $y)",
                            Color.TRANSPARENT, bitmap.getPixel(x, y))
                    }
                    assertTrue("$kind night=$night must still draw the card itself",
                        Color.alpha(bitmap.getPixel(bitmap.width / 2, bitmap.height / 2)) > 0)
                    assertEquals(snapshot, draft.value)
                    assertFalse(draft.isDirty)
                } finally { bitmap.recycle() }
            }
        }
    }

    @Test
    fun previewShowsParentBackgroundWithoutChangingOpaqueCardPixels() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val snapshot = NativeReviewCardSettings.Snapshot()
        val output = File(context.cacheDir, "native-review-card-verification").apply {
            check(isDirectory || mkdirs())
        }
        for (kind in listOf("godReview", "authorReview", "authorSay", "chapterSay")) {
            val draft = NativeReviewCardDrafts.Draft(snapshot, selectedType = kind)
            val preview = onMain { NativeReviewCardPreviewView(context).apply { setDraft(draft) } }
            for (night in listOf(false, true)) {
                val bitmaps = mutableListOf<Bitmap>()
                try {
                    val hosted = onMain {
                        preview.setPreviewMode(night = night, chapterHasReviews = true)
                        val parentColor = if (night) Color.rgb(33, 50, 44) else Color.rgb(181, 199, 175)
                        val foreground = render(preview).also { bitmaps.add(it) }
                        val parent = FrameLayout(context).apply {
                            setBackgroundColor(parentColor)
                            addView(preview, FrameLayout.LayoutParams(
                                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT))
                        }
                        try {
                            val hosted = render(parent).also { bitmaps.add(it) }
                            val nativeReference = Bitmap.createBitmap(
                                foreground.width, foreground.height, Bitmap.Config.ARGB_8888)
                                .also { bitmaps.add(it) }
                            assertEquals(foreground.width, hosted.width)
                            assertEquals(foreground.height, hosted.height)
                            // 在相同的不透明表面上比较同一绘制操作。抗锯齿边缘在透明位图上
                            // 舍入为 alpha=0 时，仍可能在混合后造成一级 RGB 差异。
                            // 只读取现有绘制计划：不复制测试数据，也不新增生产代码测试 API。
                            val field = NativeReviewCardPreviewView::class.java.getDeclaredField("prepared")
                            field.isAccessible = true
                            val plan = checkNotNull(field.get(preview) as?
                                io.legado.app.model.NativeReviewCardRenderer.Prepared)
                            assertEquals(0, preview.left)
                            assertEquals(0, preview.top)
                            assertEquals(foreground.width, preview.width)
                            assertEquals(plan.size.height, preview.height)
                            assertEquals(hosted.config, nativeReference.config)
                            nativeReference.eraseColor(parentColor)
                            plan.drawTo(Canvas(nativeReference), android.graphics.RectF(
                                0f, 0f, foreground.width.toFloat(), plan.size.height.toFloat()), true)
                            val pixels = IntArray(foreground.width * foreground.height)
                            val composed = IntArray(pixels.size)
                            val nativePixels = IntArray(pixels.size)
                            foreground.getPixels(pixels, 0, foreground.width, 0, 0,
                                foreground.width, foreground.height)
                            hosted.getPixels(composed, 0, hosted.width, 0, 0, hosted.width, hosted.height)
                            nativeReference.getPixels(nativePixels, 0, nativeReference.width, 0, 0,
                                nativeReference.width, nativeReference.height)
                            var transparentCount = 0
                            var opaqueCount = 0
                            var nativeMismatch = -1
                            var cardMismatch = -1
                            for (index in pixels.indices) {
                                if (nativeMismatch == -1 && composed[index] != nativePixels[index]) {
                                    nativeMismatch = index
                                }
                                when (Color.alpha(pixels[index])) {
                                    0 -> transparentCount++
                                    255 -> {
                                        opaqueCount++
                                        if (cardMismatch == -1 && composed[index] != pixels[index]) cardMismatch = index
                                    }
                                }
                            }
                            assertTrue("$kind night=$night needs transparent exterior pixels", transparentCount > 0)
                            assertTrue("$kind night=$night needs opaque card-body pixels", opaqueCount > 0)
                            for ((x, y) in listOf(0 to 0, hosted.width - 1 to 0,
                                0 to hosted.height - 1, hosted.width - 1 to hosted.height - 1)) {
                                assertEquals("$kind night=$night must expose the actual parent at ($x,$y)",
                                    parentColor, hosted.getPixel(x, y))
                            }
                            assertEquals("$kind night=$night must exactly match the native plan on the parent surface",
                                -1, nativeMismatch)
                            assertEquals("$kind night=$night must preserve every opaque card pixel", -1, cardMismatch)
                            assertEquals(snapshot, draft.value)
                            assertFalse(draft.isDirty)
                            hosted
                        } finally { parent.removeView(preview) }
                    }
                    val name = kind + (if (night) "-night" else "-day") + "-parent.png"
                    File(output, name).outputStream().use { stream ->
                        assertTrue(hosted.compress(Bitmap.CompressFormat.PNG, 100, stream))
                    }
                } finally { bitmaps.forEach { it.recycle() } }
            }
        }
    }

    private fun render(view: View): Bitmap {
        view.measure(View.MeasureSpec.makeMeasureSpec(600, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        view.layout(0, 0, view.measuredWidth, view.measuredHeight)
        return Bitmap.createBitmap(view.measuredWidth, view.measuredHeight, Bitmap.Config.ARGB_8888).also {
            view.draw(Canvas(it))
        }
    }

    private fun <T> onMain(block: () -> T): T {
        val task = FutureTask<T> { block() }
        InstrumentationRegistry.getInstrumentation().runOnMainSync(task)
        return try {
            task.get()
        } catch (error: ExecutionException) {
            throw error.cause ?: error
        }
    }
}
