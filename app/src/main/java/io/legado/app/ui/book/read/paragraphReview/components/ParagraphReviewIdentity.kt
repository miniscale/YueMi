package io.legado.app.ui.book.read.paragraphReview.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.constrainWidth
import io.legado.app.R
import io.legado.app.domain.model.ParagraphReviewBadge
import io.legado.app.domain.model.ParagraphReviewItem
import io.legado.app.ui.book.read.paragraphReview.ParagraphReviewAction
import io.legado.app.ui.theme.AppDimens
import io.legado.app.ui.theme.ParagraphReviewBadgeStyle
import io.legado.app.ui.widget.components.AppImage

/** 保持头像的布局占位稳定，同时允许数据源提供的头像框环绕头像且不被裁剪。 */
@Composable
internal fun ParagraphReviewAvatar(
    reviewItem: ParagraphReviewItem,
    isReply: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val avatarSize = if (isReply) AppDimens.paragraphReviewReplyAvatarSize else AppDimens.paragraphReviewAvatarSize
    // 保持头像框紧凑，并按图片测得的开口尺寸设置头像大小。
    val hasGoldFrame = reviewItem.avatarFrame?.substringBefore('?')?.substringBefore('#')
        ?.endsWith("/qidian_common/349573/a36f7d7d8a5e15e1cf3c32d05109467a/0") == true
    val portraitSize = if (hasGoldFrame) {
        avatarSize * AppDimens.PARAGRAPH_REVIEW_AVATAR_FRAME_RATIO *
            AppDimens.PARAGRAPH_REVIEW_GOLD_FRAME_OPENING_RATIO
    } else avatarSize
    val avatarDecodeSize = with(LocalDensity.current) {
        val pixels = portraitSize.roundToPx()
        IntSize(pixels, pixels)
    }
    Box(modifier.size(avatarSize), contentAlignment = Alignment.Center) {
        AppImage(
            modifier = Modifier.size(portraitSize).clip(CircleShape),
            model = reviewItem.avatar,
            contentDescription = stringResource(R.string.native_paragraph_review_avatar, reviewItem.userName),
            placeholderRes = R.drawable.image_legado,
            decodeSize = avatarDecodeSize,
        )
        reviewItem.avatarFrame?.takeIf(String::isNotBlank)?.let { frame ->
            // requiredSize 会按更大的头像框测量并解码采样；仅靠缩放会放大过小的解码结果。
            ParagraphReviewAvatarFrame(
                modifier = Modifier.requiredSize(avatarSize * AppDimens.PARAGRAPH_REVIEW_AVATAR_FRAME_RATIO),
                model = frame,
                size = avatarSize * AppDimens.PARAGRAPH_REVIEW_AVATAR_FRAME_RATIO,
            )
        }
    }
}

@Composable
internal fun ParagraphReviewIdentity(
    modifier: Modifier = Modifier,
    reviewItem: ParagraphReviewItem,
    onAction: (ParagraphReviewAction) -> Unit,
    isReply: Boolean = false,
) {
    val badges = remember(reviewItem.badgeDetails, reviewItem.badges) {
        reviewItem.badgeDetails.ifEmpty { reviewItem.badges.map { ParagraphReviewBadge(it) } }
    }
    Layout(modifier = modifier, content = {
        Text(reviewItem.userName, maxLines = 1, overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        if (badges.isNotEmpty()) Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(AppDimens.paragraphReviewBadgeSpacing),
        ) {
            badges.forEachIndexed { index, badge ->
                key(index, badge.name, badge.imageUrl) {
                    ParagraphReviewBadgeChip(badge = badge, isReply = isReply,
                        onClick = { onAction(ParagraphReviewAction.ShowBadge(badge)) })
                }
            }
        }
    }) { measurables, constraints ->
        // 宽度只影响测量，不影响组合。避免每个进入视口的根评论或回复都触发子组合，
        // 同时保留有界且可横向滚动的徽章列表。
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val badgeMaxWidth = if (constraints.hasBoundedWidth) {
            (constraints.maxWidth - AppDimens.paragraphReviewNameMinWidth.roundToPx())
                .coerceAtLeast(AppDimens.paragraphReviewTouchTarget.roundToPx())
                .coerceAtMost(constraints.maxWidth)
        } else Constraints.Infinity
        val strip = measurables.getOrNull(1)?.measure(loose.copy(maxWidth = badgeMaxWidth))
        val gap = if (strip != null) AppDimens.paragraphReviewIdentitySpacing.roundToPx() else 0
        val nameMaxWidth = if (constraints.hasBoundedWidth) {
            (constraints.maxWidth - (strip?.width ?: 0) - gap).coerceAtLeast(0)
        } else Constraints.Infinity
        val name = measurables[0].measure(loose.copy(maxWidth = nameMaxWidth))
        val width = constraints.constrainWidth(name.width + gap + (strip?.width ?: 0))
        val height = constraints.constrainHeight(maxOf(name.height, strip?.height ?: 0))
        layout(width, height) {
            name.placeRelative(0, (height - name.height) / 2)
            strip?.placeRelative(name.width + gap, (height - strip.height) / 2)
        }
    }
}

