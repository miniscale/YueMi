package io.legado.app.ui.book.read.paragraphReview

/** 按列表实际展示的会话顺序收集图片并去重，不纳入已加载但隐藏的回复。 */
internal fun paragraphReviewGallery(state: ParagraphReviewUiState): List<String> {
    val urls = LinkedHashSet<String>()
    paragraphReviewListEntries(state).forEach { entry ->
        val image = when (entry) {
            is ParagraphReviewListEntry.Root -> entry.item.imageUrl
            is ParagraphReviewListEntry.Reply -> entry.item.imageUrl
            else -> null
        }
        if (!image.isNullOrBlank()) urls.add(image)
    }
    return urls.toList()
}
