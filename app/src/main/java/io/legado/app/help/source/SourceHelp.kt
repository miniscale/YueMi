package io.legado.app.help.source

import android.content.Intent
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import io.legado.app.constant.SourceType
import io.legado.app.data.AppDatabase
import io.legado.app.data.appDb
import io.legado.app.data.entities.BaseSource
import io.legado.app.data.entities.BookSource
import io.legado.app.data.entities.BookSourcePart
import io.legado.app.data.entities.RssSource
import io.legado.app.help.AppCacheManager
import io.legado.app.help.ConcurrentRateLimiter.Companion.concurrentRecordMap
import io.legado.app.help.config.SourceConfig
import io.legado.app.help.coroutine.Coroutine
import io.legado.app.model.AudioPlay
import io.legado.app.model.ReadBook
import io.legado.app.model.ReadManga
import io.legado.app.model.SharedJsScope
import io.legado.app.model.VideoPlay
import io.legado.app.service.VideoPlayService
import io.legado.app.ui.video.VideoPlayerActivity
import io.legado.app.utils.EncoderUtils
import io.legado.app.utils.NetworkUtils
import io.legado.app.utils.printOnDebug
import io.legado.app.utils.splitNotBlank
import io.legado.app.utils.startActivity
import io.legado.app.utils.toastOnUi
import splitties.init.appCtx
import io.legado.app.constant.PreferKey
import io.legado.app.utils.removePref
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

object SourceHelp {

    private val list18Plus by lazy {
        try {
            return@lazy String(appCtx.assets.open("18PlusList.txt").readBytes())
                .splitNotBlank("\n").map {
                    EncoderUtils.base64Decode(it)
                }.toHashSet()
        } catch (_: Exception) {
            return@lazy emptySet()
        }
    }

    fun getSource(key: String?): BaseSource? {
        key ?: return null
        if (ReadBook.bookSource?.bookSourceUrl == key) {
            return ReadBook.bookSource
        } else if (AudioPlay.bookSource?.bookSourceUrl == key) {
            return AudioPlay.bookSource
        } else if (ReadManga.bookSource?.bookSourceUrl == key) {
            return ReadManga.bookSource
        } else if (VideoPlay.source?.getKey() == key) {
            return VideoPlay.source
        }
        return appDb.bookSourceDao.getBookSource(key)
            ?: appDb.rssSourceDao.getByKey(key)
    }

    fun getSource(key: String?, @SourceType.Type type: Int): BaseSource? {
        key ?: return null
        return when (type) {
            SourceType.book -> appDb.bookSourceDao.getBookSource(key)
            SourceType.rss -> appDb.rssSourceDao.getByKey(key)
            else -> null
        }
    }

    fun deleteSource(key: String, @SourceType.Type type: Int) {
        when (type) {
            SourceType.book -> deleteBookSource(key)
            SourceType.rss -> deleteRssSource(key)
        }
    }

    /** 书源编辑和单文件 JS 保存共用事务；仅实际迁移书架书籍时返回 true。 */
    internal fun saveEditedBookSource(
        previousUrl: String?,
        source: BookSource,
        database: AppDatabase = appDb,
        recycle: (List<BookSource>) -> Unit = { SourceRecycleBinHelp.recycleBookSources(it) },
    ): Boolean {
        val target = source.bookSourceUrl
        val movedFrom = previousUrl?.takeIf { it.isNotBlank() && it != target }
        var migrated = false
        database.runInTransaction {
            val dao = database.bookSourceDao
            if (previousUrl != target) {
                val snapshots = listOfNotNull(movedFrom?.let(dao::getBookSource), dao.getBookSource(target))
                if (snapshots.isNotEmpty()) recycle(snapshots)
            }
            dao.replace(previousUrl, source)
            if (movedFrom != null) {
                database.cacheDao.deleteSourceVariables(movedFrom)
                migrated = database.bookDao.updateOrigin(movedFrom, target) > 0
            }
        }
        return migrated
    }

