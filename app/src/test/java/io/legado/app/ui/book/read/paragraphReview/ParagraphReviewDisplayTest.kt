package io.legado.app.ui.book.read.paragraphReview

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ParagraphReviewDisplayTest {
    @Test
    fun defaultsKeepTheOriginalPanelAndTypography() {
        val display = ParagraphReviewDisplay()
        assertEquals(800, display.panelHeight(1000))
        assertEquals(0, display.fontDelta)
        assertEquals(0, display.lineDelta)
        assertEquals(0, display.letterDelta)
        assertEquals(Int.MAX_VALUE, display.maxLines(expanded = false))
        assertFalse(display.needsToggle(lineCount = 20, overflow = true))
    }

    @Test
    fun heightUsesTheCurrentWindowAndRoundsToPixels() {
        assertEquals(listOf(50, 65, 80, 95, 100), ParagraphReviewDisplay.heights)
        assertEquals(listOf(501, 651, 801, 951, 1001), ParagraphReviewDisplay.heights.map {
            ParagraphReviewDisplay(heightPercent = it).panelHeight(1001)
        })
    }

    @Test
    fun invalidStoredOptionsFallBackIndividually() {
        val saved = ParagraphReviewDisplay(101, Int.MAX_VALUE, 4, -99, -1)
        assertEquals(ParagraphReviewDisplay(lineDelta = 4), saved.normalized())
        val valid = ParagraphReviewDisplay(95, -2, 6, 1, 5)
        assertEquals(valid, valid.normalized())
    }

    @Test
    fun longTextCanBeExpandedAndCollapsedAfterRemeasurement() {
        val display = ParagraphReviewDisplay(collapseLines = 5)
        assertEquals(5, display.maxLines(expanded = false))
        assertTrue(display.needsToggle(lineCount = 5, overflow = true))
        assertEquals(Int.MAX_VALUE, display.maxLines(expanded = true))
        assertTrue(display.needsToggle(lineCount = 6, overflow = false))
        assertFalse(display.needsToggle(lineCount = 5, overflow = false))
    }
}
