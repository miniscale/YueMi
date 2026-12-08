/**
 * 首页统一懒布局条目模型。
 *
 * 将模块标题、普通模块内容、瀑布流书籍与加载更多入口放进同一个
 * LazyVerticalStaggeredGrid，避免在同一滚动方向上嵌套无限懒列表。
 */
package io.legado.app.ui.main.homepage

import androidx.compose.runtime.Immutable
import io.legado.app.domain.model.HomepageModuleType

/** 统一首页懒布局的条目，key 在同一列表内稳定且唯一。 */
@Immutable
sealed interface HomepageLazyItem {
    val key: String

    /** 模块标题，始终占满整行。 */
    @Immutable
    data class ModuleHeader(val module: HomepageModuleUi) : HomepageLazyItem {
        override val key: String = "${module.globalId}:header"
    }

    /** 非瀑布流模块内容，始终占满整行。 */
    @Immutable
    data class ModuleContent(val module: HomepageModuleUi) : HomepageLazyItem {
        override val key: String = "${module.globalId}:content"
    }

    /** 瀑布流中的单本书，按书源、URL 和原始索引建立稳定 key。 */
    @Immutable
    data class WaterfallBook(
        val moduleId: String,
        val book: HomepageBookItemUi,
        val index: Int,
    ) : HomepageLazyItem {
        override val key: String = buildBookKey(moduleId, book.book.origin, book.book.bookUrl, index)
    }

    /** 瀑布流的分页入口，始终占满整行。 */
    @Immutable
    data class LoadMore(
        val moduleId: String,
        val isLoading: Boolean,
    ) : HomepageLazyItem {
        override val key: String = "$moduleId:load-more"
    }
}

/**
 * 把首页模块展开为统一的懒条目序列。
 *
 * 20、200、1000 本书都会只产生对应的数据模型；实际组合由懒网格的
 * 可见窗口和预取窗口决定，而不是在模块内容中 eagerly 遍历渲染全部卡片。
 */
fun buildHomepageLazyItems(modules: List<HomepageModuleUi>): List<HomepageLazyItem> = buildList {
    modules.forEach { module ->
        add(HomepageLazyItem.ModuleHeader(module))
        val state = module.state
        if (module.type == HomepageModuleType.Waterfall && state is ModuleLoadState.Loaded) {
            state.books.forEachIndexed { index, book ->
                add(HomepageLazyItem.WaterfallBook(module.globalId, book, index))
            }
            if (state.hasMore) {
                add(HomepageLazyItem.LoadMore(module.globalId, state.isLoadingMore))
            }
        } else {
            add(HomepageLazyItem.ModuleContent(module))
        }
    }
}

private fun buildBookKey(moduleId: String, origin: String, bookUrl: String, index: Int): String {
    val identity = if (origin.isNotBlank() || bookUrl.isNotBlank()) {
        "$origin|$bookUrl"
    } else {
        "index-$index"
    }
    return "$moduleId:book:$identity:$index"
}
