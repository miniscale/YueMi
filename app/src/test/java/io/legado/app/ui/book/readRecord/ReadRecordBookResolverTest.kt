package io.legado.app.ui.book.readRecord

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ReadRecordBookResolverTest {
    @Test
    fun exactAuthorMatchOpensWithoutNameFallback() = runTest {
        val book = resolveReadRecordBook("作者甲", { "甲书" }, { error("不应回退书名") })
        assertEquals("甲书", book)
    }

    @Test
    fun missingKnownAuthorSearchesInsteadOfOpeningOtherAuthor() = runTest {
        val book = resolveReadRecordBook("作者甲", { null }, { listOf("乙书") })
        assertNull(book)
    }

    @Test
    fun missingAuthorOpensOnlyUniqueNameCandidate() = runTest {
        val book = resolveReadRecordBook("", { error("缺作者不应优先精确查询") }, { listOf("甲书") })
        assertEquals("甲书", book)
    }

    @Test
    fun missingAuthorWithMultipleCandidatesSearches() = runTest {
        val book = resolveReadRecordBook("", { "无作者书" }, { listOf("无作者书", "乙书") })
        assertNull(book)
    }

    @Test
    fun missingAuthorWithNoCandidatesSearches() = runTest {
        val book = resolveReadRecordBook<String>("", { null }, { emptyList() })
        assertNull(book)
    }

    @Test
    fun whitespaceAuthorUsesUniqueCandidatePolicy() = runTest {
        val book = resolveReadRecordBook("  ", { error("空白作者视为缺失") }, { listOf("甲书", "乙书") })
        assertNull(book)
    }
}
