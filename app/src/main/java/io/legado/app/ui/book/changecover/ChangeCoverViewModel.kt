package io.legado.app.ui.book.changecover

import android.app.Application
import android.os.Bundle
import androidx.lifecycle.MutableLiveData
import io.legado.app.base.BaseViewModel
import io.legado.app.constant.AppConst
import io.legado.app.constant.AppLog
import io.legado.app.constant.AppPattern
import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.SearchBook
import io.legado.app.data.repository.CoverSearchRepository
import io.legado.app.domain.gateway.CoverSearchGateway
import io.legado.app.help.config.AppConfig
import io.legado.app.help.coroutine.Coroutine
import io.legado.app.model.BookCover
import io.legado.app.utils.mapParallelSafe
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.util.concurrent.Executors
import kotlin.math.min

/** 换封面搜索；每次切组、停止均使上一轮的所有异步发布失效。 */
class ChangeCoverViewModel(application: Application) : BaseViewModel(application) {
    private val gateway: CoverSearchGateway = CoverSearchRepository(appDb.bookSourceDao, appDb.searchBookDao)
    private val session = CoverSearchSession()
    private val threadCount = AppConfig.threadCount
    private var task: Coroutine<Unit>? = null
    private var publish: ((List<SearchBook>) -> Unit)? = null
    private val searchBooks = arrayListOf<SearchBook>()
    private var ruleCoverBook: SearchBook? = null
    @Volatile private var pausedAtRule = false
    val searchStateData = MutableLiveData<Int>()
    val selectedGroupData = MutableLiveData<String>()
    val groupsFlow get() = gateway.observeGroups()
    var name = ""
    var author = ""

    val dataFlow = callbackFlow {
        attach { trySend(it) }
        awaitClose { detach() }
    }.flowOn(IO)

    @Synchronized
    private fun attach(callback: (List<SearchBook>) -> Unit) {
        publish = callback
        requestSearch(initial = true)
    }

    @Synchronized
    private fun detach() {
        stopSearch()
        publish = null
        searchBooks.clear()
        ruleCoverBook = null
    }

    fun initData(arguments: Bundle?) {
        name = arguments?.getString("name").orEmpty()
        author = arguments?.getString("author").orEmpty().replace(AppPattern.authorRegex, "")
    }

    /** 切组必须重建缓存和书源快照，不能走规则命中后的继续分支。 */
    fun changeGroupSearch(group: String) = requestSearch(changeGroup = true, group = group)

    @Synchronized
    fun startOrStopSearch() {
        if (task?.isActive == true) {
            stopSearch()
        } else {
            requestSearch()
        }
    }

    @Synchronized
    private fun stopSearch() {
        session.begin()
        task?.cancel()
        task = null
        searchStateData.postValue(0)
    }

    @Synchronized
    private fun requestSearch(
        initial: Boolean = false,
        changeGroup: Boolean = false,
        group: String = AppConfig.searchGroup,
    ) {
        val identity = session.begin()
        task?.cancel()
        val resume = pausedAtRule && !changeGroup && !initial
        pausedAtRule = false
        session.commit(identity) {
            if (changeGroup) AppConfig.searchGroup = group
            searchBooks.clear()
            if (changeGroup || resume) ruleCoverBook?.let { searchBooks.add(it) }
            publishResults()
            searchStateData.postValue(1)
        }
        task = executeLazy {
            val snapshot = gateway.load(name, author, group)
            if (!session.commit(identity) {
                    AppConfig.searchGroup = snapshot.group
                    selectedGroupData.postValue(snapshot.group)
                    if (initial || changeGroup) {
                        snapshot.covers.forEach { candidate ->
                            addCover(SearchBook(
                                origin = candidate.origin, originName = candidate.originName,
                                name = name, author = author, coverUrl = candidate.coverUrl,
                                originOrder = candidate.originOrder,
                                bookUrl = candidate.bookUrl, variable = candidate.variable,
                            ))
                        }
                    }
                    publishResults()
                }) return@executeLazy
            if (initial && snapshot.covers.size > 1) return@executeLazy
            if (!changeGroup && !resume) {
                val ruleCover = try {
                    BookCover.searchCover(Book(name = name, author = author))
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    AppLog.put("封面规则搜索出错\n${e.localizedMessage}", e)
                    null
                }
                if (!ruleCover.isNullOrEmpty()) {
                    session.commit(identity) {
                        ruleCoverBook = SearchBook(
                            originName = "封面规则", name = name, author = author,
                            coverUrl = ruleCover, originOrder = -1,
                        )
                        addCover(ruleCoverBook!!)
                        pausedAtRule = true
                        publishResults()
                        searchStateData.postValue(2)
                    }
                    return@executeLazy
                }
            }
            // 每轮独占线程池和不可变书源列表，取消旧任务不会关闭新任务的线程池。
            Executors.newFixedThreadPool(min(threadCount, AppConst.MAX_THREAD))
                .asCoroutineDispatcher().use { pool ->
                    withContext(pool) {
                        flow { snapshot.sourceUrls.forEach { emit(it) } }
                            .mapParallelSafe(threadCount) { sourceUrl ->
                                withTimeout(60000L) {
                                    gateway.search(sourceUrl, name, author)?.let { candidate ->
                                        session.commit(identity) {
                                            addCover(SearchBook(
                                                origin = candidate.origin, originName = candidate.originName,
                                                name = name, author = author, coverUrl = candidate.coverUrl,
                                                originOrder = candidate.originOrder,
                                                bookUrl = candidate.bookUrl, variable = candidate.variable,
                                            ))
                                            publishResults()
                                        }
                                    }
                                }
                            }.collect()
                    }
                }
        }.onError {
            session.commit(identity) { AppLog.put("封面换源搜索出错\n${it.localizedMessage}", it) }
        }.onFinally {
            session.commit(identity) {
                if (!pausedAtRule) searchStateData.postValue(0)
            }
        }
        task?.start()
    }

    // 仅在 session 的发布锁内调用，避免列表遍历与并发结果写入交错。
    private fun addCover(book: SearchBook) {
        searchBooks.removeAll { it.bookUrl == book.bookUrl }
        searchBooks.add(book)
    }

    private fun publishResults() {
        val default = SearchBook(originName = "默认封面", name = name, author = author, coverUrl = "use_default_cover")
        publish?.invoke(listOf(default) + searchBooks.sortedBy { it.originOrder })
    }

    override fun onCleared() {
        stopSearch()
        super.onCleared()
    }
}
