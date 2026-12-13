package io.legado.app.ui.book.read.paragraphReview

import io.legado.app.domain.model.ParagraphReviewBadge
import io.legado.app.domain.model.ParagraphReviewItem
import io.legado.app.domain.model.ReviewFilter

internal enum class ParagraphReviewError { LOAD_FAILED }

internal data class ParagraphRepliesState(
    val expanded: Boolean = false,
    val items: List<ParagraphReviewItem> = emptyList(),
    val page: Int = -1,
    val pageKey: String? = null,
    val hasMore: Boolean = true,
    val loading: Boolean = false,
    val error: ParagraphReviewError? = null,
)

internal data class ParagraphReviewUiState(
    val filter: ReviewFilter = ReviewFilter.ALL,
    val items: List<ParagraphReviewItem> = emptyList(),
    val page: Int = -1,
    val pageKey: String? = null,
    val hasMore: Boolean = true,
    val loading: Boolean = false,
    val error: ParagraphReviewError? = null,
    val quote: String = "",
    val total: Long? = null,
    val audioCount: Long? = null,
    val imageCount: Long? = null,
    val replies: Map<String, ParagraphRepliesState> = emptyMap(),
    val previewImage: String? = null,
    val quoteExpanded: Boolean = false,
    val selectedBadge: ParagraphReviewBadge? = null,
    val showCloseDuration: Boolean = false,
    val supportsLegacyFallback: Boolean = true,
)

internal sealed interface ParagraphReviewAction {
    data class Filter(val filter: ReviewFilter) : ParagraphReviewAction
    data object LoadMore : ParagraphReviewAction
    data object Retry : ParagraphReviewAction
    data class ToggleReplies(val rootId: String) : ParagraphReviewAction
    data class MoreReplies(val rootId: String) : ParagraphReviewAction
    data class PreviewImage(val url: String) : ParagraphReviewAction
    data object DismissImage : ParagraphReviewAction
    data class ShowBadge(val badge: ParagraphReviewBadge) : ParagraphReviewAction
    data object DismissBadge : ParagraphReviewAction
    data class ShowCloseDuration(val visible: Boolean) : ParagraphReviewAction
    data object ToggleQuote : ParagraphReviewAction
    data object Back : ParagraphReviewAction
    data object OpenLegacy : ParagraphReviewAction
}

internal sealed interface ParagraphReviewEvent {
    data object Back : ParagraphReviewEvent
    data object OpenLegacy : ParagraphReviewEvent
}
