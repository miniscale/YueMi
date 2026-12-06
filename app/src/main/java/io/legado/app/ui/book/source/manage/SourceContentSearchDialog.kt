package io.legado.app.ui.book.source.manage

import androidx.fragment.app.viewModels
import com.google.gson.JsonObject
import io.legado.app.ui.book.source.edit.BookSourceEditActivity
import io.legado.app.ui.book.source.edit.BookSourceEditLauncher
import io.legado.app.ui.source.BaseContentSearchDialog
import io.legado.app.ui.source.BookSourceRuleSearchContract
import io.legado.app.ui.source.ContentSearchEngine
import io.legado.app.ui.source.ContentSearchType
import io.legado.app.ui.source.JsonSearchItem
import io.legado.app.ui.source.SourceFieldItem
import io.legado.app.utils.share
import io.legado.app.utils.startActivity

/**
 * 书源内容查询界面，用于按规则字段或完整 JSON 搜索书源配置。
 */
class SourceContentSearchDialog : BaseContentSearchDialog() {

    private val viewModel by viewModels<SourceContentSearchViewModel>()

    // 缓存的原始源数据
    private var allSources: List<Triple<String, String, JsonObject>> = emptyList()

    companion object {
        private val TAB_NAMES = BookSourceRuleSearchContract.tabNames
        private val TAB_FIELDS = BookSourceRuleSearchContract.tabFields
    }

    override fun getDialogTitle() = "书源内容查询"

    override fun getSearchHint() = "输入关键词搜索选择的书源"

    override fun getContentSearchType() = ContentSearchType.BOOK_SOURCE

    override fun loadSourceItems(allSources: Boolean, callback: (List<SourceFieldItem>) -> Unit) {
        viewModel.loadSources(!allSources) { sourceList ->
            this.allSources = sourceList
            val items = mutableListOf<SourceFieldItem>()
            for ((sourceName, sourceUrl, jsonObj) in this.allSources) {
                val sourceGroup = BookSourceRuleSearchContract.getFieldValue(jsonObj, "base", "bookSourceGroup")
                for ((tabKey, fields) in TAB_FIELDS) {
                    for ((fieldKey, fieldName) in fields) {
                        val value = BookSourceRuleSearchContract.getFieldValue(jsonObj, tabKey, fieldKey) ?: continue
                        items.add(SourceFieldItem(
                            sourceName = sourceName,
                            sourceUrl = sourceUrl,
                            tabKey = tabKey,
                            tabName = TAB_NAMES[tabKey] ?: tabKey,
                            fieldKey = fieldKey,
                            fieldName = fieldName,
                            value = value,
                            sourceGroup = sourceGroup
                        ))
                    }
                }
            }
            callback(items)
        }
    }

    override suspend fun performSearch(query: String, allItems: List<SourceFieldItem>): List<SourceFieldItem> {
        return if (searchByRuleField) {
            ContentSearchEngine.searchFields(query, allItems)
        } else {
            ContentSearchEngine.searchJson(
                query = query,
                sourceItems = allItems,
                jsonItems = allSources.map { (sourceName, sourceUrl, jsonObj) ->
                    JsonSearchItem(sourceName, sourceUrl, jsonObj.toString())
                }
            )
        }
    }

    override fun navigateToEdit(sourceUrl: String, tabKey: String?, fieldKey: String?) {
        if (BookSourceEditLauncher.isJsSource(sourceUrl)) {
            // JS 源没有规则字段，tab/字段定位无意义，直接进代码编辑页
            startActivity(BookSourceEditLauncher.jsEditIntent(requireContext(), sourceUrl))
            return
        }
        startActivity<BookSourceEditActivity> {
            putExtra("sourceUrl", sourceUrl)
            if (!tabKey.isNullOrBlank()) {
                putExtra("tabKey", tabKey)
            }
            if (!fieldKey.isNullOrBlank()) {
                putExtra("fieldKey", fieldKey)
            }
        }
    }

    override fun getTabNames(): Map<String, String> = TAB_NAMES

    override fun exportSources(sourceUrls: List<String>) {
        viewModel.exportSources(sourceUrls) { file ->
            activity?.share(file)
        }
    }
}
