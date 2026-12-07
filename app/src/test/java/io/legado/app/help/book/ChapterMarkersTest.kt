package io.legado.app.help.book

import io.legado.app.data.entities.BookChapter
import org.junit.Assert.assertEquals
import org.junit.Test

class ChapterMarkersTest {
    @Test
    fun `easter egg badges use television icon while custom text stays intact`() {
        for (badge in listOf("彩蛋", "彩蛋章")) {
            val markers = ChapterMarkers(badge = badge)
            assertEquals(true, markers.showVideoIcon)
            assertEquals("", markers.displayBadge)
            assertEquals(badge, markers.badge)
        }
        val custom = ChapterMarkers(badge = "月票番外")
        assertEquals(false, custom.showVideoIcon)
        assertEquals("月票番外", custom.displayBadge)
        assertEquals(true, ChapterMarkers(hasVideo = true, badge = "全订番外").showVideoIcon)
    }

    @Test
    fun `markers survive serialization and clearing`() {
        val chapter = BookChapter()
        ChapterMarkers.set(chapter, true, true, "月票番外")
        val restored = BookChapter(variable = chapter.variable)
        assertEquals(ChapterMarkers(true, true, "月票番外"), ChapterMarkers.from(restored))
        ChapterMarkers.set(restored, false, false, "")
        assertEquals(ChapterMarkers(), ChapterMarkers.from(BookChapter(variable = restored.variable)))
    }

    @Test
    fun `old variables cannot restore stale markers`() {
        val old = BookChapter()
        ChapterMarkers.set(old, true, true, "旧徽标")
        old.variableMap["custom"] = "保留"
        val chapter = BookChapter()
        ChapterMarkers.set(chapter, false, false, "新徽标")
        ChapterMarkers.mergeVariables(chapter, old.variableMap)
        assertEquals(ChapterMarkers(false, false, "新徽标"), ChapterMarkers.from(chapter))
        assertEquals("保留", BookChapter(variable = chapter.variable).variableMap["custom"])
    }
}
