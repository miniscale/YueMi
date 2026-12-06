package io.legado.app.ui.widget.dialog

import android.os.Build
import android.os.Bundle
import android.graphics.Color
import android.view.View
import android.view.ViewGroup
import android.view.textclassifier.TextClassifier
import android.util.Log
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.ImageButton
import android.widget.TextView
import androidx.core.view.doOnPreDraw
import androidx.fragment.app.setFragmentResultListener
import androidx.lifecycle.lifecycleScope
import com.bumptech.glide.Glide
import io.legado.app.R
import io.legado.app.base.BaseDialogFragment
import io.legado.app.data.repository.debug.DebugEventCenter
import io.legado.app.databinding.DialogTextViewBinding
import io.legado.app.help.CacheManager
import io.legado.app.help.CustomHelpDoc
import io.legado.app.help.CustomHelpDocGroup
import io.legado.app.help.CustomHelpDocManager
import io.legado.app.help.HelpDoc
import io.legado.app.help.HelpDocGroup
import io.legado.app.help.HelpDocManager
import io.legado.app.help.IntentData
import io.legado.app.lib.theme.isDarkTheme
import io.legado.app.lib.theme.primaryColor
import io.legado.app.model.debug.DebugCategory
import io.legado.app.model.debug.DebugEvent
import io.legado.app.model.debug.DebugLevel
import io.legado.app.ui.code.CodeEditActivity
import io.legado.app.constant.Theme
import io.legado.app.utils.applyTint
import io.legado.app.utils.setHtml
import io.legado.app.utils.setLayout
import io.legado.app.utils.setMarkdown
import io.legado.app.utils.showDialogFragment
import io.legado.app.utils.startActivity
import io.legado.app.utils.viewbindingdelegate.viewBinding
import io.legado.app.help.InnerBrowserLinkResolver
import io.noties.markwon.Markwon
import io.noties.markwon.MarkwonConfiguration
import io.noties.markwon.ext.tables.TablePlugin
import io.noties.markwon.html.HtmlPlugin
import io.noties.markwon.image.glide.GlideImagesPlugin
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 文本弹窗，支持显示Markdown、HTML、普通文本
 */
class TextDialog() : BaseDialogFragment(R.layout.dialog_text_view) {
    
    private suspend fun logDebug(msg: String, detail: String? = null) {
        android.util.Log.d("TextDialog", msg)
        DebugEventCenter.emit(
            DebugEvent(
                level = DebugLevel.DEBUG,
                category = DebugCategory.APP,
                message = msg,
                detail = detail,
                dialogName = "TextDialog"
            )
        )
    }
    
    private fun logDebugSync(msg: String, detail: String? = null) {
        android.util.Log.d("TextDialog", msg)
        lifecycleScope.launch {
            DebugEventCenter.emit(
                DebugEvent(
                    level = DebugLevel.DEBUG,
                    category = DebugCategory.APP,
                    message = msg,
                    detail = detail,
                    dialogName = "TextDialog"
                )
            )
        }
    }

    // 显示模式枚举
    enum class Mode {
        MD, HTML, TEXT
    }

    // 普通文本弹窗构造函数
    constructor(
        title: String,
        content: String?,
        mode: Mode = Mode.TEXT,
        time: Long = 0,
        autoClose: Boolean = false
    ) : this() {
        arguments = Bundle().apply {
            putString("title", title)
            putString("content", IntentData.put(content))
            putString("mode", mode.name)
            putLong("time", time)
        }
        isCancelable = false
        this.autoClose = autoClose
    }

    // 帮助文档弹窗构造函数
    constructor(
        title: String,
        content: String?,
        mode: Mode = Mode.TEXT,
        helpDocName: String? = null,
        scrollToLine: Int = 0,
        highlightTerm: String? = null
    ) : this() {
        arguments = Bundle().apply {
            putString("title", title)
            putString("content", IntentData.put(content))
            putString("mode", mode.name)
            putString("helpDocName", helpDocName)
            putInt("scrollToLine", scrollToLine)
            putString("highlightTerm", highlightTerm)
        }
        isHelpMode = helpDocName != null
        currentHelpDoc = helpDocName
    }

