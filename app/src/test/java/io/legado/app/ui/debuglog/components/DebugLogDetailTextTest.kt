package io.legado.app.ui.debuglog.components

import io.legado.app.help.http.DebugResponseStore
import io.legado.app.model.debug.DebugCategory
import io.legado.app.model.debug.DebugEvent
import io.legado.app.model.debug.DebugLevel
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DebugLogDetailTextTest {
    @After
    fun tearDown() = DebugResponseStore.clear()

    @Test
    fun shortAndExactLimitTextAreNotTruncated() {
        for (text in listOf("", "短响应\n第二行", "a".repeat(4000))) {
            assertEquals(text, logTextPreview(text))
        }
    }

    @Test
    fun previewDoesNotSplitSurrogatePairAtLimit() {
        val original = "a".repeat(3999) + "😀" + "tail"
        val preview = logTextPreview(original)
        assertEquals("a".repeat(3999) + "…", preview)
        assertTrue(original.endsWith("😀tail"))
    }

    @Test
    fun fullLogKeepsLongTextAndCompleteExceptionIncludingCause() {
        val detail = "正文".repeat(5000) + "END"
        val error = IllegalStateException("outer", IllegalArgumentException("cause-tail"))
        val event = DebugEvent(
            level = DebugLevel.ERROR, category = DebugCategory.SOURCE, message = "message",
            detail = detail, throwable = error, sourceUrl = "https://example.test",
            dialogName = "dialog", traceId = "trace", requestId = "request",
            requestHeaders = mapOf("Header" to "header-value"), tags = mapOf("tag" to "tag-value")
        )
        val fullText = event.fullDetailText()
        for (value in listOf(detail, error.stackTraceToString(), "https://example.test", "dialog", "trace", "request", "header-value", "tag-value")) {
            assertTrue(fullText.contains(value))
        }
        assertFalse(logTextPreview(detail).contains("END"))
    }

    @Test
    fun editorTextUsesCapturedResponseWithExplicitTruncationStatus() {
        val original = "x".repeat(70_000)
        DebugResponseStore.capture("network", original.toResponseBody("text/plain".toMediaType())).string()
        val event = DebugEvent(id = "network", level = DebugLevel.INFO, category = DebugCategory.NETWORK, message = "network")
        val text = event.fullDetailText()
        assertTrue(text.contains("truncated=true"))
        assertTrue(text.contains("x".repeat(64 * 1024)))
        assertFalse(text.contains(original))
    }
}
