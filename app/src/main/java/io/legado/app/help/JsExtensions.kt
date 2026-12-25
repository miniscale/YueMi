package io.legado.app.help

import android.webkit.JavascriptInterface
import android.webkit.WebSettings
import androidx.annotation.Keep
import cn.hutool.core.codec.Base64
import cn.hutool.core.util.HexUtil
import com.script.rhino.ScriptPermission
import com.script.rhino.ScriptPermissionPolicy
import com.script.rhino.rhinoContext
import com.script.rhino.rhinoContextOrNull
import io.legado.app.constant.AppConst
import io.legado.app.constant.AppConst.dateFormat
import io.legado.app.constant.AppLog
import io.legado.app.constant.AppPattern
import io.legado.app.data.entities.BaseSource
import io.legado.app.data.entities.BookSource
import io.legado.app.data.entities.RssSource
import io.legado.app.exception.NoStackTraceException
import io.legado.app.help.config.AppConfig
import io.legado.app.help.http.BackstageWebView
import io.legado.app.help.http.CookieManager.cookieJarHeader
import io.legado.app.help.http.ScriptCookieStore
import io.legado.app.help.http.SSLHelper
import io.legado.app.help.http.StrResponse
import io.legado.app.help.source.SourceHelp
import io.legado.app.help.source.SourceVerificationHelp
import io.legado.app.help.source.getSourceType
import io.legado.app.model.Debug
import io.legado.app.model.analyzeRule.AnalyzeRule
import io.legado.app.model.analyzeRule.AnalyzeUrl
import io.legado.app.model.analyzeRule.QueryTTF
import io.legado.app.ui.association.OnLineImportActivity
import io.legado.app.ui.association.OpenUrlConfirmActivity
import io.legado.app.utils.ArchiveUtils
import io.legado.app.utils.ChineseUtils
import io.legado.app.utils.EncoderUtils
import io.legado.app.utils.EncodingDetect
import io.legado.app.utils.FileUtils
import io.legado.app.utils.GSON
import io.legado.app.utils.HtmlFormatter
import io.legado.app.utils.JsURL
import io.legado.app.utils.MD5Utils
import io.legado.app.utils.StringUtils
import io.legado.app.utils.UrlUtil
import io.legado.app.utils.compress.LibArchiveUtils
import io.legado.app.utils.createFileReplace
import io.legado.app.utils.externalCache
import io.legado.app.utils.fromJsonObject
import io.legado.app.utils.isAbsUrl
import io.legado.app.utils.isMainThread
import io.legado.app.utils.longToastOnUi
import io.legado.app.utils.mapAsync
import io.legado.app.utils.stackTraceStr
import io.legado.app.utils.startActivity
import io.legado.app.utils.toStringArray
import io.legado.app.utils.toastOnUi
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.flow.asFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import okio.use
import org.jsoup.Connection
import org.jsoup.Jsoup
import splitties.init.appCtx
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.URLEncoder
import java.nio.charset.Charset
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.SimpleTimeZone
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import androidx.core.net.toUri
import io.legado.app.help.config.ReadBookConfig
import io.legado.app.help.config.ThemeConfig
import io.legado.app.model.debug.ToastContext
import io.legado.app.model.debug.ToastRuleType
import io.legado.app.model.debug.ToastSourceType

/**
 * 供书源等规则脚本通过 `java` 变量调用的公共扩展接口。
 * 新增接口时需同步维护 app/src/main/assets/web/help/md/jsHelp.md。
 * 文件接口以应用外部缓存目录为相对路径基准，具体路径检查见 [getFile]；
 * 网络、浏览器及提示接口还会使用当前源和脚本执行上下文。
 */
@Keep
@Suppress("unused")
interface JsExtensions : JsEncodeUtils {

    fun getSource(): BaseSource?
    fun getTag(): String?

    private val context: CoroutineContext
        get() = rhinoContextOrNull?.coroutineContext ?: EmptyCoroutineContext

    /**
     * 按当前源的 URL 规则请求内容，返回响应正文；请求执行异常记录日志并返回堆栈文本。
     * URL 解析器构造异常及脚本取消检查抛出的异常仍向上传递。
     */
    fun ajax(url: Any): String? {
        return ajax(url, null)
    }

    /**
     * 支持指定请求超时的正文请求；列表参数仅取第一项并转换为 URL 字符串。
     * @param callTimeout 请求总超时，单位毫秒；null 使用请求层默认设置。
     * @return 正文或失败堆栈文本；错误文本不是成功响应。
     */
    fun ajax(url: Any, callTimeout: Long?): String? {
        val urlStr = if (url is List<*>) {
            url.firstOrNull().toString()
        } else {
            url.toString()
        }
        val analyzeUrl = AnalyzeUrl(urlStr, source = getSource(), callTimeout = callTimeout, coroutineContext = context)
        return kotlin.runCatching {
            analyzeUrl.getStrResponse().body
        }.onFailure {
            rhinoContextOrNull?.ensureActive()
            AppLog.put("ajax(${urlStr}) error\n${it.localizedMessage}", it)
        }.getOrElse {
            it.stackTraceStr
        }
    }

    /**
     * 按应用配置的并发数请求多个 URL，阻塞等待全部响应；默认仍受源限流约束。
     */
    fun ajaxAll(urlList: Array<String>): Array<StrResponse> {
        return ajaxAll(urlList, false)
    }
    /**
     * 并发请求并收集响应；单个请求的异常可中断本次调用。
     * @param skipRateLimit 是否跳过 AnalyzeUrl 的源限流包装；不改变应用配置的并发数。
     */
    fun ajaxAll(urlList: Array<String>, skipRateLimit: Boolean): Array<StrResponse> {
        return runBlocking(context) {
            urlList.asFlow().mapAsync(AppConfig.threadCount) { url ->
                val analyzeUrl = AnalyzeUrl(
                    url,
                    source = getSource(),
                    coroutineContext = coroutineContext
                )
                analyzeUrl.getStrResponseAwait(skipRateLimit = skipRateLimit)
            }.flowOn(IO).toList().toTypedArray()
        }
    }

    /**
     * 以测试模式并发请求多个 URL，阻塞等待响应；timeout 的单位为毫秒。
     */
    fun ajaxTestAll(urlList: Array<String>, timeout: Int): Array<StrResponse> {
        return ajaxTestAll(urlList, timeout, false)
    }
    /**
     * 以测试模式请求 URL 列表，并将 timeout 作为各请求的总超时（毫秒）。
     * @param skipRateLimit 是否跳过 AnalyzeUrl 的源限流包装。
     */
    fun ajaxTestAll(urlList: Array<String>, timeout: Int, skipRateLimit: Boolean): Array<StrResponse> {
        return runBlocking(context) {
            urlList.asFlow().mapAsync(AppConfig.threadCount) { url ->
                val analyzeUrl = AnalyzeUrl(
                    url,
                    source = getSource(),
                    coroutineContext = coroutineContext,
                    callTimeout = timeout.toLong()
                )
                analyzeUrl.getStrResponseAwait(isTest = true, skipRateLimit = skipRateLimit)
            }.flowOn(IO).toList().toTypedArray()
        }
    }