    private val binding by viewBinding(DialogTextViewBinding::bind)
    private var time = 0L // 自动关闭倒计时
    private var autoClose: Boolean = false // 倒计时结束后是否自动关闭
    private var isHelpMode: Boolean = false // 是否为帮助文档模式
    private var currentHelpDoc: String? = null // 当前帮助文档文件名
    // 追踪当前显示的内容，切换帮助文档时同步更新，确保打开编辑器时获取的是最新内容
    private var currentContent: String? = null
    private var markwon: Markwon? = null // Markdown渲染器
    private var isUpdatingHelpSelector: Boolean = false

    private var renderJob: Job? = null
    private var renderVersion = 0L
    private var logPages: List<UpdateLogPages.Page> = emptyList()
    private var logPage = 0
    private var firstLogPage = 0
    private var isLoadingLog = false

    companion object {
        /** 只传资源标识，资源读取推迟到弹窗显示后的后台任务。 */
        fun updateLog(title: String) = TextDialog().apply {
            arguments = Bundle().apply {
                putString("title", title)
                putString("mode", Mode.MD.name)
                putString("helpDocName", "updateLog")
                putBoolean("loadUpdateLogAsset", true)
            }
        }

        private const val TAG = "TextDialog"
        private const val CUSTOM_HELP_MANAGE_TITLE = "自定义分组和文件"
    }

    override fun onStart() {
        // 设置弹窗大小为屏幕宽度的MATCH_PARENT，高度为90%
        super.onStart()
        setLayout(ViewGroup.LayoutParams.MATCH_PARENT, 0.9f)
    }

    override fun onFragmentCreated(view: View, savedInstanceState: Bundle?) {
        // 设置工具栏颜色
        binding.toolBar.setBackgroundColor(primaryColor)
        // 根据主题动态选择标题颜色：isDarkTheme=true表示浅色背景→用黑色，isDarkTheme=false表示深色背景→用白色
        val titleColor = if (isDarkTheme) Color.BLACK else Color.WHITE
        binding.toolBar.setTitleTextColor(titleColor)
        binding.toolBar.setSubtitleTextColor(titleColor)
        // 加载菜单
        binding.toolBar.inflateMenu(R.menu.dialog_text)
        // 应用菜单着色：根据主题动态选择
        val menuTheme = if (isDarkTheme) Theme.Light else Theme.Dark
        binding.toolBar.menu.applyTint(requireContext(), menuTheme)
        
        // 处理传递的参数
        arguments?.let {
            val title = it.getString("title")
            binding.toolBar.title = title
            binding.toolBar.post { tintToolbarTextAndIcons() }
            val content = IntentData.get(it.getString("content")) ?: ""
            currentContent = content
            val mode = it.getString("mode")
            val scrollToLine = it.getInt("scrollToLine", 0)
            val highlightTerm = it.getString("highlightTerm")
            // 从 arguments 恢复帮助文档模式相关变量
            val helpDocName = it.getString("helpDocName")
            isHelpMode = helpDocName != null
            currentHelpDoc = helpDocName
            when (mode) {
                Mode.MD.name -> {
                    if (it.getBoolean("loadUpdateLogAsset")) {
                        loadUpdateLogAsset()
                    } else {
                        updateContentWithScroll(content, scrollToLine, highlightTerm, null)
                    }
                }

                Mode.HTML.name -> binding.textView.setHtml(content)
                else -> {
                    if (content.length >= 32 * 1024) {
                        val truncatedContent =
                            content.take(32 * 1024) + "\n\n数据太大，无法全部显示…"
                        binding.textView.text = truncatedContent
                    } else {
                        binding.textView.text = content
                    }
                    if (scrollToLine > 0) {
                        val totalLinesInOriginal = content.lineSequence().count()
                        val version = renderVersion
                        val textView = binding.textView
                        textView.postDelayed({
                            scrollToLineInText(textView, scrollToLine, highlightTerm, null,
                                totalLinesInOriginal, expectedVersion = version)
                        }, 200)
                    }
                }
            }
            time = it.getLong("time", 0L)
        }
        
        // 根据文档类型控制放大镜按钮的可见性（必须在恢复 isHelpMode 和 currentHelpDoc 之后调用）
        updateSearchButtonVisibility()
        
        binding.toolBar.setOnMenuItemClickListener { menu ->
            when (menu.itemId) {
                R.id.menu_close -> dismissAllowingStateLoss()
                R.id.menu_fullscreen_edit -> {
                    currentContent?.let { content ->
                        val cacheKey = "code_text_${System.currentTimeMillis()}"
                        CacheManager.putMemory(cacheKey, content)
                        startActivity<CodeEditActivity> {
                            putExtra("cacheKey", cacheKey)
                            putExtra("title", binding.toolBar.title)
                            putExtra("languageName", "text.html.markdown")
                        }
                    }
                }
                R.id.menu_search_help -> {
                    showDialogFragment(HelpSearchDialog())
                }
            }
            true
        }
        // 设置倒计时显示
        if (time > 0) {
            // 显示倒计时徽章
            binding.badgeView.setBadgeCount((time / 1000).toInt())
            lifecycleScope.launch {
                while (time > 0) {
                    delay(1000)
                    time -= 1000
                    binding.badgeView.setBadgeCount((time / 1000).toInt())
                    if (time <= 0) {
                        view.post {
                            dialog?.setCancelable(true)
                            if (autoClose) dialog?.cancel()
                        }
                    }
                }
            }
        } else {
            // 无倒计时，允许关闭弹窗
            view.post {
                dialog?.setCancelable(true)
            }
        }
        
        binding.textView.setOnScrollChangeListener { _, _, scrollY, _, oldScrollY ->
            if (scrollY != oldScrollY) loadAdjacentLogsIfNeeded()
        }

        // 初始化帮助文档选择器
        setupHelpSelector()
        
        // 监听帮助文档搜索结果
        setupHelpSearchResultListener()
    }

