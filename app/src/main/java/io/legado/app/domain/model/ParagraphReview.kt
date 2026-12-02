package io.legado.app.domain.model

import androidx.annotation.Keep
import androidx.compose.runtime.Immutable

/** 书源协议中的分类值固定，不把界面文案当作脚本参数。 */
enum class ReviewFilter(val wireValue: String) {
    ALL("all"), IMAGE("image"), AUDIO("audio")
}

/** 仅承载徽章展示信息，图片由协议层验证为安全的网络地址。 */
@Keep
@Immutable
data class ParagraphReviewBadge(
    val name: String,
    val imageUrl: String? = null,
    val description: String = "",
    val highlighted: Boolean = false,
)

@Keep
@Immutable
data class ParagraphReviewItem(
    val id: String,
    val userId: String = "",
    val userName: String = "",
    val avatar: String? = null,
    val content: String = "",
    val imageUrl: String? = null,
    val audioUrl: String? = null,
    val audioSeconds: Int = 0,
    val likes: Long = 0,
    val replyCount: Int = 0,
    val createdAt: String = "",
    val location: String = "",
    val badges: List<String> = emptyList(),
    val replies: List<ParagraphReviewItem> = emptyList(),
    val avatarFrame: String? = null,
    val badgeDetails: List<ParagraphReviewBadge> = emptyList(),
    val floor: Long? = null,
    val isGod: Boolean = false,
    val authorLiked: Boolean = false,
    val authorName: String = "",
    val replyToName: String = "",
    /** 起点 RelatedUserId 是被回复用户 ID，不是父评论 ID，不能用于构造评论树。 */
    val replyToId: String = "",
)

data class ParagraphReviewPage(
    val items: List<ParagraphReviewItem>,
    val page: Int,
    val hasMore: Boolean,
    val pageKey: String,
    val quote: String = "",
    val total: Long? = null,
    val audioCount: Long? = null,
    val imageCount: Long? = null,
)

/** 仅保存不含凭据的起点关联 ID，书源实体和登录态由 Repository 按稳定定位重新获取。 */
data class ParagraphReviewContext(val bookId: String, val chapterId: String, val paragraphId: String)
