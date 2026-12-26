package io.legado.app.service

import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.lifecycle.lifecycleScope
import com.script.ScriptException
import io.legado.app.R
import io.legado.app.base.BaseService
import io.legado.app.constant.AppConst
import io.legado.app.constant.BookSourceType
import io.legado.app.constant.EventBus
import io.legado.app.constant.IntentAction
import io.legado.app.constant.NotificationId
import io.legado.app.constant.ReadConstants
import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookSource
import io.legado.app.exception.ContentEmptyException
import io.legado.app.exception.NoStackTraceException
import io.legado.app.exception.TocEmptyException
import io.legado.app.help.IntentData
import io.legado.app.help.config.AppConfig
import io.legado.app.help.source.exploreKinds
import io.legado.app.model.CheckSource
import io.legado.app.model.CheckSourceResultEvent
import io.legado.app.model.Debug
import io.legado.app.model.webBook.WebBook
import io.legado.app.ui.book.source.manage.BookSourceActivity
import io.legado.app.utils.activityPendingIntent
import io.legado.app.utils.onEachParallel
import io.legado.app.utils.postEventOrderly
import io.legado.app.utils.servicePendingIntent
import io.legado.app.utils.toastOnUi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.htmlunit.corejs.javascript.WrappedException
import splitties.systemservices.notificationManager
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URI
import java.util.concurrent.Executors
import kotlin.math.min

/** 按需加载含 mainJs 的小批次，按原选择顺序分发，跳过已删除的书源。 */
internal fun checkSourceFlow(
    ids: List<String>,
    loadBatch: suspend (List<String>) -> List<BookSource>
) = flow {
    for (batch in ids.asSequence().chunked(32)) {
        currentCoroutineContext().ensureActive()
        val byUrl = loadBatch(batch).associateBy { it.bookSourceUrl }
        // 校验会改写分组、注释和响应时间。重复项必须在并发分发前从原始行复制。
        val seen = hashSetOf<String>()
        val ordered = batch.mapNotNull { url ->
            val source = byUrl[url] ?: return@mapNotNull null
            if (seen.add(url)) source else source.copy(
                ruleExplore = source.ruleExplore?.copy(),
                ruleSearch = source.ruleSearch?.copy(),
                ruleBookInfo = source.ruleBookInfo?.copy(),
                ruleToc = source.ruleToc?.copy(),
                ruleContent = source.ruleContent?.copy(),
                ruleReview = source.ruleReview?.copy()
            )
        }
        for (source in ordered) emit(source)
    }
}

/** 由服务主线程切换暂停门，通知和确认事件共用同一次状态变化。 */
internal class CheckSourceControl {
    private val gate = CheckSourcePauseGate()
    var nextAction: String = IntentAction.pause
        private set

    /** 过期或重复的命令不改变任务，也不重复发送确认。 */
    fun applyAction(action: String): String? {
        if (action != nextAction) return null
        return if (action == IntentAction.pause) {
            gate.pause()
            nextAction = IntentAction.resume
            EventBus.CHECK_SOURCE_PAUSED
        } else {
            gate.resume()
            nextAction = IntentAction.pause
            EventBus.CHECK_SOURCE_RESUMED
        }
    }

    suspend fun awaitIfPaused() = gate.awaitIfPaused()
}

/** 并发校验书源，进度和控制指令在主线程串行更新。 */
class CheckSourceService : BaseService() {
    private var threadCount = AppConfig.threadCount
    private var searchCoroutine =
        Executors.newFixedThreadPool(min(threadCount, AppConst.MAX_THREAD)).asCoroutineDispatcher()
    private var checkJob: Job? = null
    private var originSize = 0
    private var finishCount = 0
    private var lastSourceName = ""
    private var pendingNotification: Job? = null
    private var control = CheckSourceControl()
    private val runningNotification by lazy { createNotificationBuilder(IntentAction.pause) }
    private val pausedNotification by lazy { createNotificationBuilder(IntentAction.resume) }

