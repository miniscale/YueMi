package io.legado.app.ui.book.read

/** 按 Unicode 码点反转正文；从尾部顺序追加，避免逐字符前插反复搬移整段内容。 */
internal fun reverseContentCodePoints(content: String): String = buildString(content.length) {
    var end = content.length
    while (end > 0) {
        val start = end - Character.charCount(Character.codePointBefore(content, end))
        append(content, start, end)
        end = start
    }
}
