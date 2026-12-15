package io.legado.app.ui.book.read.paragraphReview

import io.legado.app.domain.model.ParagraphReviewItem
import io.legado.app.domain.model.ParagraphReviewLocator

internal enum class ReviewFavoriteError { SAVE_FAILED, REMOVE_FAILED, SAVE_LIMIT_EXCEEDED }

/**
 * 收藏界面状态由 ViewModel 独占发布。
 * [favoriteKeys] 映射当前定位下唯一的行 identity -> 收藏主键；根评论及不同主评下的回复各自独立。
 */
internal data class ReviewFavoriteUiState(
    val favorites: List<ReviewFavorite> = emptyList(),
    val favoriteKeys: Map<String, String> = emptyMap(),
    val showList: Boolean = false,
    val busy: Boolean = false,
    val error: ReviewFavoriteError? = null,
) {
    val favoriteIdentities: Set<String> get() = favoriteKeys.keys
}

/** 用完整收藏主键匹配当前定位，并按与列表行一致的 identity 发布，避免同 id 主评/回复互相覆盖。 */
internal fun selectedFavoriteKeys(
    locator: ParagraphReviewLocator?,
    favorites: List<ReviewFavorite>,
): Map<String, String> {
    if (locator == null) return emptyMap()
    val selected = LinkedHashMap<String, String>()
    for (favorite in favorites) {
        val rootId = normalizeFavoriteRootId(favorite.rootId)
        if (favorite.key == reviewFavoriteKey(locator, favorite.item.id, rootId)) {
            selected[reviewFavoriteIdentity(favorite.item.id, rootId)] = favorite.key
        }
    }
    return selected
}

/** 以当前书章定位和引用生成待持久化的新列表；只有整份保存成功后才由调用方发布。 */
internal fun reviewFavoritesWithToggle(
    favorites: List<ReviewFavorite>,
    locator: ParagraphReviewLocator,
    quote: String,
    item: ParagraphReviewItem,
    now: Long,
    rootId: String? = null,
): List<ReviewFavorite> {
    val normalizedRootId = normalizeFavoriteRootId(rootId)
    val key = reviewFavoriteKey(locator, item.id, normalizedRootId)
    if (favorites.any { it.key == key }) return favorites.filterNot { it.key == key }
    return listOf(
        makeReviewFavorite(
            locator = locator,
            bookName = locator.bookName,
            chapterName = locator.chapterName,
            quote = quote,
            item = item,
            now = now,
            rootId = normalizedRootId,
        ),
    ) + favorites
}

internal fun reviewFavoritesWithoutKey(
    favorites: List<ReviewFavorite>,
    key: String,
): List<ReviewFavorite> = favorites.filterNot { it.key == key }