    private fun createNotificationBuilder(action: String): NotificationCompat.Builder {
        val resume = action == IntentAction.resume
        return NotificationCompat.Builder(this, AppConst.channelIdReadAloud)
            .setSmallIcon(R.drawable.ic_network_check)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentTitle(getString(R.string.check_book_source))
            .setContentIntent(
                activityPendingIntent<BookSourceActivity>("activity")
            )
            .addAction(
                if (resume) R.drawable.ic_play_24dp else R.drawable.ic_pause_24dp,
                getString(if (resume) R.string.resume else R.string.pause),
                servicePendingIntent<CheckSourceService>(action)
            )
            .addAction(
                R.drawable.ic_stop_black_24dp,
                getString(R.string.cancel),
                servicePendingIntent<CheckSourceService>(IntentAction.stop)
            )
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (val action = intent?.action.orEmpty()) {
            IntentAction.start -> IntentData.get<List<String>>("checkSourceSelectedIds")?.let {
                check(it)
            }

            IntentAction.pause, IntentAction.resume -> {
                if (checkJob?.isActive != true) {
                    // 任务结束后才送达的通知操作不能留下空的前台服务。
                    stopSelf(startId)
                } else {
                    control.applyAction(action)?.let { event ->
                        postEventOrderly(event, 0)
                        upNotification()
                    }
                }
            }

            IntentAction.stop -> {
                pendingNotification?.cancel()
                checkJob?.cancel()
                stopSelf()
            }
        }
        return super.onStartCommand(intent, flags, startId)
    }

    override fun onDestroy() {
        super.onDestroy()
        if (checkJob != null) {
            Debug.finishChecking()
            postEventOrderly(EventBus.CHECK_SOURCE_DONE, 0)
        }
        searchCoroutine.close()
        notificationManager.cancel(NotificationId.CheckSourceService)
    }

    private fun check(ids: List<String>) {
        if (checkJob?.isActive == true) {
            toastOnUi("已有书源在校验,等完成后再试")
            return
        }
        // 与暂停命令同在服务主线程重置，避免后台启动较晚时覆盖已确认的暂停。
        val session = CheckSourceControl()
        control = session
        originSize = ids.size
        finishCount = 0
        lastSourceName = ""
        upNotification()
        checkJob = lifecycleScope.launch(searchCoroutine) {
            checkSourceFlow(ids) { batch ->
                session.awaitIfPaused()
                appDb.bookSourceDao.getBookSourcesForCheck(batch)
            }.map { source ->
                source to source.copy()
            }.onEachParallel(threadCount) { (source, beforeCheck) ->
                // 暂停只卡住尚未开始的书源，当前已进入 checkSource 的任务继续完成。
                session.awaitIfPaused()
                val result = checkSource(source)
                postEventOrderly(EventBus.CHECK_SOURCE_RESULT, result)
            }.onEach {
                val (source, beforeCheck) = it
                withContext(Dispatchers.Main.immediate) {
                    finishCount++
                    lastSourceName = source.bookSourceName
                    if (finishCount == originSize) {
                        upNotification()
                    } else if (pendingNotification == null) {
                        // 合并短时间内的进度更新，暂停后的最后一批在途结果也必须刷新。
                        pendingNotification = lifecycleScope.launch {
                            delay(300)
                            pendingNotification = null
                            if (checkJob?.isActive == true) upNotification()
                        }
                    }
                }
                appDb.bookSourceDao.updateCheckSourceResult(beforeCheck, source)
            }.onCompletion {
                // 显式停止已由命令处理，取消的旧任务不能再次停止新任务。
                withContext(Dispatchers.Main.immediate) {
                    if (session === control) stopSelf()
                }
            }.collect()
        }
    }

