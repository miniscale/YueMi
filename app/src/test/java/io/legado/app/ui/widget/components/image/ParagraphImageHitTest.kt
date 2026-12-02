package io.legado.app.ui.widget.components.image

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ParagraphImageHitTest {
    @Test fun imageInteriorAndBorderDoNotDismiss() {
        assertFalse(paragraphImageIsOutside(50f, 40f, 100, 80))
        assertFalse(paragraphImageIsOutside(0f, 0f, 100, 80))
        assertFalse(paragraphImageIsOutside(100f, 80f, 100, 80))
    }

    @Test fun eachSideOutsideMappedImageDismisses() {
        assertTrue(paragraphImageIsOutside(-.01f, 40f, 100, 80))
        assertTrue(paragraphImageIsOutside(100.01f, 40f, 100, 80))
        assertTrue(paragraphImageIsOutside(50f, -.01f, 100, 80))
        assertTrue(paragraphImageIsOutside(50f, 80.01f, 100, 80))
    }

    @Test fun quarterTurnUsesOrientedSourceDimensions() {
        assertFalse(paragraphImageIsOutside(150f, 50f, 100, 200, quarterTurn = true))
        assertTrue(paragraphImageIsOutside(50f, 150f, 100, 200, quarterTurn = true))
    }

    @Test fun mappedZoomAndPanCoordinatesUseSourceBounds() {
        // A 100x80 image at scale .5 with view translation (125, 180).
        assertFalse(paragraphImageIsOutside((150f - 125f) / .5f, (200f - 180f) / .5f, 100, 80))
        assertTrue(paragraphImageIsOutside((100f - 125f) / .5f, (200f - 180f) / .5f, 100, 80))
        // Zoomed and panned image covers the viewport point even when its origin is offscreen.
        assertFalse(paragraphImageIsOutside((10f + 100f) / 4f, (20f + 80f) / 4f, 100, 80))
    }

    @Test fun unknownOrInvalidGeometryDoesNotDismiss() {
        assertFalse(paragraphImageIsOutside(-1f, -1f, 0, 80))
        assertFalse(paragraphImageIsOutside(-1f, -1f, 100, -1))
        assertFalse(paragraphImageIsOutside(Float.NaN, 1f, 100, 80))
        assertFalse(paragraphImageIsOutside(Float.POSITIVE_INFINITY, 1f, 100, 80))
    }
}
