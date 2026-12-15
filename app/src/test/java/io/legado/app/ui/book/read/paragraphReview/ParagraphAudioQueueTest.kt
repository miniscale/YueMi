package io.legado.app.ui.book.read.paragraphReview

import io.legado.app.domain.model.ParagraphReviewItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ParagraphAudioQueueTest {
    @Test fun `tracks follow visible list order and omit collapsed loaded replies`() {
        val preview = item("preview", "https://example.org/1.mp3")
        val loaded = item("loaded", "https://example.org/2.mp3")
        val root = item("root", "https://example.org/0.mp3", replies = listOf(preview), replyCount = 2)
        val silent = item("silent")
        val next = item("next", "https://example.org/3.mp3")
        val replies = ParagraphRepliesState(expanded = false, items = listOf(loaded), page = 0)
        val collapsed = ParagraphReviewUiState(
            items = listOf(root, silent, next),
            replies = mapOf(root.id to replies),
        )

        assertEquals(
            listOf("https://example.org/0.mp3", "https://example.org/1.mp3", "https://example.org/3.mp3"),
            paragraphAudioTracks(collapsed).map { it.url },
        )
        val expanded = paragraphAudioTracks(
            collapsed.copy(replies = mapOf(root.id to replies.copy(expanded = true))),
        )
        assertEquals(
            listOf(root.id, preview.id, loaded.id, next.id),
            expanded.map { it.id },
        )
    }

    @Test fun `tracks exclude blocked roots and replies already removed from visible state`() {
        val blockedRoot = item("blocked-root", "https://example.org/blocked-root.mp3", content = "含屏蔽词")
        val blockedReply = item("blocked-reply", "https://example.org/blocked-reply.mp3", content = "含屏蔽词")
        val visibleReply = item("visible-reply", "https://example.org/visible.mp3")
        val root = item("root", "https://example.org/root.mp3", replies = listOf(blockedReply, visibleReply), replyCount = 2)
        val raw = ParagraphReviewUiState(items = listOf(blockedRoot, root))
        val rules = ReviewBlockRules(keywords = setOf("屏蔽词"))
        val hidden = rules.project(raw)

        assertEquals(
            listOf("https://example.org/root.mp3", "https://example.org/visible.mp3"),
            paragraphAudioTracks(hidden.visible).map { it.url },
        )
        assertTrue(hidden.hiddenRoots)
    }

    @Test fun `tracks ignore blank audio urls and keep only the first occurrence of a url`() {
        val duplicateReply = item("duplicate-reply", "https://example.org/a.mp3")
        val first = item("first", "https://example.org/a.mp3", replies = listOf(duplicateReply), replyCount = 1)
        val second = item("second", "https://example.org/b.mp3")
        val blank = item("blank", "   ")
        val duplicateRoot = item("duplicate-root", "https://example.org/b.mp3")
        val state = ParagraphReviewUiState(items = listOf(first, blank, second, duplicateRoot))

        val tracks = paragraphAudioTracks(state)
        assertEquals(listOf("first", "second"), tracks.map { it.id })
        assertEquals(listOf("https://example.org/a.mp3", "https://example.org/b.mp3"), tracks.map { it.url })
    }

    @Test fun `tracks stay in page order for empty initial state and appended pages`() {
        val first = item("first", "https://example.org/1.mp3")
        val second = item("second", "https://example.org/2.mp3")
        assertTrue(paragraphAudioTracks(ParagraphReviewUiState()).isEmpty())
        assertEquals(listOf("first"), paragraphAudioTracks(ParagraphReviewUiState(items = listOf(first))).map { it.id })
        assertEquals(
            listOf("first", "second"),
            paragraphAudioTracks(ParagraphReviewUiState(items = listOf(first, second))).map { it.id },
        )
        assertEquals(listOf("second"), paragraphAudioTracks(ParagraphReviewUiState(items = listOf(first.copy(audioUrl = null), second))).map { it.id })
    }

    @Test fun `next decision is pure and never wraps or jumps over a failed track`() {
        val tracks = listOf(track("a", "u/a"), track("b", "u/b"), track("c", "u/c"))
        assertEquals("u/b", nextParagraphAudioTrack(tracks, "u/a")?.url)
        assertNull(nextParagraphAudioTrack(tracks, "u/c"))
        assertNull(nextParagraphAudioTrack(tracks, "u/missing"))
        assertNull(nextParagraphAudioTrack(tracks, null))
        assertNull(nextParagraphAudioTrack(emptyList(), "u/a"))
        assertNull(nextParagraphAudioTrack(tracks, "u/a", continuous = false))
        assertNull(nextParagraphAudioTrack(tracks, "u/a", failedUrls = setOf("u/b")))
        assertEquals("u/b", nextParagraphAudioTrack(tracks, "u/a", failedUrls = setOf("u/c"))?.url)
    }

    @Test fun `queue normalizes blank and duplicate urls without mutating the caller list`() {
        val queue = ParagraphAudioQueue()
        val input = listOf(
            track("a", "u/a"),
            track("blank", " "),
            track("b", "u/b"),
            track("duplicate-a", "u/a"),
        )
        queue.updateQueue(input)
        assertEquals(listOf("u/a", "u/b"), queue.tracks.map { it.url })
        assertEquals(listOf("a", "b"), queue.tracks.map { it.id })
        assertEquals(4, input.size)
        input.toMutableList().clear()
        assertEquals(listOf("u/a", "u/b"), queue.tracks.map { it.url })
    }

    @Test fun `ended is consumed once per playback and the last track does not loop`() {
        val queue = ParagraphAudioQueue()
        queue.updateQueue(listOf(track("a", "u/a"), track("b", "u/b"), track("c", "u/c")))
        val first = queue.onManualStart("u/a")
        assertEquals("u/b", queue.onEnded(first, continuous = true))
        assertNull(queue.onEnded(first, continuous = true))
        val second = queue.onAutomaticStart("u/b")
        assertEquals("u/c", queue.onEnded(second, continuous = true))
        val third = queue.onAutomaticStart("u/c")
        assertNull(queue.onEnded(third, continuous = true))
        assertNull(queue.onEnded(third, continuous = true))
    }

    @Test fun `disabled continuous consumes ended and enabling later cannot resurrect it`() {
        val queue = ParagraphAudioQueue()
        queue.updateQueue(listOf(track("a", "u/a"), track("b", "u/b")))
        val first = queue.onManualStart("u/a")
        assertNull(queue.onEnded(first, continuous = false))
        assertNull(queue.onEnded(first, continuous = true))

        val replay = queue.onManualStart("u/a")
        assertEquals("u/b", queue.onEnded(replay, continuous = true))
    }

    @Test fun `replacing the active playback invalidates stale ended callbacks`() {
        val queue = ParagraphAudioQueue()
        queue.updateQueue(listOf(track("a", "u/a"), track("b", "u/b"), track("c", "u/c")))
        val first = queue.onManualStart("u/a")
        val second = queue.onManualStart("u/b")
        assertNotEquals(first, second)
        assertNull(queue.onEnded(first, continuous = true))
        assertEquals("u/c", queue.onEnded(second, continuous = true))
    }

    @Test fun `queue updates during playback choose the latest next track and appends become playable`() {
        val queue = ParagraphAudioQueue()
        queue.updateQueue(listOf(track("a", "u/a"), track("b", "u/b")))
        val first = queue.onManualStart("u/a")
        queue.updateQueue(listOf(track("a", "u/a"), track("b", "u/b"), track("c", "u/c")))
        assertEquals("u/b", queue.onEnded(first, continuous = true))

        val second = queue.onAutomaticStart("u/b")
        queue.updateQueue(listOf(track("c", "u/c"), track("a", "u/a"), track("b", "u/b"), track("d", "u/d")))
        assertEquals("u/d", queue.onEnded(second, continuous = true))
    }

    @Test fun `removing the active track or emptying the queue stops continuation without fallback`() {
        val queue = ParagraphAudioQueue()
        queue.updateQueue(listOf(track("a", "u/a"), track("b", "u/b")))
        val first = queue.onManualStart("u/a")
        queue.updateQueue(listOf(track("b", "u/b"), track("c", "u/c")))
        assertNull(queue.onEnded(first, continuous = true))

        val second = queue.onManualStart("u/b")
        queue.updateQueue(emptyList())
        assertNull(queue.onEnded(second, continuous = true))
        assertTrue(queue.tracks.isEmpty())
    }

    @Test fun `reset clears queue and prevents old playback from leaking into a new paragraph`() {
        val queue = ParagraphAudioQueue()
        queue.updateQueue(listOf(track("old-a", "u/old-a"), track("old-b", "u/old-b")))
        val old = queue.onManualStart("u/old-a")
        queue.reset()
        assertTrue(queue.tracks.isEmpty())
        assertNull(queue.activeUrl)
        assertNull(queue.onEnded(old, continuous = true))

        queue.updateQueue(listOf(track("new-a", "u/new-a"), track("new-b", "u/new-b")))
        val fresh = queue.onManualStart("u/new-a")
        assertNotEquals(old, fresh)
        assertNull(queue.onEnded(old, continuous = true))
        assertEquals("u/new-b", queue.onEnded(fresh, continuous = true))
    }

    @Test fun `playback failure never advances or retries and blocks that url until a manual start`() {
        val queue = ParagraphAudioQueue()
        queue.updateQueue(listOf(track("a", "u/a"), track("b", "u/b"), track("c", "u/c")))
        val first = queue.onManualStart("u/a")
        assertEquals("u/b", queue.onEnded(first, continuous = true))
        val failed = queue.onAutomaticStart("u/b")
        queue.onFailure(failed, "u/b")
        assertNull(queue.onEnded(failed, continuous = true))

        val replay = queue.onManualStart("u/a")
        assertNull(queue.onEnded(replay, continuous = true))
        val manualLater = queue.onManualStart("u/c")
        assertNull(queue.onEnded(manualLater, continuous = true))

        val retried = queue.onManualStart("u/b")
        assertEquals("u/c", queue.onEnded(retried, continuous = true))
    }

    @Test fun `stale failure does not poison the replacement track or its candidates`() {
        val queue = ParagraphAudioQueue()
        queue.updateQueue(listOf(track("a", "u/a"), track("b", "u/b"), track("c", "u/c")))
        val stale = queue.onManualStart("u/a")
        val active = queue.onManualStart("u/b")
        queue.onFailure(stale, "u/a")
        assertEquals("u/c", queue.onEnded(active, continuous = true))

        val again = queue.onManualStart("u/a")
        assertEquals("u/b", queue.onEnded(again, continuous = true))
    }

    @Test fun `failure marks are pruned when their track leaves the visible queue`() {
        val queue = ParagraphAudioQueue()
        queue.updateQueue(listOf(track("a", "u/a"), track("b", "u/b"), track("c", "u/c")))
        val failed = queue.onManualStart("u/b")
        queue.onFailure(failed, "u/b")
        queue.updateQueue(listOf(track("a", "u/a"), track("b", "u/b"), track("c", "u/c")))
        assertNull(queue.onEnded(queue.onManualStart("u/a"), continuous = true))

        queue.updateQueue(listOf(track("a", "u/a"), track("c", "u/c")))
        queue.updateQueue(listOf(track("a", "u/a"), track("b", "u/b"), track("c", "u/c")))
        assertEquals("u/b", queue.onEnded(queue.onManualStart("u/a"), continuous = true))
    }

    @Test fun `feed follows blocked and focused visible results and reseeds only visible tracks after reset`() {
        val queue = ParagraphAudioQueue()
        val feed = ParagraphAudioQueueFeed(queue::updateQueue)
        val blocked = item("blocked", "u/blocked", content = "屏蔽词", isGod = true)
        val focused = item("focused", "u/focused", isGod = true)
        val focusedNext = item("focused-next", "u/focused-next", isGod = true)
        val normal = item("normal", "u/normal")
        val visible = ReviewBlockRules(keywords = setOf("屏蔽词"))
            .project(ParagraphReviewUiState(items = listOf(blocked, focused, focusedNext, normal))).visible

        feed.show(visible)
        assertEquals(listOf("u/focused", "u/focused-next", "u/normal"), queue.tracks.map { it.url })

        val godOnly = ReviewFocus.GOD.applyTo(visible)
        feed.show(godOnly)
        assertEquals(listOf("u/focused", "u/focused-next"), queue.tracks.map { it.url })

        val started = queue.onManualStart("u/focused")
        queue.reset()
        assertTrue(queue.tracks.isEmpty())
        feed.resume()
        assertEquals(listOf("u/focused", "u/focused-next"), queue.tracks.map { it.url })
        assertNull(queue.onEnded(started, continuous = true))
        val restarted = queue.onManualStart("u/focused")
        assertEquals("u/focused-next", queue.onEnded(restarted, continuous = true))
    }

    private fun item(
        id: String,
        audioUrl: String? = null,
        replies: List<ParagraphReviewItem> = emptyList(),
        replyCount: Int = replies.size,
        content: String = "",
        isGod: Boolean = false,
    ) = ParagraphReviewItem(
        id = id, audioUrl = audioUrl, replies = replies, replyCount = replyCount, content = content, isGod = isGod,
    )

    private fun track(id: String, url: String) = ParagraphAudioTrack(id = id, url = url)
}
