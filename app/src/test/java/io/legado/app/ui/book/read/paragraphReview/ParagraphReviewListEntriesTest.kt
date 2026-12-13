package io.legado.app.ui.book.read.paragraphReview

import io.legado.app.domain.model.ParagraphReviewItem
import org.junit.Assert.*
import org.junit.Test

class ParagraphReviewListEntriesTest {
    @Test fun `first loaded rows do not inherit the initial loading footer anchor`() {
        val empty = paragraphReviewListEntries(ParagraphReviewUiState(loading = true))
        val first = paragraphReviewListEntries(ParagraphReviewUiState(items = listOf(ParagraphReviewItem(id = "first"))))
        assertNotEquals(empty.last().key, first.last().key)
        val appended = paragraphReviewListEntries(ParagraphReviewUiState(items = listOf(
            ParagraphReviewItem(id = "first"), ParagraphReviewItem(id = "second"))))
        assertEquals(first.last().key, appended.last().key)
        assertEquals(first.first().key, appended.first().key)
    }

    @Test fun `empty filtered pages advance auto load projection even when loading transition is skipped`() {
        val state = ParagraphReviewUiState(page = 0, pageKey = "first", hasMore = true)
        val before = paragraphReviewListEntries(state)
        val after = paragraphReviewListEntries(state.copy(page = 1, pageKey = "second"))
        assertNotEquals(before, after)
        assertEquals(before.map { it.key }, after.map { it.key })
        assertTrue(after.filterIsInstance<ParagraphReviewListEntry.Footer>().single().hasMore)
    }

    @Test fun `hundreds of replies are separate lazy entries with stable keys`() {
        val replies = (1..500).map { ParagraphReviewItem(id = "r$it") }
        val state = ParagraphReviewUiState(items = listOf(ParagraphReviewItem(id = "root")),
            replies = mapOf("root" to ParagraphRepliesState(expanded = true, items = replies, hasMore = false)))
        val entries = paragraphReviewListEntries(state)
        assertEquals(503, entries.size)
        assertEquals(500, entries.filterIsInstance<ParagraphReviewListEntry.Reply>().size)
        assertEquals(entries.size, entries.map { it.key }.distinct().size)
        assertEquals(ParagraphReviewCardSegment.FIRST, (entries.first() as ParagraphReviewListEntry.Root).segment)
        assertTrue(entries[501] is ParagraphReviewListEntry.ReplyFooter)
        assertTrue(entries.last() is ParagraphReviewListEntry.Footer)
        assertEquals(entries.map { it.key }, paragraphReviewListEntries(state.copy(loading = true)).map { it.key })
    }

    @Test fun `collapsed rows retain deduplicated inline preview and remaining count`() {
        val root = ParagraphReviewItem(id = "root", replyCount = 5,
            replies = listOf(ParagraphReviewItem(id = "a"), ParagraphReviewItem(id = "a")))
        val entries = paragraphReviewListEntries(ParagraphReviewUiState(items = listOf(root)))
        assertEquals(1, entries.filterIsInstance<ParagraphReviewListEntry.Reply>().size)
        assertEquals(4, entries.filterIsInstance<ParagraphReviewListEntry.ReplyToggle>().single().count)
        assertFalse(entries.any { it is ParagraphReviewListEntry.ReplyFooter })
    }

    @Test fun `expanded replies keep first occurrence and scan each input only once`() {
        val inline = CountingList((0 until 100).map { ParagraphReviewItem(id = "r$it", content = "inline") })
        val loaded = CountingList((50 until 550).map { ParagraphReviewItem(id = "r$it", content = "loaded") })
        val root = ParagraphReviewItem(id = "root", replies = inline)
        val entries = paragraphReviewListEntries(ParagraphReviewUiState(items = listOf(root),
            replies = mapOf("root" to ParagraphRepliesState(expanded = true, items = loaded))))
        val replies = entries.filterIsInstance<ParagraphReviewListEntry.Reply>()
        assertEquals((0 until 550).map { "r$it" }, replies.map { it.item.id })
        assertEquals("inline", replies[50].item.content)
        assertEquals("loaded", replies[100].item.content)
        assertTrue(replies.all { it.segment == ParagraphReviewCardSegment.MIDDLE })
        assertEquals(100, inline.reads)
        assertEquals(500, loaded.reads)
    }

    @Test fun `loading quote and page updates reuse conversation rows without rescanning replies`() {
        val inline = CountingList((0 until 100).map { ParagraphReviewItem(id = "r$it") })
        val loaded = CountingList((50 until 550).map { ParagraphReviewItem(id = "r$it") })
        val state = ParagraphReviewUiState(items = listOf(ParagraphReviewItem(id = "root", replies = inline)),
            replies = mapOf("root" to ParagraphRepliesState(expanded = true, items = loaded)))
        val projector = ParagraphReviewListProjector()
        val before = projector.project(state)
        val after = projector.project(state.copy(loading = true, page = 1, quote = "quote", quoteExpanded = true))
        assertEquals(100, inline.reads)
        assertEquals(500, loaded.reads)
        assertSame(before.first(), after[1])
        assertTrue((after.first() as ParagraphReviewListEntry.Quote).expanded)
        assertTrue((after.last() as ParagraphReviewListEntry.Footer).loading)
        assertEquals(1, (after.last() as ParagraphReviewListEntry.Footer).page)
        assertEquals(paragraphReviewListEntries(state.copy(loading = true, page = 1, quote = "quote", quoteExpanded = true)), after)
    }

