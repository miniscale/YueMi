package io.legado.app.ui.book.readRecord

/** 解析历史记录对应的书籍；缺失或身份不明确时返回 null，由界面进入搜索。 */
internal suspend fun <T> resolveReadRecordBook(
    bookAuthor: String,
    findExact: suspend () -> T?,
    findByName: suspend () -> List<T>,
): T? = if (bookAuthor.isBlank()) {
    findByName().singleOrNull()
} else {
    findExact()
}
