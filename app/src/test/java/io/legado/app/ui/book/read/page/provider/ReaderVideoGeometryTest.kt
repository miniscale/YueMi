package io.legado.app.ui.book.read.page.provider

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReaderVideoGeometryTest {
    @Test
    fun terminalVideoUsesRemainingContentSpaceWithoutTrailingSpacing() {
        val layout = readerVideoGeometry(400f, 800f, 150f, 20f, true, false)
        assertFalse(layout.breakBefore)
        assertEquals(650f, layout.height, 0f)
        assertEquals(0f, layout.spacingAfter, 0f)
        // 9:16 画面在 fit 下由原横条的约 127px 宽增至约 366px。
        assertTrue(layout.height * 9f / 16f > 350f)
    }

    @Test
    fun middleVideoLeavesRoomForFollowingTextAndOtherVideos() {
        val first = readerVideoGeometry(400f, 800f, 100f, 20f, false, false)
        assertEquals(400f, first.height, 0f)
        assertEquals(20f, first.spacingAfter, 0f)
        val last = readerVideoGeometry(400f, 800f, 100f + first.height + first.spacingAfter, 20f, true, false)
        assertTrue(last.breakBefore)
        assertEquals(800f, last.height, 0f)
    }

    @Test
    fun tinyRemainderMovesVideoToNextPageOrHalfPage() {
        val layout = readerVideoGeometry(400f, 800f, 700f, 20f, true, false)
        assertTrue(layout.breakBefore)
        assertEquals(800f, layout.height, 0f)
        val halfPage = readerVideoGeometry(500f, 700f, 200f, 20f, true, false)
        assertFalse(halfPage.breakBefore)
        assertEquals(500f, halfPage.height, 0f)
    }

    @Test
    fun scrollingVideoIsBoundedByViewportAndDoesNotDependOnChapterOffset() {
        val first = readerVideoGeometry(400f, 800f, 0f, 20f, true, true)
        val later = readerVideoGeometry(400f, 800f, 750f, 20f, true, true)
        assertFalse(later.breakBefore)
        assertEquals(first, later)
        assertEquals(800f, later.height, 0f)
        assertTrue(later.height <= 800f)
    }

    @Test
    fun sameSlotFitsPosterAndVideoWithDifferentAspectRatios() {
        val slot = readerVideoGeometry(400f, 800f, 0f, 20f, true, true)
        val poster = fitReaderVideo(400f, slot.height, 1920, 1080)!!
        val video = fitReaderVideo(400f, slot.height, 1080, 1920)!!
        assertEquals(225f, poster.height, 0f)
        assertTrue(video.height > 700f)
        assertEquals(400f, video.width, 0.01f)
        assertEquals(400f, readerVideoGeometry(400f, 800f, 0f, 20f, false, false).height, 0f)
    }

    @Test
    fun fitPreservesLandscapePortraitSquareRotationAndPixelAspect() {
        assertEquals(ReaderVideoFit(0f, 187.5f, 400f, 225f), fitReaderVideo(400f, 600f, 1920, 1080))
        assertEquals(ReaderVideoFit(31.25f, 0f, 337.5f, 600f), fitReaderVideo(400f, 600f, 1080, 1920))
        assertEquals(ReaderVideoFit(0f, 100f, 400f, 400f), fitReaderVideo(400f, 600f, 500, 500))
        assertEquals(fitReaderVideo(400f, 600f, 1080, 1920), fitReaderVideo(400f, 600f, 1920, 1080, 1f, 90))
        assertEquals(ReaderVideoFit(0f, 200f, 400f, 200f), fitReaderVideo(400f, 600f, 100, 100, 2f))
        assertEquals(null, fitReaderVideo(400f, 600f, 0, 0))
        assertEquals(null, fitReaderVideo(400f, 600f, 100, 100, Float.NaN))
    }

    @Test
    fun landscapeViewportAndExtremeSpacingStayWithinContentBounds() {
        val layout = readerVideoGeometry(900f, 350f, 0f, 500f, false, false)
        assertFalse(layout.breakBefore)
        assertEquals(175f, layout.height, 0f)
        assertEquals(175f, layout.spacingAfter, 0f)
        val terminal = readerVideoGeometry(900f, 350f, 0f, 500f, true, false)
        assertEquals(350f, terminal.height, 0f)
    }
}
