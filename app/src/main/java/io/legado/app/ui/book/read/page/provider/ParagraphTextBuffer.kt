package io.legado.app.ui.book.read.page.provider

/**
 * 结束页面文本缓冲区中的一个逻辑段落，避免添加未计入偏移的额外空行。
 *
 * 原生回退处理可能在所属源段落结束前，先结束多个段落。
 * 两处调用共用此段落边界处理，使页面和章节偏移对同一段末只计入一个换行符。
 */
internal fun StringBuilder.finishParagraphText() {
    if (lastOrNull() != '\n') append('\n')
}
