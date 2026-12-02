package io.legado.app.ui.widget.components.image

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ParagraphImagePreviewStateTest {
    private val urls = listOf("https://images/a", "https://images/b", "https://images/c")

    @Test
    fun `autoplay advances through real gallery and stops on last image`() {
        val state = AppImagePreviewState(urls[0], urls)
        state.togglePlay()
        assertTrue(state.playing)
        state.advance()
        assertEquals(urls[1], state.currentUrl)
        assertTrue(state.playing)
        state.advance()
        assertEquals(urls[2], state.currentUrl)
        assertFalse(state.playing)
        assertFalse(state.hasNext)
        state.togglePlay()
        assertFalse(state.playing)
    }

    @Test
    fun `manual navigation stops playback and replaces image resources`() {
        val state = AppImagePreviewState(urls[1], urls)
        val oldImage = state.image
        state.togglePlay()
        state.previous()
        assertEquals(urls[0], state.currentUrl)
        assertFalse(state.playing)
        assertFalse(state.hasPrevious)
        assertNotSame(oldImage, state.image)
        state.next()
        assertEquals(urls[1], state.currentUrl)
    }

    @Test
    fun `updated gallery retains current URL then clamps removed URL position`() {
        val state = AppImagePreviewState(urls[1], urls)
        val image = state.image
        state.togglePlay()
        state.updateGallery(listOf(urls[2], urls[1]))
        assertEquals(urls[1], state.currentUrl)
        assertSame(image, state.image)
        assertFalse(state.playing)
        state.updateGallery(listOf(urls[0]))
        assertEquals(urls[0], state.currentUrl)
        assertNotSame(image, state.image)
        assertFalse(state.hasPrevious)
        assertFalse(state.hasNext)
    }

    @Test
    fun `failed image cannot play and retry gets isolated resources`() {
        val state = AppImagePreviewState(urls[0], urls)
        val failed = state.image
        failed.fail()
        state.togglePlay()
        assertFalse(state.playing)
        state.reset()
        assertNotSame(failed, state.image)
        assertFalse(state.image.failed)
        assertTrue(failed.failed)
    }

    @Test
    fun `explicit stop preserves current image and selected URL`() {
        val state = AppImagePreviewState(urls[1], urls)
        val image = state.image
        state.togglePlay()
        state.stop()
        state.advance()
        assertEquals(urls[1], state.currentUrl)
        assertSame(image, state.image)
        assertFalse(state.playing)
    }
}
