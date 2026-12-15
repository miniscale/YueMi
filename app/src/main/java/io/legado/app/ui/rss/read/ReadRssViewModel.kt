package io.legado.app.ui.rss.read

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.util.Base64
import android.webkit.URLUtil
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.viewModelScope
import com.script.rhino.runScriptWithContext
import io.legado.app.base.BaseViewModel
import io.legado.app.constant.AppConst
import io.legado.app.constant.AppConst.imagePathKey
import io.legado.app.data.appDb
import io.legado.app.data.entities.RssArticle
import io.legado.app.data.entities.RssSource
import io.legado.app.data.entities.RssStar
import io.legado.app.exception.NoStackTraceException
import io.legado.app.help.TTS
import io.legado.app.help.http.newCallResponseBody
import io.legado.app.help.http.okHttpClient
import io.legado.app.help.webView.WebJsExtensions.Companion.JS_URL
import io.legado.app.model.analyzeRule.AnalyzeUrl
import io.legado.app.model.rss.Rss
import io.legado.app.constant.AppLog
import io.legado.app.model.debug.ToastContext
import io.legado.app.model.debug.ToastSourceType
import io.legado.app.model.debug.ToastRuleType
import io.legado.app.utils.ACache
import io.legado.app.utils.toastOnUi
import io.legado.app.utils.writeBytes
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.launch
import splitties.init.appCtx
import java.util.Date


class ReadRssViewModel(application: Application) : BaseViewModel(application) {
    var rssSource: RssSource? = null
    var rssArticle: RssArticle? = null
    var tts: TTS? = null
    val contentLiveData = MutableLiveData<String>()
    val urlLiveData = MutableLiveData<AnalyzeUrl>()
    val htmlLiveData = MutableLiveData<String>()
    var rssStar: RssStar? = null
    val upTtsMenuData = MutableLiveData<Boolean>()
    val upStarMenuData = MutableLiveData<Boolean>()
    val upTitleData = MutableLiveData<String>()
    var headerMap: Map<String, String> = emptyMap()
    var origin: String? = null
    var hasPreloadJs = false

    private val requests = RssGeneration()

    fun initData(intent: Intent, success: (() -> Unit)? = null) {
        val token = requests.begin()
        rssArticle = null
        rssStar = null
        rssSource = null
        execute {
            val key = intent.getStringExtra("origin") ?: return@execute
            val source = appDb.rssSourceDao.getByKey(key)
            val title = intent.getStringExtra("title") ?: source?.sourceName ?: key
            val headers = runScriptWithContext { source?.getHeaderMap() ?: emptyMap() }
            val link = intent.getStringExtra("link")
            val sort = intent.getStringExtra("sort")
            val star = link?.let { appDb.rssStarDao.get(key, it) }
            val startHtml = intent.getStringExtra("startHtml")
            val openUrl = intent.getStringExtra("openUrl")
            val rule = source?.ruleContent
            val article = when {
                link != null -> star?.toRssArticle()
                    ?: (if (sort == null) appDb.rssArticleDao.getByLink(key, link)
                        else appDb.rssArticleDao.get(key, link, sort))
                    ?: appDb.rssReadRecordDao.getRecord(link, key)?.toRssArticle()
                    ?: RssArticle(origin = key, title = title, sort = sort.orEmpty(), link = link)
                startHtml == null && openUrl != null && !rule.isNullOrBlank() && source?.singleUrl == false ->
                    appDb.rssArticleDao.getByLink(key, openUrl) ?: RssArticle(key, title, title, link = openUrl)
                else -> null
            }
            requests.commit(token) {
                origin = key
                rssSource = source
                hasPreloadJs = !source?.preloadJs.isNullOrBlank()
                headerMap = headers
                rssStar = star
                rssArticle = article
                upTitleData.postValue(title)
            }
            if (!requests.current(token)) return@execute
            val cached = article?.description
            when {
                link != null && !cached.isNullOrBlank() -> requests.commit(token) { contentLiveData.postValue(cached) }
                article != null && !rule.isNullOrBlank() && source != null -> loadContent(article, rule, source, token)
                link == null && startHtml != null -> loadStartHtml(startHtml, token)
                else -> loadUrl(link ?: openUrl, key, token)
            }
        }.onSuccess {
            if (requests.current(token)) success?.invoke()
        }.onFinally {
            if (requests.current(token)) upStarMenuData.postValue(true)
        }
    }

