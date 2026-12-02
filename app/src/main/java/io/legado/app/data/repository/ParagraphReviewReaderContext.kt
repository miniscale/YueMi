package io.legado.app.data.repository

import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.BookSource

/**
 * One-shot input captured from the active reader, before the panel starts composing.
 * Copy entity fields so a reader chapter switch or script mutation cannot retarget this request.
 * The repository releases this input on the first attempt; shared page caches never retain it.
 */
class ParagraphReviewReaderContext(source: BookSource, book: Book, chapter: BookChapter) {
    internal val source = source.copy()
    internal val book = book.copy()
    internal val chapter = chapter.copy()
}
