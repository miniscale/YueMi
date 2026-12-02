package io.legado.app.ui.widget.components.image

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ParagraphDrawableScaleTest {
    @Test fun `native drawable pixels require inverse base scale`() {
        assertEquals(1f, paragraphDrawableActualSizeScale(200, 200f)!!, 0.0001f)
        assertEquals(2f, paragraphDrawableActualSizeScale(2048, 1024f)!!, 0.0001f)
        assertEquals(8f, paragraphDrawableActualSizeScale(2048, 256f)!!, 0.0001f)
    }

    @Test fun `unready or invalid base dimensions are ignored`() {
        assertNull(paragraphDrawableActualSizeScale(0, 100f))
        assertNull(paragraphDrawableActualSizeScale(100, 0f))
        assertNull(paragraphDrawableActualSizeScale(100, -1f))
        assertNull(paragraphDrawableActualSizeScale(100, Float.NaN))
        assertNull(paragraphDrawableActualSizeScale(100, Float.POSITIVE_INFINITY))
        assertNull(paragraphDrawableActualSizeScale(100, Float.MIN_VALUE))
    }
}
