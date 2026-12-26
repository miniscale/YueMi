package io.legado.app.ui.book.source.manage

import android.app.Application
import android.text.TextUtils
import androidx.annotation.MainThread
import io.legado.app.R
import io.legado.app.base.BaseViewModel
import io.legado.app.data.appDb
import io.legado.app.data.entities.BookSource
import io.legado.app.data.entities.BookSourcePart
import io.legado.app.help.config.SourceConfig
import io.legado.app.help.source.SourceHelp
import io.legado.app.utils.FileUtils
import io.legado.app.utils.GSON
import io.legado.app.utils.cnCompare
import io.legado.app.utils.normalizeFileName
import io.legado.app.utils.outputStream
import io.legado.app.utils.splitNotBlank
import io.legado.app.utils.stackTraceStr
import io.legado.app.utils.toastOnUi
import io.legado.app.utils.writeToOutputStream
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import splitties.init.appCtx
import java.io.File
import java.util.Date
import java.util.Locale

/**
 * [sources] 已按屏幕顺序排列。逆序时屏幕顶部对应最大编号，组内也要按降序编号。
 * 两个边界按需读取，避免每次移动都查询两端。
 */
internal fun sourceEdgeOrders(
    sources: List<BookSourcePart>,
    toTop: Boolean,
    ascending: Boolean,
    minOrder: () -> Int,
    maxOrder: () -> Int,
): List<BookSourcePart> {
    val lowest = if (toTop == ascending) minOrder() - sources.size else maxOrder() + 1
    return sources.mapIndexed { index, source ->
        val offset = if (ascending) index else sources.lastIndex - index
        source.copy(customOrder = lowest + offset)
    }
}

/**
 * 书源管理数据修改
 * 修改数据要copy,直接修改会导致界面不刷新
 */
class BookSourceViewModel(application: Application) : BaseViewModel(application) {

    /** 将按屏幕顺序传入的书源整体置顶或置底，不修改列表中的原对象。 */
    fun moveSources(sources: List<BookSourcePart>, toTop: Boolean, ascending: Boolean) {
        if (sources.isEmpty()) return
        execute {
            val dao = appDb.bookSourceDao
            val ordered = sourceEdgeOrders(sources, toTop, ascending, { dao.minOrder }, { dao.maxOrder })
            dao.upOrder(ordered)
        }
    }

    fun del(sources: List<BookSourcePart>) {
        execute {
            SourceHelp.deleteBookSourceParts(sources)
        }
    }

    fun update(vararg bookSource: BookSource) {
        execute { appDb.bookSourceDao.update(*bookSource) }
    }

    fun upOrder(items: List<BookSourcePart>) {
        if (items.isEmpty()) return
        execute {
            appDb.bookSourceDao.upOrder(items)
        }
    }

    fun enable(enable: Boolean, items: List<BookSourcePart>) {
        execute {
            appDb.bookSourceDao.enable(enable, items)
        }
    }

    fun enableSelection(sources: List<BookSourcePart>) {
        execute {
            appDb.bookSourceDao.enable(true, sources)
        }
    }

    fun disableSelection(sources: List<BookSourcePart>) {
        execute {
            appDb.bookSourceDao.enable(false, sources)
        }
    }

    fun enableExplore(enable: Boolean, items: List<BookSourcePart>) {
        execute {
            appDb.bookSourceDao.enableExplore(enable, items)
        }
    }

    fun enableSelectExplore(sources: List<BookSourcePart>) {
        execute {
            appDb.bookSourceDao.enableExplore(true, sources)
        }
    }

    fun disableSelectExplore(sources: List<BookSourcePart>) {
        execute {
            appDb.bookSourceDao.enableExplore(false, sources)
        }
    }

    fun selectionAddToGroups(sources: List<BookSourcePart>, groups: String) {
        execute {
            val array = sources.map {
                it.copy().apply {
                    addGroup(groups)
                }
            }
            appDb.bookSourceDao.upGroup(array)
        }
    }

    fun selectionRemoveFromGroups(sources: List<BookSourcePart>, groups: String) {
        execute {
            val array = sources.map {
                it.copy().apply {
                    removeGroup(groups)
                }
            }
            appDb.bookSourceDao.upGroup(array)
        }
    }

    private fun saveToFile(sources: List<BookSource>, name: String, success: (file: File, name: String) -> Unit) {
        execute {
            val path = "${context.filesDir}/shareBookSource.json"
            FileUtils.delete(path)
            val file = FileUtils.createFileWithReplace(path)
            file.outputStream().buffered().use {
                GSON.writeToOutputStream(it, sources)
            }
            file
        }.onSuccess {
            success.invoke(it, name)
        }.onError {
            context.toastOnUi(it.stackTraceStr)
        }
    }

    /** 在菜单点击时按屏幕顺序快照选中地址和单源名称，后台不再访问适配器。 */
    @MainThread
    fun saveToFile(
        adapter: BookSourceAdapter,
        searchKey: String?,
        isSortAscending: Boolean,
        sort: BookSourceSort,
        success: (file: File, name: String) -> Unit
    ) {
        val selection = adapter.selection
        val itemCount = adapter.itemCount
        val selectedUrls = selection.map { it.bookSourceUrl }
        val singleName = selection.singleOrNull()?.bookSourceName
        execute {
            val sources = loadBookSourcesForExport(
                selectedUrls, itemCount,
                loadAll = { getBookSources(searchKey, isSortAscending, sort) },
                loadBatch = { appDb.bookSourceDao.getBookSourcesForCheck(it) },
            )
            val name = if (singleName != null) {
                "bookSource_${singleName.normalizeFileName()}.json"
            } else {
                val timestamp = java.text.SimpleDateFormat("yyyyMMddHHmm", Locale.getDefault()).format(Date())
                "bookSource_$timestamp.json"
            }
            saveToFile(sources, name, success)
        }
    }