    /**
     * 按当前源规则请求并返回 [StrResponse]；捕获的请求执行异常以堆栈文本作为响应正文。
     * URL 解析器构造异常及脚本取消检查抛出的异常仍向上传递。
     */
    fun connect(urlStr: String): StrResponse {
        val analyzeUrl = AnalyzeUrl(
            urlStr,
            source = getSource(),
            coroutineContext = context
        )
        return kotlin.runCatching {
            analyzeUrl.getStrResponse()
        }.onFailure {
            rhinoContextOrNull?.ensureActive()
            AppLog.put("connect(${urlStr}) error\n${it.localizedMessage}", it)
        }.getOrElse {
            StrResponse(analyzeUrl.url, it.stackTraceStr)
        }
    }

    fun connect(urlStr: String, header: String?): StrResponse {
        return connect(urlStr, header, null)
    }

    /**
     * 携带 JSON 请求头调用当前源的请求解析器；请求头解析失败时使用 null。
     * @param header 请求头对象的 JSON 文本，例如键和值均为字符串的对象。
     * @param callTimeout 请求总超时，单位毫秒；null 使用请求层默认设置。
     * @return 响应对象；捕获的请求执行异常以堆栈文本作为正文，解析器构造和取消检查异常仍向上传递。
     */
    fun connect(urlStr: String, header: String?, callTimeout: Long?): StrResponse {
        val headerMap = GSON.fromJsonObject<Map<String, String>>(header).getOrNull()
        val analyzeUrl = AnalyzeUrl(
            urlStr,
            headerMapF = headerMap,
            source = getSource(),
            callTimeout = callTimeout,
            coroutineContext = context
        )
        return kotlin.runCatching {
            analyzeUrl.getStrResponse()
        }.onFailure {
            rhinoContextOrNull?.ensureActive()
            AppLog.put("connect($urlStr,$header) error\n${it.localizedMessage}", it)
        }.getOrElse {
            StrResponse(analyzeUrl.url, it.stackTraceStr)
        }
    }

    fun webView(html: String?, url: String?, js: String?): String? {
        return webView(html, url, js, false)
    }

    /**
     * 在后台线程阻塞等待 WebView 页面结果；主线程调用会抛出异常。
     * @param html 直接载入的 HTML；为 null 或空字符串时访问 url。
     * @param url 页面地址，载入 HTML 时也用作解析相对资源的基准地址。
     * @param js 获取返回值的 JavaScript；为 null 或空字符串时使用默认页面源码脚本。
     * @param cacheFirst 为 true 时优先使用缓存，没有缓存再访问网络。
     * @return JavaScript 执行结果对应的响应正文。
     */
    fun webView(html: String?, url: String?, js: String?, cacheFirst: Boolean): String? {
        if (isMainThread) {
            error("webView must be called on a background thread")
        }
        return runBlocking(context) {
            BackstageWebView(
                url = url,
                html = html,
                javaScript = js,
                headerMap = getSource()?.getHeaderMap(true),
                tag = getSource()?.getKey(),
                cacheFirst = cacheFirst
            ).getStrResponse().body
        }
    }

    fun webViewGetSource(html: String?, url: String?, js: String?, sourceRegex: String): String? {
        return webViewGetSource(html, url, js, sourceRegex, false, 0)
    }
    fun webViewGetSource(html: String?, url: String?, js: String?, sourceRegex: String, cacheFirst: Boolean): String? {
        return webViewGetSource(html, url, js, sourceRegex, cacheFirst, 0)
    }

    /**
     * 在后台线程阻塞等待 WebView 加载的资源 URL。
     * @param sourceRegex 对资源 URL 进行完整匹配的正则表达式。
     * @param delayTime 页面加载完成后执行 js 的附加延迟，单位毫秒。
     * @return 捕获结果的响应正文；资源匹配成功时为对应 URL。
     */
    fun webViewGetSource(
        html: String?,
        url: String?,
        js: String?,
        sourceRegex: String,
        cacheFirst: Boolean,
        delayTime:Long
    ): String? {
        if (isMainThread) {
            error("webViewGetSource must be called on a background thread")
        }
        return runBlocking(context) {
            BackstageWebView(
                url = url,
                html = html,
                javaScript = js,
                headerMap = getSource()?.getHeaderMap(true),
                tag = getSource()?.getKey(),
                sourceRegex = sourceRegex,
                cacheFirst = cacheFirst,
                delayTime = delayTime
            ).getStrResponse().body
        }
    }

    fun webViewGetOverrideUrl(html: String?, url: String?, js: String?, overrideUrlRegex: String): String? {
        return webViewGetOverrideUrl(html, url, js, overrideUrlRegex, false, 0)
    }
    fun webViewGetOverrideUrl(html: String?, url: String?, js: String?, overrideUrlRegex: String, cacheFirst: Boolean): String? {
        return webViewGetOverrideUrl(html, url, js, overrideUrlRegex, cacheFirst, 0)
    }

    /**
     * 在后台线程阻塞等待 WebView 的跳转 URL。
     * @param overrideUrlRegex 对跳转 URL 进行完整匹配的正则表达式。
     * @param delayTime 页面加载完成后执行 js 的附加延迟，单位毫秒。
     * @return 捕获结果的响应正文；跳转匹配成功时为对应 URL。
     */
    fun webViewGetOverrideUrl(
        html: String?,
        url: String?,
        js: String?,
        overrideUrlRegex: String,
        cacheFirst: Boolean,
        delayTime:Long
    ): String? {
        if (isMainThread) {
            error("webViewGetOverrideUrl must be called on a background thread")
        }
        return runBlocking(context) {
            BackstageWebView(
                url = url,
                html = html,
                javaScript = js,
                headerMap = getSource()?.getHeaderMap(true),
                tag = getSource()?.getKey(),
                overrideUrlRegex = overrideUrlRegex,
                cacheFirst = cacheFirst,
                delayTime = delayTime
            ).getStrResponse().body
        }
    }

    @JavascriptInterface
    fun openVideoPlayer(url: String, title: String) {
        openVideoPlayer(url, title, false)
    }

