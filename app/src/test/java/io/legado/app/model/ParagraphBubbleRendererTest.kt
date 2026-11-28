package io.legado.app.model

import android.net.Uri
import io.mockk.every
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

/** 只验证内部 URL 的角标选择，不读取阅读配置或创建 Android 位图。 */
class ParagraphBubbleRendererTest {

    @Before
    fun setUp() {
        mockkStatic(Uri::class)
        every { Uri.decode(any()) } answers { firstArg<String>() }
    }

    @After
    fun tearDown() {
        unmockkStatic(Uri::class)
    }

    @Test
    fun `inline bubble uses current text size and applies package scale only once`() {
        for (fontSize in listOf(24f, 40f, 72f)) {
            for (scale in listOf(0.5f, 1f, 1.5f)) {
                assertEquals(fontSize * scale, ParagraphBubbleRenderer.inlineWidth(fontSize, scale), 0.001f)
            }
        }
    }

    @Test
    fun `inline bubble clamps package scale without the legacy review glyph multiplier`() {
        assertEquals(20f, ParagraphBubbleRenderer.inlineWidth(40f, 0.1f), 0.001f)
        assertEquals(60f, ParagraphBubbleRenderer.inlineWidth(40f, 2f), 0.001f)
        assertEquals(40f, ParagraphBubbleRenderer.inlineWidth(40f, 1f), 0.001f)
    }

    @Test
    fun `explicit empty badge text suppresses audio and lower priority alias`() {
        assertEquals("", ParagraphBubbleRenderer.badgeText(
            "bubble://paragraph?badgeText=&badge=voice&hasAudio=true&audioCount=3"
        ))
        assertEquals("", ParagraphBubbleRenderer.badgeText(
            "bubble://paragraph?BADGETEXT&hasAudio=1"
        ))
    }

    @Test
    fun `explicit empty badge alias suppresses audio`() {
        assertEquals("", ParagraphBubbleRenderer.badgeText(
            "bubble://paragraph?badge=&hasAudio=true&audioCount=3"
        ))
    }

    @Test
    fun `missing badge falls back to audio metadata`() {
        assertEquals("♪", ParagraphBubbleRenderer.badgeText("bubble://paragraph?hasAudio=true"))
        assertEquals("♪", ParagraphBubbleRenderer.badgeText("bubble://paragraph?audioCount=3"))
        assertEquals("", ParagraphBubbleRenderer.badgeText("bubble://paragraph?num=12"))
    }

    @Test
    fun `explicit labels preserve case insensitive alias precedence`() {
        assertEquals("语音", ParagraphBubbleRenderer.badgeText(
            "bubble://paragraph?BADGETEXT=语音&badge=voice&hasAudio=true"
        ))
        assertEquals("voice", ParagraphBubbleRenderer.badgeText("bubble://paragraph?badge=voice"))
    }
}
