package io.legado.app.ui.book.cache

import android.app.Application
import androidx.lifecycle.MutableLiveData
import io.legado.app.base.BaseViewModel
import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.data.repository.BookRepository
import io.legado.app.help.book.BookHelp
import io.legado.app.help.book.CacheManifestHelper
import io.legado.app.help.book.isLocal
import io.legado.app.help.book.isMedia
import io.legado.app.help.coroutine.Coroutine
import io.legado.app.utils.mapParallel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.asFlow
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.collections.set


internal fun <T, R> scanCaches(items: List<T>, scan: suspend (T) -> R) =
    items.asFlow().mapParallel(4) { scan(it) }

internal fun needsChapters(media: Boolean, names: Set<String>) = media || names.isNotEmpty()

class CacheViewModel(application: Application) : BaseViewModel(application) {
    val upAdapterLiveData = MutableLiveData<String>()

    private var loadChapterCoroutine: Coroutine<Unit>? = null
    // 缓存每本书已缓存的章节URL集合（只在 Main 线程写入，界面在 Main 线程读）
    val cacheChapters = hashMapOf<String, HashSet<String>>()
    // 缓存每本书的缓存文件大小
    val cacheSizes = hashMapOf<String, Long>()
    private val bookRepository = BookRepository()
    
    // 用于检测是否是相同的书籍列表，避免重复加载
    private var lastLoadedBooksKey: Set<String>? = null
    // 正在重新计算的书籍，避免下载进度事件频繁触发重复计算
    private val refreshingBooks = hashSetOf<String>()
    // 刷新期间又收到刷新请求的书籍，结束后补刷一次
    private val pendingRefreshBooks = hashSetOf<String>()
    /** 同一批只加载一次，列表变化时取消旧批次，已提交的统计继续复用。 */
    fun loadCacheFiles(books: List<Book>) {
        val key = books.mapTo(hashSetOf()) { it.bookUrl }
        if (key == lastLoadedBooksKey) return
        lastLoadedBooksKey = key
        loadChapterCoroutine?.cancel()
        val pending = books.filter { !it.isLocal && it.bookUrl !in cacheChapters }
        if (pending.isEmpty()) return
        loadChapterCoroutine = execute {
            scanCaches(pending) { book ->
                val result = try {
                    calcBookCache(book)
                } catch (e: Exception) {
                    kotlinx.coroutines.currentCoroutineContext().ensureActive()
                    hashSetOf<String>() to 0L
                }
                book.bookUrl to result
            }.collect { (url, result) ->
                withContext(Dispatchers.Main) {
                    if (lastLoadedBooksKey === key && url !in cacheChapters) {
                        cacheChapters[url] = result.first
                        cacheSizes[url] = result.second
                        upAdapterLiveData.value = url
                    }
                }
            }
        }
    }

    /**
     * 计算单本书的已缓存章节与缓存目录占用
     */
    private suspend fun calcBookCache(book: Book): Pair<HashSet<String>, Long> {
        // 扫描该书缓存文件
        val cacheNames = BookHelp.getCacheFiles(setOf(book.getFolderName()))[book.getFolderName()]
            ?: hashSetOf()
        // 媒体书还需检查媒体清单和旧版缓存，文字书空目录仍统计占用。
        val chapters = if (needsChapters(book.isMedia, cacheNames)) {
            appDb.bookChapterDao.getChapterList(book.bookUrl)
        } else emptyList()
        val chapterCaches = hashSetOf<String>()
        if (book.isMedia) {
            // 音视频章节的离线内容是媒体文件，按媒体缓存判定（地址可能变过，走可用缓存地址）
            book.totalChapterNum = chapters.size
            val manifest = CacheManifestHelper.read(book)
            chapters.forEach { chapter ->
                val cached = chapter.isVolume ||
                    CacheManifestHelper.cachedMediaUrl(book, chapter, manifest) != null
                if (cached) {
                    chapterCaches.add(chapter.url)
                }
            }
            //清单功能之前缓存的老书：地址已被新解析结果覆盖，只有一章时按缓存内容反推
            if (chapterCaches.isEmpty() && chapters.size == 1) {
                CacheManifestHelper.recoverLegacyMediaUrl(book)?.let {
                    chapterCaches.add(chapters.first().url)
                }
            }
        } else if (cacheNames.isNotEmpty()) {
            book.totalChapterNum = chapters.size
            // 标题/序号被目录刷新改过时按当前名字找不到缓存文件，清单里记着缓存当时的名字
            val manifest = CacheManifestHelper.read(book)
            chapters.forEach { chapter ->
                val cached = chapter.isVolume ||
                    CacheManifestHelper.cachedTextFileName(book, chapter, manifest, cacheNames) != null
                if (cached) {
                    chapterCaches.add(chapter.url)
                }
            }
        }
        // 计算该书缓存文件夹大小
        val cacheSize = File(BookHelp.cachePath, book.getFolderName())
            .takeIf { it.exists() }
            ?.walkTopDown()?.filter { it.isFile }?.sumOf { it.length() } ?: 0L
        return chapterCaches to cacheSize
    }

    /**
     * 重新计算单本书的已缓存章节与占用大小
     * 视频书缓存的是一章一个媒体文件，下载进度中需要按媒体缓存状态刷新
     */
    suspend fun refreshCache(book: Book) {
        synchronized(refreshingBooks) {
            if (!refreshingBooks.add(book.bookUrl)) {
                //刷新期间又来了事件，记下来补一次，避免界面停在中间值
                pendingRefreshBooks.add(book.bookUrl)
                return
            }
        }
        try {
            do {
                synchronized(pendingRefreshBooks) {
                    pendingRefreshBooks.remove(book.bookUrl)
                }
                val (chapterCaches, cacheSize) =
                    withContext(Dispatchers.IO) { calcBookCache(book) }
                //计算结果统一回到 Main 线程写入，界面同时在读这两个 Map
                withContext(Dispatchers.Main) {
                    cacheChapters[book.bookUrl] = chapterCaches
                    cacheSizes[book.bookUrl] = cacheSize
                }
            } while (synchronized(pendingRefreshBooks) {
                    pendingRefreshBooks.contains(book.bookUrl)
                })
        } finally {
            synchronized(refreshingBooks) {
                refreshingBooks.remove(book.bookUrl)
            }
        }
    }

    suspend fun getBookCover(bookName: String, bookAuthor: String): String? {
        return bookRepository.getBookCoverByNameAndAuthor(bookName, bookAuthor)
    }

    /**
     * 清理单本书的缓存状态
     * 单书清空后保留零值，避免未完成的初始统计覆盖。
     */
    fun clearCache(bookUrl: String) {
        cacheChapters[bookUrl] = hashSetOf()
        cacheSizes[bookUrl] = 0L
    }

    /**
     * 清理所有缓存状态
     * 清理后重置lastLoadedBooksKey，确保下次重新计算
     */
    fun clearAllCache() {
        loadChapterCoroutine?.cancel()
        cacheChapters.clear()
        cacheSizes.clear()
        lastLoadedBooksKey = null
    }

}