    /**
     * 打开内置视频播放器
     * @param url 视频播放链接
     * @param title 视频的标题
     * @param isFloat 是否悬浮窗打开
     */
    @JavascriptInterface
    fun openVideoPlayer(url: String, title: String, isFloat: Boolean) {
        SourceHelp.openVideoPlayer(getSource(), url, title, isFloat)
    }

    /**
     * 使用内置浏览器打开链接，手动验证网站防爬
     * @param url 要打开的链接
     * @param title 浏览器页面的标题
     */
    fun startBrowser(url: String, title: String) {
        return startBrowser(url, title, null)
    }

    /**
     * 打开当前源的内置验证浏览器，可传入 HTML；本方法不等待验证结果。
     */
    fun startBrowser(url: String, title: String, html: String?) {
        rhinoContext.ensureActive()
        SourceVerificationHelp.startBrowser(getSource(), url, title, html=html)
    }

    /**
     * 使用内置浏览器打开链接，并等待网页结果
     */
    fun startBrowserAwait(url: String, title: String): StrResponse {
        return startBrowserAwait(url, title, true, null)
    }

    fun startBrowserAwait(url: String, title: String, refetchAfterSuccess: Boolean): StrResponse {
        return startBrowserAwait(url, title, refetchAfterSuccess, null)
    }

    /**
     * 打开当前源的验证浏览器并阻塞等待结果，必须在后台线程调用且当前源不能为空。
     * @param refetchAfterSuccess 传给验证浏览器的验证成功后重新获取页面开关。
     * @param html 可选的待加载 HTML。
     * @return 验证返回的地址和正文；返回地址为空时沿用传入 url。
     */
    fun startBrowserAwait(url: String, title: String, refetchAfterSuccess: Boolean, html: String?): StrResponse {
        rhinoContext.ensureActive()
        val pair = SourceVerificationHelp.getVerificationResult(
            getSource(), url, title, true, refetchAfterSuccess, html
        )
        val (url2, body) = pair
        return StrResponse(url2.ifEmpty { url }, body)
    }

    /**
     * 打开图片验证码对话框并阻塞等待输入结果；必须在后台线程调用且当前源不能为空。
     */
    fun getVerificationCode(imageUrl: String): String {
        rhinoContext.ensureActive()
        return SourceVerificationHelp.getVerificationResult(getSource(), imageUrl, "", false).second
    }

    /**
     * 从网络缓存或本地相对路径读取 JavaScript 文本，本方法只返回文本，不执行脚本。
     * 以 http 开头的 path 交给 [cacheFile]，其余交给 [readTxtFile]；内容为空白时抛出异常。
     */
    @JavascriptInterface
    fun importScript(path: String): String {
        val result = when {
            path.startsWith("http") -> cacheFile(path)
            else -> readTxtFile(path)
        }
        if (result.isBlank()) throw NoStackTraceException("$path 内容获取失败或者为空")
        return result
    }

    /**
     * 缓存以文本方式保存的文件 如.js .txt等
     * @param urlStr 网络文件的链接
     * @return 返回缓存后的文件内容
     */
    @JavascriptInterface
    fun cacheFile(urlStr: String): String {
        return cacheFile(urlStr, 0)
    }

    /**
     * 缓存以文本方式保存的文件 如.js .txt等
     * 缓存键由 URL 的 MD5 生成，缓存值记录下载文件路径；文件不存在时重新下载。
     * @param saveTime 缓存路径记录的有效期，单位秒；0 表示不设置过期时间。
     */
    @JavascriptInterface
    fun cacheFile(urlStr: String, saveTime: Int): String {
        val key = md5Encode16(urlStr)
        val cachePath = CacheManager.get(key)
        return if (
            cachePath.isNullOrBlank() ||
            !getFile(cachePath).exists()
        ) {
            val path = downloadFile(urlStr)
            log("首次下载 $urlStr >> $path")
            CacheManager.put(key, path, saveTime)
            readTxtFile(path)
        } else {
            readTxtFile(cachePath)
        }
    }

    /**
     * 读取指定标识对应的完整 Cookie；需要 COOKIE_READ 脚本权限。
     */
    @JavascriptInterface
    fun getCookie(tag: String): String {
        return getCookie(tag, null)
    }

    /**
     * 通过脚本 Cookie 存储读取 Cookie；缺少 COOKIE_READ 权限时抛出安全异常。
     * @param key 非 null 时读取单项，null 时读取完整 Cookie。
     */
    @JavascriptInterface
    fun getCookie(tag: String, key: String?): String {
        if (!ScriptPermissionPolicy.check(ScriptPermission.COOKIE_READ)) {
            throw SecurityException("Script permission denied: COOKIE_READ")
        }
        return if (key != null) {
            ScriptCookieStore.getKey(tag, key)
        } else {
            ScriptCookieStore.getCookie(tag)
        }
    }

    /**
     * 下载文件到外部缓存目录；文件名由 URL 的 MD5 和文件类型组成。
     * 同路径文件会先删除，写入失败时删除本次文件并继续抛出异常。
     * @param url 下载地址:可带参数type
     * @return 下载的文件相对路径
     */
    @JavascriptInterface
    fun downloadFile(url: String): String {
        rhinoContextOrNull?.ensureActive()
        val analyzeUrl = AnalyzeUrl(url, source = getSource(), coroutineContext = context)
        val type = analyzeUrl.type ?: UrlUtil.getSuffix(url)
        val path = FileUtils.getPath(
            File(FileUtils.getCachePath()),
            "${MD5Utils.md5Encode16(url)}.${type}"
        )
        val file = File(path)
        file.delete()
        analyzeUrl.getInputStream().use { iStream ->
            file.createFileReplace()
            try {
                file.outputStream().buffered().use { oStream ->
                    iStream.copyTo(oStream)
                }
            } catch (e: Throwable) {
                file.delete()
                throw e
            }
        }
        return path.substring(FileUtils.getCachePath().length)
    }


    /**
     * 已弃用的十六进制内容落盘入口，不会根据 URL 下载内容。
     * 仅从 URL 规则中提取 type；缺少 type 时返回空字符串。
     * @param content 需要转成文件的16进制字符串
     * @param url 通过url里的参数来判断文件类型
     * @return 相对路径
     */
    @Deprecated(
        "Deprecated",
        ReplaceWith("downloadFile(url)")
    )
    @JavascriptInterface
    fun downloadFile(content: String, url: String): String {
        rhinoContextOrNull?.ensureActive()
        val type = AnalyzeUrl(url, source = getSource(), coroutineContext = context).type
            ?: return ""
        val path = FileUtils.getPath(
            FileUtils.createFolderIfNotExist(FileUtils.getCachePath()),
            "${MD5Utils.md5Encode16(url)}.${type}"
        )
        val file = File(path)
        file.createFileReplace()
        HexUtil.decodeHex(content).let {
            if (it.isNotEmpty()) {
                file.writeBytes(it)
            }
        }
        return path.substring(FileUtils.getCachePath().length)
    }