    private fun loadUpdateLogAsset() {
        binding.textView.setText(R.string.loading)
        renderVersion++
        renderJob?.cancel()
        val assets = requireContext().assets
        renderJob = viewLifecycleOwner.lifecycleScope.launch {
            try {
                val content = withContext(IO) {
                    assets.open("web/help/md/updateLog.md").bufferedReader().use { it.readText() }
                }
                renderJob = null
                prepareUpdateLog(content)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                binding.textView.text = getString(R.string.update_log_load_failed, e.localizedMessage.orEmpty())
                isLoadingLog = false
            }
        }
    }

    /** 保留全文供编辑器使用，搜索结果只解析包含目标行的页。 */
    private fun prepareUpdateLog(content: String, line: Int = 0, term: String? = null, lineContent: String? = null) {
        renderVersion++
        renderJob?.cancel()
        logPages = emptyList()
        isLoadingLog = true
        binding.textView.setText(R.string.loading)
        currentContent = content
        renderJob = viewLifecycleOwner.lifecycleScope.launch {
            try {
                logPages = withContext(IO) { UpdateLogPages.split(content) }
                val index = logPages.indexOfLast { it.startLine <= line.coerceAtLeast(1) }.coerceAtLeast(0)
                renderJob = null
                showLogPage(index, line, term, lineContent)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                binding.textView.text = getString(R.string.update_log_load_failed, e.localizedMessage.orEmpty())
                isLoadingLog = false
            }
        }
    }

    private fun loadAdjacentLogsIfNeeded() {
        if (currentHelpDoc != "updateLog" || isLoadingLog || logPages.isEmpty() || view == null) return
        val textView = binding.textView
        if (logPage < logPages.lastIndex && textView.scrollY >= textView.getMaxScrollOffset()) {
            showLogPage(logPage + 1, extend = true)
        } else if (firstLogPage > 0 && textView.scrollY <= 0) {
            // 搜索从中间批次打开时，仍可向上回看较新的日志。
            showLogPage(firstLogPage - 1, extend = true)
        }
    }