    private suspend fun loadUrl(url: String?, baseUrl: String, token: Long) {
        val analyzeUrl = AnalyzeUrl(
            mUrl = url ?: baseUrl, baseUrl = baseUrl, source = rssSource,
            coroutineContext = currentCoroutineContext(), hasLoginHeader = false
        )
        requests.commit(token) { urlLiveData.postValue(analyzeUrl) }
    }

    private fun loadContent(article: RssArticle, ruleContent: String, source: RssSource, token: Long) {
        val task = executeLazy { Rss.getContentAwait(article, ruleContent, source) }
            .onSuccess(IO) { body ->
                requests.commit(token) {
                    val result = article.copy(description = body)
                    val star = rssStar?.takeIf { it.origin == result.origin && it.link == result.link }
                    appDb.runInTransaction {
                        appDb.rssArticleDao.insert(result)
                        if (star != null) appDb.rssStarDao.insert(star.copy(description = body))
                        // 切文或刷新发生在写入期间时，文章与收藏一起回滚。
                        if (!requests.current(token)) throw kotlinx.coroutines.CancellationException()
                    }
                    if (requests.current(token)) {
                        star?.description = body
                        rssArticle = result
                        contentLiveData.postValue(body)
                    }
                }
            }.onError { error ->
                requests.commit(token) { contentLiveData.postValue("加载正文失败\n${error.stackTraceToString()}") }
            }
        requests.track(token) { task.cancel() }
        task.start()
    }

    fun refresh(finish: () -> Unit) {
        val rssSource = rssSource ?: let {
            appCtx.toastOnUi(
                "订阅源不存在",
                ToastContext(
                    activityName = "ReadRssActivity",
                    sourceType = ToastSourceType.RSS
                )
            )
            return finish.invoke()
        }
        // 启动页源（有 startHtml）没有 rssArticle，需要重新加载启动页
        val startHtml = rssSource.startHtml
        if (startHtml != null && rssArticle == null) {
            loadStartHtml(startHtml, requests.begin())
            // 不调用 finish()，让 WebView 的 onProgressChanged 来隐藏进度条
            return
        }
        val rssArticle = rssArticle ?: return finish.invoke()
        // 修复：刷新必须强制重新拉取最新内容，不能直接回显本地缓存的旧 description。
        // 收藏的条目在收藏时已缓存正文，若此处短路直接 postValue 旧内容，网络请求永远不
        // 会重新发起，刷新后始终显示旧内容（URL 带时间参数的视频链接内容更新频繁，最易暴露）。
        val token = requests.begin()
        val ruleContent = rssSource.ruleContent
        if (!ruleContent.isNullOrBlank()) {
            loadContent(rssArticle, ruleContent, rssSource, token)
        } else {
            // 无正文规则时重新加载原始链接网页
            viewModelScope.launch(IO) {
                loadUrl(rssArticle.link, rssArticle.origin, token)
            }
        }
        finish()
    }

    fun favorite() {
        execute {
            rssStar?.let {
                appDb.rssStarDao.delete(it.origin, it.link)
                rssStar = null
            } ?: rssArticle?.toStar()?.let {
                appDb.rssStarDao.insert(it)
                rssStar = it
            }
        }.onSuccess {
            upStarMenuData.postValue(true)
        }
    }

    fun addFavorite() {
        execute {
            rssStar ?: rssArticle?.toStar()?.let {
                appDb.rssStarDao.insert(it)
                rssStar = it
            }
        }.onSuccess {
            upStarMenuData.postValue(true)
        }
    }

    fun updateFavorite() {
        execute {
            rssArticle?.toStar()?.let {
                appDb.rssStarDao.update(it)
                rssStar = it
            }
        }.onSuccess {
            upStarMenuData.postValue(true)
        }
    }

    fun delFavorite() {
        execute {
            rssStar?.let {
                appDb.rssStarDao.delete(it.origin, it.link)
                rssStar = null
            }
        }.onSuccess {
            upStarMenuData.postValue(true)
        }
    }

    fun saveImage(webPic: String?, uri: Uri) {
        webPic ?: return
        execute {
            val fileName = "${AppConst.fileNameFormat.format(Date(System.currentTimeMillis()))}.jpg"
            val byteArray = webData2bitmap(webPic) ?: throw NoStackTraceException("NULL")
            uri.writeBytes(context, fileName, byteArray)
        }.onError {
            ACache.get().remove(imagePathKey)
            context.toastOnUi("保存图片失败:${it.localizedMessage}")
        }.onSuccess {
            context.toastOnUi("保存成功")
        }
    }

