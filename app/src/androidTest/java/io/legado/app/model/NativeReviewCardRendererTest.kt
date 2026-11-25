package io.legado.app.model

import android.graphics.Color
import android.graphics.Typeface
import android.text.TextPaint
import okio.ByteString.Companion.encodeUtf8
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class NativeReviewCardRendererTest {
    private fun src(json: String) =
        "data:image/svg+xml;base64,PHN2Zy8+,{\"nativeCard\":\"${json.encodeUtf8().base64()}\"}"

    private fun paint(size: Float = 20f) = TextPaint(TextPaint.ANTI_ALIAS_FLAG).apply {
        textSize = size
        typeface = Typeface.DEFAULT
    }

    private fun prepare(json: String, width: Int = 400, maxHeight: Int = 2_000) =
        NativeReviewCardRenderer.prepare(src(json), width, maxHeight, paint(), Color.BLACK, Color.WHITE)

    @Test
    fun fourKindsRenderAtExactRequestedWidth() {
        val cards = listOf(
            """{"v":1,"kind":"godReview","text":"神评😀","paragraphId":"1"}""",
            """{"v":1,"kind":"authorReview","text":"作者评论\n完整第二行","paragraphId":"1"}""",
            """{"v":1,"kind":"authorSay","authorName":"作者","avatarUrl":"https://example.invalid/a","text":"完整正文","groups":[{"name":"群","tips":"附加文案","number":"123","actionUrl":"https://example.invalid/join"}],"replyCount":3,"footer":"查看回复"}""",
            """{"v":1,"kind":"chapterSay","totalCount":3,"reviews":[{"userName":"读者","text":"本章说正文","createTime":"今天","agreeAmount":2}]}"""
        )
        cards.forEach { json ->
            val prepared = prepare(json, width = 397)!!
            assertEquals(397, prepared.size.width)
            val first = prepared.render()!!
            val second = prepared.render()!!
            assertEquals(prepared.size.height, first.height)
            assertEquals(397, first.width)
            assertEquals(first.width, second.width)
            first.recycle()
            second.recycle()
        }
    }

    @Test
    fun heightLimitFallsBackInsteadOfTruncatingAuthorOrChapterText() {
        val text = List(100) { "全文必须保留" }.joinToString("\\n")
        for (json in listOf(
            """{"v":1,"kind":"authorReview","text":"$text","paragraphId":"1"}""",
            """{"v":1,"kind":"authorSay","authorName":"作者","avatarUrl":"","text":"$text","groups":[],"replyCount":0,"footer":""}""",
            """{"v":1,"kind":"chapterSay","totalCount":1,"reviews":[{"userName":"读者","text":"$text","createTime":"","agreeAmount":0}]}"""
        )) {
            assertNotNull(prepare(json, maxHeight = 8_000))
            assertNull(prepare(json, maxHeight = 160))
        }
    }

    @Test
    fun groupTipsAndFooterArePartOfMeasurement() {
        val tips = List(40) { "群附加说明不省略" }.joinToString("\\n")
        val footer = List(40) { "作者末尾说明" }.joinToString("\\n")
        val json = """{"v":1,"kind":"authorSay","authorName":"作者","avatarUrl":"","text":"短正文","groups":[{"name":"群","tips":"$tips","number":"123","actionUrl":""}],"replyCount":1,"footer":"$footer"}"""
        assertNotNull(prepare(json, maxHeight = 8_000))
        assertNull(prepare(json, maxHeight = 200))
    }

    @Test
    fun onlyGodReviewMayBeEllipsized() {
        val json = """{"v":1,"kind":"godReview","text":"${"神评摘要".repeat(300)}","paragraphId":"1"}"""
        assertNotNull(prepare(json, maxHeight = 120))
        assertNull(prepare(json, width = 2))
        assertNull(prepare(json, maxHeight = 1))
    }

    @Test
    fun planSnapshotsPaintAndKeysSeparateWidthThemeAndTypeface() {
        val raw = src("""{"v":1,"kind":"authorReview","text":"作者全文","paragraphId":"1"}""")
        val mutable = paint()
        fun plan(width: Int = 400, color: Int = Color.BLACK) =
            NativeReviewCardRenderer.prepare(raw, width, 2_000, mutable, color, Color.WHITE)!!
        val original = plan()
        assertEquals(original.cacheKey, plan().cacheKey)
        assertNotEquals(original.cacheKey, plan(width = 399).cacheKey)
        assertNotEquals(original.cacheKey, plan(color = Color.GRAY).cacheKey)
        mutable.textSize = 30f
        mutable.typeface = Typeface.MONOSPACE
        assertNotEquals(original.cacheKey, plan().cacheKey)
        val bitmap = original.render()!!
        assertEquals(original.size.height, bitmap.height)
        assertEquals(400, bitmap.width)
        bitmap.recycle()
    }

    @Test
    fun collapsedOrNonFinitePaintFallsBackWithoutChangingReaderPaint() {
        val raw = src("""{"v":1,"kind":"authorReview","text":"必须可见全文","paragraphId":"1"}""")
        val collapsed = paint().apply { textScaleX = 0f }
        assertNull(NativeReviewCardRenderer.prepare(raw, 400, 2_000, collapsed, Color.BLACK, Color.WHITE))
        assertEquals(0f, collapsed.textScaleX, 0f)
        val skewed = paint().apply { textSkewX = 20f }
        assertNull(NativeReviewCardRenderer.prepare(raw, 400, 2_000, skewed, Color.BLACK, Color.WHITE))
        assertEquals(20f, skewed.textSkewX, 0f)
    }

    @Test
    fun badMetadataAndInvalidGeometryFallBack() {
        assertNull(NativeReviewCardRenderer.prepare("svg,{\"nativeCard\":false}", 400, 2_000, paint(), Color.BLACK, Color.WHITE))
        val json = """{"v":1,"kind":"godReview","text":"短评","paragraphId":"1"}"""
        assertNull(prepare(json, width = 0))
        assertNull(prepare(json, maxHeight = 0))
    }
}
