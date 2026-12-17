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
        assertEquals(null, display.fontSizeSp)
        assertEquals(0, display.lineDelta)
        assertEquals(0, display.letterDelta)
        assertTrue(display.showContinuousNavigation)
        assertTrue(display.showChapterOverview)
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
        val saved = ParagraphReviewDisplay(
            heightPercent = 101,
            fontDelta = Int.MAX_VALUE,
            lineDelta = 4,
            letterDelta = -99,
            collapseLines = -1,
            showContinuousNavigation = false,
            showChapterOverview = false,
        )
        assertEquals(
            ParagraphReviewDisplay(lineDelta = 4, showContinuousNavigation = false, showChapterOverview = false),
            saved.normalized(),
        )
        val valid = ParagraphReviewDisplay(95, -2, 5, 1, 5, cardSpacingDp = 7, fontSizeSp = 28)
        assertEquals(valid, valid.normalized())
    }

    @Test
    fun manuallyEnteredValuesCanBeAnyValueWithinTheirRanges() {
        val manuallyEntered = ParagraphReviewDisplay(
            heightPercent = 81,
            fontDelta = 3,
            lineDelta = 3,
            letterDelta = 2,
            collapseLines = 7,
            cardSpacingDp = 7,
            fontSizeSp = 36,
        )
        assertEquals(manuallyEntered, manuallyEntered.normalized())
    }

    @Test
    fun customSpacingAndValuesOutsideEditableRangesFallBackIndividually() {
        val invalid = ParagraphReviewDisplay(
            heightPercent = 49,
            fontDelta = 25,
            lineDelta = -3,
            letterDelta = 5,
            collapseLines = 11,
            cardSpacingDp = 33,
            fontSizeSp = 41,
        ).normalized()
        assertEquals(ParagraphReviewDisplay(), invalid)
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