    private suspend fun checkSource(source: BookSource): CheckSourceResultEvent {
        var isSuccess = false
        var errorMessage: String? = null
        var errorType = "NONE"

        kotlin.runCatching {
            withTimeout(CheckSource.timeout) {
                doCheckSource(source)
            }
        }.onSuccess {
            isSuccess = true
            Debug.updateFinalMessage(source.bookSourceUrl, "校验成功")
        }.onFailure {
            currentCoroutineContext().ensureActive()
            when (it) {
                is TimeoutCancellationException -> {
                    source.addGroup("校验超时")
                    errorType = "TIMEOUT"
                }
                is ScriptException, is WrappedException -> {
                    source.addGroup("js失效")
                    errorType = "SCRIPT_ERROR"
                }
                is NoStackTraceException -> {
                    errorType = parseCheckErrorType(it.localizedMessage)
                }
                else -> {
                    source.addGroup("网站失效")
                    errorType = "NETWORK_ERROR"
                }
            }
            errorMessage = it.localizedMessage ?: it.javaClass.simpleName
            if (CheckSource.wSourceComment) {
                source.addErrorComment(it)
            }
            Debug.updateFinalMessage(source.bookSourceUrl, "校验失败:${errorMessage}")
        }
        source.respondTime = Debug.getRespondTime(source.bookSourceUrl)

        val finalMessage = Debug.debugMessageMap[source.bookSourceUrl]
            ?: errorMessage
            ?: if (isSuccess) "校验成功" else "校验失败"

        return CheckSourceResultEvent(
            sourceUrl = source.bookSourceUrl,
            sourceName = source.bookSourceName,
            isSuccess = isSuccess,
            respondTime = source.respondTime,
            message = if (isSuccess) null else finalMessage,
            errorType = errorType
        )
    }

    private fun parseCheckErrorType(message: String?): String {
        if (message.isNullOrBlank()) return "NONE"
        return when {
            message.contains("超时") -> "TIMEOUT"
            message.contains("js", ignoreCase = true) || message.contains("脚本") -> "SCRIPT_ERROR"
            message.contains("域名") || message.contains("地址") -> "DOMAIN_ERROR"
            message.contains("搜索") -> "SEARCH_ERROR"
            message.contains("发现") -> "DISCOVERY_ERROR"
            message.contains("详情") -> "INFO_ERROR"
            message.contains("目录") -> "TOC_ERROR"
            message.contains("正文") -> "CONTENT_ERROR"
            message.contains("解析") -> "PARSE_ERROR"
            else -> "NETWORK_ERROR"
        }
    }

    private suspend fun isDomainReachable(domain: String): Boolean {
        return kotlin.runCatching {
            withTimeout(ReadConstants.DOMAIN_CHECK_TIMEOUT_MS) {
                val url = URI(domain.substringBefore("#"))
                val port = resolveCheckSourcePort(url)
                Socket().use { socket ->
                    socket.connect(InetSocketAddress(url.host, port), ReadConstants.SOCKET_CONNECT_TIMEOUT_MS)
                    true
                }
            }
        }.getOrDefault(false)
    }

