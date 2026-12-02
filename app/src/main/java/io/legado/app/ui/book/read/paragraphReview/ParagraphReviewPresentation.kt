package io.legado.app.ui.book.read.paragraphReview

import io.legado.app.domain.model.ParagraphReviewItem

/**
 * 计算根评展示的回复总数；服务端计数与内嵌/独立加载结果都可能只覆盖一部分，取最大值。
 */
internal fun presentedReplyCount(
    root: ParagraphReviewItem,
    replies: ParagraphRepliesState?,
): Int {
    val knownCount = (root.replies + (replies?.items ?: emptyList())).distinctBy { it.id }.size
    return maxOf(0, root.replyCount, knownCount)
}

/**
 * 返回当前根评可见的回复预览或独立加载结果，保持稳定 id，避免 LazyColumn 键重复。
 */
internal fun visibleParagraphReplies(
    root: ParagraphReviewItem,
    replies: ParagraphRepliesState?,
): List<ParagraphReviewItem> {
    val source = if (replies?.expanded == true) root.replies + replies.items else root.replies
    return source.distinctBy { it.id }
}

/** 原页保留指向根作者的回复前缀，只排除用户给自己的回复；replyToId 是用户 id。 */
internal fun paragraphReplyTarget(reply: ParagraphReviewItem): String? {
    val targetName = reply.replyToName.trim().takeIf { it.isNotEmpty() } ?: return null
    val replyingToSelf = reply.replyToId.isNotBlank() && reply.userId.isNotBlank() &&
        reply.replyToId == reply.userId
    return targetName.takeUnless { replyingToSelf }
}

/** 元信息只保留数据源实际提供的时间与位置，不凭空补未知文案。 */
internal fun paragraphMetadata(item: ParagraphReviewItem): List<String> = buildList {
    item.createdAt.trim().takeIf { it.isNotEmpty() }?.let(::add)
    item.location.trim().takeIf { it.isNotEmpty() }?.let(::add)
}

/** 保留真实资源比例；列表高度上限由媒体控件控制，避免把长图和宽图误当成方形。 */
internal fun paragraphMediaRatio(width: Int, height: Int): Float? {
    if (width <= 0 || height <= 0) return null
    return width.toFloat() / height.toFloat()
}
