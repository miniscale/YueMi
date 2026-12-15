package io.legado.app.model

import io.legado.app.domain.model.ParagraphReviewLocator
import org.junit.Assert.*
import org.junit.Test

class ParagraphReviewNavigatorTest {
    @Test fun `switch validates marker and updates only the current chapter legacy destination`() {
        val start = ParagraphReviewLocator("book", "source", "chapter", 1, "2")
        var active = true
        var opened: ParagraphReviewLocator? = null
        val host = object : ParagraphReviewLegacyHost {
            override fun isParagraphReviewContextActive(locator: ParagraphReviewLocator) = active
            override fun openLegacyParagraphReview(locator: ParagraphReviewLocator): Boolean {
                opened = locator
                return true
            }
        }
        val dest = ParagraphReviewDestination(start, host)
        val entry = ChapterReviewEntry("8", """dp:9,{"nativeReview":"qidian-paragraph-v1","paragraphId":"8","click":"showBrowser(8)"}""", "showBrowser(8)", 9L, "")
        assertNull(dest.moveTo(start, entry.copy(id = "9")))
        assertNull(dest.moveTo(start, entry.copy(click = "showBrowser(9)")))
        active = false
        assertNull(dest.moveTo(start, entry))
        assertSame(start, dest.locator)
        active = true
        val selected = dest.moveTo(start, entry)
        assertEquals(start.copy(paragraphId = "8", legacyClick = entry.click, legacySrc = entry.src), selected)
        assertNull(dest.moveTo(start, entry))
        assertTrue(dest.openLegacy())
        assertEquals(selected, opened)
    }

    @Test fun `diagnostics identify a locator without exposing URLs or source payloads`() {
        val locator = ParagraphReviewLocator(
            bookUrl = "https://private.example/book?token=secret-book",
            sourceUrl = "https://private.example/source?token=secret-source",
            chapterUrl = "https://private.example/chapter?token=secret-chapter",
            chapterIndex = 3,
            paragraphId = "7",
            legacySrc = "private-source-payload",
            legacyClick = "private-script",
        )
        val diagnostic = locator.diagnosticContext("loadPage")
        assertTrue(diagnostic.contains("operation=loadPage"))
        assertTrue(diagnostic.contains("chapterIndex=3 paragraphId=7"))
        assertEquals(3, Regex("(?:book|source|chapter)Hash=[0-9a-f]{12}").findAll(diagnostic).count())
        listOf("private.example", "secret-", "private-source-payload", "private-script").forEach {
            assertFalse(diagnostic.contains(it))
        }
        assertEquals(diagnostic, locator.copy(legacySrc = "other", legacyClick = "other").diagnosticContext("loadPage"))
        assertNotEquals(diagnostic, locator.copy(chapterUrl = "another-chapter").diagnosticContext("loadPage"))
    }

    @Test fun `tokens are opaque and released after last owner`() {
        val cache = ParagraphReviewTokenCache<String>(maxEntries = 2, ttlMillis = 100, now = { 0L })
        val token = cache.put("private source locator")
        assertEquals(36, token.length)
        assertEquals("private source locator", cache.retain(token))
        assertEquals("private source locator", cache.retain(token))
        cache.release(token)
        assertEquals("private source locator", cache.peek(token))
        cache.release(token)
        assertNull(cache.peek(token))
    }

    @Test fun `expired unowned entries disappear and capacity stays bounded`() {
        var now = 0L
        val cache = ParagraphReviewTokenCache<String>(maxEntries = 2, ttlMillis = 100, now = { now })
        val first = cache.put("one")
        cache.put("two")
        cache.put("three")
        assertNull(cache.peek(first))
        now = 101L
        assertNull(cache.retain(first))
        assertEquals(0, cache.size())
    }

    @Test fun `active entries survive expiry and configuration gap`() {
        var now = 0L
        val cache = ParagraphReviewTokenCache<String>(maxEntries = 2, ttlMillis = 100, now = { now })
        val token = cache.put("one")
        cache.retain(token)
        now = 200L
        assertEquals("one", cache.peek(token))
        cache.release(token, keepForRecreation = true)
        assertEquals("one", cache.retain(token))
        cache.release(token)
        assertNull(cache.peek(token))
    }

    @Test fun `only opt in dp and svg actions matching paragraph id are accepted`() {
        val dp = """dp:9,{"nativeReview":"qidian-paragraph-v1","paragraphId":"7","pclick":"showBrowser(7)"}"""
        val svg = """data:image/svg+xml;base64,PHN2Zz4=,{"nativeReview":"qidian-paragraph-v1","paragraphId":"7","click":"showBrowser(7)"}"""
        assertEquals("showBrowser(7)", ParagraphReviewNavigator.matchingClick(dp))
        assertEquals("showBrowser(7)", ParagraphReviewNavigator.matchingClick(svg, ""))
        assertNull(ParagraphReviewNavigator.matchingClick(dp, "showBrowser(8)"))
        assertNull(ParagraphReviewNavigator.matchingClick(dp, "showBrowser(7);evil()"))
        assertNull(ParagraphReviewNavigator.matchingClick(dp.replace("qidian-paragraph-v1", "unknown")))
    }

