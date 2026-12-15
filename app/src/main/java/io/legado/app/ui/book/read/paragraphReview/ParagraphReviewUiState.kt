package io.legado.app.ui.book.read.paragraphReview

import io.legado.app.domain.model.ParagraphReviewBadge
import io.legado.app.domain.model.ParagraphReviewItem
import io.legado.app.domain.model.ReviewFilter

internal enum class ParagraphReviewError { LOAD_FAILED, CONTEXT_INVALID }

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
    // 仅在书源或账号等数据身份重置时变化，切换分类和普通重试不影响列表位置。
    val dataEpoch: Long = 0L,
) {
    // 空页也是首屏结果，紧接着预取下一页时 loading 可能已经重新变为 true。
    val firstPageResolved: Boolean get() = page >= 0 || error != null
}

internal enum class ParagraphReviewDismiss { RIGHT, DOWN }

internal sealed interface ParagraphReviewAction {
    data class Filter(val filter: ReviewFilter) : ParagraphReviewAction
    data object LoadMore : ParagraphReviewAction
    data object Retry : ParagraphReviewAction
    data class ToggleReplies(val rootId: String) : ParagraphReviewAction
    data object CollapseAll : ParagraphReviewAction
    data class MoreReplies(val rootId: String) : ParagraphReviewAction
    data class PreviewImage(val url: String) : ParagraphReviewAction
    data object DismissImage : ParagraphReviewAction
    data class ShowBadge(val badge: ParagraphReviewBadge) : ParagraphReviewAction
    data object DismissBadge : ParagraphReviewAction
    data class ShowCloseDuration(val visible: Boolean) : ParagraphReviewAction
    data object ToggleQuote : ParagraphReviewAction
    data class Dismiss(val direction: ParagraphReviewDismiss) : ParagraphReviewAction
    data object Back : ParagraphReviewAction
    data object OpenLegacy : ParagraphReviewAction
}

internal sealed interface ParagraphReviewEvent {
    data class Dismiss(val direction: ParagraphReviewDismiss) : ParagraphReviewEvent
    data object Back : ParagraphReviewEvent
    data object OpenLegacy : ParagraphReviewEvent
}
