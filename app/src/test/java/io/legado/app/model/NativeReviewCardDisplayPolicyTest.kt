package io.legado.app.model

import okio.ByteString.Companion.encodeUtf8
import org.junit.Assert.assertEquals
import org.junit.Test

class NativeReviewCardDisplayPolicyTest {
    private val all = setOf("godReview", "authorReview", "authorSay", "chapterSay")
    private fun review(native: Boolean, kind: String = "godReview"): String {
        val metadata = """{"v":1,"kind":"$kind","text":"complete text","paragraphId":"site-id"}""".encodeUtf8().base64()
        val prefix = if (native) "native://review" else "data:image/svg+xml;base64,PHN2Zy8+"
        return "$prefix,{\"style\":\"FULL\",\"nativeCard\":\"$metadata\"}"
    }

    @Test fun `native only cards do not depend on legacy conversion switch`() {
        assertEquals(NativeReviewCardDisplayPolicy.Mode.NATIVE, NativeReviewCardDisplayPolicy.resolve(review(true), all, false))
    }

    @Test fun `hidden kind is removed even with legacy conversion disabled`() {
        for (native in listOf(true, false)) {
            assertEquals(NativeReviewCardDisplayPolicy.Mode.HIDDEN, NativeReviewCardDisplayPolicy.resolve(review(native), all - "godReview", false))
        }
        assertEquals(NativeReviewCardDisplayPolicy.Mode.NATIVE, NativeReviewCardDisplayPolicy.resolve(review(true, "authorReview"), all - "godReview", false))
    }

    @Test fun `visible legacy SVG preserves original when conversion is off`() {
        assertEquals(NativeReviewCardDisplayPolicy.Mode.ORIGINAL, NativeReviewCardDisplayPolicy.resolve(review(false), all, false))
        assertEquals(NativeReviewCardDisplayPolicy.Mode.NATIVE, NativeReviewCardDisplayPolicy.resolve(review(false), all, true))
    }

    @Test fun `hidden-only paragraphs disappear while original blank lines remain`() {
        val hidden = "<img src=\"${review(true)}\">"
        assertEquals(null, NativeReviewCardDisplayPolicy.filterHidden("  $hidden  ", all - "godReview", false))
        assertEquals("  ", NativeReviewCardDisplayPolicy.filterHidden("  ", emptySet(), true))
    }

    @Test fun `hidden images preserve adjacent text and unrelated image markup`() {
        val hidden = "<img src=\"${review(true)}\">"
        val ordinary = "<img src=\"https://example.invalid/a.jpg\">"
        assertEquals("beforeafter$ordinary", NativeReviewCardDisplayPolicy.filterHidden("before${hidden}after$ordinary", emptySet(), true))
        val visible = "<img src=\"${review(false, "authorReview")}\">"
        assertEquals(visible, NativeReviewCardDisplayPolicy.filterHidden(hidden + visible, setOf("authorReview"), false))
    }

    @Test fun `unidentified SVG and invalid metadata are never hidden by guessing`() {
        for (raw in listOf("data:image/svg+xml;base64,PHN2Zy8+", "data:image/svg+xml;base64,PHN2Zy8+,{\"nativeCard\":false}", "https://example.invalid/image.jpg")) {
            assertEquals(NativeReviewCardDisplayPolicy.Mode.ORIGINAL, NativeReviewCardDisplayPolicy.resolve(raw, emptySet(), true))
        }
        assertEquals(NativeReviewCardDisplayPolicy.Mode.NATIVE, NativeReviewCardDisplayPolicy.resolve("native://review,{\"nativeCard\":false}", emptySet(), false))
    }
}