    @Test fun `appending a page and expanding another thread never rescan earlier replies`() {
        val inline = CountingList(List(100) { ParagraphReviewItem(id = "r$it") })
        val first = ParagraphReviewItem(id = "first", replies = inline)
        val second = ParagraphReviewItem(id = "second", replyCount = 1)
        val projector = ParagraphReviewListProjector()
        val state = ParagraphReviewUiState(items = listOf(first))
        val original = projector.project(state)
        val next = state.copy(items = state.items + second, page = 1)
        val appended = projector.project(next)
        val expanded = next.copy(replies = mapOf("second" to ParagraphRepliesState(expanded = true,
            items = listOf(ParagraphReviewItem(id = "new")))))
        val updated = projector.project(expanded)
        assertEquals(100, inline.reads)
        assertSame(original[100], appended[100])
        assertSame(original[100], updated[100])
        assertEquals("footer", original.last().key)
        assertEquals(102, original.size)
        assertEquals(paragraphReviewListEntries(next), appended)
        assertEquals(paragraphReviewListEntries(expanded), updated)
    }

    @Test fun `replacing a root with the same id or reordering does not retain stale entries`() {
        val first = ParagraphReviewItem(id = "a", replies = listOf(ParagraphReviewItem(id = "r")))
        val second = ParagraphReviewItem(id = "b")
        val projector = ParagraphReviewListProjector()
        val state = ParagraphReviewUiState(items = listOf(first, second))
        val before = projector.project(state)
        val changed = state.copy(items = listOf(first.copy(content = "new", replies = emptyList()), second))
        assertEquals(paragraphReviewListEntries(changed), projector.project(changed))
        val reordered = state.copy(items = listOf(second, first))
        assertEquals(paragraphReviewListEntries(reordered), projector.project(reordered))
        assertEquals(paragraphReviewListEntries(state), before)
        assertEquals(paragraphReviewListEntries(ParagraphReviewUiState()), projector.project(ParagraphReviewUiState()))
    }

    @Test fun `conversation projection invalidates for changed replies and changed root list`() {
        val projector = ParagraphReviewListProjector()
        val root = ParagraphReviewItem(id = "root", replyCount = 1)
        val state = ParagraphReviewUiState(items = listOf(root))
        projector.project(state)
        val expanded = state.copy(replies = mapOf("root" to ParagraphRepliesState(expanded = true,
            items = listOf(ParagraphReviewItem(id = "reply")), hasMore = false)))
        assertEquals(paragraphReviewListEntries(expanded), projector.project(expanded))
        val replaced = state.copy(items = listOf(ParagraphReviewItem(id = "new")))
        val entries = projector.project(replaced)
        assertEquals(paragraphReviewListEntries(replaced), entries)
        assertEquals("root:new", entries.first().key)
    }

    @Test fun `prefetch reaches only pagination footers within three rows ahead`() {
        val entries = paragraphReviewListEntries(ParagraphReviewUiState(
            items = (0..9).map { ParagraphReviewItem(id = "$it") },
        ))
        assertTrue(paragraphReviewPrefetchEntries(entries, 6, entries[6].key).isEmpty())
        assertEquals(listOf(entries.last()), paragraphReviewPrefetchEntries(entries, 7, entries[7].key))
        assertTrue(paragraphReviewPrefetchEntries(entries, entries.lastIndex, entries.last().key).isEmpty())
    }

    @Test fun `prefetch rejects obsolete layout anchors and invalid indices`() {
        val entries = paragraphReviewListEntries(ParagraphReviewUiState(
            items = listOf(ParagraphReviewItem(id = "new")),
        ))
        assertTrue(paragraphReviewPrefetchEntries(entries, 0, "root:old").isEmpty())
        assertTrue(paragraphReviewPrefetchEntries(entries, -1, "root:new").isEmpty())
        assertTrue(paragraphReviewPrefetchEntries(entries, entries.size, "footer").isEmpty())
    }

    @Test fun `prefetch includes expanded reply footer without opening collapsed replies`() {
        val root = ParagraphReviewItem(id = "root", replyCount = 10)
        val state = ParagraphReviewUiState(items = listOf(root), replies = mapOf(
            "root" to ParagraphRepliesState(expanded = true, items = listOf(ParagraphReviewItem(id = "reply"))),
        ))
        val expanded = paragraphReviewListEntries(state)
        assertEquals(listOf(expanded[2], expanded[3]), paragraphReviewPrefetchEntries(expanded, 0, expanded[0].key))
        val collapsed = paragraphReviewListEntries(state.copy(replies = emptyMap()))
        assertEquals(listOf(collapsed.last()), paragraphReviewPrefetchEntries(collapsed, 0, collapsed[0].key))
    }

    private class CountingList<T>(private val values: List<T>) : AbstractList<T>() {
        var reads = 0
        override val size get() = values.size
        override fun get(index: Int): T { reads++; return values[index] }
    }

    @Test fun `inline only conversation ends on last reply and standalone root has all corners`() {
        val root = ParagraphReviewItem(id = "root", replies = listOf(ParagraphReviewItem(id = "a")))
        val entries = paragraphReviewListEntries(ParagraphReviewUiState(items = listOf(root, ParagraphReviewItem(id = "next"))))
        assertEquals(ParagraphReviewCardSegment.LAST, entries.filterIsInstance<ParagraphReviewListEntry.Reply>().single().segment)
        val next = entries.filterIsInstance<ParagraphReviewListEntry.Root>().last()
        assertEquals(ParagraphReviewCardSegment.SINGLE, next.segment)
        assertFalse(next.hasToggle)
    }
}
