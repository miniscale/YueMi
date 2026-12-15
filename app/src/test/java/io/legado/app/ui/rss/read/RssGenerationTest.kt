package io.legado.app.ui.rss.read

import io.legado.app.data.entities.RssReadRecord
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class RssGenerationTest {
    @Test fun switchingArticleCancelsRefreshAndRejectsLateRegistration() {
        val gate = RssGeneration()
        val actions = mutableListOf<String>()
        val initial = gate.begin()
        gate.track(initial) { actions.add("initial") }
        val refresh = gate.begin()
        gate.track(refresh) { actions.add("refresh") }
        gate.track(initial) { actions.add("late") }
        gate.begin()
        assertEquals(listOf("initial", "late", "refresh"), actions)
    }

    @Test fun onlyRefreshCanCommit() = runTest {
        val gate = RssGeneration()
        val first = gate.begin()
        val refresh = gate.begin()
        val writes = mutableListOf<String>()
        gate.commit(refresh) { writes.add("new") }
        gate.commit(first) { writes.add("old") }
        gate.commit(first) { writes.add("error") }
        assertEquals(listOf("new"), writes)
    }

    @Test fun sameLinkKeepsOriginAndPosition() {
        val a = RssReadRecord("link", origin = "a", sort = "sort", durPos = 7)
        val articles = listOf(a, a.copy(origin = "b", durPos = 11)).map { it.toRssArticle() }
        assertEquals(listOf("a", "b"), articles.map { it.origin })
        assertEquals(listOf(7, 11), articles.map { it.durPos })
        assertEquals("sort", articles.last().sort)
    }
}