    @Test fun `native summary cards route the chapter list rather than the static activity`() {
        val card = """native://review,{"nativeReview":"qidian-paragraph-v1","paragraphId":"0","click":"showBrowser(0)"}"""
        assertEquals("showBrowser(0)", ParagraphReviewNavigator.matchingClick(card))
        assertNull(ParagraphReviewNavigator.matchingClick(card, "showBrowser(-9999)"))
    }

    @Test fun `author sentinel is accepted only with matching fixed action`() {
        val author = """dp:作家说,{"nativeReview":"qidian-paragraph-v1","paragraphId":"-10","click":"showBrowser(-10)"}"""
        assertEquals("showBrowser(-10)", ParagraphReviewNavigator.matchingClick(author))
        assertEquals(" showBrowser ( -10 ); ", ParagraphReviewNavigator.matchingClick(author, " showBrowser ( -10 ); "))
        assertNull(ParagraphReviewNavigator.matchingClick(author, "showBrowser(-1)"))
        assertNull(ParagraphReviewNavigator.matchingClick(author, "showBrowser(-10);evil()"))
        assertNull(ParagraphReviewNavigator.matchingClick(author.replace("-10", "-11")))
    }

    @Test fun `title and remote image markers accept only their unchanged fixed action`() {
        val title = """https://example.org/title.png,{"nativeReview":"qidian-paragraph-v1","paragraphId":"-1","click":"showBrowser(-1)"}"""
        assertEquals("showBrowser(-1)", ParagraphReviewNavigator.matchingClick(title))
        assertNull(ParagraphReviewNavigator.matchingClick(title, "showBrowser(0)"))
        assertNull(ParagraphReviewNavigator.matchingClick(title, "showBrowser(-1);evil()"))
        assertNull(ParagraphReviewNavigator.matchingClick(title.replace("https://example.org/title.png", "javascript:evil()")))
        // click 中看似 JSON 的文本不能被误判为另一个标记后缀。
        assertNull(ParagraphReviewNavigator.matchingClick(title.replace("showBrowser(-1)", "showBrowser(-1);/*,{\"ignored\":1}*/")))
    }

    @Test fun `cached title bubbles reach capability gate without an old native marker`() {
        val action = "showBrowser(-1)"
        for (prefix in listOf("dp:3", "data:image/svg+xml;base64,PHN2Zy8+", "bubble://paragraph?num=3")) {
            val src = """$prefix,{"click":"$action"}"""
            assertEquals(action, ParagraphReviewNavigator.matchingClick(src))
            assertEquals(action, ParagraphReviewNavigator.matchingClick(src, action))
            val converted = ParagraphReviewNavigator.preserveMarker(src, "bubble://paragraph?num=3")
            assertEquals("-1", ParagraphReviewProtocol.parseMarker(converted))
            assertEquals(action, ParagraphReviewNavigator.matchingClick(converted))
            assertNull(ParagraphReviewNavigator.matchingClick(src, "showBrowser(0)"))
            assertNull(ParagraphReviewNavigator.matchingClick(src.replace(action, "showBrowser(1)")))
            assertNull(ParagraphReviewNavigator.matchingClick(src.replace(action, "showBrowser(-1);evil()")))
            assertNull(ParagraphReviewNavigator.matchingClick(src.replace("{", "{\"nativeReview\":\"unknown\",")))
        }
        assertNull(ParagraphReviewNavigator.matchingClick("""https://example.org/image.png,{"click":"showBrowser(-1)"}"""))
    }

    @Test fun `cached title compatibility keeps click priority and explicit protocol boundaries`() {
        val title = """dp:3,{"pclick":" showBrowser ( -1 ); ","click":"showBrowser(0)"}"""
        assertNull(ParagraphReviewProtocol.parseMarker(title))
        assertEquals("-1", ParagraphReviewProtocol.readerParagraphId(title))
        assertEquals(" showBrowser ( -1 ); ", ParagraphReviewNavigator.matchingClick(title))
        assertEquals("showBrowser(-1)", ParagraphReviewNavigator.matchingClick(
            """dp:3,{"pclick":" ","click":"showBrowser(-1)"}"""))
        assertNull(ParagraphReviewNavigator.matchingClick(
            """dp:3,{"pclick":"evil()","click":"showBrowser(-1)"}"""))
        assertNull(ParagraphReviewNavigator.matchingClick(
            """dp:3,{"paragraphId":"-1","click":"showBrowser(-1)"}"""))
        assertNull(ParagraphReviewNavigator.matchingClick("""dp:3,{"click":"showBrowser(-1)"""))
    }

    @Test fun `software bubbles retain identity and validated original action for both entry paths`() {
        val src = """dp:9,{"nativeReview":"qidian-paragraph-v1","paragraphId":"7","pclick":"showBrowser(7)","untrusted":"evil()"}"""
        val bubble = ParagraphReviewNavigator.preserveMarker(src, "bubble://paragraph?num=9&status=normal")
        assertEquals("7", ParagraphReviewProtocol.parseMarker(bubble))
        assertEquals("showBrowser(7)", ParagraphReviewNavigator.matchingClick(bubble))
        assertEquals("showBrowser(7)", ParagraphReviewNavigator.matchingClick(bubble, "showBrowser(7)"))
        assertTrue(bubble.contains("status=normal&,"))
        assertFalse(bubble.contains("untrusted"))
        assertFalse(bubble.contains("evil"))
        val ordinary = "bubble://paragraph?num=9"
        assertEquals(ordinary, ParagraphReviewNavigator.preserveMarker("dp:9", ordinary))
    }
}
