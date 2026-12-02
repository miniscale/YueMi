package io.legado.app.ui.widget.components.image

import org.junit.Assert.assertEquals
import org.junit.Test

class ParagraphImagePreviewIndexTest {
    @Test
    fun emptyGalleryHasNoIndex() {
        assertEquals(-1, paragraphPreviewIndex(emptyList(), "a", 0))
    }

    @Test
    fun singleImageRemainsSelected() {
        assertEquals(0, paragraphPreviewIndex(listOf("a"), "a", 0))
    }

    @Test
    fun initialImageDoesNotHaveToBeFirst() {
        assertEquals(1, paragraphPreviewIndex(listOf("a", "b", "c"), "b", 0))
    }

    @Test
    fun reorderedGalleryRetainsDisplayedUrl() {
        assertEquals(1, paragraphPreviewIndex(listOf("c", "b", "a"), "b", 2))
    }

    @Test
    fun removedLastImageFallsBackToNearestSurvivor() {
        assertEquals(1, paragraphPreviewIndex(listOf("a", "b"), "c", 2))
    }

    @Test
    fun invalidPreviousIndexClampsToStart() {
        assertEquals(0, paragraphPreviewIndex(listOf("a", "b"), "missing", -2))
    }

    @Test
    fun externalSelectionOverridesPreviousPosition() {
        assertEquals(2, paragraphPreviewIndex(listOf("a", "b", "c"), "c", 0))
    }
}
