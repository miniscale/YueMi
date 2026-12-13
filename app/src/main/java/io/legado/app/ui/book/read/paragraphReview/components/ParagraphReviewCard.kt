package io.legado.app.ui.book.read.paragraphReview.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.legado.app.R
import io.legado.app.domain.model.ParagraphReviewItem
import io.legado.app.ui.book.read.paragraphReview.ParagraphAudioState
import io.legado.app.ui.book.read.paragraphReview.ParagraphReviewAction
import io.legado.app.ui.book.read.paragraphReview.ParagraphReviewCardSegment
import io.legado.app.ui.book.read.paragraphReview.paragraphMetadata
import io.legado.app.ui.theme.AppDimens
import io.legado.app.ui.theme.composeActionShape

/** 主评论与各回复分别作为惰性列表项展示，相邻分段在视觉上共享同一会话外框。 */
@Composable
internal fun ParagraphReviewCard(
    modifier: Modifier = Modifier,
    reviewItem: ParagraphReviewItem,
    audioState: ParagraphAudioState,
    onAction: (ParagraphReviewAction) -> Unit,
    onAudioClick: (String) -> Unit,
    onAudioSeek: (Long) -> Unit,
    onToggleReplies: (() -> Unit)? = null,
    repliesExpanded: Boolean = false,
    isReply: Boolean = false,
    replyTarget: String? = null,
    segment: ParagraphReviewCardSegment = ParagraphReviewCardSegment.SINGLE,
    rootIsGod: Boolean = reviewItem.isGod,
) {
    val toggle = onToggleReplies
    ParagraphReviewConversationSegment(
        modifier = modifier.fillMaxWidth(), segment = segment, isGod = rootIsGod,
        expanded = repliesExpanded, onToggleReplies = toggle,
    ) {
        if (isReply) {
            ParagraphReviewBody(
                modifier = Modifier.padding(start = AppDimens.paragraphReviewCardPadding + AppDimens.paragraphReviewReplyIndent,
                    end = AppDimens.paragraphReviewCardPadding, top = AppDimens.paragraphReviewContentSpacing,
                    bottom = if (segment == ParagraphReviewCardSegment.LAST) AppDimens.paragraphReviewCardVerticalPadding else 0.dp),
                reviewItem = reviewItem, audioState = audioState, onAction = onAction,
                onAudioClick = onAudioClick, onAudioSeek = onAudioSeek, isReply = true, replyTarget = replyTarget,
            )
        } else {
        Box(Modifier.padding(start = AppDimens.paragraphReviewCardPadding, end = AppDimens.paragraphReviewCardPadding,
            top = AppDimens.paragraphReviewCardVerticalPadding,
            bottom = if (segment == ParagraphReviewCardSegment.FIRST) 0.dp else AppDimens.paragraphReviewCardVerticalPadding)) {
            ParagraphReviewBody(
                modifier = if (reviewItem.isGod) Modifier.padding(top = AppDimens.paragraphReviewGodHeaderInset)
                    else Modifier,
                reviewItem = reviewItem, audioState = audioState, onAction = onAction,
                onAudioClick = onAudioClick, onAudioSeek = onAudioSeek, isReply = false, replyTarget = null,
            )
            if (reviewItem.isGod) {
                Surface(modifier = Modifier.align(Alignment.TopEnd), shape = composeActionShape(),
                    color = MaterialTheme.colorScheme.tertiary) {
                    Text(stringResource(R.string.native_paragraph_review_god_label),
                        modifier = Modifier.padding(horizontal = AppDimens.paragraphReviewBadgePaddingHorizontal,
                            vertical = AppDimens.paragraphReviewBadgePaddingVertical),
                        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onTertiary)
                }
            }
        }
        }
    }
}