    /**
     * 发起 GET 请求并禁止自动跟随重定向，供脚本检查原始响应。
     */
    fun get(urlStr: String, headers: Map<String, String>): Connection.Response {
        return get(urlStr, headers, null)
    }

    /**
     * 请求受当前源的并发限流约束，执行前检查脚本是否仍有效；请求异常向上传递。
     * @param timeout 请求超时，单位毫秒；null 时使用 30000。
     */
    fun get(urlStr: String, headers: Map<String, String>, timeout: Int?): Connection.Response {
        val requestHeaders = if (getSource()?.enabledCookieJar == true) {
            headers.toMutableMap().apply { put(cookieJarHeader, "1") }
        } else headers
        val rateLimiter = ConcurrentRateLimiter(getSource())
        val response = rateLimiter.withLimitBlocking {
            rhinoContextOrNull?.ensureActive()
            Jsoup.connect(urlStr)
                .apply {
                    if (AppConfig.unsafeSsl) sslSocketFactory(SSLHelper.unsafeSSLSocketFactory)
                }
                .timeout(timeout ?: 30000)
                .ignoreContentType(true)
                .followRedirects(false)
                .headers(requestHeaders)
                .method(Connection.Method.GET)
                .execute()
        }
        return response
    }

    /**
     * 发起 HEAD 请求并禁止自动跟随重定向，用于只获取响应头。
     */
    fun head(urlStr: String, headers: Map<String, String>): Connection.Response {
        return head(urlStr, headers, null)
    }

    /**
     * 请求受当前源的并发限流约束，执行前检查脚本是否仍有效；请求异常向上传递。
     * @param timeout 请求超时，单位毫秒；null 时使用 30000。
     */
    fun head(urlStr: String, headers: Map<String, String>, timeout: Int?): Connection.Response {
        val requestHeaders = if (getSource()?.enabledCookieJar == true) {
            headers.toMutableMap().apply { put(cookieJarHeader, "1") }
        } else headers
        val rateLimiter = ConcurrentRateLimiter(getSource())
        val response = rateLimiter.withLimitBlocking {
            rhinoContextOrNull?.ensureActive()
            Jsoup.connect(urlStr)
                .apply {
                    if (AppConfig.unsafeSsl) sslSocketFactory(SSLHelper.unsafeSSLSocketFactory)
                }
                .timeout(timeout ?: 30000)
                .ignoreContentType(true)
                .followRedirects(false)
                .headers(requestHeaders)
                .method(Connection.Method.HEAD)
                .execute()
        }
        return response
    }

    /**
     * 以原始字符串作为请求体发起 POST 请求，并禁止自动跟随重定向。
     */
    fun post(urlStr: String, body: String, headers: Map<String, String>): Connection.Response {
        return post(urlStr, body, headers, null)
    }

    /**
     * 请求受当前源的并发限流约束，执行前检查脚本是否仍有效；请求异常向上传递。
     * @param timeout 请求超时，单位毫秒；null 时使用 30000。
     */
    fun post(urlStr: String, body: String, headers: Map<String, String>, timeout: Int?): Connection.Response {
        val requestHeaders = if (getSource()?.enabledCookieJar == true) {
            headers.toMutableMap().apply { put(cookieJarHeader, "1") }
        } else headers
        val rateLimiter = ConcurrentRateLimiter(getSource())
        val response = rateLimiter.withLimitBlocking {
            rhinoContextOrNull?.ensureActive()
            Jsoup.connect(urlStr)
                .apply {
                    if (AppConfig.unsafeSsl) sslSocketFactory(SSLHelper.unsafeSSLSocketFactory)
                }
                .timeout(timeout ?: 30000)
                .ignoreContentType(true)
                .followRedirects(false)
                .requestBody(body)
                .headers(requestHeaders)
                .method(Connection.Method.POST)
                .execute()
        }
        return response
    }

    /** 按 UTF-8 将字符串编码为字节数组。 */
    fun strToBytes(str: String): ByteArray {
        return str.toByteArray(charset("UTF-8"))
    }

    /**
     * 按指定字符集编码文本；字符集名称无效时抛出异常。
     */
    fun strToBytes(str: String, charset: String): ByteArray {
        return str.toByteArray(charset(charset))
    }

    /** 按 UTF-8 将字节数组解码为字符串。 */
    fun bytesToStr(bytes: ByteArray): String {
        return String(bytes, charset("UTF-8"))
    }

    /**
     * 按指定字符集解码字节；字符集名称无效时抛出异常。
     */
    fun bytesToStr(bytes: ByteArray, charset: String): String {
        return String(bytes, charset(charset))
    }

    /**
     * 为脚本提供 Base64 文本解码接口；此重载委托 Hutool 的默认字符集解码。
     * 保留此重载以兼容既有脚本调用。
     */
    @JavascriptInterface
    fun base64Decode(str: String?): String {
        return Base64.decodeStr(str)
    }

    /**
     * 使用 Hutool 解码 Base64，并按 charset 指定的字符集转换为文本。
     */
    @JavascriptInterface
    fun base64Decode(str: String?, charset: String): String {
        return Base64.decodeStr(str, charset(charset))
    }

    /**
     * 委托 EncoderUtils 解码 Base64 文本；flags 直接传给 Android Base64 解码器。
     */
    @JavascriptInterface
    fun base64Decode(str: String, flags: Int): String {
        return EncoderUtils.base64Decode(str, flags)
    }

    /**
     * 将 Base64 解码为字节数组，使用 Android Base64 的默认标志 0。
     * 输入为 null、空字符串或纯空白时返回 null。
     */
    fun base64DecodeToByteArray(str: String?): ByteArray? {
        if (str.isNullOrBlank()) {
            return null
        }
        return EncoderUtils.base64DecodeToByteArray(str, 0)
    }

    /**
     * 按 Android Base64 标志解码字节数组；空白输入返回 null，解码异常向上传递。
     */
    fun base64DecodeToByteArray(str: String?, flags: Int): ByteArray? {
        if (str.isNullOrBlank()) {
            return null
        }
        return EncoderUtils.base64DecodeToByteArray(str, flags)
    }

    /**
     * 编码为 Base64 文本，使用 Android Base64 的 NO_WRAP 标志 2，不插入换行。
     */
    @JavascriptInterface
    fun base64Encode(str: String): String? {
        return EncoderUtils.base64Encode(str, 2)
    }

