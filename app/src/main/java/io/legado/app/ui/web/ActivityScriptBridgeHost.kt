package io.legado.app.ui.web

import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.script.rhino.runScriptWithContext
import io.legado.app.data.appDb
import io.legado.app.data.entities.BaseSource
import io.legado.app.data.entities.BookSource
import io.legado.app.data.entities.RssReadRecord
import io.legado.app.data.entities.RssSource
import io.legado.app.ui.association.AddToBookshelfDialog
import io.legado.app.ui.book.explore.ExploreShowActivity
import io.legado.app.ui.book.search.SearchActivity
import io.legado.app.ui.login.SourceLoginActivity
import io.legado.app.ui.rss.article.RssSortActivity
import io.legado.app.ui.rss.read.ReadRssActivity
import io.legado.app.ui.widget.dialog.PhotoDialog
import io.legado.app.utils.isJsonObject
import io.legado.app.utils.openUrl
import io.legado.app.utils.showDialogFragment
import io.legado.app.utils.startActivity
import io.legado.app.utils.toastOnUi
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.Dispatchers.Main
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.lang.ref.WeakReference
import io.legado.app.help.webView.ScriptBridgeHost
import io.legado.app.ui.widget.dialog.BottomWebViewDialog

/** 兼容现有脚本页面导航，将 UI 依赖限制在宿主适配器内。 */
class ActivityScriptBridgeHost(
    activity: AppCompatActivity?,
    source: BaseSource?,
    private val bookType: Int = 0
) : ScriptBridgeHost {
    private val activityRef = WeakReference(activity)
    private val sourceRef = WeakReference(source)
    private fun getSource() = sourceRef.get()

    // JavaBridge 与规则引擎都可能在后台线程回调；所有页面操作统一回主线程。
    private fun withActivity(block: (AppCompatActivity) -> Unit) {
        val activity = activityRef.get() ?: return
        activity.lifecycleScope.launch(Main.immediate) {
            if (activity.isFinishing || activity.isDestroyed
                || activity.supportFragmentManager.isStateSaved
            ) return@launch
            block(activity)
        }
    }

    override fun searchBook(key: String, searchScope: String?) {
        withActivity {
            SearchActivity.start(it, key, searchScope)
        }
    }

    override fun searchBook(key: String, source: BookSource) {
        withActivity {
            SearchActivity.start(it, source, key)
        }
    }

    override fun addBook(bookUrl: String) {
        withActivity { it.showDialogFragment(AddToBookshelfDialog(bookUrl)) }
    }

    override fun showPhoto(src: String) {
        withActivity { it.showDialogFragment(PhotoDialog(src, getSource()?.getKey())) }
    }


    override fun open(name: String, url: String?, title: String?, origin: String?) {
        val activity = activityRef.get() ?: return
        activity.lifecycleScope.launch(IO) {
            val source = getSource() ?: return@launch
            when (name) {
                "login" -> {
                    if (activity is SourceLoginActivity) {
                        activity.toastOnUi("已在登录界面")
                        return@launch
                    }
                    val toSource = origin?.let { o ->
                        appDb.bookSourceDao.getBookSource(o)
                    } ?: source
                    if (toSource.loginUrl.isNullOrBlank()) {
                        activity.toastOnUi("源未配置登录")
                        return@launch
                    }
                    when (toSource) {
                        is BookSource -> {
                            withContext(Main) {
                                activity.startActivity<SourceLoginActivity> {
                                    putExtra("bookType", bookType)
                                    putExtra("type", "bookSource")
                                    putExtra("key", toSource.bookSourceUrl)
                                }
                            }
                        }

                        is RssSource -> {
                            withContext(Main) {
                                activity.startActivity<SourceLoginActivity> {
                                    putExtra("type", "rssSource")
                                    putExtra("key", toSource.sourceUrl)
                                }
                            }
                        }
                    }
                }

                "sort" -> {
                    val toSource = origin?.let { o ->
                        appDb.rssSourceDao.getByKey(o)
                    } ?: (source as? RssSource) ?: return@launch
                    val sortUrl = if (url.isJsonObject()) {
                        url
                    } else {
                        title?.let {
                            JSONObject().put(title, url).toString()
                        } ?: url
                    }
                    val sourceUrl = toSource.sourceUrl
                    withContext(Main) { RssSortActivity.start(activity, sortUrl, sourceUrl) }
                }

                "rss" -> {
                    val toSource = origin?.let { o ->
                        appDb.rssSourceDao.getByKey(o)
                    } ?: (source as? RssSource) ?: return@launch
                    val title = title ?: toSource.sourceName
                    val sourceUrl = toSource.sourceUrl
                    val singleTop = sourceUrl == source.getKey()
                    if (url.isNullOrBlank()) {
                        if (toSource.singleUrl) {
                            if (sourceUrl.startsWith("http", true)) {
                                withContext(Main) {
                                    ReadRssActivity.start(activity, singleTop, sourceUrl, title)
                                }
                            } else {
                                withContext(Main) { activity.openUrl(sourceUrl) }
                            }
                            return@launch
                        }
                        val startHtml = toSource.startHtml?.let {
                            when {
                                it.startsWith("@js:") -> runScriptWithContext {
                                    toSource.evalJS(it.substring(4)).toString()
                                }

                                it.startsWith("<js>") -> runScriptWithContext {
                                    toSource.evalJS(it.substring(4, it.lastIndexOf("<"))).toString()
                                }

                                else -> it
                            }
                        }
                        if (startHtml.isNullOrBlank()) {
                            withContext(Main) { RssSortActivity.start(activity, null, sourceUrl) }
                        } else {
                            withContext(Main) {
                                ReadRssActivity.start(
                                    activity, singleTop, sourceUrl, title, startHtml = startHtml
                                )
                            }
                        }
                        return@launch
                    }
                    val rss =appDb.rssStarDao.get(sourceUrl, url)?.toRecord() ?: appDb.rssArticleDao.getByLink(sourceUrl, url)?.toRecord()
                    val rssReadRecord = rss ?: RssReadRecord(
                        record = url,
                        title = title,
                        origin = sourceUrl,
                        readTime = System.currentTimeMillis()
                    )
                    appDb.rssReadRecordDao.insertRecord(rssReadRecord) //留下历史记录
                    withContext(Main) {
                        ReadRssActivity.start(
                            activity,
                            singleTop,
                            sourceUrl,
                            title,
                            url
                        )
                    }
                }

                "search" -> {
                    title?.let {
                        origin?.let { o  ->
                            appDb.bookSourceDao.getBookSource(o)?.let { s ->
                                searchBook(it, s)
                                return@launch
                            }
                        }
                        searchBook(it, null)
                    }
                }

                "explore" -> {
                    val toSource = origin?.let { o ->
                        appDb.bookSourceDao.getBookSource(o)
                    } ?: (source as? BookSource) ?: return@launch
                    val sourceUrl = toSource.bookSourceUrl
                    withContext(Main) {
                        activity.startActivity<ExploreShowActivity> {
                            putExtra("exploreName", title)
                            putExtra("sourceUrl", sourceUrl)
                            putExtra("exploreUrl", url)
                        }
                    }
                }
            }
        }
    }

    override fun showBrowser(url: String, html: String?, preloadJs: String?, config: String?) {
        withActivity { activity ->
            val source = getSource() ?: return@withActivity
            activity.showDialogFragment(
                BottomWebViewDialog(source.getKey(), bookType, url, html, preloadJs, config)
            )
        }
    }
}