@Composable
private fun ParagraphReviewBadgeChip(
    modifier: Modifier = Modifier,
    badge: ParagraphReviewBadge,
    isReply: Boolean,
    onClick: () -> Unit,
) {
    val colors = ParagraphReviewBadgeStyle
    val description = stringResource(R.string.native_paragraph_review_badge_description, badge.name)
    val imageUrl = badge.imageUrl?.takeIf(String::isNotBlank)
    var ratio by remember(imageUrl) { mutableStateOf<Float?>(null) }
    val imageHeight = if (isReply) AppDimens.paragraphReviewReplyBadgeHeight else AppDimens.paragraphReviewBadgeHeight
    val badgeDecodeSize = with(LocalDensity.current) {
        IntSize(AppDimens.paragraphReviewBadgeMaxWidth.roundToPx(), imageHeight.roundToPx())
    }
    Box(modifier = modifier.sizeIn(minWidth = AppDimens.paragraphReviewBadgeMinWidth,
        minHeight = AppDimens.paragraphReviewTouchTarget)
        .semantics(mergeDescendants = true) { contentDescription = description }
        // 段评界面有意关闭按压阴影，同时保留原生点击语义。
        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null,
            onClickLabel = description, onClick = onClick), contentAlignment = Alignment.Center) {
        if (imageUrl != null) {
            // 服务端图片已包含徽章文字，不要再次显示徽章名称。
            AppImage(modifier = Modifier.height(imageHeight).width((imageHeight *
                (ratio ?: AppDimens.PARAGRAPH_REVIEW_BADGE_PLACEHOLDER_RATIO)).coerceIn(
                    AppDimens.paragraphReviewBadgeMinWidth, AppDimens.paragraphReviewBadgeMaxWidth))
                .clearAndSetSemantics {}, model = imageUrl, contentDescription = null,
                contentScale = ContentScale.Fit, decodeSize = badgeDecodeSize, onImageDimensions = { width, height ->
                    if (ratio == null && width > 0 && height > 0) ratio = width.toFloat() / height.toFloat()
                })
        } else {
            // 沿用来源强调标记，并兼容明确提供粉丝称号名称或说明的旧来源。
            val isFanTitle = badge.highlighted || badge.description.contains("作家粉丝") ||
                badge.description.contains("粉丝称号") || badge.name.contains("作家粉丝") ||
                badge.name.contains("粉丝称号")
            val textHeight = if (isReply) AppDimens.paragraphReviewReplyTextBadgeHeight
                else AppDimens.paragraphReviewTextBadgeHeight
            Surface(shape = colors.shape,
                color = if (isFanTitle) colors.fanContainer else colors.textContainer) {
                Box(modifier = Modifier.height(textHeight)
                    .widthIn(min = AppDimens.paragraphReviewBadgeMinWidth,
                        max = AppDimens.paragraphReviewBadgeMaxWidth)
                    .padding(horizontal = AppDimens.paragraphReviewBadgePaddingHorizontal),
                    contentAlignment = Alignment.Center) {
                    Text(badge.name, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontSize = colors.fontSize, lineHeight = colors.lineHeight,
                            letterSpacing = colors.letterSpacing),
                        color = if (isFanTitle) colors.fanContent else colors.textContent)
                }
            }
        }
    }
}
