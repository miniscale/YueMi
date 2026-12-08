package io.legado.app.ui.main.homepage

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridState
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.legado.app.R
import io.legado.app.data.entities.SearchBook
import io.legado.app.domain.model.HomepageModuleType
import io.legado.app.ui.main.homepage.modules.WaterfallItem
import io.legado.app.ui.theme.AppDimens
import io.legado.app.ui.theme.pageAccentColor
import io.legado.app.ui.theme.pageSecondaryTextColor

/** 首页统一懒网格，负责把模块结构映射为可见窗口内的懒条目。 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun HomepageStaggeredGrid(
    modules: List<HomepageModuleUi>,
    state: LazyStaggeredGridState,
    bottomPaddingPx: Int,
    onBookClick: (SearchBook) -> Unit,
    onBookLongClick: (SearchBook) -> Unit,
    onModuleHeaderClick: (title: String?, sourceUrl: String, exploreUrl: String?) -> Unit,
    renderModuleContent: @Composable (HomepageModuleUi) -> Unit,
    onLoadMore: (String) -> Unit,
) {
    val lazyItems = remember(modules) { buildHomepageLazyItems(modules) }
    LazyVerticalStaggeredGrid(
        columns = StaggeredGridCells.Fixed(2),
        state = state,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            top = AppDimens.panelTopPadding,
            bottom = AppDimens.panelTopPadding + with(androidx.compose.ui.platform.LocalDensity.current) {
                bottomPaddingPx.toDp()
            },
        ),
        horizontalArrangement = Arrangement.spacedBy(AppDimens.panelRowTitleSpacing),
        verticalItemSpacing = AppDimens.screenPadding,
    ) {
        items(
            items = lazyItems,
            key = { it.key },
            span = { item ->
                when (item) {
                    is HomepageLazyItem.WaterfallBook -> StaggeredGridItemSpan.SingleLane
                    is HomepageLazyItem.ModuleHeader,
                    is HomepageLazyItem.ModuleContent,
                    is HomepageLazyItem.LoadMore -> StaggeredGridItemSpan.FullLine
                }
            },
        ) { item ->
            when (item) {
                is HomepageLazyItem.ModuleHeader -> HomepageModuleHeader(
                    module = item.module,
                    onModuleHeaderClick = onModuleHeaderClick,
                )

                is HomepageLazyItem.ModuleContent -> renderModuleContent(item.module)

                is HomepageLazyItem.WaterfallBook -> WaterfallItem(
                    book = item.book,
                    onClick = { onBookClick(item.book.book) },
                    onLongClick = { onBookLongClick(item.book.book) },
                )

                is HomepageLazyItem.LoadMore -> {
                    if (modules.any { it.globalId == item.moduleId }) {
                        HomepageLoadMoreFooter(
                            isLoading = item.isLoading,
                            onClick = { onLoadMore(item.moduleId) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun HomepageModuleHeader(
    module: HomepageModuleUi,
    onModuleHeaderClick: (title: String?, sourceUrl: String, exploreUrl: String?) -> Unit,
) {
    val rankingTabState = module.state as? ModuleLoadState.RankingTabs
    val isRankingTabs = rankingTabState != null
    val rankingCurrentExploreUrl = rankingTabState
        ?.tabs?.getOrNull(rankingTabState.selectedIndex)?.exploreUrl
    val hasArrow = (
        (module.exploreUrl != null || rankingCurrentExploreUrl != null) &&
            module.type != HomepageModuleType.ButtonGroup &&
            (!isRankingTabs || (rankingTabState?.tabs?.size ?: 0) <= 1)
        )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = AppDimens.screenPadding, vertical = AppDimens.shelfProgressSpacing)
            .then(
                if (module.type != HomepageModuleType.ButtonGroup) {
                    Modifier.clickable {
                        onModuleHeaderClick(
                            module.title,
                            module.sourceUrl,
                            rankingCurrentExploreUrl ?: module.exploreUrl,
                        )
                    }
                } else {
                    Modifier
                },
            ),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = module.title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (hasArrow) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                contentDescription = stringResource(R.string.homepage_more),
                tint = pageSecondaryTextColor(),
                modifier = Modifier.padding(start = AppDimens.panelRowTitleSpacing),
            )
        }
    }
}

@Composable
internal fun HomepageLoadMoreFooter(
    isLoading: Boolean,
    onClick: () -> Unit,
) {
    if (isLoading) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = AppDimens.shelfProgressVerticalPadding),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CircularProgressIndicator(
                modifier = Modifier.size(6.dp),
                strokeWidth = 0.5.dp,
                color = pageAccentColor(),
            )
            Spacer(modifier = Modifier.width(AppDimens.exploreShowShelfDotSpacing))
            Text(
                text = stringResource(R.string.homepage_loading),
                style = MaterialTheme.typography.bodySmall.copy(fontSize = 9.sp),
                color = pageSecondaryTextColor(),
            )
        }
    } else {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick)
                .padding(vertical = AppDimens.panelTitleBottomPadding),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = stringResource(R.string.homepage_load_more),
                style = MaterialTheme.typography.bodySmall,
                color = pageAccentColor(),
            )
        }
    }
}
