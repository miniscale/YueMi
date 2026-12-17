package io.legado.app.ui.book.read.paragraphReview.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import io.legado.app.R
import io.legado.app.ui.book.read.paragraphReview.ReviewFavorite
import io.legado.app.ui.theme.AppDimens
import io.legado.app.ui.theme.composeActionShape
import io.legado.app.ui.theme.composePanelShape
import io.legado.app.ui.widget.components.dialog.AppAdaptiveDialog

/**
 * 离线查看并取消本机收藏的段评快照。
 * 列表按保存时间倒序；操作进行中时禁用取消和关闭，避免重复写入覆盖新状态。
 */
@Composable
internal fun ReviewFavoritesDialog(
    favorites: List<ReviewFavorite>,
    busy: Boolean,
    onRemove: (ReviewFavorite) -> Unit,
    onDismiss: () -> Unit,
) {
    val rows = remember(favorites) {
        favorites.associateBy { it.key }.values.sortedByDescending { it.savedAt }
    }
    AppAdaptiveDialog(
        title = stringResource(R.string.review_favorite_title),
        description = stringResource(R.string.review_favorite_hint),
        contentButtonSpacing = AppDimens.paragraphReviewDialogContentButtonSpacing,
        bottomPadding = AppDimens.paragraphReviewDialogBottomPadding,
        onDismiss = { if (!busy) onDismiss() },
        buttons = {
            TextButton(
                enabled = !busy,
                onClick = onDismiss,
                shape = composeActionShape(),
            ) {
                Text(stringResource(R.string.cancel))
            }
        },
    ) {
        if (rows.isEmpty()) {
            EmptyFavorites()
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(AppDimens.paragraphReviewCardSpacing),
            ) {
                item(contentType = "count") {
                    Text(
                        text = stringResource(R.string.review_favorite_saved_count, rows.size),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                items(
                    items = rows,
                    key = { it.key },
                    contentType = { "favorite" },
                ) { favorite ->
                    FavoriteRow(
                        favorite = favorite,
                        busy = busy,
                        onRemove = { onRemove(favorite) },
                    )
                }
            }
        }
    }
}

@Composable
private fun EmptyFavorites() {
    Column(
        modifier = Modifier.fillMaxWidth().padding(vertical = AppDimens.paragraphReviewQuotePaddingVertical),
        verticalArrangement = Arrangement.spacedBy(AppDimens.manageRowSpacing),
    ) {
        Text(
            text = stringResource(R.string.review_favorite_empty),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
            text = stringResource(R.string.review_favorite_empty_hint),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun FavoriteRow(
    favorite: ReviewFavorite,
    busy: Boolean,
    onRemove: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val book = favorite.bookName.ifBlank { stringResource(R.string.review_favorite_unknown_book) }
    val chapter = favorite.chapterName.ifBlank { stringResource(R.string.review_favorite_unknown_chapter) }
    val author = favorite.item.userName.ifBlank { stringResource(R.string.review_favorite_anonymous) }
    val noText = stringResource(R.string.review_favorite_no_text)
    val floor = favorite.item.floor?.let { stringResource(R.string.native_paragraph_review_floor, it) }
    val removeContext = remember(author, book, chapter, favorite.item.content, floor, noText) {
        favoriteDialogContext(author, book, chapter, favorite.item.content, floor, noText)
    }
    val removeDescription = stringResource(R.string.review_favorite_remove_item, removeContext)
    Surface(
        modifier = Modifier.fillMaxWidth().semantics { isTraversalGroup = true },
        shape = composePanelShape(),
        color = colors.surface,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(
                horizontal = AppDimens.paragraphReviewCardPadding,
                vertical = AppDimens.paragraphReviewCardVerticalPadding,
            ),
            verticalAlignment = Alignment.Top,
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(AppDimens.manageRowSpacing),
            ) {
                Text(
                    text = stringResource(R.string.review_favorite_book_chapter, book, chapter),
                    style = MaterialTheme.typography.titleSmall,
                    color = colors.onSurface,
                )
                if (favorite.quote.isNotBlank()) {
                    FavoriteQuote(favorite.quote)
                }
                if (favorite.item.content.isNotBlank()) {
                    Text(
                        text = favorite.item.content,
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurface,
                    )
                } else if (favorite.quote.isBlank()) {
                    Text(
                        text = noText,
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurfaceVariant,
                    )
                }
                Text(
                    text = author,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                )
            }
            IconButton(
                onClick = onRemove,
                enabled = !busy,
                modifier = Modifier
                    .sizeIn(
                        minWidth = AppDimens.paragraphReviewTouchTarget,
                        minHeight = AppDimens.paragraphReviewTouchTarget,
                    )
                    .semantics { onClick(label = removeDescription, action = null) },
            ) {
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = removeDescription,
                    tint = colors.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun FavoriteQuote(quote: String) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = composeActionShape(),
        color = MaterialTheme.colorScheme.surfaceVariant,
    ) {
        Column(
            modifier = Modifier.padding(
                horizontal = AppDimens.paragraphReviewQuotePaddingHorizontal,
                vertical = AppDimens.paragraphReviewQuotePaddingVertical,
            ),
            verticalArrangement = Arrangement.spacedBy(AppDimens.paragraphReviewBadgeSpacing),
        ) {
            Text(
                text = stringResource(R.string.review_favorite_quote),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
            )
            Text(
                text = quote,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
