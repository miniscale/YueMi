package io.legado.app.ui.book.cacheSelector

import io.legado.app.constant.BookType
import io.legado.app.data.entities.BookGroup
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BookCacheGroupFilterTest {
    @Test
    fun allAndCustomGroupsPreserveMultipleMemberships() {
        assertTrue(matchesBookCacheGroup(3L, BookType.text, null, 3L))
        assertTrue(matchesBookCacheGroup(3L, BookType.text, BookGroup.IdAll, 3L))
        assertTrue(matchesBookCacheGroup(3L, BookType.text, 1L, 3L))
        assertTrue(matchesBookCacheGroup(3L, BookType.text, 2L, 3L))
        assertFalse(matchesBookCacheGroup(3L, BookType.text, 4L, 7L))
        assertFalse(matchesBookCacheGroup(3L, BookType.text, -99L, 3L))
    }

    @Test
    fun removedGroupBitsDoNotPreventUngroupedMembership() {
        assertTrue(matchesBookCacheGroup(4L, BookType.text, BookGroup.IdNetNone, 3L))
        assertFalse(matchesBookCacheGroup(2L, BookType.text, BookGroup.IdNetNone, 3L))
        assertTrue(matchesBookCacheGroup(0L, BookType.text, BookGroup.IdNetNone, 0L))
    }

    @Test
    fun networkUngroupedExcludesLocalAudioAndVideo() {
        for (type in listOf(BookType.local, BookType.audio, BookType.video)) {
            assertFalse(matchesBookCacheGroup(0L, type or BookType.text, BookGroup.IdNetNone, 3L))
        }
        assertTrue(matchesBookCacheGroup(0L, BookType.image, BookGroup.IdNetNone, 3L))
    }

    @Test
    fun localUngroupedIncludesLocalMediaAsBookDaoDoes() {
        for (type in listOf(BookType.text, BookType.audio, BookType.video)) {
            assertTrue(matchesBookCacheGroup(0L, type or BookType.local, BookGroup.IdLocalNone, 3L))
            assertFalse(matchesBookCacheGroup(1L, type or BookType.local, BookGroup.IdLocalNone, 3L))
        }
        assertFalse(matchesBookCacheGroup(0L, BookType.text, BookGroup.IdLocalNone, 3L))
    }

    @Test
    fun specialGroupsUseTypeBits() {
        val type = BookType.local or BookType.audio or BookType.video or BookType.updateError
        for (id in listOf(BookGroup.IdLocal, BookGroup.IdAudio, BookGroup.IdVideo, BookGroup.IdError)) {
            assertTrue(matchesBookCacheGroup(0L, type, id, 0L))
            assertFalse(matchesBookCacheGroup(0L, BookType.text, id, 0L))
        }
    }

    @Test
    fun searchMatchesNameOrAuthorIgnoringCaseAndBlankQuery() {
        assertTrue(matchesBookCacheSearch("Book", "Writer", "BOOK"))
        assertTrue(matchesBookCacheSearch("Book", "Writer", "writer"))
        assertTrue(matchesBookCacheSearch("Book", "Writer", "  "))
        assertFalse(matchesBookCacheSearch("Book", "Writer", "missing"))
    }
}
