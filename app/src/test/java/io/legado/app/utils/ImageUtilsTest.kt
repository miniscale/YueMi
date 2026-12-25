package io.legado.app.utils

import com.script.ScriptBindings
import io.legado.app.data.entities.BookSource
import io.legado.app.data.entities.rule.ContentRule
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.Assert.*
import org.junit.Test

/** 图片解密分流回归：签名只用于降级判断，不能把普通 XML 或视频当作成品图片。 */
class ImageUtilsTest {
    private val png = byteArrayOf(0x89.toByte(), 0x50, 0x4e, 0x47, 13, 10, 26, 10)
    private val encrypted = byteArrayOf(1, 2, 3, 4)

    private fun source(decoded: ByteArray) = mockk<BookSource>().also {
        every { it.getContentRule() } returns ContentRule(imageDecode = "decode")
        every { it.evalJS("decode", any()) } returns decoded
    }

    @Test fun inlineImageDoesNotRunDecodeTwice() {
        val source = source(encrypted)
        assertSame(png, ImageUtils.decode("DATA:image/png;base64,x", png, false, source))
        assertArrayEquals(png, ImageUtils.decode("data:image/png;base64,x", png.inputStream(), false, source)?.readBytes())
        verify(exactly = 0) { source.evalJS(any(), any()) }
    }

    @Test fun encryptedInlineImageStillRunsRule() {
        val source = source(png)
        assertSame(png, ImageUtils.decode("data:image/png;base64,x", encrypted, false, source))
        assertArrayEquals(png, ImageUtils.decode("data:image/png;base64,x", encrypted.inputStream(), false, source)?.readBytes())
        verify(exactly = 2) { source.evalJS("decode", any()) }
    }

    @Test fun firstPlainInlineImageCallbackCanBeTriggeredByContentCachePath() {
        val source = source(png)
        val src = "data:image/png;base64,x"
        assertSame(png, ImageUtils.decode(src, png, false, source))
        ImageUtils.runDecodeRuleForSideEffect(src, source, null)
        verify(exactly = 1) { source.evalJS("decode", any()) }
    }

    @Test fun encryptedInlineImageDoesNotRequireSideEffectFallbackAfterDecode() {
        val source = source(png)
        val src = "data:image/png;base64,x"
        assertSame(png, ImageUtils.decode(src, encrypted, false, source))
        verify(exactly = 1) { source.evalJS("decode", any()) }
    }

    @Test fun cachedInlineImageRunsRuleForSideEffect() {
        val source = source(png)
        ImageUtils.runDecodeRuleForSideEffect("data:image/png;base64,x", source, null)
        verify(exactly = 1) { source.evalJS("decode", any()) }
    }

    @Test fun sideEffectRuleIgnoresNonInlineImage() {
        val source = source(png)
        ImageUtils.runDecodeRuleForSideEffect("https://example.com/a", source, null)
        verify(exactly = 0) { source.evalJS(any(), any()) }
    }

    @Test fun invalidDecodeFallsBackToOriginalImage() {
        val source = source(encrypted)
        assertSame(png, ImageUtils.decode("https://example.com/a", png, false, source))
        assertArrayEquals(png, ImageUtils.decode("https://example.com/a", png.inputStream(), false, source)?.readBytes())
    }

    @Test fun inPlaceScriptMutationCannotDestroyFallbackImage() {
        val source = source(encrypted)
        val bindings = mockk<ScriptBindings>(relaxed = true)
        var scriptBytes: ByteArray? = null
        every { bindings.put("result", any()) } answers {
            scriptBytes = secondArg<ByteArray>()
        }
        every { source.evalJS("decode", any()) } answers {
            secondArg<ScriptBindings.() -> Unit>().invoke(bindings)
            scriptBytes!!.also { it[0] = 0 }
        }
        val expected = png.copyOf()
        assertSame(png, ImageUtils.decode("https://example.com/a", png, false, source))
        assertArrayEquals(expected, png)
    }

    @Test fun absentRulePreservesStreamAndBytes() {
        val stream = encrypted.inputStream()
        assertSame(stream, ImageUtils.decode("data:x", stream, false, null))
        assertSame(encrypted, ImageUtils.decode("data:x", encrypted, false, null))
    }

    @Test fun encryptedStreamDoesNotBufferWholeInputBeforeRule() {
        val source = source(png)
        val input = ByteArray(1024 * 1024) { 1 }.inputStream()
        every { source.evalJS("decode", any()) } answers {
            assertEquals(1024 * 1024 - 512, input.available())
            png
        }
        assertArrayEquals(png, ImageUtils.decode("https://example.com/a", input, false, source)?.readBytes())
    }

    @Test fun encryptedStreamPreservesMarkAndResetForRules() {
        val source = source(png)
        val bindings = mockk<ScriptBindings>(relaxed = true)
        var scriptStream: java.io.InputStream? = null
        var rewindError: Throwable? = null
        every { bindings.put("result", any()) } answers {
            scriptStream = secondArg<java.io.InputStream>()
        }
        every { source.coverDecodeJs } returns "decode"
        every { source.evalJS("decode", any()) } answers {
            secondArg<ScriptBindings.() -> Unit>().invoke(bindings)
            val stream = requireNotNull(scriptStream)
            // 把异常留给测试断言，避免 JVM 无 Android 上下文时日志初始化掩盖原始故障。
            runCatching {
                stream.mark(encrypted.size)
                val first = stream.read()
                stream.reset()
                assertEquals(first, stream.read())
            }.onFailure { rewindError = it }
            png
        }
        assertArrayEquals(png, ImageUtils.decode("https://example.com/a", encrypted.inputStream(), true, source)?.readBytes())
        assertNull("解密规则应能重置原本支持标记的输入流", rewindError)
    }

    @Test fun inlineStreamRetainsPrefixAndUnreadTail() {
        val original = png + ByteArray(4096) { (it % 251).toByte() }
        val input = original.inputStream()
        val result = ImageUtils.decode("data:image/png;base64,x", input, false, source(encrypted))!!
        assertEquals(original.size - 512, input.available())
        assertArrayEquals(original, result.readBytes())
    }

    @Test fun signaturesRejectXmlVideoAndTruncatedHeaders() {
        assertTrue(ImageUtils.isImageBytes(png))
        assertTrue(ImageUtils.isImageBytes("GIF89a".toByteArray()))
        assertTrue(ImageUtils.isImageBytes("RIFF0000WEBPVP8 ".toByteArray()))
        assertTrue(ImageUtils.isImageBytes("\uFEFF<?xml version='1.0'?><!-- ok --><svg/>".toByteArray()))
        assertTrue(ImageUtils.isImageBytes("0000ftypavif0000".toByteArray()))
        for (text in listOf("<?xml version='1.0'?><error/>", "0000ftypmp420000", "<svgFake/>", "GIF8", "RIFF0000WAVE")) {
            assertFalse(text, ImageUtils.isImageBytes(text.toByteArray()))
        }
        assertFalse(ImageUtils.isImageBytes(png.copyOf(4)))
        assertFalse(ImageUtils.isImageBytes(encrypted))
    }
}