    /**
     * 编码为 Base64 文本；flags 原样交给 EncoderUtils，再传给 Android Base64。
     */
    @JavascriptInterface
    fun base64Encode(str: String, flags: Int): String? {
        return EncoderUtils.base64Encode(str, flags)
    }

    /** 将十六进制字符串解码为字节数组。 */
    fun hexDecodeToByteArray(hex: String): ByteArray? {
        return HexUtil.decodeHex(hex)
    }

    /** 将十六进制字符串解码为 UTF-8 文本。 */
    @JavascriptInterface
    fun hexDecodeToString(hex: String): String? {
        return HexUtil.decodeHexStr(hex)
    }

    /** 将文本按 UTF-8 编码为十六进制字符串。 */
    @JavascriptInterface
    fun hexEncodeToString(utf8: String): String? {
        return HexUtil.encodeHexStr(utf8)
    }

    /**
     * 按指定格式和固定时区偏移格式化时间；使用系统默认区域设置。
     * @param time 自 Unix 纪元起的毫秒数。
     * @param sh 相对 UTC 的偏移毫秒数，直接传给 SimpleTimeZone，并非小时数。
     */
    @JavascriptInterface
    fun timeFormatUTC(time: Long, format: String, sh: Int): String? {
        val utc = SimpleTimeZone(sh, "UTC")
        return SimpleDateFormat(format, Locale.getDefault()).run {
            timeZone = utc
            format(Date(time))
        }
    }

    /**
     * 使用应用共享的 dateFormat 格式化 Unix 毫秒时间戳。
     */
    @JavascriptInterface
    fun timeFormat(time: Long): String {
        return dateFormat.format(Date(time))
    }

    /**
     * 按 UTF-8 进行表单 URL 编码，异常时返回空字符串；空格编码为加号。
     * 此接口委托 URLEncoder，编码规则与 JavaScript 原生 encodeURI 不同。
     */
    @JavascriptInterface
    fun encodeURI(str: String): String {
        return try {
            URLEncoder.encode(str, "UTF-8")
        } catch (e: Exception) {
            ""
        }
    }

    /**
     * 按指定字符集进行表单 URL 编码，异常时返回空字符串。
     */
    @JavascriptInterface
    fun encodeURI(str: String, enc: String): String {
        return try {
            URLEncoder.encode(str, enc)
        } catch (e: Exception) {
            ""
        }
    }

    /**
     * 格式化 HTML 文本并保留图片，具体转换规则由 HtmlFormatter.formatKeepImg 决定。
     */
    @JavascriptInterface
    fun htmlFormat(str: String): String {
        return HtmlFormatter.formatKeepImg(str)
    }

    /**
     * 将繁体文本转换为简体文本。
     */
    @JavascriptInterface
    fun t2s(text: String): String {
        return ChineseUtils.t2s(text)
    }

    /**
     * 将简体文本转换为繁体文本。
     */
    @JavascriptInterface
    fun s2t(text: String): String {
        return ChineseUtils.s2t(text)
    }

    /**
     * 获取系统 WebView 的默认 User-Agent。
     */
    @JavascriptInterface
    fun getWebViewUA(): String {
        return WebSettings.getDefaultUserAgent(appCtx)
    }

//****************文件操作******************//

    /**
     * 以外部缓存目录为基准构造文件对象，不创建文件。
     * 开头的分隔符仍拼接在缓存目录之后，不按绝对路径处理。
     * 当前安全检查仅要求 canonicalPath 以外部缓存父目录字符串开头，
     * 不能将其理解为严格限制在缓存目录内。
     * @param path 供文件接口使用的相对路径。
     * @return 通过上述路径检查的 File 对象。
     */
    fun getFile(path: String): File {
        val cachePath = appCtx.externalCache.absolutePath
        val aPath = if (path.startsWith(File.separator)) {
            cachePath + path
        } else {
            cachePath + File.separator + path
        }
        val file = File(aPath)
        val safePath = appCtx.externalCache.parent!!
        if (!file.canonicalPath.startsWith(safePath)) {
            throw SecurityException("非法路径")
        }
        return file
    }

    /**
     * 读取相对路径的文件字节；文件不存在时返回 null，其他读取异常向上传递。
     */
    fun readFile(path: String): ByteArray? {
        val file = getFile(path)
        if (file.exists()) {
            return file.readBytes()
        }
        return null
    }

    /**
     * 检测文件字符集后读取文本；文件不存在时返回空字符串。
     */
    @JavascriptInterface
    fun readTxtFile(path: String): String {
        val file = getFile(path)
        if (file.exists()) {
            val charsetName = EncodingDetect.getEncode(file)
            return String(file.readBytes(), charset(charsetName))
        }
        return ""
    }

    /**
     * 按指定字符集读取文本；文件不存在时返回空字符串。
     */
    @JavascriptInterface
    fun readTxtFile(path: String, charsetName: String): String {
        val file = getFile(path)
        if (file.exists()) {
            return String(file.readBytes(), charset(charsetName))
        }
        return ""
    }

    /**
     * 按 [getFile] 解析相对路径后删除文件或目录，并返回 FileUtils.delete 的结果。
     */
    @JavascriptInterface
    fun deleteFile(path: String): Boolean {
        val file = getFile(path)
        return FileUtils.delete(file, true)
    }

    /**
     * 解压 ZIP 文件；作为兼容入口委托统一的 [unArchiveFile]。
     * @param zipPath 相对路径
     * @return 相对路径
     */
    @JavascriptInterface
    fun unzipFile(zipPath: String): String {
        return unArchiveFile(zipPath)
    }

    /**
     * 解压 7z 文件；作为兼容入口委托统一的 [unArchiveFile]。
     * @param zipPath 相对路径
     * @return 相对路径
     */
    @JavascriptInterface
    fun un7zFile(zipPath: String): String {
        return unArchiveFile(zipPath)
    }

    /**
     * 解压 RAR 文件；作为兼容入口委托统一的 [unArchiveFile]。
     * @param zipPath 相对路径
     * @return 相对路径
     */
    @JavascriptInterface
    fun unrarFile(zipPath: String): String {
        return unArchiveFile(zipPath)
    }

    /**
     * 解压本地压缩文件，返回临时解压目录的相对路径；空路径直接返回空字符串。
     * @param zipPath 相对路径
     * @return 相对路径
     */
    @JavascriptInterface
    fun unArchiveFile(zipPath: String): String {
        if (zipPath.isEmpty()) return ""
        val zipFile = getFile(zipPath)
        return ArchiveUtils.deCompress(zipFile.absolutePath).let {
            ArchiveUtils.TEMP_FOLDER_NAME + File.separator + MD5Utils.md5Encode16(zipFile.name)
        }
    }

