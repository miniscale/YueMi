package io.legado.app.ui.book.cacheSelector.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import io.legado.app.model.BookCover
import io.legado.app.ui.book.cacheSelector.BookCacheItem
import io.legado.app.ui.theme.AppDimens
import io.legado.app.ui.theme.composePanelShape
import io.legado.app.ui.theme.pageCardContainerColor
import io.legado.app.ui.widget.components.AppBookCover

/** 缓存书籍选择行，整行共享复选语义，避免封面与复选框形成重复焦点。 */
@Composable
fun BookCacheItemCard(
    item: BookCacheItem,
    onToggleSelect: () -> Unit,
    accentColor: Color
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = composePanelShape(),
        color = if (item.isSelected) MaterialTheme.colorScheme.secondaryContainer else pageCardContainerColor(),
        border = BorderStroke(
            AppDimens.manageCardBorderWidth,
            if (item.isSelected) accentColor else MaterialTheme.colorScheme.outlineVariant
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .semantics(mergeDescendants = true) {}
                .toggleable(value = item.isSelected, role = Role.Checkbox, onValueChange = { onToggleSelect() })
                .padding(AppDimens.manageCardPadding),
            horizontalArrangement = Arrangement.spacedBy(AppDimens.manageCardPadding),
            verticalAlignment = Alignment.CenterVertically
        ) {
            AppBookCover(
                modifier = Modifier.size(AppDimens.manageCoverWidth, AppDimens.manageCoverHeight),
                name = item.book.name,
                author = item.book.getRealAuthor(),
                coverPath = BookCover.getDisplayCover(item.book),
                galleryIdentity = item.book.bookUrl,
                sourceOrigin = item.book.origin,
                contentDescription = null
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(AppDimens.manageCardTitleSpacing)
            ) {
                Text(
                    text = item.book.name,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = item.book.getRealAuthor(),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = item.formattedSize,
                    style = MaterialTheme.typography.labelMedium,
                    color = accentColor
                )
            }
            Checkbox(
                checked = item.isSelected,
                onCheckedChange = null,
                colors = CheckboxDefaults.colors(
                    checkedColor = accentColor,
                    uncheckedColor = MaterialTheme.colorScheme.onSurfaceVariant
                )
            )
        }
    }
}