    /** 订阅改址只回收被覆盖的目标，收藏、文章及已读状态随源一起提交。 */
    internal fun saveEditedRssSource(
        previousUrl: String?,
        source: RssSource,
        database: AppDatabase = appDb,
        recycle: (RssSource) -> Unit = { SourceRecycleBinHelp.recycleRssSources(listOf(it)) },
    ) {
        val target = source.sourceUrl
        database.runInTransaction {
            val dao = database.rssSourceDao
            if (previousUrl != target) dao.getByKey(target)?.let(recycle)
            dao.replace(previousUrl, source)
            if (!previousUrl.isNullOrBlank() && previousUrl != target) {
                database.rssStarDao.deleteOriginConflicts(target, previousUrl)
                database.rssArticleDao.deleteOriginConflicts(target, previousUrl)
                database.rssStarDao.updateOrigin(target, previousUrl)
                database.rssArticleDao.updateOrigin(target, previousUrl)
                database.rssReadRecordDao.deleteOriginConflicts(target, previousUrl)
                database.rssReadRecordDao.updateOrigin(target, previousUrl)
                database.cacheDao.deleteSourceVariables(previousUrl)
            }
        }
    }

    /** 事务已提交，清理失败不能把保存误报为失败，也不应阻断其余清理。 */
    private suspend fun cleanupAfterSave(action: suspend () -> Unit) {
        withContext(NonCancellable) {
            try {
                action()
            } catch (failure: Exception) {
                failure.printOnDebug()
            }
        }
    }

    /** 评分按原有约定只清编辑前的书源，不能误清被覆盖目标的评分。 */
    internal suspend fun afterBookSourceSaved(previous: BookSource?, source: BookSource) {
        concurrentRecordMap.remove(source.bookSourceUrl)
        previous ?: return
        val key = previous.bookSourceUrl
        val moved = key != source.bookSourceUrl
        cleanupAfterSave { SourceConfig.removeSource(key) }
        if (moved) {
            concurrentRecordMap.remove(key)
            cleanupAfterSave { AppCacheManager.clearSourceVariables() }
            cleanupAfterSave { clearBookSourcePreferences(key) }
        }
        if (previous.jsLib != source.jsLib) cleanupAfterSave { SharedJsScope.remove(previous.jsLib) }
        if (moved || previous.exploreUrl != source.exploreUrl) {
            cleanupAfterSave { previous.clearExploreKindsCache() }
        }
    }

    /** 订阅改址后的运行时缓存清理。 */
    internal suspend fun afterRssSourceSaved(previous: RssSource?, source: RssSource) {
        concurrentRecordMap.remove(source.sourceUrl)
        previous ?: return
        val moved = previous.sourceUrl != source.sourceUrl
        if (moved) {
            concurrentRecordMap.remove(previous.sourceUrl)
            cleanupAfterSave { AppCacheManager.clearSourceVariables() }
        }
        if (previous.jsLib != source.jsLib) cleanupAfterSave { SharedJsScope.remove(previous.jsLib) }
        if (moved || previous.sortUrl != source.sortUrl) cleanupAfterSave { previous.removeSortCache() }
    }

    fun deleteBookSourceParts(sources: List<BookSourcePart>) {
        appDb.runInTransaction {
            val fullSources = sources.mapNotNull { appDb.bookSourceDao.getBookSource(it.bookSourceUrl) }
            SourceRecycleBinHelp.recycleBookSources(fullSources)
            sources.forEach {
                deleteBookSourceInternal(it.bookSourceUrl)
            }
        }
        AppCacheManager.clearSourceVariables()
    }

    fun deleteBookSources(sources: List<BookSource>) {
        appDb.runInTransaction {
            SourceRecycleBinHelp.recycleBookSources(sources)
            sources.forEach {
                deleteBookSourceInternal(it.bookSourceUrl)
            }
        }
        AppCacheManager.clearSourceVariables()
    }

    private fun deleteBookSourceInternal(key: String) {
        appDb.bookSourceDao.delete(key)
        appDb.cacheDao.deleteSourceVariables(key)
        SourceConfig.removeSource(key)
        clearBookSourcePreferences(key)
    }

    private fun clearBookSourcePreferences(key: String) {
        // 清理发现页布局记忆
        appCtx.removePref("${PreferKey.exploreGridMode}_${key}")
        appCtx.removePref("${PreferKey.exploreShowColumnWaterfall}_${key}")
        appCtx.removePref("${PreferKey.exploreShowColumn}_${key}")
        appCtx.removePref("${PreferKey.exploreShowCategoryTab}_${key}")
        appCtx.removePref("${PreferKey.exploreShowPreload}_${key}")
        // 清理跳转确认记忆
        OpenUrlConfirmMemory.forget(appCtx, key)
    }

