package io.legado.app.model

import okio.ByteString.Companion.encodeUtf8
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NativeReviewPageTest {

    private fun source(payload: String, extraOptions: String = ""): String {
        val encoded = payload.encodeUtf8().base64()
        val separator = if (extraOptions.isBlank()) "" else ",${extraOptions.trimStart(',')}"
        return "native://review,{\"nativeCard\":\"$encoded\"$separator}"
    }

    @Test
    fun `valid native card can open native page`() {
        val raw = source("""{"v":1,"kind":"godReview","text":"正文","paragraphId":"42"}""")

        assertTrue(NativeReviewPage.canOpen(raw))
    }

    @Test
    fun `malformed card stays on legacy path`() {
        assertFalse(NativeReviewPage.canOpen("native://review,{\"nativeCard\":\"broken\"}"))
        assertFalse(NativeReviewPage.canOpen("https://example.invalid/image"))
    }

    @Test
    fun `large valid source uses memory cache instead of intent text`() {
        val raw = source(
            """{"v":1,"kind":"godReview","text":"review","paragraphId":"42"}""",
            "\"padding\":\"${"x".repeat(NativeReviewPage.MAX_INTENT_SOURCE_SIZE)}\"",
        )

        assertTrue(raw.length > NativeReviewPage.MAX_INTENT_SOURCE_SIZE)
        assertTrue(NativeReviewPage.canOpen(raw))
        assertTrue(NativeReviewPage.shouldUseMemoryCache(raw))
        assertFalse(NativeReviewPage.shouldUseMemoryCache(source("""{"v":1,"kind":"godReview","text":"ok","paragraphId":"42"}""")))
    }

    @Test
    fun `native metadata does not suppress legacy source actions`() {
        val payload = """{"v":1,"kind":"godReview","text":"正文","paragraphId":"42"}"""
        assertFalse(NativeReviewPage.canOpen(source(payload, "\"js\":\"run()\"")))
        assertFalse(NativeReviewPage.canOpen(source(payload, "\"click\":\"run()\"")))
    }
}
