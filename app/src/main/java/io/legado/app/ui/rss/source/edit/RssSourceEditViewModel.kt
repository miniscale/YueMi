package io.legado.app.ui.rss.source.edit

import android.app.Application
import android.content.Intent
import io.legado.app.R
import io.legado.app.base.BaseViewModel
import io.legado.app.data.appDb
import io.legado.app.data.entities.RssSource
import io.legado.app.exception.NoStackTraceException
import io.legado.app.help.RuleComplete
import io.legado.app.help.http.CookieStore
import io.legado.app.help.source.SourceHelp
import io.legado.app.utils.GSON
import io.legado.app.utils.fromJsonArrayOrObject
import io.legado.app.utils.getClipText
import io.legado.app.utils.printOnDebug
import io.legado.app.utils.toastOnUi
import kotlinx.coroutines.Dispatchers


class RssSourceEditViewModel(application: Application) : BaseViewModel(application) {
    var autoComplete = false
    var rssSource: RssSource? = null

    /** 本次编辑对象的原始地址，initData 同步取自 intent，用于判定"是否原地更新"，不依赖异步加载字段 */
    private var originalUrl: String? = null

    /**
     * 加载待编辑的订阅源并回调界面。
     *
     * 用 executeLazy + start 保证回调先挂后跑：onFinally 一旦漏执行，界面不会绑定数据（空白页），
     * 退出时还会误判为"已保存过"而误报 RESULT_OK。
     */
    fun initData(intent: Intent, onFinally: () -> Unit) {
        originalUrl = intent.getStringExtra("sourceUrl")
        executeLazy {
            val key = intent.getStringExtra("sourceUrl")
            if (key != null) {
                appDb.rssSourceDao.getByKey(key)?.let {
                    rssSource = it
                }
            }
        }.onFinally {
            onFinally()
        }.start()
    }

    /**
     * 保存订阅源。
     *
     * 用 executeLazy（LAZY 启动）挂完回调再 start：链式协程的回调依赖"任务还没完成时已挂上回调"
     * 这一时序，回调一旦漏掉，调用方（订阅源列表/阅读页/排序页）就拿不到保存结果，
     * 表现为"保存了但没生效、要再保存一次"。
     */
    fun save(
        source: RssSource,
        finally: (() -> Unit)? = null,
        success: ((RssSource) -> Unit)? = null
    ) {
        executeLazy {
            if (source.sourceUrl.isBlank() || source.sourceName.isBlank()) {
                throw NoStackTraceException(context.getString(R.string.non_null_name_url))
            }
            val previous = rssSource
            if (previous == null || !source.equal(previous)) {
                source.lastUpdateTime = System.currentTimeMillis()
            }
            SourceHelp.saveEditedRssSource(previous?.sourceUrl ?: originalUrl, source)
            rssSource = source
            SourceHelp.afterRssSourceSaved(previous, source)
            source
        }.onSuccess {
            success?.invoke(it)
        }.onError {
            context.toastOnUi(it.localizedMessage)
            it.printOnDebug()
        }.onFinally {
            finally?.invoke()
        }.start()
    }

    /** 按地址查已存在的订阅源，供保存前的重复覆盖检测使用（DB 访问收在 ViewModel，UI 不直连 DAO） */
    suspend fun findByUrl(url: String): RssSource? = appDb.rssSourceDao.getByKey(url)

    fun pasteSource(onSuccess: (source: RssSource) -> Unit) {
        execute(context = Dispatchers.Main) {
            var source: RssSource? = null
            context.getClipText()?.let { json ->
                source = GSON.fromJsonArrayOrObject<RssSource>(json).getOrThrow().firstOrNull()
            }
            source
        }.onError {
            context.toastOnUi(it.localizedMessage)
        }.onSuccess {
            if (it != null) {
                onSuccess(it)
            } else {
                context.toastOnUi("格式不对")
            }
        }
    }

    fun importSource(text: String, finally: (source: RssSource) -> Unit) {
        execute {
            val text1 = text.trim()
            GSON.fromJsonArrayOrObject<RssSource>(text1).getOrThrow().let {
                finally.invoke(it.firstOrNull() ?: throw NoStackTraceException("格式不对"))
            }
        }.onError {
            context.toastOnUi(it.localizedMessage)
        }
    }

    fun clearCookie(url: String) {
        execute {
            CookieStore.removeCookie(url)
        }
    }

    fun ruleComplete(rule: String?, preRule: String? = null, type: Int = 1): String? {
        if (autoComplete) {
            return RuleComplete.autoComplete(rule, preRule, type)
        }
        return rule
    }

}