    /**
     * 按 listFiles 返回顺序逐项检测编码并读取文本，以换行连接，随后删除整个目录。
     * 不递归遍历，也不筛选文件类型；调用者应提供非空且只包含可读文本文件的目录。
     * 空目录会在移除末尾换行时抛出异常；读取异常也会直接向上传递。
     * @param path 文件夹相对路径
     * @return 所有文件字符串换行连接
     */
    @JavascriptInterface
    fun getTxtInFolder(path: String): String {
        if (path.isEmpty()) return ""
        val folder = getFile(path)
        val contents = StringBuilder()
        folder.listFiles().let {
            if (it != null) {
                for (f in it) {
                    val charsetName = EncodingDetect.getEncode(f)
                    contents.append(String(f.readBytes(), charset(charsetName)))
                        .append("\n")
                }
                contents.deleteCharAt(contents.length - 1)
            }
        }
        FileUtils.delete(folder.absolutePath)
        return contents.toString()
    }

    /**
     * 从 ZIP 地址或十六进制归档数据读取指定条目。
     * @param url zip文件的链接或十六进制字符串
     * @param path 所需获取文件在zip内的路径
     * @return zip指定文件的数据
     */
    @JavascriptInterface
    fun getZipStringContent(url: String, path: String): String {
        val byteArray = getZipByteArrayContent(url, path) ?: return ""
        val charsetName = EncodingDetect.getEncode(byteArray)
        return String(byteArray, Charset.forName(charsetName))
    }

    /**
     * 读取 ZIP 指定条目并按 charsetName 解码；未取得条目字节时返回空字符串。
     */
    @JavascriptInterface
    fun getZipStringContent(url: String, path: String, charsetName: String): String {
        val byteArray = getZipByteArrayContent(url, path) ?: return ""
        return String(byteArray, Charset.forName(charsetName))
    }

    /**
     * 从 RAR 地址或十六进制归档数据读取指定条目，并检测字符集解码。
     * @param url RAR 文件的链接或十六进制字符串。
     * @param path 归档内的条目路径。
     * @return 条目文本；未取得条目字节时返回空字符串。
     */
    @JavascriptInterface
    fun getRarStringContent(url: String, path: String): String {
        val byteArray = getRarByteArrayContent(url, path) ?: return ""
        val charsetName = EncodingDetect.getEncode(byteArray)
        return String(byteArray, Charset.forName(charsetName))
    }

    /**
     * 读取 RAR 指定条目并按 charsetName 解码；未取得条目字节时返回空字符串。
     */
    @JavascriptInterface
    fun getRarStringContent(url: String, path: String, charsetName: String): String {
        val byteArray = getRarByteArrayContent(url, path) ?: return ""
        return String(byteArray, Charset.forName(charsetName))
    }

    /**
     * 从 7z 地址或十六进制归档数据读取指定条目。
     * @param url 7zip文件的链接或十六进制字符串
     * @param path 所需获取文件在7zip内的路径
     * @return 7z 指定条目的文本；未取得条目字节时返回空字符串。
     */
    @JavascriptInterface
    fun get7zStringContent(url: String, path: String): String {
        val byteArray = get7zByteArrayContent(url, path) ?: return ""
        val charsetName = EncodingDetect.getEncode(byteArray)
        return String(byteArray, Charset.forName(charsetName))
    }

    /**
     * 读取 7z 指定条目并按 charsetName 解码；未取得条目字节时返回空字符串。
     */
    @JavascriptInterface
    fun get7zStringContent(url: String, path: String, charsetName: String): String {
        val byteArray = get7zByteArrayContent(url, path) ?: return ""
        return String(byteArray, Charset.forName(charsetName))
    }

    /**
     * 从 ZIP 地址或十六进制归档数据读取指定条目。
     * @param url zip文件的链接或十六进制字符串
     * @param path 所需获取文件在zip内的路径
     * @return zip指定文件的数据
     */
    fun getZipByteArrayContent(url: String, path: String): ByteArray? {
        val bytes = if (url.isAbsUrl()) {
            AnalyzeUrl(url, source = getSource(), coroutineContext = context).getByteArray()
        } else {
            HexUtil.decodeHex(url)
        }
        val bos = ByteArrayOutputStream()
        ZipInputStream(ByteArrayInputStream(bytes)).use { zis ->
            var entry: ZipEntry
            while (zis.nextEntry.also { entry = it } != null) {
                if (entry.name.equals(path)) {
                    zis.use { it.copyTo(bos) }
                    return bos.toByteArray()
                }
                entry = zis.nextEntry
            }
        }

        log("getZipContent 未发现内容")
        return null
    }

    /**
     * 从 RAR 地址或十六进制归档数据读取指定条目。
     * @param url Rar文件的链接或十六进制字符串
     * @param path 所需获取文件在Rar内的路径
     * @return Rar指定文件的数据
     */
    fun getRarByteArrayContent(url: String, path: String): ByteArray? {
        val bytes = if (url.isAbsUrl()) {
            AnalyzeUrl(url, source = getSource(), coroutineContext = context).getByteArray()
        } else {
            HexUtil.decodeHex(url)
        }

        return ByteArrayInputStream(bytes).use {
            LibArchiveUtils.getByteArrayContent(it, path)
        }
    }

    /**
     * 从 7z 地址或十六进制归档数据读取指定条目。
     * @param url 7zip文件的链接或十六进制字符串
     * @param path 所需获取文件在7zip内的路径
     * @return 7zip指定文件的数据
     */
    fun get7zByteArrayContent(url: String, path: String): ByteArray? {
        val bytes = if (url.isAbsUrl()) {
            AnalyzeUrl(url, source = getSource(), coroutineContext = context).getByteArray()
        } else {
            HexUtil.decodeHex(url)
        }

        return ByteArrayInputStream(bytes).use {
            LibArchiveUtils.getByteArrayContent(it, path)
        }
    }


//******************文件操作************************//

    /**
     * 已弃用的字体解析兼容入口，实际委托 [queryTTF]，输入约束与其一致。
     */
    @Deprecated(
        "Deprecated",
        ReplaceWith("queryTTF(data)")
    )
    fun queryBase64TTF(data: String?): QueryTTF? {
        log("queryBase64TTF(String)方法已过时,并将在未来删除；请无脑使用queryTTF(Any)替代，新方法支持传入 url、本地文件、base64、ByteArray 自动判断&自动缓存，特殊情况需禁用缓存请传入第二可选参数false:Boolean")
        return queryTTF(data)
    }

