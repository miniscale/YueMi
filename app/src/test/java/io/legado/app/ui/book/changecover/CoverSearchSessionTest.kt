package io.legado.app.ui.book.changecover

import org.junit.Assert.*
import org.junit.Test

class CoverSearchSessionTest {
    @Test fun switchingGroupsRejectsOldCacheResultsAndCompletion() {
        val session = CoverSearchSession()
        val old = session.begin()
        val current = session.begin()
        val published = mutableListOf<String>()
        assertFalse(session.commit(old) { published.add("old cache") })
        assertFalse(session.commit(old) { published.add("old result") })
        assertFalse(session.commit(old) { published.add("old completion") })
        assertTrue(session.commit(current) { published.add("new result") })
        assertEquals(listOf("new result"), published)
    }

    @Test fun stopInvalidatesPendingRuleAndResumeGetsNewIdentity() {
        val session = CoverSearchSession()
        val rule = session.begin()
        session.begin()
        assertFalse(session.commit(rule) { fail("stopped rule published") })
        val resumed = session.begin()
        assertTrue(session.commit(resumed) { })
        assertFalse(session.commit(rule) { fail("old rule published after resume") })
    }
}
