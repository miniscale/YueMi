package io.legado.app.ui.browser

import android.webkit.WebView
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class WebPageFindTest {
    private val webView = mockk<WebView>(relaxUnitFun = true)
    private val counts = mutableListOf<Int>()
    private val find = WebPageFind(webView) { counts.add(it) }
    private var listener: WebView.FindListener? = null

    @Before fun captureListener() {
        every { webView.setFindListener(matchNullable<WebView.FindListener> { true }) } answers {
            listener = firstArg()
        }
    }

    @Test fun noMatchReportsZeroOnlyOnceAndAllowsAnotherSearch() {
        find.search("missing")
        val request = checkNotNull(listener)
        request.onFindResultReceived(0, 0, false)
        assertTrue(counts.isEmpty())
        request.onFindResultReceived(0, 0, true)
        request.onFindResultReceived(0, 1, true)
        assertEquals(listOf(0), counts)
        assertNull(listener)

        find.search("missing")
        verify(exactly = 2) { webView.findAllAsync("missing") }
        verify(exactly = 0) { webView.findNext(any()) }
    }

    @Test fun repeatAdvancesOnlyAfterARealMatchAndUsesTheFinalTotal() {
        val query = "文本.*'\\$"
        find.search(" $query ")
        checkNotNull(listener).onFindResultReceived(0, 1, false)
        assertTrue(counts.isEmpty())
        checkNotNull(listener).onFindResultReceived(0, 3, true)
        find.search(query)
        checkNotNull(listener).onFindResultReceived(1, 3, true)
        assertEquals(listOf(3, 3), counts)
        verify(exactly = 1) { webView.findAllAsync(query) }
        verify(exactly = 1) { webView.findNext(true) }
    }

    @Test fun oldResultCannotNotifyOrUnregisterANewerRequest() {
        find.search("old")
        val old = checkNotNull(listener)
        find.search("new")
        val current = checkNotNull(listener)
        old.onFindResultReceived(0, 7, true)
        assertSame(current, listener)
        current.onFindResultReceived(0, 2, true)
        assertEquals(listOf(2), counts)
    }

    @Test fun blankSubmissionAndPageCleanupDropHighlightsAndPendingResults() {
        find.search("word")
        checkNotNull(listener).onFindResultReceived(0, 2, true)
        find.search("   ")
        find.search("word")
        val pending = checkNotNull(listener)
        find.clear()
        assertNull(listener)
        pending.onFindResultReceived(0, 8, true)
        assertEquals(listOf(2), counts)
        verify(exactly = 2) { webView.clearMatches() }
        verify(exactly = 2) { webView.findAllAsync("word") }
        verify(exactly = 0) { webView.findAllAsync("") }
    }
}
