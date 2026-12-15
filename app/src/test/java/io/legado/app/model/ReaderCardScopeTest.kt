package io.legado.app.model

import io.legado.app.data.entities.Book
import io.legado.app.help.config.NativeReviewCardSettings
import okio.ByteString.Companion.encodeUtf8
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ReaderCardScopeTest {
    private val global = NativeReviewCardSettings.Snapshot(
        revision = 42, showTypes = setOf("godReview"), convertLegacySvg = false,
    )

    @Test fun `position ignores earlier card fragments and restores their paragraph breaks`() {
        val cards = sequenceOf(4..4, 5..6, 11..12, 28..29)
        assertEquals(10, ReaderCardPosition.toBody(15, cards))
        assertEquals(15, ReaderCardPosition.toLayout(10, cards))
        assertEquals(4, ReaderCardPosition.toBody(6, cards))
        assertEquals(7, ReaderCardPosition.toLayout(4, cards))
        assertEquals(0, ReaderCardPosition.toLayout(0, cards))
        assertEquals(10, ReaderCardPosition.toLayout(10, emptySequence()))
    }

    @Test fun `legacy and reset follow current global while empty hides all for just one book`() {
        val converters = Book.Converters()
        val config = requireNotNull(converters.stringToReadConfig("""{"pageAnim":3}"""))
        val book = Book(bookUrl = "a", readConfig = config)
        val other = Book(bookUrl = "b")
        val scope = ReaderCardScope()
        assertSame(global, scope.resolve(book, global))
        for (types in listOf(emptySet(), setOf("authorSay", "authorReview"), NativeReviewCardSettings.TYPES)) {
            config.reviewCardTypes = types
            val decoded = requireNotNull(converters.stringToReadConfig(converters.readConfigToString(config)))
            assertEquals(types, decoded.reviewCardTypes)
            assertEquals(3, decoded.pageAnim)
            assertEquals(global.copy(showTypes = types), scope.resolve(book, global))
            assertSame(global, scope.resolve(other, global))
            assertNull(other.readConfig)
        }
        config.reviewCardTypes = null
        val changed = global.copy(showTypes = setOf("chapterSay"))
        assertSame(changed, scope.resolve(book, changed))
    }

    @Test fun `temporary hiding applies only to the active book and ends on switch or exit`() {
        val scope = ReaderCardScope()
        val book = Book(bookUrl = "a", readConfig = Book.ReadConfig(reviewCardTypes = setOf("authorSay")))
        val other = Book(bookUrl = "b")
        scope.setHidden(book.bookUrl, true)
        assertTrue(scope.resolve(book, global).showTypes.isEmpty())
        assertSame(global, scope.resolve(other, global))
        assertEquals(setOf("authorSay"), book.config.reviewCardTypes)
        scope.onBookChanged(book.bookUrl)
        assertTrue(scope.isHidden(book.bookUrl))
        scope.onBookChanged(other.bookUrl)
        assertFalse(scope.isHidden(book.bookUrl))
        scope.setHidden(book.bookUrl, true)
        assertTrue(scope.clear())
        assertFalse(scope.clear())
        assertEquals(setOf("authorSay"), scope.resolve(book, global).showTypes)
    }

    @Test fun `hidden snapshot preserves numeric bubble and ordinary images in both display paths`() {
        val scope = ReaderCardScope()
        val book = Book(bookUrl = "a")
        scope.setHidden(book.bookUrl, true)
        val settings = scope.resolve(book, global)
        val body = "正文<img src=\"dp:23\"><img src=\"plain.png\">"
        val data = """{"v":1,"kind":"godReview","text":"神评论","paragraphId":"1"}""".encodeUtf8().base64()
        for (prefix in listOf("native://review", "data:image/svg+xml;base64,PHN2Zy8+")) {
            val content = body + "<img src=\"$prefix,{\"nativeCard\":\"$data\"}\">"
            val snapshot = ReaderReviewCards.snapshot(listOf(content))
            assertEquals(listOf(body), snapshot.merge(snapshot.existing, settings.showTypes))
            assertEquals(body, NativeReviewCardDisplayPolicy.filterHidden(
                content, settings.showTypes, settings.convertLegacySvg,
            ))
        }
    }
}
