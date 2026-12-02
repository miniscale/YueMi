package io.legado.app.ui.book.read.paragraphReview

/** Uses the same displayed conversation projection as the list, without hidden loaded replies. */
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
