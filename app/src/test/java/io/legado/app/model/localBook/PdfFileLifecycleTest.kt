package io.legado.app.model.localBook

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.Assert.fail
import java.io.Closeable
import java.io.IOException

class PdfFileLifecycleTest {
    @Test
    fun `close releases renderer and descriptor once without loading another renderer`() {
        val state = PdfResourceState<CloseCounter, CloseCounter>()
        val descriptor = CloseCounter()
        val renderer = CloseCounter()
        var rendererCreations = 0

        assertSame(renderer, state.open(descriptor) {
            rendererCreations++
            renderer
        })

        state.close()
        state.close()

        assertEquals(1, rendererCreations)
        assertEquals(1, renderer.closeCount)
        assertEquals(1, descriptor.closeCount)
        assertNull(state.renderer)
    }

    @Test
    fun `failed renderer construction closes descriptor and leaves state empty`() {
        val state = PdfResourceState<CloseCounter, CloseCounter>()
        val descriptor = CloseCounter()
        val failure = IOException("invalid PDF")

        try {
            state.open(descriptor) { throw failure }
            fail("Expected invalid PDF construction to fail")
        } catch (actual: IOException) {
            assertSame(failure, actual)
        }

        state.close()

        assertEquals(1, descriptor.closeCount)
        assertNull(state.renderer)
    }

    @Test
    fun `descriptor is closed even when renderer close fails`() {
        val state = PdfResourceState<Closeable, CloseCounter>()
        val descriptor = CloseCounter()
        val failure = IOException("renderer close failed")
        state.open(descriptor) { Closeable { throw failure } }

        try {
            state.close()
            fail("Expected renderer close failure")
        } catch (actual: IOException) {
            assertSame(failure, actual)
        }
        state.close()

        assertEquals(1, descriptor.closeCount)
        assertNull(state.renderer)
    }

    @Test
    fun `closing unopened state is a no-op and state can be reopened after close`() {
        val state = PdfResourceState<CloseCounter, CloseCounter>()
        state.close()
        val firstDescriptor = CloseCounter()
        val firstRenderer = CloseCounter()
        state.open(firstDescriptor) { firstRenderer }
        state.close()
        val nextDescriptor = CloseCounter()
        val nextRenderer = CloseCounter()
        assertSame(nextRenderer, state.open(nextDescriptor) { nextRenderer })
        state.close()

        assertEquals(1, firstDescriptor.closeCount)
        assertEquals(1, firstRenderer.closeCount)
        assertEquals(1, nextDescriptor.closeCount)
        assertEquals(1, nextRenderer.closeCount)
    }

    private class CloseCounter : Closeable {
        var closeCount = 0

        override fun close() {
            closeCount++
        }
    }
}
