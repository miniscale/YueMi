package io.legado.app.ui.rss.article

import android.app.Application
import android.os.Bundle
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.viewModelScope
import io.legado.app.base.BaseViewModel
import io.legado.app.constant.AppLog
import io.legado.app.data.appDb
import io.legado.app.data.entities.RssArticle
import io.legado.app.data.entities.RssSource
import io.legado.app.help.coroutine.Coroutine
import io.legado.app.model.rss.Rss
import io.legado.app.utils.stackTraceStr
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

class RssArticlesViewModel(application: Application) : BaseViewModel(application) {
    val loadFinallyLiveData = MutableLiveData<Boolean>()
    val loadErrorLiveData = MutableLiveData<String>()
    val pageLiveData = MutableLiveData<Int>()
    var isLoading = true
    var order = System.currentTimeMillis()
    private var nextPageUrl: String? = null
    private var initialSortUrl: String = ""
    private var articlesRequest: Coroutine<*>? = null
    @Volatile
    private var requestGeneration = 0L
    // Main 只使旧请求失效，不等待 IO；新批次写库要等旧批次退出，避免被旧响应覆盖。
    private val articleWriteMutex = Mutex()
    var sortName: String = ""
    var sortUrl: String = ""
    var searchKey: String? = null
    var page = 1

    fun init(bundle: Bundle?) {
        if (bundle != null) {
            init(
                bundle.getString("sortName") ?: "",
                bundle.getString("sortUrl") ?: "",
                bundle.getString("searchKey")
            )
        } else {
            pageLiveData.value = page
        }
    }

    /** 无 Bundle 入口（新版订阅主界面按源/分类切换时使用） */
    fun init(sortName: String, sortUrl: String, searchKey: String? = null) {
        // Fragment 重建会再次传入同一身份，此时保留当前请求与下一页。
        if (this.sortName != sortName || this.sortUrl != sortUrl || this.searchKey != searchKey) {
            invalidateRequest()
            nextPageUrl = null
            isLoading = false
        }
        this.sortName = sortName
        this.sortUrl = sortUrl
        this.initialSortUrl = sortUrl
        this.searchKey = searchKey
        pageLiveData.value = page
    }

    fun loadArticles(rssSource: RssSource, targetPage: Int = 1) {
        val requestId = invalidateRequest()
        val requestPage = targetPage.coerceAtLeast(1)
        val requestSortName = sortName
        val requestOrder = System.currentTimeMillis()
        val sourceUrl = rssSource.sourceUrl
        val hasNextPageRule = !rssSource.ruleNextPage.isNullOrEmpty()
        isLoading = true
        page = requestPage
        order = requestOrder
        nextPageUrl = null
        articlesRequest = Rss.getArticles(
            viewModelScope, requestSortName, initialSortUrl, rssSource, requestPage, searchKey
        ).onSuccess { result ->
            if (requestId != requestGeneration) return@onSuccess
            val articles = result.first
            val nextOrder = withContext(IO) {
                articleWriteMutex.withLock {
                    ensureCurrentRequest(requestId)
                    var nextOrder = requestOrder
                    articles.forEach { rssArticle ->
                        rssArticle.order = nextOrder--
                    }
                    appDb.rssArticleDao.insert(*articles.toTypedArray())
                    ensureCurrentRequest(requestId)
                    if (hasNextPageRule) {
                        appDb.rssArticleDao.clearOld(sourceUrl, requestSortName, nextOrder)
                    }
                    nextOrder
                }
            }
            if (requestId != requestGeneration) return@onSuccess
            articlesRequest = null
            nextPageUrl = result.second
            order = nextOrder
            isLoading = false
            pageLiveData.value = requestPage
            if (requestId == requestGeneration) {
                loadFinallyLiveData.value = articles.isNotEmpty() && hasNextPageRule
            }
        }.onError {
            if (requestId != requestGeneration) return@onError
            articlesRequest = null
            isLoading = false
            loadFinallyLiveData.value = false
            if (requestId == requestGeneration) {
                AppLog.put("rss获取内容失败", it)
                loadErrorLiveData.value = it.stackTraceStr
            }
        }
    }

    fun loadMore(rssSource: RssSource) {
        val pageUrl = nextPageUrl
        if (pageUrl.isNullOrEmpty()) {
            isLoading = false
            loadFinallyLiveData.value = false
            return
        }
        val requestId = invalidateRequest()
        val targetPage = page + 1
        val requestOrder = order
        isLoading = true
        articlesRequest = Rss.getArticles(
            viewModelScope, sortName, pageUrl, rssSource, targetPage, searchKey
        ).onSuccess { result ->
            if (requestId != requestGeneration) return@onSuccess
            val nextOrder = withContext(IO) {
                articleWriteMutex.withLock {
                    ensureCurrentRequest(requestId)
                    loadMoreSuccess(result.first, requestId, requestOrder)
                }
            }
            if (requestId != requestGeneration) return@onSuccess
            articlesRequest = null
            page = targetPage
            nextPageUrl = result.second
            if (nextOrder != null) order = nextOrder
            isLoading = false
            pageLiveData.value = targetPage
            if (requestId == requestGeneration && nextOrder == null) {
                loadFinallyLiveData.value = false
            }
        }.onError {
            if (requestId != requestGeneration) return@onError
            articlesRequest = null
            isLoading = false
            loadFinallyLiveData.value = false
            if (requestId == requestGeneration) {
                AppLog.put("rss获取内容失败", it)
                loadErrorLiveData.value = it.stackTraceStr
            }
        }
    }

    fun skipPage(targetPage: Int) {
        invalidateRequest()
        page = targetPage.coerceAtLeast(1)
        nextPageUrl = null
        isLoading = false
        pageLiveData.value = page
    }

    private suspend fun loadMoreSuccess(
        articles: MutableList<RssArticle>,
        requestId: Long,
        requestOrder: Long
    ): Long? {
        if (articles.isEmpty()) return null
        val firstArticle = articles.first()
        val dbFirstArticle = appDb.rssArticleDao.get(firstArticle.origin, firstArticle.link, firstArticle.sort)
        ensureCurrentRequest(requestId)
        val lastArticle = articles.last()
        val dbLastArticle = appDb.rssArticleDao.get(lastArticle.origin, lastArticle.link, firstArticle.sort)
        if (dbFirstArticle != null && dbLastArticle != null) return null
        ensureCurrentRequest(requestId)
        var nextOrder = requestOrder
        articles.forEach {
            it.order = nextOrder--
        }
        appDb.rssArticleDao.append(*articles.toTypedArray())
        return nextOrder
    }

    private fun invalidateRequest(): Long {
        requestGeneration++
        articlesRequest?.cancel()
        articlesRequest = null
        return requestGeneration
    }

    private suspend fun ensureCurrentRequest(requestId: Long) {
        currentCoroutineContext().ensureActive()
        if (requestId != requestGeneration) {
            throw CancellationException("Rss articles request replaced")
        }
    }
}