    /**
     * 返回字体解析类
     * 字符串以 http:// 或 https:// 开头（忽略大小写）时下载字体，否则按 Base64 解码；也接受 ByteArray。
     * 当前实现没有直接读取本地文件路径的分支；其他类型或解码结果为 null 时返回 null。
     * 字符串按原字符串的 SHA-256、字节数组按内容的 SHA-256 作为缓存键。
     * 解析异常记录日志后重新抛出。
     * @param data 字体 URL、Base64 文本或字体字节数组。
     * @param useCache 是否缓存解析结果；单参数重载默认开启。
     */
    @OptIn(ExperimentalStdlibApi::class)
    fun queryTTF(data: Any?, useCache: Boolean): QueryTTF? {
        try {
            var key: String? = null
            var qTTF: QueryTTF?
            when (data) {
                is String -> {
                    if (useCache) {
                        key = MessageDigest.getInstance("SHA-256").digest(data.toByteArray())
                            .toHexString()
                        qTTF = AppCacheManager.getQueryTTF(key)
                        if (qTTF != null) return qTTF
                    }
                    val font: ByteArray? = when {
                        data.isAbsUrl() -> AnalyzeUrl(
                            data,
                            source = getSource(),
                            coroutineContext = context
                        ).getByteArray()

                        else -> base64DecodeToByteArray(data)
                    }
                    font ?: return null
                    qTTF = QueryTTF(font)
                }

                is ByteArray -> {
                    if (useCache) {
                        key = MessageDigest.getInstance("SHA-256").digest(data).toHexString()
                        qTTF = AppCacheManager.getQueryTTF(key)
                        if (qTTF != null) return qTTF
                    }
                    qTTF = QueryTTF(data)
                }

                else -> return null
            }
            if (key != null) AppCacheManager.put(key, qTTF)
            return qTTF
        } catch (e: Exception) {
            AppLog.put("[queryTTF] 获取字体处理类出错", e)
            throw e
        }
    }

    /**
     * 使用缓存解析字体；输入判断和异常约定见双参数 [queryTTF]。
     */
    fun queryTTF(data: Any?): QueryTTF? {
        return queryTTF(data, true)
    }

    /**
     * 按字形轮廓映射修复字体混淆文本；任一字体解析器为空时原样返回。
     * @param text 包含错误字体的内容
     * @param errorQueryTTF 错误的字体
     * @param correctQueryTTF 正确的字体
     * @param filter 是否删除错误字体中缺失轮廓或字形索引为 0 的字符；isBlankUnicode 列出的字符保留。
     */
    fun replaceFont(
        text: String,
        errorQueryTTF: QueryTTF?,
        correctQueryTTF: QueryTTF?,
        filter: Boolean
    ): String {
        if (errorQueryTTF == null || correctQueryTTF == null) return text
        val contentArray = text.toStringArray() // 按 Unicode 码点拆分，避免 toCharArray 将补充平面字符的 UTF-16 代理对拆开
        val intArray = IntArray(1)
        contentArray.forEachIndexed { index, s ->
            val oldCode = s.codePointAt(0)
            // 忽略正常的空白字符
            if (errorQueryTTF.isBlankUnicode(oldCode)) {
                return@forEachIndexed
            }
            // 仅在 filter 开启时删除没有有效轮廓的字符
            var glyf = errorQueryTTF.getGlyfByUnicode(oldCode)  // 查询当前码点的轮廓数据
            if (errorQueryTTF.getGlyfIdByUnicode(oldCode) == 0) glyf = null // 轮廓数据指向保留索引0
            if (filter && (glyf == null)) {
                contentArray[index] = ""
                return@forEachIndexed
            }
            // 使用轮廓数据反查Unicode
            val code = correctQueryTTF.getUnicodeByGlyf(glyf)
            if (code != 0) {
                intArray[0] = code
                contentArray[index] = String(intArray, 0, 1)
            }
        }
        return contentArray.joinToString("")
    }

    /**
     * 按字形轮廓映射修复字体混淆文本；任一字体解析器为空时原样返回。
     * @param text 包含错误字体的内容
     * @param errorQueryTTF 错误的字体
     * @param correctQueryTTF 正确的字体
     */
    fun replaceFont(
        text: String,
        errorQueryTTF: QueryTTF?,
        correctQueryTTF: QueryTTF?
    ): String {
        return replaceFont(text, errorQueryTTF, correctQueryTTF, false)
    }


    /**
     * 将匹配到的章节标题数字转换为阿拉伯数字，并拼接匹配的前后部分。
     * 输入为 null 时返回 null；未匹配章节数字模式时原样返回。
     */
    @JavascriptInterface
    fun toNumChapter(s: String?): String? {
        s ?: return null
        val matcher = AppPattern.titleNumPattern.matcher(s)
        if (matcher.find()) {
            val intStr = StringUtils.stringToInt(matcher.group(2))
            return "${matcher.group(1)}${intStr}${matcher.group(3)}"
        }
        return s
    }


    /**
     * 将 URL 字符串包装为脚本可用的 JsURL 对象。
     */
    fun toURL(urlStr: String): JsURL {
        return JsURL(urlStr)
    }

    /**
     * 根据可选基准地址构造 JsURL，具体解析交给 JsURL。
     */
    fun toURL(url: String, baseUrl: String? = null): JsURL {
        return JsURL(url, baseUrl)
    }

    /**
     * 显示带源标识和规则位置的短时提示；缺少 TOAST 权限时直接返回。
     */
    fun toast(msg: Any?) {
        if (!ScriptPermissionPolicy.check(ScriptPermission.TOAST)) return
        rhinoContextOrNull?.ensureActive()
        val source = getSource()
        val (ruleType, ruleLine) = extractRuleInfo()
        val toastContext = ToastContext(
            sourceName = getTag(),
            sourceType = when (source) {
                is BookSource -> ToastSourceType.BOOK
                is RssSource -> ToastSourceType.RSS
                else -> null
            },
            ruleType = ruleType,
            ruleLine = ruleLine
        )
        appCtx.toastOnUi("${getTag()}: ${msg.toString()}", toastContext)
    }