    /** 每次只解析下一批，保留已显示的富文本及阅读位置。 */
    private fun showLogPage(
        index: Int,
        line: Int = 0,
        term: String? = null,
        lineContent: String? = null,
        extend: Boolean = false
    ) {
        val page = logPages.getOrNull(index) ?: return
        renderVersion++
        renderJob?.cancel()
        val version = renderVersion
        isLoadingLog = true
        renderJob = viewLifecycleOwner.lifecycleScope.launch {
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    binding.textView.setTextClassifier(TextClassifier.NO_OP)
                }
                val renderer = markwon ?: Markwon.builder(requireContext())
                    .usePlugin(object : io.noties.markwon.AbstractMarkwonPlugin() {
                        override fun configureConfiguration(builder: MarkwonConfiguration.Builder) {
                            builder.linkResolver(InnerBrowserLinkResolver)
                        }
                    })
                    .usePlugin(GlideImagesPlugin.create(Glide.with(requireContext())))
                    .usePlugin(HtmlPlugin.create())
                    .usePlugin(TablePlugin.create(requireContext()))
                    .build().also { markwon = it }
                val markdown = withContext(IO) { renderer.toMarkdown(page.text) }
                val textView = binding.textView
                val prepend = extend && index < firstLogPage
                val scrollY = if (extend) textView.scrollY else 0
                val oldHeight = textView.layout?.height ?: 0
                val displayed = when {
                    prepend -> android.text.SpannableStringBuilder(markdown).append("\n\n").append(textView.text)
                    extend -> android.text.SpannableStringBuilder(textView.text).append("\n\n").append(markdown)
                    else -> markdown
                }
                textView.setMarkdown(renderer, displayed) { source ->
                    showDialogFragment(PhotoDialog(source))
                }
                if (!extend || prepend) firstLogPage = index
                if (!prepend) logPage = index
                // 等新内容排版后再恢复位置，避免旧滚动边界导致位置被截断。
                textView.doOnPreDraw {
                    if (version == renderVersion && view != null) {
                        val addedHeight = if (prepend) (textView.layout?.height ?: oldHeight) - oldHeight else 0
                        textView.scrollTo(0, scrollY + addedHeight)
                        if (line <= 0) {
                            isLoadingLog = false
                            loadAdjacentLogsIfNeeded()
                        }
                    }
                }
                if (line > 0) {
                    textView.postDelayed({
                        if (version == renderVersion && view != null) {
                            scrollToLineInText(textView, line - page.startLine + 1, term, lineContent,
                                page.text.lineSequence().count(), expectedVersion = version)
                            isLoadingLog = false
                            loadAdjacentLogsIfNeeded()
                        }
                    }, 200)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logPages = emptyList()
                isLoadingLog = false
                val error = getString(R.string.update_log_load_failed, e.localizedMessage.orEmpty())
                if (extend) {
                    binding.textView.append("\n\n$error")
                } else {
                    binding.textView.text = error
                }
            }
        }
    }

    private fun stopLogPaging() {
        renderVersion++
        renderJob?.cancel()
        renderJob = null
        logPages = emptyList()
        isLoadingLog = false
    }

    override fun onDestroyView() {
        renderVersion++
        renderJob?.cancel()
        renderJob = null
        logPages = emptyList()
        isLoadingLog = false
        markwon = null
        super.onDestroyView()
    }

    private fun tintToolbarTextAndIcons() {
        // 根据主题动态选择着色颜色：isDarkTheme=true表示浅色背景→用黑色，isDarkTheme=false表示深色背景→用白色
        val tintColor = if (isDarkTheme) Color.BLACK else Color.WHITE
        fun tintView(view: View) {
            when (view) {
                is TextView -> view.setTextColor(tintColor)
                is ImageButton -> view.setColorFilter(tintColor)
                is ViewGroup -> {
                    for (index in 0 until view.childCount) {
                        tintView(view.getChildAt(index))
                    }
                }
            }
        }
        tintView(binding.toolBar)
    }
    
    /**
     * 监听帮助文档搜索结果
     * 
     * 使用 Fragment Result API 接收 HelpSearchDialog 返回的结果，
     * 而不是创建新的 TextDialog，这样可以：
     * 1. 避免 Dialog 无限叠加（原来的问题：TextDialog → HelpSearchDialog → TextDialog → ...）
     * 2. 复用当前的 TextDialog，更新内容即可
     * 3. 保持返回栈清晰，用户按返回键时不会需要多次点击
     */
    private fun setupHelpSearchResultListener() {
        // 使用 childFragmentManager，因为 HelpSearchDialog 是通过 childFragmentManager 显示的
        childFragmentManager.setFragmentResultListener(HelpSearchDialog.REQUEST_KEY, this) { _, bundle ->
            logDebugSync("setupHelpSearchResultListener - result received")
            // 从 Bundle 中解析搜索结果
            val docName = bundle.getString(HelpSearchDialog.RESULT_DOC_NAME) ?: return@setFragmentResultListener
            val fileName = bundle.getString(HelpSearchDialog.RESULT_FILE_NAME) ?: return@setFragmentResultListener
            val content = bundle.getString(HelpSearchDialog.RESULT_CONTENT) ?: return@setFragmentResultListener
            val lineNumber = bundle.getInt(HelpSearchDialog.RESULT_LINE_NUMBER, 0)
            val highlightTerm = bundle.getString(HelpSearchDialog.RESULT_HIGHLIGHT_TERM)
            val lineContent = bundle.getString(HelpSearchDialog.RESULT_LINE_CONTENT)
            
            logDebugSync("setupHelpSearchResultListener - docName: $docName, lineNumber: $lineNumber, lineContent: \"$lineContent\"")
            
            // 更新当前文档信息
            currentHelpDoc = fileName
            currentContent = content
            binding.toolBar.title = docName
            
            // 同步更新文档选择器的选中项（下拉列表）
            val groupIndex = getSelectorGroupIndex(fileName)
            val docIndex = getSelectorDocIndexInGroup(fileName)
            if (groupIndex >= 0 && docIndex >= 0) {
                isUpdatingHelpSelector = true
                binding.helpGroupSpinner.setSelection(groupIndex, false)
                updateHelpDocSpinner(groupIndex, fileName)
                isUpdatingHelpSelector = false
            }
            
            // 更新内容显示并滚动到搜索结果所在行
            updateContentWithScroll(content, lineNumber, highlightTerm, lineContent)
        }
    }
    
    /**
     * 更新内容并滚动到指定行
     *
     * 用于在用户从搜索结果中选择一项后，更新 TextDialog 显示的内容，
     * 并自动滚动到匹配的行号位置。
     *
     * @param content 要显示的文档内容
     * @param scrollToLine 要滚动到的行号（1-based，原始 Markdown 文本的行号）
     * @param highlightTerm 要高亮的关键词（目前仅用于滚动定位，TextView 不支持文本高亮选区）
     * @param lineContent 匹配行的完整内容，用于在渲染后的文本中精确定位
     */
    private fun updateContentWithScroll(content: String, scrollToLine: Int, highlightTerm: String?, lineContent: String?) {
        if (currentHelpDoc == "updateLog") {
            prepareUpdateLog(content, scrollToLine, highlightTerm, lineContent)
            return
        }
        stopLogPaging()
        logDebugSync("updateContentWithScroll called - scrollToLine: $scrollToLine, lineContent: \"$lineContent\"")
        currentContent = content
        val totalLinesInOriginal = content.lineSequence().count()
        logDebugSync("updateContentWithScroll - totalLinesInOriginal: $totalLinesInOriginal")
        
        renderJob = viewLifecycleOwner.lifecycleScope.launch {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                binding.textView.setTextClassifier(TextClassifier.NO_OP)
            }
            // 确保 markwon 已初始化
            if (markwon == null) {
                markwon = Markwon.builder(requireContext())
                    .usePlugin(object : io.noties.markwon.AbstractMarkwonPlugin() {
                        override fun configureConfiguration(builder: MarkwonConfiguration.Builder) {
                            builder.linkResolver(InnerBrowserLinkResolver)
                        }
                    })
                    .usePlugin(GlideImagesPlugin.create(Glide.with(requireContext())))
                    .usePlugin(HtmlPlugin.create())
                    .usePlugin(TablePlugin.create(requireContext()))
                    .build()
            }
            val markdown = withContext(IO) {
                markwon!!.toMarkdown(content)
            }
            logDebug("updateContentWithScroll - setting markdown, length: ${markdown.length}")
            binding.textView.setMarkdown(
                markwon!!,
                markdown,
                imgOnLongClickListener = { source ->
                    showDialogFragment(PhotoDialog(source))
                }
            )
            binding.textView.scrollTo(0, 0)
            // 滚动到指定位置
            if (scrollToLine > 0) {
                logDebug("updateContentWithScroll - posting scrollToLineInText")
                val version = renderVersion
                val textView = binding.textView
                textView.postDelayed({
                    scrollToLineInText(textView, scrollToLine, highlightTerm, lineContent,
                        totalLinesInOriginal, expectedVersion = version)
                }, 200)
            }
        }
    }
    
    /**
     * 滚动到指定行并高亮关键词
     * 
     * 优先使用 lineContent 在渲染后的文本中查找匹配位置，这样可以正确处理
     * Markdown 渲染后文本内容变化的情况。
     * 
     * 如果 lineContent 为空或在渲染后文本中找不到，则回退到使用行号计算。
     * 
     * @param textView 目标 TextView
     * @param lineNumber 原始 Markdown 文本的行号（1-based）
     * @param highlightTerm 要高亮的关键词
     * @param lineContent 匹配行的完整内容，用于精确定位
     * @param retryCount 重试次数，用于处理 layout 未就绪的情况
     */
    private fun scrollToLineInText(
        textView: android.widget.TextView,
        lineNumber: Int,
        highlightTerm: String?,
        lineContent: String?,
        totalLinesInOriginal: Int = 0,
        retryCount: Int = 0,
        expectedVersion: Long = renderVersion
    ) {
        // 内容切换后，旧页的延迟定位及重试都必须失效。
        if (expectedVersion != renderVersion || view == null) return
        val layout = textView.layout

        val logMsg = "scrollToLineInText - retryCount: $retryCount, lineNumber: $lineNumber, totalLinesInOriginal: $totalLinesInOriginal"
        logDebugSync(logMsg)

        // 如果 layout 未就绪，延迟重试（最多重试 20 次，每次间隔 100ms）
        if (layout == null) {
            logDebugSync("scrollToLineInText - layout is null, retrying...")
            if (retryCount < 20) {
                textView.postDelayed({
                    scrollToLineInText(textView, lineNumber, highlightTerm, lineContent, totalLinesInOriginal, retryCount + 1, expectedVersion)
                }, 100)
            }
            return
        }

        // 如果是 ScrollTextView，检查是否可以滚动
        if (textView is io.legado.app.ui.widget.text.ScrollTextView) {
            logDebugSync("scrollToLineInText - canScroll: ${textView.canScroll()}, maxScrollOffset: ${textView.getMaxScrollOffset()}")
            if (!textView.canScroll()) {
                if (retryCount < 20) {
                    textView.postDelayed({
                        scrollToLineInText(textView, lineNumber, highlightTerm, lineContent, totalLinesInOriginal, retryCount + 1, expectedVersion)
                    }, 100)
                }
                return
            }
        }

        // 简单的方法：按百分比滚动
        val totalLinesInView = layout.lineCount
        val scrollPercent = if (totalLinesInOriginal > 0) {
            lineNumber.toFloat() / totalLinesInOriginal.toFloat()
        } else {
            0.5f
        }
        logDebugSync("scrollToLineInText - totalLinesInView: $totalLinesInView, scrollPercent: $scrollPercent")

        val targetLine = (scrollPercent * totalLinesInView).toInt().coerceIn(0, totalLinesInView - 1)
        val y = layout.getLineTop(targetLine)
        val targetScrollY = (y - textView.height / 4).coerceAtLeast(0)
        logDebugSync("scrollToLineInText - targetLine: $targetLine, y: $y, targetScrollY: $targetScrollY, textView.height: ${textView.height}")

        textView.scrollTo(0, targetScrollY)
        logDebugSync("scrollToLineInText - scrollTo called, current scrollY: ${textView.scrollY}")
    }
    
    /**
     * 更新放大镜按钮的可见性
     * 
     * 规则：
     * 1. 非帮助文档模式：显示放大镜按钮
     * 2. 帮助文档模式且是隐藏文档：隐藏放大镜按钮
     * 3. 帮助文档模式且是公开文档：显示放大镜按钮
     */
    private fun updateSearchButtonVisibility() {
        val searchMenuItem = binding.toolBar.menu.findItem(R.id.menu_search_help)

        if (!isHelpMode) {
            // 非帮助文档模式，显示放大镜按钮
            searchMenuItem?.isVisible = true
        } else {
            // 帮助文档模式，根据是否是隐藏文档决定
            val isHidden = currentHelpDoc?.let { HelpDocManager.isHiddenDoc(it) } ?: false
            searchMenuItem?.isVisible = !isHidden
        }
    }

    /**
     * 初始化帮助文档选择器
     * 仅在帮助模式下显示下拉列表供用户切换不同的帮助文档
     */
    private fun setupHelpSelector() {
        if (!isHelpMode) {
            binding.helpSelectorLayout.visibility = View.GONE
            return
        }
        
        // 检查当前选中的文档是否存在,不存在则隐藏选择器
        val docIndex = getSelectorDocIndex(currentHelpDoc ?: "")
        if (docIndex < 0) {
            binding.helpSelectorLayout.visibility = View.GONE
            return
        }
        
        binding.helpSelectorLayout.visibility = View.VISIBLE

        val selectorGroups = getSelectorGroups()
        val manageIndex = selectorGroups.size
        val groupDisplayNames = selectorGroups
            .map { it.displayName }
            .toMutableList()
            .apply { add(CUSTOM_HELP_MANAGE_TITLE) }

        // 创建帮助文档分组适配器
        val groupAdapter = ArrayAdapter(
            requireContext(),
            R.layout.item_spinner_dropdown,
            groupDisplayNames
        )
        groupAdapter.setDropDownViewResource(R.layout.item_spinner_dropdown)
        binding.helpGroupSpinner.adapter = groupAdapter
        
        // 设置当前选中的文档
        currentHelpDoc?.let { docName ->
            val groupIndex = getSelectorGroupIndex(docName)
            if (groupIndex >= 0) {
                isUpdatingHelpSelector = true
                binding.helpGroupSpinner.setSelection(groupIndex, false)
                updateHelpDocSpinner(groupIndex, docName)
                isUpdatingHelpSelector = false
            }
        }
        
        // 设置分组选择监听器
        binding.helpGroupSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>, view: View?, position: Int, id: Long) {
                if (isUpdatingHelpSelector) return

                val groups = getSelectorGroups()
                if (position == groups.size) {
                    openCustomHelpDocManageDialog()
                    return
                }

                val firstDoc = groups.getOrNull(position)?.docs?.firstOrNull() ?: return
                val firstDocId = firstDoc.id

                isUpdatingHelpSelector = true
                updateHelpDocSpinner(position, firstDocId)
                isUpdatingHelpSelector = false

                if (firstDocId != currentHelpDoc) {
                    currentHelpDoc = firstDocId
                    loadHelpDoc(firstDocId)
                    updateSearchButtonVisibility()
                }
            }

            override fun onNothingSelected(parent: AdapterView<*>) {}
        }

        // 设置文档选择监听器
        binding.helpSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>, view: View?, position: Int, id: Long) {
                if (isUpdatingHelpSelector) return

                val groupIndex = binding.helpGroupSpinner.selectedItemPosition
                val groups = getSelectorGroups()
                if (groupIndex == groups.size) {
                    openCustomHelpDocManageDialog()
                    return
                }

                val docs = groups.getOrNull(groupIndex)?.docs ?: return
                val selectedDoc = docs.getOrNull(position) ?: return
                val selectedDocId = selectedDoc.id

                if (selectedDocId != currentHelpDoc) {
                    currentHelpDoc = selectedDocId
                    loadHelpDoc(selectedDocId)
                    updateSearchButtonVisibility()
                }
            }
            
            override fun onNothingSelected(parent: AdapterView<*>) {}
        }
    }

    private fun updateHelpDocSpinner(groupIndex: Int, selectedFileName: String? = null) {
        val groups = getSelectorGroups()
        if (groupIndex == groups.size) {
            binding.helpSpinner.adapter = ArrayAdapter(
                requireContext(),
                R.layout.item_spinner_dropdown,
                listOf("点击左侧进入管理")
            ).apply {
                setDropDownViewResource(R.layout.item_spinner_dropdown)
            }
            return
        }

        val docs = groups.getOrNull(groupIndex)?.docs ?: emptyList()
        val docAdapter = ArrayAdapter(
            requireContext(),
            R.layout.item_spinner_dropdown,
            docs.map { it.displayName }
        )
        docAdapter.setDropDownViewResource(R.layout.item_spinner_dropdown)
        binding.helpSpinner.adapter = docAdapter

        val selectedIndex = selectedFileName
            ?.let { fileName -> docs.indexOfFirst { it.id == fileName } }
            ?.takeIf { it >= 0 }
            ?: 0

        if (docs.isNotEmpty()) {
            binding.helpSpinner.setSelection(selectedIndex, false)
        }
    }

    /**
     * 异步加载帮助文档内容
     */
    private fun loadHelpDoc(fileName: String) {
        stopLogPaging()
        viewLifecycleOwner.lifecycleScope.launch {
            // 在IO线程读取文档
            val content = withContext(IO) {
                if (getCustomDocById(fileName) != null) {
                    CustomHelpDocManager.loadDoc(fileName)
                } else {
                    HelpDocManager.loadDoc(requireContext().assets, fileName)
                }
            }
            if (currentHelpDoc != fileName) {
                return@launch
            }
            updateContent(content)
        }
    }

    private fun openCustomHelpDocManageDialog() {
        isUpdatingHelpSelector = true
        val groupIndex = getSelectorGroupIndex(currentHelpDoc ?: "")
        if (groupIndex >= 0) {
            binding.helpGroupSpinner.setSelection(groupIndex, false)
            updateHelpDocSpinner(groupIndex, currentHelpDoc)
        }
        isUpdatingHelpSelector = false

        val dialog = CustomHelpDocManageDialog()
        dialog.onChanged = {
            HelpDocManager.refreshCustomGroups(requireContext())
            setupHelpSelector()
        }
        showDialogFragment(dialog)
    }

    /**
     * 更新弹窗内容
     * 用于切换帮助文档时刷新显示
     */
    private fun updateContent(content: String) {
        updateContentWithScroll(content, 0, null, null)
    }

    /**
     * 获取所有帮助分组(内置 + 自定义)
     */
    private fun getSelectorGroups(): List<HelpSelectorGroup> {
        return HelpDocManager.helpDocGroups.map { HelpSelectorGroup.BuiltIn(it) } +
                HelpDocManager.getCustomGroups(requireContext()).map { HelpSelectorGroup.Custom(it) }
    }

    /**
     * 获取帮助文档在选择器中的索引
     */
    private fun getSelectorDocIndex(fileNameOrPath: String): Int {
        return getSelectorGroups()
            .flatMap { it.docs }
            .indexOfFirst { it.id == fileNameOrPath }
    }

    /**
     * 获取帮助文档分组在选择器中的索引
     */
    private fun getSelectorGroupIndex(fileNameOrPath: String): Int {
        return getSelectorGroups().indexOfFirst { group ->
            group.docs.any { it.id == fileNameOrPath }
        }
    }

    /**
     * 获取帮助文档在分组中的索引
     */
    private fun getSelectorDocIndexInGroup(fileNameOrPath: String): Int {
        val group = getSelectorGroups().firstOrNull { group ->
            group.docs.any { it.id == fileNameOrPath }
        } ?: return -1
        return group.docs.indexOfFirst { it.id == fileNameOrPath }
    }

    /**
     * 根据文件路径获取自定义帮助文档
     */
    private fun getCustomDocById(filePath: String): CustomHelpDoc? {
        return HelpDocManager.getCustomGroups(requireContext())
            .flatMap { it.docs }
            .firstOrNull { it.filePath == filePath }
    }

    /**
     * 帮助文档分组
     */
    private sealed class HelpSelectorGroup {
        abstract val displayName: String
        abstract val docs: List<HelpSelectorDoc>

        data class BuiltIn(private val group: HelpDocGroup) : HelpSelectorGroup() {
            override val displayName: String = group.displayName
            override val docs: List<HelpSelectorDoc> = group.docs.map { doc ->
                HelpSelectorDoc(
                    id = doc.fileName,
                    displayName = doc.displayName
                )
            }
        }

        /**
         * 自定义帮助文档分组
         */
        data class Custom(private val group: CustomHelpDocGroup) : HelpSelectorGroup() {
            override val displayName: String = group.displayName
            override val docs: List<HelpSelectorDoc> = group.docs.map { doc ->
                HelpSelectorDoc(
                    id = doc.filePath,
                    displayName = doc.displayName
                )
            }
        }
    }

    /**
     * 帮助文档
     */
    private data class HelpSelectorDoc(
        val id: String,
        val displayName: String
    )

}
