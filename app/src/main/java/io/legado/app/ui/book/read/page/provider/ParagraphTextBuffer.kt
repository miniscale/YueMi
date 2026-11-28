package io.legado.app.ui.book.read.page.provider

/**
 * Completes one logical paragraph in the page text buffer without adding an untracked blank line.
 *
 * Native fallback may finish several paragraphs before its enclosing source paragraph finishes.
 * Both callers share this boundary so page/chapter offsets still count one separator per end line.
 */
internal fun StringBuilder.finishParagraphText() {
    if (lastOrNull() != '\n') append('\n')
}
