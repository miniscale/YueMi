package io.legado.app.data.repository

import io.legado.app.data.dao.BookSourceDao
import io.legado.app.data.dao.SearchBookDao
import io.legado.app.data.entities.BookSourcePart
import io.legado.app.data.entities.SearchBook
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class CoverSearchRepositoryTest {
    private val sourceDao = mockk<BookSourceDao>()
    private val searchDao = mockk<SearchBookDao>()
    private val repository = CoverSearchRepository(sourceDao, searchDao)

    @Test
    fun validGroupUsesSameGroupForSourcesAndCachedCovers() = runTest {
        every { sourceDao.getEnabledPartByGroup("A") } returns listOf(BookSourcePart(bookSourceUrl = "source-a"))
        every { searchDao.getEnableHasCover("book", "author", "A") } returns emptyList()

        val snapshot = repository.load("book", "author", "A")

        assertEquals("A", snapshot.group)
        assertEquals(listOf("source-a"), snapshot.sourceUrls)
        verify(exactly = 0) { sourceDao.allEnabledPart }
    }

    @Test
    fun missingOrDisabledGroupFallsBackToAllForSourcesAndCache() = runTest {
        every { sourceDao.getEnabledPartByGroup("missing") } returns emptyList()
        every { sourceDao.allEnabledPart } returns listOf(BookSourcePart(bookSourceUrl = "all"))
        every { searchDao.getEnableHasCover("book", "author", "") } returns emptyList()

        val snapshot = repository.load("book", "author", "missing")

        assertEquals("", snapshot.group)
        assertEquals(listOf("all"), snapshot.sourceUrls)
        verify(exactly = 1) { searchDao.getEnableHasCover("book", "author", "") }
    }

    @Test
    fun blankGroupUsesAllSourcesWithoutGroupLookup() = runTest {
        every { sourceDao.allEnabledPart } returns emptyList()
        every { searchDao.getEnableHasCover("book", "author", "") } returns emptyList()

        assertEquals("", repository.load("book", "author", " ").group)

        verify(exactly = 0) { sourceDao.getEnabledPartByGroup(any()) }
    }

    @Test
    fun cachedCandidatePreservesCoverIdentityAndSourceOrder() = runTest {
        every { sourceDao.allEnabledPart } returns emptyList()
        every { searchDao.getEnableHasCover("book", "author", "") } returns listOf(
            SearchBook(bookUrl = "book-url", origin = "source", originName = "Source",
                coverUrl = "cover", originOrder = 7, variable = "variables")
        )

        val cover = repository.load("book", "author", "").covers.single()

        assertEquals("book-url", cover.bookUrl)
        assertEquals("source", cover.origin)
        assertEquals("cover", cover.coverUrl)
        assertEquals(7, cover.originOrder)
        assertEquals("variables", cover.variable)
    }
}
