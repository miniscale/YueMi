package io.legado.app.ui.widget.dialog

import android.annotation.SuppressLint
import android.app.Dialog
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.net.http.SslError
import android.os.Build
import android.os.Bundle
import android.util.Base64
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.ConsoleMessage
import android.webkit.SslErrorHandler
import android.webkit.URLUtil
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.annotation.Keep
import androidx.appcompat.app.AppCompatActivity
import androidx.core.net.toUri
import androidx.fragment.app.FragmentManager
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import io.legado.app.R
import io.legado.app.constant.AppConst
import io.legado.app.constant.AppLog
import io.legado.app.data.appDb
import io.legado.app.data.entities.BaseSource
import io.legado.app.databinding.DialogWebViewBinding
import io.legado.app.help.WebCacheManager
import io.legado.app.help.config.AppConfig
import io.legado.app.help.webView.PooledWebView
import io.legado.app.help.webView.WebJsExtensions
import io.legado.app.help.webView.WebViewPool
import io.legado.app.model.analyzeRule.AnalyzeUrl
import io.legado.app.ui.association.OnLineImportActivity
import io.legado.app.utils.invisible
import io.legado.app.utils.keepScreenOn
import io.legado.app.utils.longSnackbar
import io.legado.app.utils.openUrl
import io.legado.app.utils.setLayout
import io.legado.app.utils.startActivity
import io.legado.app.utils.toastOnUi
import io.legado.app.utils.viewbindingdelegate.viewBinding
import io.legado.app.utils.visible
import kotlinx.coroutines.launch
import androidx.core.view.size
import io.legado.app.constant.AppConst.imagePathKey
import io.legado.app.exception.NoStackTraceException
import io.legado.app.help.coroutine.Coroutine
import io.legado.app.lib.theme.EInkRender
import io.legado.app.help.http.newCallResponse
import io.legado.app.help.http.newCallResponseBody
import io.legado.app.help.http.okHttpClient
import io.legado.app.help.http.text
import io.legado.app.help.webView.WebJsExtensions.Companion.JS_URL
import io.legado.app.help.webView.WebJsExtensions.Companion.nameUrl
import io.legado.app.help.webView.WebViewPool.BLANK_HTML
import io.legado.app.help.webView.WebViewPool.DATA_HTML
import io.legado.app.lib.dialogs.SelectItem
import io.legado.app.lib.dialogs.selector
import io.legado.app.model.Download
import io.legado.app.ui.file.HandleFileContract
import io.legado.app.utils.ACache
import io.legado.app.utils.GSON
import io.legado.app.utils.fromJsonObject
import io.legado.app.utils.get
import io.legado.app.utils.writeBytes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.ByteArrayInputStream
import java.net.URLDecoder
import java.util.Date
import androidx.core.graphics.createBitmap

