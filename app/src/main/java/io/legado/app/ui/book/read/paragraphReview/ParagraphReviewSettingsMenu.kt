package io.legado.app.ui.book.read.paragraphReview

import android.content.Intent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.outlined.Block
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.FormatSize
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.ViewAgenda
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import io.legado.app.R
import io.legado.app.domain.model.ParagraphReviewLocator
import io.legado.app.domain.model.ReviewSettingsContext
import io.legado.app.domain.model.ReviewSettingsIdentity
import io.legado.app.help.config.AppConfig
import io.legado.app.lib.theme.eInkGrayscale
import io.legado.app.ui.config.bubble.BubbleManageActivity
import io.legado.app.ui.config.review.NativeReviewCardSettingsActivity
import io.legado.app.ui.config.review.resolveReviewSettingsContext
import io.legado.app.ui.theme.AppDimens
import io.legado.app.ui.theme.composePanelShape
import kotlinx.coroutines.launch

/** 保留面板的书籍章节身份；恢复前台及跳转前重新核验上下文，用数据指纹区分数据变化与纯样式变化。 */
@Composable
internal fun ParagraphReviewSettingsMenu(
    modifier: Modifier = Modifier,
    locator: ParagraphReviewLocator?,
    supportsLegacyFallback: Boolean,
    onDataIdentity: (String?) -> Unit,
    onDisplaySettings: () -> Unit,
    onBlockSettings: () -> Unit,
    onCloseDuration: () -> Unit,
    onLegacy: () -> Unit,
    onFavorites: () -> Unit = {},
    continuousEnabled: Boolean,
    onContinuousChange: (Boolean) -> Unit,
) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val latestOnDataIdentity by rememberUpdatedState(onDataIdentity)
    var expanded by remember { mutableStateOf(false) }
    val identity = remember(locator) { locator?.let {
        ReviewSettingsIdentity(it.sourceUrl, it.bookUrl, it.chapterUrl, it.chapterIndex)
    } }
    var verified by remember(identity) { mutableStateOf<ReviewSettingsContext?>(null) }
    LaunchedEffect(owner, identity) {
        owner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            verified = null
            verified = resolveReviewSettingsContext(identity)
            latestOnDataIdentity(verified?.dataFingerprint)
        }
    }
    fun destination(type: Class<*>): Intent = Intent(context, type).apply {
        identity?.let {
            putExtra("sourceUrl", it.sourceUrl); putExtra("bookUrl", it.bookUrl)
            putExtra("chapterUrl", it.chapterUrl); putExtra("chapterIndex", it.chapterIndex)
        }
        verified?.let { putExtra("bookName", it.bookName); putExtra("chapterName", it.chapterName) }
    }
    fun openSettings(type: Class<*>) {
        expanded = false
        scope.launch {
            verified = resolveReviewSettingsContext(identity)
            latestOnDataIdentity(verified?.dataFingerprint)
            if (!owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return@launch
            context.startActivity(destination(type))
        }
    }
    Box(modifier) {
        IconButton(onClick = { expanded = true }) {
            Icon(Icons.Default.MoreVert, contentDescription = stringResource(R.string.review_nav_more))
        }
        DropdownMenu(
            modifier = Modifier.eInkGrayscale(),
            expanded = expanded,
            onDismissRequest = { expanded = false },
            shape = composePanelShape(),
            containerColor = MaterialTheme.colorScheme.surface,
            border = BorderStroke(AppDimens.dividerThickness, MaterialTheme.colorScheme.outlineVariant),
            shadowElevation = if (AppConfig.isEInkMode) AppDimens.paragraphReviewSheetElevationEInk
                else AppDimens.paragraphReviewCardShadowElevation,
        ) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.paragraph_audio_continuous), style = MaterialTheme.typography.bodyMedium) },
                leadingIcon = {
                    Image(
                        imageVector = Icons.Default.PlayArrow,
                        contentDescription = null,
                        modifier = Modifier.size(AppDimens.panelRowIconSize),
                        colorFilter = ColorFilter.tint(MaterialTheme.colorScheme.onSurfaceVariant),
                    )
                },
                trailingIcon = { Switch(checked = continuousEnabled, onCheckedChange = null) },
                onClick = { onContinuousChange(!continuousEnabled) },
            )
            HorizontalDivider(Modifier.padding(horizontal = AppDimens.panelRowHorizontalPadding))
            ReviewMenuItem(
                icon = Icons.Outlined.FormatSize,
                label = stringResource(R.string.paragraph_display_title),
            ) {
                expanded = false
                onDisplaySettings()
            }
            ReviewMenuItem(
                icon = Icons.Outlined.BookmarkBorder,
                label = stringResource(R.string.review_favorite_title),
            ) {
                expanded = false
                onFavorites()
            }
            ReviewMenuItem(
                icon = Icons.Outlined.Block,
                label = stringResource(R.string.review_block_manage),
            ) {
                expanded = false
                onBlockSettings()
            }
            ReviewMenuItem(
                icon = Icons.Outlined.Schedule,
                label = stringResource(R.string.native_paragraph_review_close_duration),
            ) {
                expanded = false
                onCloseDuration()
            }
            ReviewMenuItem(
                icon = Icons.Outlined.ChatBubbleOutline,
                label = stringResource(R.string.review_nav_bubble),
            ) {
                openSettings(BubbleManageActivity::class.java)
            }
            ReviewMenuItem(
                icon = Icons.Outlined.ViewAgenda,
                label = stringResource(R.string.review_nav_cards),
            ) {
                openSettings(NativeReviewCardSettingsActivity::class.java)
            }
            if (supportsLegacyFallback) {
                HorizontalDivider(Modifier.padding(horizontal = AppDimens.panelRowHorizontalPadding))
                ReviewMenuItem(
                    icon = Icons.AutoMirrored.Outlined.OpenInNew,
                    label = stringResource(R.string.native_paragraph_review_legacy),
                ) {
                    expanded = false
                    onLegacy()
                }
            }
        }
    }
}

@Composable
private fun ReviewMenuItem(
    modifier: Modifier = Modifier,
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
) {
    DropdownMenuItem(
        modifier = modifier,
        text = { Text(label, style = MaterialTheme.typography.bodyMedium) },
        leadingIcon = {
            Image(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(AppDimens.panelRowIconSize),
                colorFilter = ColorFilter.tint(MaterialTheme.colorScheme.onSurfaceVariant),
            )
        },
        onClick = onClick,
    )
}