    private fun getBookSources(
        searchKey: String?,
        isSortAscending: Boolean,
        sort: BookSourceSort
    ): List<BookSource> {
        return when {
            searchKey.isNullOrEmpty() -> {
                appDb.bookSourceDao.all
            }

            searchKey == appCtx.getString(R.string.enabled) -> {
                appDb.bookSourceDao.allEnabled
            }

            searchKey == appCtx.getString(R.string.disabled) -> {
                appDb.bookSourceDao.allDisabled
            }

            searchKey == appCtx.getString(R.string.need_login) -> {
                appDb.bookSourceDao.allLogin
            }

            searchKey == appCtx.getString(R.string.no_group) -> {
                appDb.bookSourceDao.allNoGroup
            }

            searchKey == appCtx.getString(R.string.enabled_explore) -> {
                appDb.bookSourceDao.allEnabledExplore
            }

            searchKey == appCtx.getString(R.string.disabled_explore) -> {
                appDb.bookSourceDao.allDisabledExplore
            }

            searchKey == appCtx.getString(R.string.not_in_bookshelf) -> {
                appDb.bookSourceDao.allNotInBookshelf
            }

            searchKey.startsWith("group:") -> {
                val key = searchKey.substringAfter("group:")
                appDb.bookSourceDao.groupSearch(key)
            }

            else -> {
                appDb.bookSourceDao.search(searchKey)
            }
        }.let { data ->
            if (isSortAscending) when (sort) {
                BookSourceSort.Weight -> data.sortedBy { it.weight }
                BookSourceSort.Name -> data.sortedWith { o1, o2 ->
                    o1.bookSourceName.cnCompare(o2.bookSourceName)
                }

                BookSourceSort.Url -> data.sortedBy { it.bookSourceUrl }
                BookSourceSort.Update -> data.sortedByDescending { it.lastUpdateTime }
                BookSourceSort.Respond -> data.sortedBy { it.respondTime }
                BookSourceSort.Enable -> data.sortedWith { o1, o2 ->
                    var sortNum = -o1.enabled.compareTo(o2.enabled)
                    if (sortNum == 0) {
                        sortNum = o1.bookSourceName.cnCompare(o2.bookSourceName)
                    }
                    sortNum
                }

                else -> data
            }
            else when (sort) {
                BookSourceSort.Weight -> data.sortedByDescending { it.weight }
                BookSourceSort.Name -> data.sortedWith { o1, o2 ->
                    o2.bookSourceName.cnCompare(o1.bookSourceName)
                }

                BookSourceSort.Url -> data.sortedByDescending { it.bookSourceUrl }
                BookSourceSort.Update -> data.sortedBy { it.lastUpdateTime }
                BookSourceSort.Respond -> data.sortedByDescending { it.respondTime }
                BookSourceSort.Enable -> data.sortedWith { o1, o2 ->
                    var sortNum = o1.enabled.compareTo(o2.enabled)
                    if (sortNum == 0) {
                        sortNum = o1.bookSourceName.cnCompare(o2.bookSourceName)
                    }
                    sortNum
                }

                else -> data.reversed()
            }
        }
    }

    fun addGroup(group: String) {
        execute {
            val sources = appDb.bookSourceDao.noGroup
            sources.forEach { source ->
                source.bookSourceGroup = group
            }
            appDb.bookSourceDao.update(*sources.toTypedArray())
        }
    }

    fun upGroup(oldGroup: String, newGroup: String?) {
        execute {
            val sources = appDb.bookSourceDao.getByGroup(oldGroup)
            sources.forEach { source ->
                source.bookSourceGroup?.splitNotBlank(",")?.toHashSet()?.let {
                    it.remove(oldGroup)
                    if (!newGroup.isNullOrEmpty())
                        it.add(newGroup)
                    source.bookSourceGroup = TextUtils.join(",", it)
                }
            }
            appDb.bookSourceDao.update(*sources.toTypedArray())
        }
    }

    fun delGroup(group: String) {
        execute {
            execute {
                val sources = appDb.bookSourceDao.getByGroup(group)
                sources.forEach { source ->
                    source.removeGroup(group)
                }
                appDb.bookSourceDao.update(*sources.toTypedArray())
            }
        }
    }

    fun upGroupOrder(groups: List<String>) {
        execute {
            SourceConfig.setBookSourceGroupOrder(groups)
        }
    }

}

/** 全选沿用原筛选和排序；部分选择按屏幕顺序还原无序的 IN 查询结果，跳过已删除的书源。 */
internal suspend fun loadBookSourcesForExport(
    selectedUrls: List<String>,
    itemCount: Int,
    loadAll: () -> List<BookSource>,
    loadBatch: (List<String>) -> List<BookSource>,
): List<BookSource> {
    if (selectedUrls.isEmpty()) return emptyList()
    if (selectedUrls.size == itemCount) return loadAll()
    return buildList(selectedUrls.size) {
        // 完整规则可能带有较大的主脚本，沿用校源的小批量读取策略。
        for (batch in selectedUrls.asSequence().chunked(32)) {
            currentCoroutineContext().ensureActive()
            val byUrl = loadBatch(batch).associateBy { it.bookSourceUrl }
            batch.mapNotNullTo(this) { byUrl[it] }
        }
    }
}
