package io.legado.app.ui.book.read.paragraphReview.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.legado.app.R
import io.legado.app.domain.model.ParagraphReviewItem
import io.legado.app.help.config.AppConfig
import io.legado.app.ui.book.read.paragraphReview.LocalParagraphReviewDisplay
import io.legado.app.ui.book.read.paragraphReview.ParagraphAudioState
import io.legado.app.ui.book.read.paragraphReview.ParagraphReviewAction
import io.legado.app.ui.book.read.paragraphReview.ParagraphReviewCardSegment
import io.legado.app.ui.book.read.paragraphReview.ParagraphReviewDisplay
import io.legado.app.ui.book.read.paragraphReview.paragraphMetadata
import io.legado.app.ui.book.read.paragraphReview.reviewBlockUserId
import io.legado.app.ui.theme.AppDimens
import io.legado.app.ui.theme.ParagraphReviewAuthorLikeStyle
import io.legado.app.ui.theme.composeActionShape

/** 主评论与各回复分别作为惰性列表项展示，相邻分段在视觉上共享同一会话外框。 */
@Composable
internal fun ParagraphReviewCard(
    modifier: Modifier = Modifier,
    reviewItem: ParagraphReviewItem,
    audioState: State<ParagraphAudioState>,
    onAction: (ParagraphReviewAction) -> Unit,
    onAudioClick: (String) -> Unit,
    onAudioSeek: (Long) -> Unit,
    onToggleReplies: (() -> Unit)? = null,
    repliesExpanded: Boolean = false,
    isReply: Boolean = false,
    replyTarget: String? = null,
    segment: ParagraphReviewCardSegment = ParagraphReviewCardSegment.SINGLE,
    rootIsGod: Boolean = reviewItem.isGod,
    isFavorite: Boolean = false,
    favoriteBusy: Boolean = false,
    favoriteRootId: String? = null,
) {
    val toggle = onToggleReplies
    ParagraphReviewConversationSegment(
        modifier = modifier.fillMaxWidth(), segment = segment, isGod = rootIsGod,
        expanded = repliesExpanded, onToggleReplies = toggle,
    ) {
        if (isReply) {
            ParagraphReviewBody(
                modifier = Modifier.padding(
                    start = AppDimens.paragraphReviewCardPadding + AppDimens.paragraphReviewReplyIndent,
                    end = AppDimens.paragraphReviewCardPadding,
                    top = AppDimens.paragraphReviewContentSpacing
                ),
                reviewItem = reviewItem,
                audioState = audioState,
                onAction = onAction,
                onAudioClick = onAudioClick,
                onAudioSeek = onAudioSeek,
                isReply = true,
                replyTarget = replyTarget,
                rootIsGod = rootIsGod,
                isFavorite = isFavorite,
                favoriteBusy = favoriteBusy,
                favoriteRootId = favoriteRootId,
            )
        } else {
            Box(
                Modifier.padding(
                    start = AppDimens.paragraphReviewCardPadding,
                    end = AppDimens.paragraphReviewCardPadding,
                    top = AppDimens.paragraphReviewCardVerticalPadding
                )
            ) {
                ParagraphReviewBody(
                    modifier = if (reviewItem.isGod) Modifier.padding(top = AppDimens.paragraphReviewGodHeaderInset)
                    else Modifier,
                    reviewItem = reviewItem,
                    audioState = audioState,
                    onAction = onAction,
                    onAudioClick = onAudioClick,
                    onAudioSeek = onAudioSeek,
                    isReply = false,
                    replyTarget = null,
                    rootIsGod = reviewItem.isGod,
                    isFavorite = isFavorite,
                    favoriteBusy = favoriteBusy,
                    favoriteRootId = favoriteRootId,
                )
                if (reviewItem.isGod) {
                    Surface(
                        modifier = Modifier.align(Alignment.TopEnd), shape = composeActionShape(),
                        color = MaterialTheme.colorScheme.tertiary
                    ) {
                        Text(
                            stringResource(R.string.native_paragraph_review_god_label),
                            modifier = Modifier.padding(
                                horizontal = AppDimens.paragraphReviewBadgePaddingHorizontal,
                                vertical = AppDimens.paragraphReviewBadgePaddingVertical
                            ),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onTertiary
                        )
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
    audioState: State<ParagraphAudioState>,
    onAction: (ParagraphReviewAction) -> Unit,
    onAudioClick: (String) -> Unit,
    onAudioSeek: (Long) -> Unit,
    isReply: Boolean,
    replyTarget: String?,
    rootIsGod: Boolean,
    isFavorite: Boolean,
    favoriteBusy: Boolean,
    favoriteRootId: String?,
) {
    val display = LocalParagraphReviewDisplay.current
    // 快滑和停稳会更换选择容器，展开状态留在外层，避免展开的评论又自动收起。
    val folding =
        display.collapseLines > 0 && (reviewItem.content.isNotEmpty() || !replyTarget.isNullOrBlank())
    val expanded =
        if (folding) rememberSaveable(reviewItem.id, reviewItem.content, display.collapseLines) {
            mutableStateOf(false)
        } else null
    val canToggle = if (folding) remember(
        reviewItem.content,
        display.collapseLines
    ) { mutableStateOf(false) } else null
    ReviewSelection {
        Column(
            modifier
                .fillMaxWidth()
                .semantics { isTraversalGroup = true },
            verticalArrangement = Arrangement.spacedBy(AppDimens.paragraphReviewHeaderContentSpacing)
        ) {
            Row(
                modifier = if (reviewItem.isGod && !isReply)
                    Modifier.padding(end = AppDimens.paragraphReviewTouchTarget) else Modifier,
                horizontalArrangement = Arrangement.spacedBy(AppDimens.paragraphReviewAvatarSpacing),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (reviewBlockUserId(reviewItem.userId) != null) {
                    val label = stringResource(R.string.review_block_user)
                    DisableSelection {
                        IconButton(
                            modifier = Modifier.semantics { onClick(label = label, action = null) },
                            onClick = { onAction(ParagraphReviewAction.BlockUser(reviewItem)) },
                        ) { ParagraphReviewAvatar(reviewItem = reviewItem, isReply = isReply) }
                    }
                } else ParagraphReviewAvatar(reviewItem = reviewItem, isReply = isReply)
                ParagraphReviewIdentity(
                    modifier = Modifier.weight(1f), reviewItem = reviewItem,
                    onAction = onAction, isReply = isReply
                )
            }
            Column(modifier = if (isReply) Modifier else Modifier.padding(start = AppDimens.paragraphReviewReplyIndent)) {
                Column(verticalArrangement = Arrangement.spacedBy(AppDimens.paragraphReviewContentSpacing)) {
                    if (reviewItem.content.isNotEmpty() || !replyTarget.isNullOrBlank()) {
                        val prefix = replyTarget?.let {
                            stringResource(
                                R.string.native_paragraph_review_reply_to,
                                it
                            )
                        }
                        val style = display.bodyStyle(isReply)
                        val maxLines = display.maxLines(expanded?.value == true)
                        val overflow =
                            if (maxLines == Int.MAX_VALUE) TextOverflow.Clip else TextOverflow.Ellipsis
                        val onLayout: ((TextLayoutResult) -> Unit)? =
                            if (canToggle == null) null else { result ->
                                canToggle.value =
                                    display.needsToggle(result.lineCount, result.didOverflowHeight)
                            }
                        if (prefix == null) {
                            Text(
                                reviewItem.content,
                                style = style,
                                maxLines = maxLines,
                                overflow = overflow,
                                onTextLayout = onLayout
                            )
                        } else {
                            val accent = MaterialTheme.colorScheme.primary
                            val text = remember(prefix, accent, reviewItem.content) {
                                buildAnnotatedString {
                                    withStyle(
                                        SpanStyle(
                                            color = accent,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    ) { append(prefix) }
                                    append(reviewItem.content)
                                }
                            }
                            Text(
                                text, style = style, maxLines = maxLines, overflow = overflow,
                                onTextLayout = onLayout ?: {})
                        }
                        if (expanded != null && canToggle?.value == true) {
                            DisableSelection {
                                TextButton(
                                    modifier = Modifier.heightIn(min = AppDimens.paragraphReviewTouchTarget),
                                    shape = composeActionShape(),
                                    onClick = { expanded.value = !expanded.value },
                                ) {
                                    Text(
                                        stringResource(
                                            if (expanded.value) R.string.paragraph_display_show_less
                                            else R.string.paragraph_display_show_more
                                        )
                                    )
                                }
                            }
                        }
                    }
                    ParagraphReviewMedia(
                        reviewItem = reviewItem,
                        audioState = audioState,
                        onAction = onAction,
                        onAudioClick = onAudioClick,
                        onAudioSeek = onAudioSeek,
                        isReply = isReply
                    )
                    if (reviewItem.authorLiked) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(AppDimens.paragraphReviewIdentitySpacing)
                        ) {
                            Image(
                                painterResource(R.drawable.native_paragraph_review_like), null,
                                modifier = Modifier.size(AppDimens.paragraphReviewBadgeIconSize),
                                colorFilter = ColorFilter.tint(ParagraphReviewAuthorLikeStyle.content)
                            )
                            Text(
                                if (reviewItem.authorName.isBlank()) stringResource(R.string.native_paragraph_review_author_liked)
                                else stringResource(
                                    R.string.native_paragraph_review_author_named_like,
                                    reviewItem.authorName
                                ),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = ParagraphReviewAuthorLikeStyle.content
                            )
                        }
                    }
                }
                ParagraphReviewFooter(
                    reviewItem = reviewItem,
                    isFavorite = isFavorite,
                    favoriteBusy = favoriteBusy,
                    favoriteRootId = favoriteRootId,
                    rootIsGod = rootIsGod,
                    onAction = onAction,
                )
            }
        }
    }
}

/** 字号变化时同步增加行高，让额外行距独立生效，默认时完整沿用现有主题。 */
@Composable
internal fun ParagraphReviewDisplay.bodyStyle(isReply: Boolean): TextStyle {
    val base =
        if (isReply) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.bodyLarge
    val customFontSize = fontSizeSp?.let {
        if (isReply) maxOf(it - 2, ParagraphReviewDisplay.MIN_FONT_SIZE_SP) else it
    }
    if (fontDelta == 0 && customFontSize == null && lineDelta == 0 && letterDelta == 0) return base
    return remember(base, fontDelta, customFontSize, lineDelta, letterDelta) {
        val fontSize = customFontSize?.toFloat() ?: (base.fontSize.value + fontDelta)
        base.copy(
            fontSize = fontSize.sp,
            lineHeight = (base.lineHeight.value + fontSize - base.fontSize.value + lineDelta).sp,
            letterSpacing = (base.letterSpacing.value + letterDelta).sp,
        )
    }
}

/** 快滑时先排版相同的文字，停稳后再为新行注册整条评论的长按选择。 */
@Composable
private fun ReviewSelection(content: @Composable () -> Unit) {
    if (LocalParagraphReviewDeferred.current) content() else SelectionContainer(content = content)
}

@Composable
private fun ParagraphReviewFooter(
    reviewItem: ParagraphReviewItem,
    isFavorite: Boolean,
    favoriteBusy: Boolean,
    favoriteRootId: String?,
    rootIsGod: Boolean,
    onAction: (ParagraphReviewAction) -> Unit,
) {
    val metadata =
        remember(reviewItem.createdAt, reviewItem.location) { paragraphMetadata(reviewItem) }
    val floor = reviewItem.floor?.let { stringResource(R.string.native_paragraph_review_floor, it) }
    val author = reviewItem.userName.ifBlank { stringResource(R.string.review_favorite_anonymous) }
    val noText = stringResource(R.string.review_favorite_no_text)
    val favoriteContext = remember(author, reviewItem.content, floor, noText) {
        favoriteCardContext(author, reviewItem.content, floor, noText)
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = AppDimens.paragraphReviewFooterMinHeight),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(AppDimens.manageActionSpacing),
    ) {
        Row(
            modifier = Modifier
                .weight(1f)
                .semantics(mergeDescendants = true) {},
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(AppDimens.manageActionSpacing),
        ) {
            Text(
                (listOfNotNull(floor) + metadata).joinToString(" · "),
                Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            // 书源协议仅提供点赞数，没有点赞操作接口，因此此处不绑定点击动作。
            val likesDescription =
                stringResource(R.string.native_paragraph_review_likes, reviewItem.likes)
            Row(
                Modifier.clearAndSetSemantics { contentDescription = likesDescription },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(AppDimens.paragraphReviewFooterSpacing)
            ) {
                Image(
                    painterResource(R.drawable.native_paragraph_review_like), null,
                    modifier = Modifier.size(AppDimens.shelfMetaIconSize),
                    colorFilter = ColorFilter.tint(MaterialTheme.colorScheme.onSurfaceVariant)
                )
                Text(
                    reviewItem.likes.toString(), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        // 收藏按钮独立于合并语义的点赞信息区，避免被读成点赞的一部分，也保留文本选择。
        DisableSelection {
            FavoriteButton(
                isFavorite = isFavorite,
                busy = favoriteBusy,
                itemContext = favoriteContext,
                rootIsGod = rootIsGod,
                onToggle = {
                    onAction(
                        ParagraphReviewAction.ToggleFavorite(
                            reviewItem,
                            favoriteRootId
                        )
                    )
                },
            )
        }
    }
}

@Composable
private fun FavoriteButton(
    isFavorite: Boolean,
    busy: Boolean,
    itemContext: String,
    rootIsGod: Boolean,
    onToggle: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val action = stringResource(
        if (isFavorite) R.string.review_favorite_remove_item else R.string.review_favorite_save_item,
        itemContext,
    )
    val saved = stringResource(R.string.review_favorite_saved)
    val useGodColor = rootIsGod && !AppConfig.isEInkMode
    val containerColor = when {
        useGodColor && isFavorite -> colors.tertiary
        useGodColor -> colors.surface
        isFavorite -> colors.primary
        else -> colors.surfaceVariant
    }
    val contentColor = when {
        useGodColor && isFavorite -> colors.onTertiary
        useGodColor -> colors.onSurfaceVariant
        isFavorite -> colors.onPrimary
        else -> colors.onSurfaceVariant
    }
    val buttonShape = composeActionShape()
    val buttonColors = IconButtonDefaults.filledTonalIconButtonColors(
        containerColor = containerColor,
        contentColor = contentColor,
    )
    // 按段评紧凑布局要求，收藏命中区与页脚同步收紧；视觉层仍保持独立尺寸。
    Box(
        modifier = Modifier
            .size(AppDimens.paragraphReviewFavoriteTouchTarget)
            .clip(buttonShape)
            .clickable(
                enabled = !busy,
                role = Role.Button,
                onClickLabel = action,
                onClick = onToggle
            )
            .semantics {
                selected = isFavorite
                if (isFavorite) stateDescription = saved
            },
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            modifier = Modifier.size(AppDimens.paragraphReviewFavoriteButtonSize),
            shape = buttonShape,
            color = if (busy) buttonColors.disabledContainerColor else buttonColors.containerColor,
            contentColor = if (busy) buttonColors.disabledContentColor else buttonColors.contentColor,
            border = if (useGodColor) BorderStroke(
                AppDimens.dividerThickness,
                colors.outlineVariant
            ) else null,
        ) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = if (isFavorite) Icons.Filled.Bookmark else Icons.Outlined.BookmarkBorder,
                    contentDescription = action,
                    modifier = Modifier.size(AppDimens.paragraphReviewFavoriteIconSize),
                )
            }
        }
    }
}