class BottomWebViewDialog() :
    BottomSheetDialogFragment(R.layout.dialog_web_view),
    WebJsExtensions.Callback {

    constructor(
        sourceKey: String,
        bookType: Int,
        url: String,
        html: String? = null,
        preloadJs: String? = null,
        config: String? = null,
        title: String? = null,
    ) : this() {
        arguments = Bundle().apply {
            putString("sourceKey", sourceKey)
            putInt("bookType", bookType)
            putString("url", url)
            putString("html", html)
            putString("preloadJs", preloadJs)
            putString("config", config)
            putString("title", title)
        }
    }

    private val binding by viewBinding(DialogWebViewBinding::bind)
    private val bottomSheet by lazy {
        dialog?.findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)
    }
    private val behavior by lazy {
        bottomSheet?.let { sheet ->
            BottomSheetBehavior.from(sheet)
        }
    }
    private val displayMetrics by lazy { resources.displayMetrics }
    private val selectImageDir = registerForActivityResult(HandleFileContract()) {
        it.uri?.let { uri ->
            ACache.get().put(imagePathKey, uri.toString())
            saveImage(it.value, uri)
        }
    }
    private lateinit var pooledWebView: PooledWebView
    private lateinit var currentWebView: WebView
    private var source: BaseSource? = null
    private var preloadJs: String? = null
    private var isFullScreen = false
    private var customWebViewCallback: WebChromeClient.CustomViewCallback? = null
    private var originOrientation: Int? = null
    private var needClearHistory = true
    private var headerMap: Map<String, String> = emptyMap()
    private var templatePolicy = io.legado.app.help.webView.BottomTemplateBridgePolicy(false)
    private var templateBridgeInstalled = false
    private var templateGeneration = 0
    private val configUpdates = Mutex()

    /** 只允许软件显式提供的模板使用原生能力，网络响应不自动升级为受信模板。 */
    private fun installTemplateBridge(bookType: Int) {
        if (!androidx.webkit.WebViewFeature.isFeatureSupported(androidx.webkit.WebViewFeature.WEB_MESSAGE_LISTENER)) {
            activity?.toastOnUi(R.string.browser_secure_bridge_unavailable)
            templatePolicy.revoke()
            return
        }
        val source = source ?: return
        val hostActivity = activity as? AppCompatActivity ?: return
        val extensions = WebJsExtensions(source, hostActivity, currentWebView, bookType,
            callback = this, host = io.legado.app.ui.web.ActivityScriptBridgeHost(hostActivity, source, bookType))
        val generation = ++templateGeneration
        androidx.webkit.WebViewCompat.addWebMessageListener(currentWebView, "legadoRssBridge",
            setOf(io.legado.app.help.webView.BottomTemplateBridgePolicy.ORIGIN)) {
                webView, message, origin, mainFrame, reply ->
            if (!templatePolicy.allows(webView.url, origin.toString(), mainFrame)) return@addWebMessageListener
            runCatching {
                val text = message.data ?: return@addWebMessageListener
                require(text.length <= 1024 * 1024)
                val request = org.json.JSONObject(text)
                val id = request.get("id") as? String ?: error("id 必须为字符串")
                val method = request.get("method") as? String ?: error("method 必须为字符串")
                require(id.length in 1..128 && method.length in 1..64)
                val args = request.getJSONArray("args")
                require(args.length() <= 6)
                val params = Array<String?>(args.length()) { i ->
                    if (args.isNull(i)) null else (args.get(i) as? String ?: error("参数必须为字符串"))
                }
                extensions.requestFromBottomTemplate(method, params) { success, data ->
                    if (generation == templateGeneration &&
                        templatePolicy.allows(webView.url, origin.toString(), mainFrame)) {
                        reply.postMessage(org.json.JSONObject().put("id", id).put("success", success)
                            .put("data", data.toString()).toString())
                    }
                }
            }.onFailure { AppLog.put("底部网页安全通道请求失败", it) }
        }
        templateBridgeInstalled = true
    }

    override fun onAttach(context: Context) {
        super.onAttach(context)
        pooledWebView = WebViewPool.acquire(context)
        currentWebView = pooledWebView.realWebView
    }

    @Suppress("DEPRECATION")
    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val dialog = super.onCreateDialog(savedInstanceState)
        dialog.window?.let { window ->
            window.decorView.systemUiVisibility = activity?.window?.decorView?.systemUiVisibility ?: 0
            window.addFlags(WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS)
        }
        return dialog
    }

    override fun onStart() {
        super.onStart()
        setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        // 墨水屏渲染：弹窗是独立窗口，Activity 内容根那层盖不到。本类不是 BaseDialogFragment
        // （走的是 BottomSheet），没有那套统一处理，这里自己补一层灰阶
        EInkRender.applyRootLayer(dialog?.window?.findViewById(android.R.id.content))
    }

    override fun show(manager: FragmentManager, tag: String?) {
        kotlin.runCatching {
            manager.beginTransaction().remove(this).commit()
            super.show(manager, tag)
        }.onFailure {
            AppLog.put("显示对话框失败 tag:$tag", it)
        }
    }

    private fun setConfig(config: Config, first: Boolean = false) {
        if (!isAdded || context == null) {
            throw CancellationException("底部弹窗已关闭")
        }
        behavior?.let { behavior ->
            config.state?.let { behavior.state = it }
            config.peekHeight?.let { behavior.peekHeight = it }
            config.isHideable?.let { behavior.isHideable = it }
            config.skipCollapsed?.let { behavior.skipCollapsed = it }
            config.setHalfExpandedRatio?.let { behavior.setHalfExpandedRatio(it) }
            config.setExpandedOffset?.let { behavior.setExpandedOffset(it) }
            config.setFitToContents?.let { behavior.setFitToContents(it) }
            config.isDraggable?.let { behavior.isDraggable = it }
            config.isDraggableOnNestedScroll?.let { behavior.isDraggableOnNestedScroll = it }
            config.significantVelocityThreshold?.let { behavior.significantVelocityThreshold = it }
            config.hideFriction?.let { behavior.hideFriction = it }
            config.maxWidth?.let { behavior.maxWidth = it }
            config.maxHeight?.let { behavior.maxHeight = it }
            config.isGestureInsetBottomIgnored?.let { behavior.isGestureInsetBottomIgnored = it }
            config.setUpdateImportantForAccessibilityOnSiblings?.let {
                behavior.setUpdateImportantForAccessibilityOnSiblings(it)
            }
        }

        config.expandedCornersRadius?.let {
            val radius = TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP,
                it,
                displayMetrics,
            )
            bottomSheet?.let { sheet ->
                if (radius > 0) {
                    sheet.backgroundTintList = null
                    val shapeDrawable =
                        android.graphics.drawable.GradientDrawable().apply {
                            cornerRadius = 0f
                            cornerRadii = floatArrayOf(
                                radius,
                                radius,
                                radius,
                                radius,
                                0f,
                                0f,
                                0f,
                                0f,
                            )
                        }
                    sheet.background = shapeDrawable
                    sheet.clipToOutline = true
                    if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.S_V2) {
                        currentWebView.outlineProvider =
                            object : android.view.ViewOutlineProvider() {
                                override fun getOutline(
                                    view: View,
                                    outline: android.graphics.Outline,
                                ) {
                                    outline.setRoundRect(0, 0, view.width, view.height, radius)
                                }
                            }
                        currentWebView.clipToOutline = true
                        binding.customWebView.outlineProvider =
                            object : android.view.ViewOutlineProvider() {
                                override fun getOutline(
                                    view: View,
                                    outline: android.graphics.Outline,
                                ) {
                                    outline.setRoundRect(0, 0, view.width, view.height, radius)
                                }
                            }
                        binding.customWebView.clipToOutline = true
                    }
                } else { // 取消圆角
                    sheet.backgroundTintList = null
                    sheet.background = null
                    sheet.clipToOutline = false
                    if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.S_V2) {
                        currentWebView.outlineProvider = null
                        currentWebView.clipToOutline = false
                        binding.customWebView.outlineProvider = null
                        binding.customWebView.clipToOutline = false
                    }
                }
            }
        }

        dialog?.let { dialog ->
            config.backgroundDimAmount?.let { amount ->
                dialog.window?.setDimAmount(amount)
            }
            config.shouldDimBackground?.let { shouldDim ->
                if (!shouldDim) {
                    dialog.window?.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
                }
            }
            config.dismissOnTouchOutside?.let { touchOutside ->
                isCancelable = touchOutside
            }
            config.hardwareAccelerated?.let { hwAccel ->
                if (hwAccel) {
                    dialog.window?.addFlags(WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED)
                }
            }
        }

        currentWebView.let { webView ->
            config.webViewInitialScale?.let { scale ->
                webView.settings.apply {
                    loadWithOverviewMode = true
                    useWideViewPort = true
                    textZoom = scale
                }
            }
            config.webViewCacheMode?.let { cacheMode ->
                webView.settings.cacheMode = cacheMode
            }
            config.isNestedScrollingEnabled?.let { enabled ->
                webView.isNestedScrollingEnabled = enabled
            }
        }

        bottomSheet?.let { sheet ->
            val params = sheet.layoutParams
            var hasChanged = false
            config.widthPercentage?.let { percentage ->
                if (percentage in 0.0..1.0) {
                    val width = (displayMetrics.widthPixels * percentage).toInt()
                    params.width = width
                    hasChanged = true
                }
            }

            val dialogHeight = config.dialogHeight ?: if (first) -1 else null
            dialogHeight?.let { height ->
                params.height = height
                hasChanged = true
            }
            config.heightPercentage?.let { percentage ->
                if (percentage in 0.0..1.0) {
                    val height = (displayMetrics.heightPixels * percentage).toInt()
                    params.height = height
                    // 同时更新peekHeight和最大高度
                    if (config.peekHeight == null) {
                        behavior?.peekHeight = height
                    }
                    if (config.maxHeight == null) {
                        behavior?.maxHeight = height
                    }
                    hasChanged = true
                }
            }
            if (hasChanged) {
                sheet.layoutParams = params
            }
        }

        config.responsiveBreakpoint?.let { breakpoint ->
            val screenWidth = displayMetrics.widthPixels
            if (screenWidth < breakpoint) {
                // 移动端布局（小屏幕）设置
                behavior?.peekHeight = config.peekHeight ?: 300
                config.widthPercentage?.let { percentage ->
                    if (percentage > 0.8f) {
                        // 小屏幕上最大宽度限制
                        val maxWidth = (screenWidth * 0.9).toInt()
                        behavior?.maxWidth = maxWidth
                    }
                }
            } else {
                // 平板/大屏幕布局设置
                behavior?.peekHeight = config.peekHeight ?: 400
                config.widthPercentage?.let { percentage ->
                    if (percentage < 0.6f) {
                        // 大屏幕上居中显示
                        bottomSheet?.layoutParams?.width =
                            (screenWidth * percentage).toInt()
                        (bottomSheet?.layoutParams as? FrameLayout.LayoutParams)?.gravity =
                            Gravity.CENTER_HORIZONTAL
                    }
                }
            }
        }

        val scrollNoDraggable = config.scrollNoDraggable ?: if (first) true else null
        scrollNoDraggable?.let {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                if (it) {
                    currentWebView.setOnScrollChangeListener { _, _, scrollY, _, _ ->
                        behavior?.isDraggable = scrollY == 0
                    }
                } else {
                    currentWebView.setOnScrollChangeListener(null)
                }
            }
        }

        val longClickSaveImg = config.longClickSaveImg ?: if (first) true else null
        longClickSaveImg?.let {
            if (it) {
                setLongClickSaveImg()
            } else {
                currentWebView.setOnLongClickListener(null)
            }
        }
    }

    private fun setLongClickSaveImg() {
        currentWebView.setOnLongClickListener {
            val hitTestResult = currentWebView.hitTestResult
            if (hitTestResult.type == WebView.HitTestResult.IMAGE_TYPE ||
                hitTestResult.type == WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE
            ) {
                hitTestResult.extra?.let { webPic ->
                    requireContext().selector(
                        arrayListOf(
                            SelectItem(getString(R.string.action_save), "save"),
                            SelectItem(getString(R.string.select_folder), "selectFolder"),
                        ),
                    ) { _, charSequence, _ ->
                        when (charSequence.value) {
                            "save" -> saveImage(webPic)
                            "selectFolder" -> selectSaveFolder(null)
                        }
                    }
                    return@setOnLongClickListener true
                }
            }
            return@setOnLongClickListener false
        }
        currentWebView.setDownloadListener { url, _, contentDisposition, _, _ ->
            var fileName = URLUtil.guessFileName(url, contentDisposition, null)
            fileName = URLDecoder.decode(fileName, "UTF-8")
            currentWebView.longSnackbar(fileName, getString(R.string.action_download)) {
                Download.start(requireContext(), url, fileName, currentWebView.url)
            }
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        view.setBackgroundColor(0)
        arguments?.getString("title")?.takeIf { it.isNotBlank() }?.let { title ->
            binding.tvTitle.text = title
            binding.tvTitle.visible()
        }
        binding.webViewContainer.addView(currentWebView)
        // IO 操作可能在视图销毁后才完成；仅通过可取消的主线程上下文更新状态，
        // 避免重新写入已清理的字段或访问已归还池中的 WebView。
        viewLifecycleOwner.lifecycleScope.launch(IO) {
            val args = arguments
            if (args == null) {
                withContext(Dispatchers.Main) { dismiss() }
                return@launch
            }
            val sourceKey = args.getString("sourceKey") ?: return@launch
            val url = args.getString("url") ?: return@launch
            kotlin.runCatching {
                val loadedSource = appDb.bookSourceDao.getBookSource(sourceKey)
                    ?: appDb.rssSourceDao.getByKey(sourceKey)
                if (loadedSource == null) {
                    withContext(Dispatchers.Main) {
                        activity?.toastOnUi("no find source")
                        dismiss()
                    }
                    return@launch
                }
                val initialPreloadJs = args.getString("preloadJs")
                withContext(Dispatchers.Main) {
                    source = loadedSource
                    preloadJs = initialPreloadJs
                }
                args.getString("config")?.let { json ->
                    try {
                        GSON.fromJsonObject<Config>(json).getOrThrow().let { config ->
                            withContext(Dispatchers.Main) {
                                setConfig(config, true)
                            }
                        }
                        true
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        AppLog.put("config err", e)
                        null
                    }
                } ?: run {
                    withContext(Dispatchers.Main) {
                        bottomSheet?.let { sheet ->
                            val layoutParams = sheet.layoutParams
                            layoutParams.height = ViewGroup.LayoutParams.MATCH_PARENT
                            sheet.layoutParams = layoutParams
                        }
                        setLongClickSaveImg()
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                            currentWebView.setOnScrollChangeListener { _, _, scrollY, _, _ ->
                                behavior?.isDraggable = scrollY == 0
                            }
                        }
                    }
                }
                val analyzeUrl =
                    AnalyzeUrl(url, source = loadedSource, coroutineContext = coroutineContext)
                val htmlArg = args.getString("html")
                val spliceHtml = if (htmlArg == null && analyzeUrl.isSimpleGetRequest()) {
                    null
                } else {
                    val html = htmlArg ?: analyzeUrl.getStrResponseAwait().body
                    if (html.isNullOrEmpty()) {
                        throw NoStackTraceException("html is NullOrEmpty")
                    }
                    if (initialPreloadJs.isNullOrEmpty() || htmlArg != null) {
                        html
                    } else {
                        val headIndex = html.indexOf("<head", ignoreCase = true)
                        if (headIndex >= 0) {
                            val closingHeadIndex = html.indexOf('>', startIndex = headIndex)
                            if (closingHeadIndex >= 0) {
                                val insertPos = closingHeadIndex + 1
                                StringBuilder(html).insert(insertPos, JS_URL).toString()
                            } else {
                                JS_URL + html
                            }
                        } else {
                            JS_URL + html
                        }
                    }
                }
                val bookType = args.getInt("bookType", 0)
                withContext(Dispatchers.Main) {
                    headerMap = analyzeUrl.headerMap
                    currentWebView.onResume() // 缓存库拿的需要激活
                    initWebView(analyzeUrl.url, spliceHtml, analyzeUrl.headerMap, bookType)
                    currentWebView.clearHistory()
                }
            }.onFailure {
                if (it is CancellationException) throw it
                coroutineContext.ensureActive()
                withContext(Dispatchers.Main) {
                    currentWebView.resumeTimers()
                    currentWebView.onResume()
                    currentWebView.loadDataWithBaseURL(
                        url,
                        it.stackTraceToString(),
                        "text/html",
                        "utf-8",
                        url,
                    )
                    currentWebView.clearHistory()
                }
            }
        }
        dialog?.setOnKeyListener { _, keyCode, event ->
            if (keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP) {
                if (binding.customWebView.size > 0) { // 网页全屏
                    customWebViewCallback?.onCustomViewHidden()
                    return@setOnKeyListener true
                }
                if (currentWebView.canGoBack()) {
                    val list = currentWebView.copyBackForwardList()
                    val size = list.size
                    if (size == 1) {
                        dismiss()
                        return@setOnKeyListener true
                    }
                    val currentIndex = list.currentIndex
                    val currentItem = list.currentItem
                    val currentUrl = currentItem?.originalUrl ?: BLANK_HTML
                    val currentTitle = currentItem?.title
                    var steps = 1
                    for (i in currentIndex - 1 downTo 0) {
                        val item = list.getItemAtIndex(i)
                        val itemUrl = item.originalUrl
                        if (itemUrl == BLANK_HTML) {
                            dismiss()
                            return@setOnKeyListener true
                        }
                        if (itemUrl != currentUrl || currentTitle != item.title) {
                            break
                        }
                        if (currentUrl == DATA_HTML) {
                            break
                        }
                        steps++
                    }
                    if (steps == size) {
                        dismiss()
                        return@setOnKeyListener true
                    }
                    currentWebView.goBackOrForward(-steps)
                    return@setOnKeyListener true
                }
                dismiss()
                return@setOnKeyListener true
            }
            false
        }
    }

    private fun initWebView(
        url: String,
        html: String?,
        headerMap: HashMap<String, String>,
        bookType: Int,
    ) {
        currentWebView.webChromeClient = CustomWebChromeClient()
        // 池中实例可能来自旧桥宿主；先撤掉历史名称，远程页不能继承原生对象。
        listOf(WebJsExtensions.nameJava, WebJsExtensions.nameSource,
            WebJsExtensions.nameCache, WebJsExtensions.nameBasic).forEach {
            currentWebView.removeJavascriptInterface(it)
        }
        currentWebView.webViewClient = CustomWebViewClient()
        currentWebView.settings.userAgentString = headerMap.get(AppConst.UA_NAME, true)
        val inlineTemplate = arguments?.getString("html") != null
        templatePolicy = io.legado.app.help.webView.BottomTemplateBridgePolicy(inlineTemplate)
        if (inlineTemplate && html != null) {
            installTemplateBridge(bookType)
            val base = url.replace("&", "&amp;").replace("\"", "&quot;").replace("<", "&lt;")
            val script = "(function(){" + WebJsExtensions.BOTTOM_TEMPLATE_INJECTION + "\n})();\n" +
                "(function(){\n" + preloadJs.orEmpty() + "\n})();"
            val safeScript = Regex("(?i)</script").replace(script) { "<\\/script" }
            val content = io.legado.app.help.webView.LocalHtmlBridgePolicy.protect(
                "<base href=\"$base\"><script>$safeScript</script>" + html)
            val page = io.legado.app.help.webView.BottomTemplateBridgePolicy.PAGE
            currentWebView.loadDataWithBaseURL(page, content, "text/html", "utf-8", page)
        } else if (html == null) {
            currentWebView.loadUrl(url, headerMap)
        } else {
            currentWebView.loadDataWithBaseURL(url, html, "text/html", "utf-8", url)
        }
    }

    private fun saveImage(webPic: String) {
        val path = ACache.get().getAsString(imagePathKey)
        if (path.isNullOrEmpty()) {
            selectSaveFolder(webPic)
        } else {
            saveImage(webPic, path.toUri())
        }
    }

    private fun selectSaveFolder(webPic: String?) {
        val default = arrayListOf<SelectItem<Int>>()
        val path = ACache.get().getAsString(imagePathKey)
        if (!path.isNullOrEmpty()) {
            default.add(SelectItem(path, -1))
        }
        selectImageDir.launch {
            otherActions = default
            value = webPic
        }
    }

    private fun saveImage(webPic: String?, uri: Uri) {
        webPic ?: return
        Coroutine.async(lifecycleScope) {
            val fileName = "${AppConst.fileNameFormat.format(Date(System.currentTimeMillis()))}.jpg"
            val byteArray = webData2bitmap(webPic) ?: throw NoStackTraceException("NULL")
            uri.writeBytes(requireContext(), fileName, byteArray)
        }.onError {
            ACache.get().remove(imagePathKey)
            context?.toastOnUi("保存图片失败:${it.localizedMessage}")
        }.onSuccess {
            context?.toastOnUi("保存成功")
        }
    }

    private suspend fun webData2bitmap(data: String): ByteArray? = if (URLUtil.isValidUrl(data)) {
        okHttpClient.newCallResponseBody {
            url(data)
            headerMap.forEach { (key, value) ->
                addHeader(key, value)
            }
        }.bytes()
    } else {
        Base64.decode(data.split(",").toTypedArray()[1], Base64.DEFAULT)
    }

    override fun onDestroyView() {
        customWebViewCallback?.onCustomViewHidden()
        templatePolicy.revoke()
        templateGeneration++
        if (templateBridgeInstalled) {
            androidx.webkit.WebViewCompat.removeWebMessageListener(currentWebView, "legadoRssBridge")
            templateBridgeInstalled = false
        }
        // 断开 Dialog key listener 到 Fragment/书源的额外引用；WebView 回调由 Pool.release 清理。
        // OEM observer 仍可能经 Dialog.mOwnerActivity 保留 Activity，本地清理不覆盖该框架链。
        dialog?.setOnKeyListener(null)
        customWebViewCallback = null
        source = null
        preloadJs = null
        headerMap = emptyMap()
        WebViewPool.release(pooledWebView)
        originOrientation?.let {
            activity?.requestedOrientation = it
        }
        super.onDestroyView()
    }

    override fun upConfig(config: String, reply: (Boolean, String) -> Unit) {
        // 旧接口也可能在视图销毁后到达，不能再访问已归还池的 WebView。
        val scope = viewLifecycleOwnerLiveData.value?.lifecycleScope ?: return
        scope.launchBottomConfigUpdate(configUpdates, config, reply) { setConfig(it) }
    }

    @Keep
    data class Config(
        // 底部弹窗状态相关配置
        var state: Int? = null, // 设置弹窗的初始状态： 3 STATE_EXPANDED(展开) 、 4 STATE_COLLAPSED(折叠) 、 5 STATE_HIDDEN(隐藏) 、 6 STATE_HALF_EXPANDED(半展开)
        var peekHeight: Int? = null, // 设置折叠状态下的高度（像素）
        var isHideable: Boolean? = null, // 设置弹窗是否可以通过向下拖拽隐藏
        var skipCollapsed: Boolean? = null, // 设置是否跳过折叠状态，下滑对话框时直接关闭
        var setHalfExpandedRatio: Float? = null, // 设置半展开状态的比例（0.0-1.0），相对于父容器的高度
        var setExpandedOffset: Int? = null, // 设置完全展开状态时顶部距离父容器顶部的偏移量（像素）
        var setFitToContents: Boolean? = null, // 设置展开时的高度计算方式true（默认值）自适应内容、false 固定比例

        // 交互行为相关配置
        var isDraggable: Boolean? = null, // 设置弹窗是否可以通过拖拽交互
        var isDraggableOnNestedScroll: Boolean? = null, // 是否允许webview滚动控制折叠展开  默认值为true允许
        var significantVelocityThreshold: Int? = null, // 设置判定为快速滑动的速度阈值（像素/秒）
        var hideFriction: Float? = null, // 设置隐藏时的摩擦系数，影响拖拽回弹效果（0.0-1.0）

        // 视觉和布局相关配置
        var maxWidth: Int? = null, // 设置弹窗的最大宽度（像素）
        var maxHeight: Int? = null, // 设置弹窗的最大高度（像素）
        var isGestureInsetBottomIgnored: Boolean? = null, // 是否忽略系统手势区域（如下方的导航条）
        var expandedCornersRadius: Float? = null, // 展开状态的圆角半径

        // 无障碍功能相关配置
        var setUpdateImportantForAccessibilityOnSiblings: Boolean? = null, // 设置是否在弹窗展开时更新兄弟视图的无障碍重要性

        // 背景相关配置
        var backgroundDimAmount: Float? = null, // 背景遮罩透明度（0.0-1.0）
        var shouldDimBackground: Boolean? = null, // 是否显示背景遮罩

        // WebView特定配置
        var webViewInitialScale: Int? = null, // WebView初始缩放比例 默认100
        var webViewCacheMode: Int? = null, // WebView缓存模式： -1 LOAD_DEFAULT 、 1 LOAD_NO_CACHE 、 2 LOAD_CACHE_ONLY 、 3 LOAD_CACHE_ELSE_NETWORK

        // 生命周期配置
        var dismissOnTouchOutside: Boolean? = null, // 点击外部是否关闭弹窗

        // 性能优化配置
        var hardwareAccelerated: Boolean? = null, // 是否启用硬件加速
        var isNestedScrollingEnabled: Boolean? = null, // 是否启用嵌套滚动

        // 响应式设计相关配置
        var widthPercentage: Float? = null, // 弹窗宽度占屏幕宽度的百分比（0.0-1.0）
        var heightPercentage: Float? = null, // 弹窗高度占屏幕高度的百分比（0.0-1.0）
        var responsiveBreakpoint: Int? = null, // 响应式断点（像素），小于此宽度时使用移动端布局
        var dialogHeight: Int? = null, // 弹窗高度（像素），默认为-1（父容器最大高度）、-2（最大内容高度）

        // 阅读功能自定义配置
        var longClickSaveImg: Boolean? = null, // 是否启用长按图片保存功能，默认启用
        var scrollNoDraggable: Boolean? = null, // 网页有滚动时禁止对话框拖拽，默认启用
    )

    inner class CustomWebChromeClient : WebChromeClient() {
        override fun getDefaultVideoPoster(): Bitmap = super.getDefaultVideoPoster() ?: createBitmap(100, 100)

        override fun onShowCustomView(view: View?, callback: CustomViewCallback?) {
            originOrientation = activity?.requestedOrientation // 先记录原始方向，避免被js控制的影响
            isFullScreen = true
            binding.webViewContainer.invisible()
            binding.customWebView.addView(view)
            customWebViewCallback = callback
            dialog?.keepScreenOn(true)
            behavior?.state = BottomSheetBehavior.STATE_EXPANDED
        }

        override fun onHideCustomView() {
            originOrientation?.let {
                activity?.requestedOrientation = it
                originOrientation = null
            }
            isFullScreen = false
            binding.webViewContainer.visible()
            binding.customWebView.removeAllViews()
            customWebViewCallback = null
            dialog?.keepScreenOn(false)
        }

        /* 覆盖window.close() */
        override fun onCloseWindow(window: WebView?) {
            dismiss()
        }

        /* 监听网页日志 */
        override fun onConsoleMessage(consoleMessage: ConsoleMessage): Boolean {
            if (!AppConfig.recordLog) return false
            val source = source ?: return false
            val messageLevel = consoleMessage.messageLevel().name
            val message = consoleMessage.message()
            AppLog.put(
                "${source.getTag()}$messageLevel: $message",
                NoStackTraceException("\n${message}\n- Line ${consoleMessage.lineNumber()} of ${consoleMessage.sourceId()}"),
            )
            return true
        }
    }

    inner class CustomWebViewClient : WebViewClient() {
        override fun shouldOverrideUrlLoading(
            view: WebView?,
            request: WebResourceRequest?,
        ): Boolean {
            request?.let {
                if (it.isForMainFrame) templatePolicy.revoke()
                return shouldOverrideUrlLoading(it.url)
            }
            return true
        }

        @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION", "KotlinRedundantDiagnosticSuppress")
        override fun shouldOverrideUrlLoading(view: WebView?, url: String?): Boolean {
            url?.let {
                templatePolicy.revoke()
                return shouldOverrideUrlLoading(it.toUri())
            }
            return true
        }

        override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
            if (needClearHistory) {
                needClearHistory = false
                currentWebView.clearHistory() // 清除历史
            }
            templatePolicy.navigation(url)
            super.onPageStarted(view, url, favicon)
        }

        private fun shouldOverrideUrlLoading(url: Uri): Boolean = when (url.scheme) {
            "http", "https" -> false
            "legado", "yuedu" -> {
                startActivity<OnLineImportActivity> {
                    data = url
                }
                true
            }

            else -> {
                binding.root.longSnackbar(R.string.jump_to_another_app, R.string.confirm) {
                    activity?.openUrl(url)
                }
                true
            }
        }

        override fun onReceivedSslError(
            view: WebView?,
            handler: SslErrorHandler?,
            error: SslError?,
        ) {
            handler?.cancel()
            context?.toastOnUi(getString(R.string.error_load_msg, "SSL"))
        }

        private var jsInjected = false
        override fun shouldInterceptRequest(
            view: WebView,
            request: WebResourceRequest,
        ): WebResourceResponse? {
            val url = request.url.toString()
            // 保留来源永不访问网络，避免页面导航或子框架伪造本地模板。
            if (request.url.host == "legado-bottom-template.invalid") {
                return WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
            }
            if (request.isForMainFrame) {
                if (!preloadJs.isNullOrEmpty()) {
                    jsInjected = false
                    if (url.startsWith("data:text/html;") || request.method == "POST") {
                        return super.shouldInterceptRequest(view, request)
                    }
                    return runBlocking(IO) {
                        getModifiedContentWithJs(url, request) ?: super.shouldInterceptRequest(view, request)
                    }
                }
            } else if (!jsInjected && url == nameUrl) {
                jsInjected = true
                val preloadJs = preloadJs ?: ""
                return WebResourceResponse(
                    "text/javascript",
                    "utf-8",
                    ByteArrayInputStream("(() => {\n$preloadJs\n})();".toByteArray()),
                )
            }
            return super.shouldInterceptRequest(view, request)
        }
        private val webCookieManager by lazy { android.webkit.CookieManager.getInstance() }
        private suspend fun getModifiedContentWithJs(url: String, request: WebResourceRequest): WebResourceResponse? {
            try {
                val cookie = webCookieManager.getCookie(url)
                val res = okHttpClient.newCallResponse {
                    url(url)
                    method(request.method, null)
                    if (!cookie.isNullOrEmpty()) {
                        addHeader("Cookie", cookie)
                    }
                    request.requestHeaders?.forEach { (key, value) ->
                        addHeader(key, value)
                    }
                }
                res.headers("Set-Cookie").forEach { setCookie ->
                    webCookieManager.setCookie(url, setCookie)
                }
                val body = res.body
                val contentType = body.contentType()
                val mimeType = contentType?.toString()?.substringBefore(";") ?: "text/html"
                val charset = contentType?.charset() ?: Charsets.UTF_8
                val charsetSre = charset.name()
                val bodyText = body.text().let { originalText ->
                    val headIndex = originalText.indexOf("<head", ignoreCase = true)
                    if (headIndex >= 0) {
                        val closingHeadIndex = originalText.indexOf('>', startIndex = headIndex)
                        if (closingHeadIndex >= 0) {
                            val insertPos = closingHeadIndex + 1
                            StringBuilder(originalText).insert(insertPos, JS_URL).toString()
                        } else {
                            originalText
                        }
                    } else {
                        originalText
                    }
                }
                return WebResourceResponse(
                    mimeType,
                    charsetSre,
                    ByteArrayInputStream(bodyText.toByteArray(charset)),
                )
            } catch (_: Exception) {
                return null
            }
        }
    }
}

/** 绑定视图作用域：后台解析，回主线程应用后再完成模板的 Promise。 */
internal fun CoroutineScope.launchBottomConfigUpdate(
    updates: Mutex,
    json: String,
    reply: (Boolean, String) -> Unit,
    applyConfig: (BottomWebViewDialog.Config) -> Unit,
) = launch(Dispatchers.Main) {
    val failure = try {
        // 模板可连续发起多次更新，不能让慢解析的旧配置覆盖后来的设置。
        updates.withLock {
            val config = withContext(Dispatchers.Default) {
                GSON.fromJsonObject<BottomWebViewDialog.Config>(json).getOrThrow()
            }
            applyConfig(config)
        }
        null
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        e
    }
    ensureActive()
    if (failure != null) AppLog.put("config err", failure)
    // 页面离开时投递本身也可能失败，不能把它当成配置错误再次应答。
    try {
        if (failure == null) reply(true, "") else reply(false, failure.message ?: "配置更新失败")
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        AppLog.put("底部网页配置应答失败", e)
    }
}