    fun deleteBookSource(key: String) {
        appDb.runInTransaction {
            appDb.bookSourceDao.getBookSource(key)?.let {
                SourceRecycleBinHelp.recycleBookSources(listOf(it))
            }
            deleteBookSourceInternal(key)
        }
        AppCacheManager.clearSourceVariables()
    }

    fun deleteRssSources(sources: List<RssSource>) {
        appDb.runInTransaction {
            SourceRecycleBinHelp.recycleRssSources(sources)
            sources.forEach {
                deleteRssSourceInternal(it.sourceUrl)
            }
        }
        AppCacheManager.clearSourceVariables()
    }

    private fun deleteRssSourceInternal(key: String) {
        appDb.rssSourceDao.delete(key)
        appDb.rssArticleDao.delete(key)
        appDb.cacheDao.deleteSourceVariables(key)
        // 清理跳转确认记忆
        OpenUrlConfirmMemory.forget(appCtx, key)
    }

    fun deleteRssSource(key: String) {
        appDb.runInTransaction {
            appDb.rssSourceDao.getByKey(key)?.let {
                SourceRecycleBinHelp.recycleRssSources(listOf(it))
            }
            deleteRssSourceInternal(key)
        }
        AppCacheManager.clearSourceVariables()
    }

    fun enableSource(key: String, @SourceType.Type type: Int, enable: Boolean) {
        when (type) {
            SourceType.book -> appDb.bookSourceDao.enable(key, enable)
            SourceType.rss -> appDb.rssSourceDao.enable(key, enable)
        }
    }

    fun insertRssSource(vararg rssSources: RssSource) {
        val rssSourcesGroup = rssSources.groupBy {
            is18Plus(it.sourceUrl)
        }
        rssSourcesGroup[true]?.forEach {
            appCtx.toastOnUi("${it.sourceName}是18+网址,禁止导入.")
        }
        rssSourcesGroup[false]?.let {
            appDb.rssSourceDao.insert(*it.toTypedArray())
        }
    }

    fun insertBookSource(vararg bookSources: BookSource) {
        val bookSourcesGroup = bookSources.groupBy {
            is18Plus(it.bookSourceUrl)
        }
        bookSourcesGroup[true]?.forEach {
            appCtx.toastOnUi("${it.bookSourceName}是18+网址,禁止导入.")
        }
        bookSourcesGroup[false]?.let {
            appDb.bookSourceDao.insert(*it.toTypedArray())
        }
        Coroutine.async {
            adjustSortNumber()
        }
    }

    private fun is18Plus(url: String?): Boolean {
        if (list18Plus.isEmpty()) {
            return false
        }
        url ?: return false
        val baseUrl = NetworkUtils.getBaseUrl(url) ?: return false
        kotlin.runCatching {
            val host = baseUrl.split("//", ".").let {
                if (it.size > 2) "${it[it.lastIndex - 1]}.${it.last()}" else return false
            }
            return list18Plus.contains(host)
        }
        return false
    }

    /**
     * 调整排序序号
     */
    fun adjustSortNumber() {
        if (
            appDb.bookSourceDao.maxOrder > 99999
            || appDb.bookSourceDao.minOrder < -99999
            || appDb.bookSourceDao.hasDuplicateOrder
        ) {
            val sources = appDb.bookSourceDao.allPart
            sources.forEachIndexed { index, bookSource ->
                bookSource.customOrder = index
            }
            appDb.bookSourceDao.upOrder(sources)
        }
    }

    fun openVideoPlayer(source: BaseSource?, url: String, title: String, isFloat: Boolean) {
        if (isFloat) {
            val intent = Intent(appCtx, VideoPlayService::class.java).apply {
                putExtra("videoUrl", url)
                putExtra("videoTitle", title)
                putExtra("sourceKey", source?.getKey())
                putExtra("sourceType", source?.getSourceType())
            }
            ContextCompat.startForegroundService(appCtx, intent)
        } else {
            appCtx.startActivity<VideoPlayerActivity> {
                putExtra("videoUrl", url)
                putExtra("videoTitle", title)
                putExtra("sourceKey", source?.getKey())
                putExtra("sourceType", source?.getSourceType())
            }
        }
    }

}
