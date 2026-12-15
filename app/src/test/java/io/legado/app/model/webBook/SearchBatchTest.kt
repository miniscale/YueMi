package io.legado.app.model.webBook

import io.legado.app.data.dao.BookSourceDao
import io.legado.app.data.dao.UrlCandidate
import io.legado.app.data.entities.BookSourcePart
import io.legado.app.data.entities.SearchBook
import io.legado.app.data.repository.resolveSearchScope
import io.mockk.*
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class SearchBatchTest {
    @Test fun scopeUsesUniqueChunksAndKeepsDisabledSelections() {
        val dao = mockk<BookSourceDao>()
        val parts = (0..1000).map { BookSourcePart("$it", customOrder = -it, enabled = false) }
        every { dao.selectedParts(any()) } answers { firstArg<List<String>>().map { parts[it.toInt()] } }
        val raw = (parts + parts).joinToString(";;") { "s::${it.bookSourceUrl}" }
        assertEquals(parts.reversed(), resolveSearchScope(raw, dao).parts)
        verify(exactly = 2) { dao.selectedParts(any()) }
        every { dao.getEnabledPartByGroup("missing") } returns emptyList()
        every { dao.allEnabledPart } returns listOf(BookSourcePart("fallback"))
        assertEquals("fallback", resolveSearchScope("missing", dao).parts.single().bookSourceUrl)
        every { dao.getEnabledPartByGroup("ok") } returns parts
        assertEquals("ok", resolveSearchScope("missing,ok", dao).scope)
    }

    @Test fun stableAcrossBatches() = runTest {
        val index = SearchIndex("k")
        fun book(n: String, o: String, a: String = "a", kind: String? = null) =
            SearchBook(name = n, origin = o, author = a, kind = kind)
        repeat(100) { batch -> index.merge(List(10) { book("k${batch * 10 + it}", "1") }, false) }
        val first = index.merge(listOf(book("k9", "2")), false)
        assertEquals(1000, first.size)
        assertEquals("k9", first.first().name)
        val next = index.merge(listOf(book("k0", "2"), book("k", "1"), book("k9", "1", kind = "k"), book("k0", "1", "b")), false)
        assertEquals(1003, next.size)
        assertEquals(listOf("k", "k9", "k9", "k0"), next.take(4).map { it.name })
        assertEquals(2, next[2].origins.size)
    }

    @Test fun invalidPatternDoesNotStopFallback() {
        val candidates = listOf(UrlCandidate("a", "["), UrlCandidate("b", "abc.*"))
        repeat(10) { assertEquals("b", candidates.single { it.matches("abc$it") }.bookSourceUrl) }
    }

    @Test fun progressCoalescesAndFlushes() {
        val gate = SearchProgressGate()
        assertTrue(gate.shouldPublish(0))
        repeat(300) { assertFalse(gate.shouldPublish(1)) }
        assertTrue(gate.shouldPublish(200))
    }
}