@Composable
private fun ParagraphReviewBody(
    modifier: Modifier,
    reviewItem: ParagraphReviewItem,
    audioState: ParagraphAudioState,
    onAction: (ParagraphReviewAction) -> Unit,
    onAudioClick: (String) -> Unit,
    onAudioSeek: (Long) -> Unit,
    isReply: Boolean,
    replyTarget: String?,
) {
    ReviewSelection {
        Column(modifier.fillMaxWidth().semantics { isTraversalGroup = true },
            verticalArrangement = Arrangement.spacedBy(AppDimens.paragraphReviewContentSpacing)) {
            Row(
                modifier = if (reviewItem.isGod && !isReply)
                    Modifier.padding(end = AppDimens.paragraphReviewTouchTarget) else Modifier,
                horizontalArrangement = Arrangement.spacedBy(AppDimens.paragraphReviewAvatarSpacing),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ParagraphReviewAvatar(reviewItem = reviewItem, isReply = isReply)
                ParagraphReviewIdentity(modifier = Modifier.weight(1f), reviewItem = reviewItem,
                    onAction = onAction, isReply = isReply)
            }
            Column(modifier = if (isReply) Modifier else Modifier.padding(start = AppDimens.paragraphReviewReplyIndent),
                verticalArrangement = Arrangement.spacedBy(AppDimens.paragraphReviewContentSpacing)) {
                if (reviewItem.content.isNotEmpty() || !replyTarget.isNullOrBlank()) {
                    val prefix = replyTarget?.let { stringResource(R.string.native_paragraph_review_reply_to, it) }
                    val style = if (isReply) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.bodyLarge
                    if (prefix == null) {
                        Text(reviewItem.content, style = style)
                    } else {
                        val accent = MaterialTheme.colorScheme.primary
                        val text = remember(prefix, accent, reviewItem.content) {
                            buildAnnotatedString {
                                withStyle(SpanStyle(color = accent, fontWeight = FontWeight.SemiBold)) { append(prefix) }
                                append(reviewItem.content)
                            }
                        }
                        Text(text, style = style)
                    }
                }
                ParagraphReviewMedia(reviewItem = reviewItem, audioState = audioState,
                    onAction = onAction, onAudioClick = onAudioClick, onAudioSeek = onAudioSeek, isReply = isReply)
                if (reviewItem.authorLiked) Surface(
                    shape = composeActionShape(),
                    color = MaterialTheme.colorScheme.tertiaryContainer,
                    border = BorderStroke(AppDimens.manageCardBorderWidth, MaterialTheme.colorScheme.tertiary),
                ) {
                    Row(Modifier.padding(horizontal = AppDimens.paragraphReviewReplyActionPadding,
                        vertical = AppDimens.paragraphReviewFooterSpacing),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(AppDimens.paragraphReviewIdentitySpacing)) {
                        Image(painterResource(R.drawable.native_paragraph_review_like), null,
                            modifier = Modifier.size(AppDimens.paragraphReviewBadgeIconSize),
                            colorFilter = ColorFilter.tint(MaterialTheme.colorScheme.onTertiaryContainer))
                        Text(if (reviewItem.authorName.isBlank()) stringResource(R.string.native_paragraph_review_author_liked)
                            else stringResource(R.string.native_paragraph_review_author_named_like, reviewItem.authorName),
                            style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onTertiaryContainer)
                    }
                }
                ParagraphReviewFooter(reviewItem = reviewItem)
            }
        }
    }
}

/** 快滑时先排版相同的文字，停稳后再为新行注册整条评论的长按选择。 */
@Composable
private fun ReviewSelection(content: @Composable () -> Unit) {
    if (LocalParagraphReviewDeferred.current) content() else SelectionContainer(content = content)
}

@Composable
private fun ParagraphReviewFooter(reviewItem: ParagraphReviewItem) {
    val metadata = remember(reviewItem.createdAt, reviewItem.location) { paragraphMetadata(reviewItem) }
    val floor = reviewItem.floor?.let { stringResource(R.string.native_paragraph_review_floor, it) }
    Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}, verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(AppDimens.manageActionSpacing)) {
        Text((listOfNotNull(floor) + metadata).joinToString(" · "), Modifier.weight(1f),
            maxLines = 1, overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        // 书源协议仅提供点赞数，没有点赞操作接口，因此此处不绑定点击动作。
        val likesDescription = stringResource(R.string.native_paragraph_review_likes, reviewItem.likes)
        Row(Modifier.clearAndSetSemantics { contentDescription = likesDescription },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(AppDimens.paragraphReviewFooterSpacing)) {
            Image(painterResource(R.drawable.native_paragraph_review_like), null,
                modifier = Modifier.size(AppDimens.shelfMetaIconSize),
                colorFilter = ColorFilter.tint(MaterialTheme.colorScheme.onSurfaceVariant))
            Text(reviewItem.likes.toString(), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
