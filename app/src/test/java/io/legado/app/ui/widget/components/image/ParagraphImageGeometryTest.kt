package io.legado.app.ui.widget.components.image

import org.junit.Assert.*
import org.junit.Test

class ParagraphImageGeometryTest {
    @Test fun `long image gets a visible fixed ratio bounded preview`() {
        assertEquals(225f, paragraphImagePreviewHeight(360f, 500f)!!, 0.001f)
        assertEquals(100f, paragraphImagePreviewHeight(160f, 500f)!!, 0.001f)
    }

    @Test fun `preview honors explicit maximum height`() {
        assertEquals(180f, paragraphImagePreviewHeight(400f, 180f)!!, 0.001f)
    }

    @Test fun `invalid dimensions never produce zero or unbounded preview`() {
        assertNull(paragraphImagePreviewHeight(0f, 400f))
        assertNull(paragraphImagePreviewHeight(400f, 0f))
        assertNull(paragraphImagePreviewHeight(Float.NaN, 400f))
    }

    @Test fun `small image starts at native size and can shrink below fit`() {
        val plan = paragraphImageZoom(200, 100, 1080, 1800)!!
        assertEquals(1f, plan.fitScale, 0.0001f)
        assertEquals(0.5f, plan.minScale, 0.0001f)
        assertTrue(plan.doubleTapScale > plan.fitScale)
        assertTrue(plan.maxScale >= plan.doubleTapScale)
    }

    @Test fun `long original starts readable at top but can shrink below whole image fit`() {
        val plan = paragraphImageZoom(1600, 60000, 1080, 1800)!!
        assertEquals(0.03f, plan.fitScale, 0.0001f)
        assertEquals(0.015f, plan.minScale, 0.0001f)
        assertEquals(0.675f, plan.initialScale, 0.0001f)
        assertEquals(1800f / (2f * plan.initialScale), plan.initialCenterY, 0.001f)
        assertTrue(plan.doubleTapScale > plan.initialScale)
    }

    @Test fun `small image initial center is its source midpoint`() {
        val plan = paragraphImageZoom(200, 100, 1080, 1800)!!
        assertEquals(1f, plan.initialScale, 0.0001f)
        assertEquals(50f, plan.initialCenterY, 0.0001f)
    }

    @Test fun `landscape image fits without cropping`() {
        val plan = paragraphImageZoom(4000, 2000, 1000, 1000)!!
        assertEquals(0.25f, plan.fitScale, 0.0001f)
        assertTrue(plan.minScale < plan.fitScale)
        assertTrue(plan.doubleTapScale > plan.fitScale)
    }

    @Test fun `extreme source dimensions keep finite ordered zoom bounds`() {
        val plan = paragraphImageZoom(Int.MAX_VALUE, Int.MAX_VALUE, 1, 1)!!
        assertTrue(plan.minScale > 0f)
        assertTrue(plan.minScale < plan.fitScale)
        assertTrue(plan.fitScale < plan.doubleTapScale)
        assertTrue(plan.doubleTapScale <= plan.maxScale)
        assertTrue(plan.maxScale.isFinite())
    }

    @Test fun `viewer waits for valid source and viewport dimensions`() {
        assertNull(paragraphImageZoom(0, 100, 100, 100))
        assertNull(paragraphImageZoom(100, -1, 100, 100))
        assertNull(paragraphImageZoom(100, 100, 0, 100))
        assertNull(paragraphImageZoom(100, 100, 100, 0))
    }
}