    /**
     * 显示较长时间的提示；缺少 TOAST 权限时不显示，缺少 LONG_TOAST 时降级为短提示。
     */
    fun longToast(msg: Any?) {
        if (!ScriptPermissionPolicy.check(ScriptPermission.TOAST)) return
        if (!ScriptPermissionPolicy.check(ScriptPermission.LONG_TOAST)) {
            toast(msg)
            return
        }
        rhinoContextOrNull?.ensureActive()
        val source = getSource()
        val (ruleType, ruleLine) = extractRuleInfo()
        val toastContext = ToastContext(
            sourceName = getTag(),
            sourceType = when (source) {
                is BookSource -> ToastSourceType.BOOK
                is RssSource -> ToastSourceType.RSS
                else -> null
            },
            ruleType = ruleType,
            ruleLine = ruleLine
        )
        appCtx.longToastOnUi("${getTag()}: ${msg.toString()}", toastContext)
    }

    /**
     * 从 ThreadLocal 和 Rhino 调试器中提取规则类型和行号。
     * 规则类型来自 [AnalyzeRule.currentRuleTypeThreadLocal]（由 evalJS 设置），
     * 行号来自 [extractJsLineNumber]（由 Rhino DebugFrame 追踪）。
     */
    private fun extractRuleInfo(): Pair<ToastRuleType?, Int?> {
        // 从 ThreadLocal 获取规则类型字符串（SEARCH/EXPLORE/TOC/CONTENT 等）
        val ruleTypeStr = AnalyzeRule.currentRuleTypeThreadLocal.get()
        val ruleType = when (ruleTypeStr) {
            "SEARCH" -> ToastRuleType.SEARCH
            "EXPLORE" -> ToastRuleType.EXPLORE
            "BOOK_INFO" -> ToastRuleType.BOOK_INFO
            "TOC" -> ToastRuleType.TOC
            "CONTENT" -> ToastRuleType.CONTENT
            "RSS_INFO" -> ToastRuleType.RSS_INFO
            "RSS_ARTICLE" -> ToastRuleType.RSS_ARTICLE
            "RSS_CONTENT" -> ToastRuleType.RSS_CONTENT
            else -> null
        }
        
        val ruleLine = extractJsLineNumber()
        
        return Pair(ruleType, ruleLine)
    }

    /**
     * 从 Rhino 调试器获取当前脚本执行行号。
     * [RhinoDebugAdapter] 在每行执行时更新 [RhinoContext.currentScriptLine]，
     * 替代了之前解析堆栈字符串的不可靠方案。
     */
    private fun extractJsLineNumber(): Int? {
        // rhinoContextOrNull 在 Rhino 脚本执行期间非 null，currentScriptLine 由 DebugFrame.onLineChange 维护
        val line = rhinoContextOrNull?.currentScriptLine ?: return null
        return if (line > 0) line else null
    }

    /**
     * 输出源调试日志和应用调试日志，并原样返回 msg，便于脚本链式调试。
     */
    fun log(msg: Any?): Any? {
        rhinoContextOrNull?.ensureActive()
        getSource()?.let {
            Debug.log(it.getKey(), msg.toString())
        } ?: Debug.log(msg.toString())
        AppLog.putDebug("${getTag() ?: "源"}调试输出: $msg")
        return msg
    }

    /**
     * 输出对象类型
     */
    fun logType(any: Any?) {
        if (any == null) {
            log("null")
        } else {
            log(any.javaClass.name)
        }
    }

    /**
     * 生成UUID
     */
    @JavascriptInterface
    fun randomUUID(): String {
        return UUID.randomUUID().toString()
    }

    @JavascriptInterface
    fun androidId(): String {
        return AppConst.androidId
    }

    @JavascriptInterface
    fun openUrl(url: String) {
        openUrl(url, null)
    }

    /**
     * 打开应用跳转或网页；URL 的 String.length 必须小于 65536。
     * legado:// 和 yuedu:// 直接进入在线导入，其余地址进入确认页且要求当前源非空。
     * @param mimeType 传给确认页的可选 MIME 类型。
     */
    @JavascriptInterface
    fun openUrl(url: String, mimeType: String? = null) {
        require(url.length < 64 * 1024) { "openUrl parameter url too long" }
        rhinoContextOrNull?.ensureActive()
        if (url.startsWith("legado://") || url.startsWith("yuedu://")) {
            appCtx.startActivity<OnLineImportActivity> {
                data = url.toUri()
            }
            return
        }
        val source = getSource() ?: throw NoStackTraceException("openUrl source cannot be null")
        appCtx.startActivity<OpenUrlConfirmActivity> {
            putExtra("uri", url)
            putExtra("mimeType", mimeType)
            putExtra("sourceOrigin", source.getKey())
            putExtra("sourceName", source.getTag())
            putExtra("sourceType", source.getSourceType())
        }
    }

    /**
     * 将当前阅读配置序列化为 JSON 文本。
     */
    @JavascriptInterface
    fun getReadBookConfig(): String {
        return GSON.toJson(ReadBookConfig.durConfig)
    }

    /**
     * 将当前阅读配置转换为供脚本访问的映射。
     */
    fun getReadBookConfigMap(): Map<String, Any> {
        return ReadBookConfig.durConfig.toMap()
    }

    /**
     * 返回配置中的主题模式字符串；未设置时返回 "0"。
     */
    @JavascriptInterface
    fun getThemeMode(): String {
        return AppConfig.themeMode ?: "0"
    }

    /**
     * 将当前主题配置序列化为 JSON 文本。
     */
    @JavascriptInterface
    fun getThemeConfig(): String {
        val themeConfig = ThemeConfig.getDurConfig(appCtx)
        return GSON.toJson(themeConfig)
    }

    /**
     * 将当前主题配置转换为映射，保留可为空的配置值。
     */
    fun getThemeConfigMap(): Map<String, Any?> {
        return ThemeConfig.getDurConfig(appCtx).toMap()
    }

}

/**
 * 书源脚本的 JSON 字符串请求头重载，解析失败时按无额外请求头处理。
 * 不放进 [JsExtensions]，以免与 WebView 桥接中返回字符串的同名方法冲突。
 */
@Keep
@Suppress("unused")
interface JsHttpExtensions : JsExtensions {
    /** 解析请求头后沿用 Map 版 GET 的请求策略。 */
    fun get(urlStr: String, header: String?): Connection.Response =
        get(urlStr, parseJsHeaderMap(header))

    /** 解析请求头后沿用 Map 版 HEAD 的请求策略。 */
    fun head(urlStr: String, header: String?): Connection.Response =
        head(urlStr, parseJsHeaderMap(header))

    /** 仅解析请求头，原样传递 POST 请求体。 */
    fun post(urlStr: String, body: String, header: String?): Connection.Response =
        post(urlStr, body, parseJsHeaderMap(header))
}

private fun parseJsHeaderMap(header: String?): Map<String, String> {
    if (header.isNullOrBlank()) return emptyMap()
    return GSON.fromJsonObject<Map<String, String>>(header).getOrNull().orEmpty()
}