    private suspend fun doCheckSource(source: BookSource) {
        Debug.startChecking(source)
        source.removeInvalidGroups()
        if (CheckSource.wSourceComment) {
            source.removeErrorComment()
        }
        //检测源地址可访问性
        if (CheckSource.checkDomain) {
            val domain = source.bookSourceUrl
            val uri = URI(domain.substringBefore("#"))
            try {
                resolveCheckSourcePort(uri)
            } catch (e: IllegalArgumentException) {
                throw NoStackTraceException(e.message ?: "书源地址协议无效")
            }
            if (isDomainReachable(domain)) {
                source.removeGroup("域名失效")
            } else {
                source.addGroup("域名失效")
                throw NoStackTraceException("源地址不可访问")
            }
        }
        //校验搜索书籍
        if (CheckSource.checkSearch) {
            val searchWord = source.getCheckKeyword(CheckSource.keyword)
            if (!source.searchUrl.isNullOrBlank()) {
                source.removeGroup("搜索链接规则为空")
                val searchBooks = WebBook.searchBookAwait(source, searchWord)
                if (searchBooks.isEmpty()) {
                    source.addGroup("搜索失效")
                } else {
                    source.removeGroup("搜索失效")
                    checkBook(searchBooks.first().toBook(), source)
                }
            } else {
                source.addGroup("搜索链接规则为空")
            }
        }
        //校验发现书籍
        if (CheckSource.checkDiscovery && !source.exploreUrl.isNullOrBlank()) {
            val url = source.exploreKinds().firstOrNull {
                !it.url.isNullOrBlank()
            }?.url
            if (url.isNullOrBlank()) {
                source.addGroup("发现规则为空")
            } else {
                source.removeGroup("发现规则为空")
                val exploreBooks = WebBook.exploreBookAwait(source, url)
                if (exploreBooks.isEmpty()) {
                    source.addGroup("发现失效")
                } else {
                    source.removeGroup("发现失效")
                    checkBook(exploreBooks.first().toBook(), source, false)
                }
            }
        }
        val finalCheckMessage = source.getInvalidGroupNames()
        if (finalCheckMessage.isNotBlank()) {
            throw NoStackTraceException(finalCheckMessage)
        }
    }

    /**
     *校验书源的详情目录正文
     */
    private suspend fun checkBook(book: Book, source: BookSource, isSearchBook: Boolean = true) {
        kotlin.runCatching {
            if (!CheckSource.checkInfo) {
                return
            }
            //校验详情
            if (book.tocUrl.isBlank()) {
                WebBook.getBookInfoAwait(source, book)
            }
            if (!CheckSource.checkCategory || source.bookSourceType == BookSourceType.file) {
                return
            }
            //校验目录
            val toc = WebBook.getChapterListAwait(source, book).getOrThrow().asSequence()
                .filter { !(it.isVolume && it.url.startsWith(it.title)) }
                .take(ReadConstants.TOC_CHECK_CHAPTER_COUNT)
                .toList()
            val nextChapterUrl = toc.getOrNull(1)?.url ?: toc.first().url
            if (!CheckSource.checkContent) {
                return
            }
            //校验正文
            WebBook.getContentAwait(
                bookSource = source,
                book = book,
                bookChapter = toc.first(),
                nextChapterUrl = nextChapterUrl,
                needSave = false
            )
        }.onFailure {
            val bookType = if (isSearchBook) "搜索" else "发现"
            when (it) {
                is ContentEmptyException -> source.addGroup("${bookType}正文失效")
                is TocEmptyException -> source.addGroup("${bookType}目录失效")
                else -> throw it
            }
        }.onSuccess {
            val bookType = if (isSearchBook) "搜索" else "发现"
            source.removeGroup("${bookType}目录失效")
            source.removeGroup("${bookType}正文失效")
        }
    }

    private fun progressMessage(): String {
        val label = if (control.nextAction == IntentAction.resume) {
            getString(R.string.source_check_paused)
        } else {
            lastSourceName
        }
        return getString(R.string.progress_show, label, finishCount, originSize)
    }

    private fun buildNotification(message: String) =
        (if (control.nextAction == IntentAction.resume) pausedNotification else runningNotification)
            .setContentText(message)
            .setProgress(originSize, finishCount, false)
            .build()

    private fun upNotification() {
        pendingNotification?.cancel()
        pendingNotification = null
        val message = progressMessage()
        postEventOrderly(EventBus.CHECK_SOURCE, message)
        notificationManager.notify(NotificationId.CheckSourceService, buildNotification(message))
    }

    /** 通知权限稍后授予时也使用当前进度和操作。 */
    override fun startForegroundNotification() {
        val message = if (checkJob == null) getString(R.string.service_starting) else progressMessage()
        startForeground(NotificationId.CheckSourceService, buildNotification(message))
    }

}
