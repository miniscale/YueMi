package io.legado.app.ui.book.read.paragraphReview.components

import androidx.compose.runtime.Immutable
import io.legado.app.ui.book.read.paragraphReview.ParagraphReviewError
import io.legado.app.ui.book.read.paragraphReview.ParagraphReviewUiState
import io.legado.app.ui.book.read.paragraphReview.paragraphReviewGallery

/** 配图区域的唯一内容阶段；已有图片与加载错误可同时存在。 */
internal enum class ParagraphReviewImageGridPhase { LOADING, EMPTY, ERROR, CONTENT }

/** 内容区底部的状态。加载更多只由按钮触发，状态本身不产生分页副作用。 */
internal enum class ParagraphReviewImageGridFooter { NONE, LOADING_MORE, LOAD_MORE, END, ERROR }

/** 配图分类的展示方式；列表是默认入口，九宫格只读取当前 visible 状态。 */
internal enum class ParagraphReviewGalleryMode { LIST, GRID }

@Immutable
internal data class ParagraphReviewImageGridModel(
    val images: List<String>,
    val phase: ParagraphReviewImageGridPhase,
    val footer: ParagraphReviewImageGridFooter,
    val error: ParagraphReviewError? = null,
)

/**
 * 从调用方已筛选、已屏蔽的 visible 状态构建配图视图模型。
 * 图片顺序完全委托 [paragraphReviewGallery]，确保与全屏图集及其他入口一致。
 */
internal fun paragraphReviewImageGridModel(state: ParagraphReviewUiState): ParagraphReviewImageGridModel {
    val images = paragraphReviewGallery(state)
    state.error?.let { error ->
        val hasImages = images.isNotEmpty()
        val phase = if (hasImages) ParagraphReviewImageGridPhase.CONTENT else ParagraphReviewImageGridPhase.ERROR
        val footer = if (hasImages) ParagraphReviewImageGridFooter.ERROR else ParagraphReviewImageGridFooter.NONE
        return ParagraphReviewImageGridModel(images, phase, footer, error)
    }
    if (images.isNotEmpty()) {
        val footer = when {
            state.loading -> ParagraphReviewImageGridFooter.LOADING_MORE
            state.hasMore -> ParagraphReviewImageGridFooter.LOAD_MORE
            else -> ParagraphReviewImageGridFooter.END
        }
        return ParagraphReviewImageGridModel(images, ParagraphReviewImageGridPhase.CONTENT, footer)
    }
    if (!state.firstPageResolved || state.loading) {
        return ParagraphReviewImageGridModel(
            images,
            ParagraphReviewImageGridPhase.LOADING,
            ParagraphReviewImageGridFooter.NONE,
        )
    }
    return ParagraphReviewImageGridModel(
        images = images,
        phase = ParagraphReviewImageGridPhase.EMPTY,
        footer = if (state.hasMore) ParagraphReviewImageGridFooter.LOAD_MORE else ParagraphReviewImageGridFooter.NONE,
    )
}

/**
 * 按可用宽度计算紧凑列数，默认最多三列；宽度不足时宁可减列也不缩小 48dp 命中区。
 * 非有限宽度（如横向无限约束）沿用三列，实际可见宽度仍由布局裁切。
 */
internal fun paragraphReviewImageGridColumns(
    availableWidthDp: Float,
    minimumCellWidthDp: Float,
    spacingDp: Float,
    maxColumns: Int,
): Int {
    require(maxColumns > 0) { "maxColumns must be positive" }
    if (!availableWidthDp.isFinite() || !minimumCellWidthDp.isFinite() || !spacingDp.isFinite()) {
        return maxColumns
    }
    if (availableWidthDp <= 0f || minimumCellWidthDp <= 0f) return 1
    val spacing = spacingDp.coerceAtLeast(0f)
    val columns = ((availableWidthDp + spacing) / (minimumCellWidthDp + spacing)).toInt()
    return columns.coerceIn(1, maxColumns)
}