    private suspend fun webData2bitmap(data: String): ByteArray? {
        return if (URLUtil.isValidUrl(data)) {
            okHttpClient.newCallResponseBody {
                url(data)
                headerMap.forEach { (key, value) ->
                    addHeader(key, value)
                }
            }.bytes()
        } else {
            Base64.decode(data.split(",").toTypedArray()[1], Base64.DEFAULT)
        }
    }

    fun clHtml(content: String, style: String?, injectBridge: Boolean = false): String {
        val htmlBuilder = StringBuilder(content.length + JS_URL.length + 200)
        if (hasPreloadJs || injectBridge) {
            // 注入基础 JS 桥（JS_INJECTION 提供 java/ajaxAwait 等异步函数）。
            // 默认仅在源配置了 preloadJs 时注入；startHtml 启动页（如工具类网页）即便没有
            // preloadJs 也依赖这套桥才能工作，故由调用方通过 injectBridge 强制注入，
            // 对齐 WebViewActivity 对 localHtml 的无条件注入行为。
            val headIndex = content.indexOf("<head>")
            if (headIndex >= 0) {
                htmlBuilder.append(content, 0, headIndex + 6)
                htmlBuilder.append(JS_URL)
                htmlBuilder.append(content, headIndex + 6, content.length)
            } else {
                htmlBuilder.append("<head>").append(JS_URL).append("</head>")
                htmlBuilder.append(content)
            }
        } else {
            htmlBuilder.append(content)
        }
        val styleEndIndex = htmlBuilder.indexOf("</style>")
        return if (styleEndIndex >= 0) {
            if (!style.isNullOrBlank()) {
                htmlBuilder.insert(styleEndIndex + 8, "<style>$style</style>").toString()
            } else {
                htmlBuilder.toString()
            }
        } else {
            val finalStyle = style.takeIf { !it.isNullOrBlank() } ?:
            "img{max-width:100% !important; width:auto; height:auto;}video{object-fit:fill; max-width:100% !important; width:auto; height:auto;}body{word-wrap:break-word; height:auto;max-width: 100%; width:auto;}"
            val headEndIndex = htmlBuilder.indexOf("</head>")
            if (headEndIndex >= 0) {
                htmlBuilder.insert(headEndIndex, "<style>$finalStyle</style>").toString()
            } else {
                htmlBuilder.insert(0, "<style>$finalStyle</style>").toString()
            }
        }
    }

    private fun loadStartHtml(startHtml: String, token: Long) {
        val source = rssSource ?: return
        execute {
            val javascript = rssSource?.startJs
            var processedHtml = if (!javascript.isNullOrBlank()) {
                val bodyEndIndex = startHtml.indexOf("</body>")
                if (bodyEndIndex >= 0) {
                    StringBuilder(startHtml.length + javascript.length + 20)
                        .append(startHtml, 0, bodyEndIndex)
                        .append("<script>$javascript</script>")
                        .append(startHtml, bodyEndIndex, startHtml.length)
                        .toString()
                } else {
                    StringBuilder(startHtml.length + javascript.length + 25)
                        .append("<body>")
                        .append(startHtml)
                        .append("<script>$javascript</script>")
                        .append("</body>")
                        .toString()
                }
            } else {
                startHtml
            }
            // startHtml 启动页即便没有 preloadJs 也要注入基础 JS 桥（对齐浏览器 localHtml）
            processedHtml = clHtml(processedHtml, source.startStyle ?: source.style, injectBridge = true)
            requests.commit(token) { htmlLiveData.postValue(processedHtml) }
        }.onError {
            if (!requests.current(token)) return@onError
            // 加载启动页失败时，记录错误日志并显示 Toast
            AppLog.put("加载启动页失败", it)
            appCtx.toastOnUi("加载启动页失败: ${it.message}")
        }
    }

    @Synchronized
    fun readAloud(text: String) {
        if (tts == null) {
            tts = TTS().apply {
                setSpeakStateListener(object : TTS.SpeakStateListener {
                    override fun onStart() {
                        upTtsMenuData.postValue(true)
                    }

                    override fun onDone() {
                        upTtsMenuData.postValue(false)
                    }
                })
            }
        }
        tts?.speak(text)
    }

    override fun onCleared() {
        super.onCleared()
        tts?.clearTts()
    }

}
