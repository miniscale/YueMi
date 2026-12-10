package io.legado.app.ui.code

import android.app.Application
import android.content.Intent
import io.github.rosemoe.sora.langs.textmate.TextMateLanguage
import io.github.rosemoe.sora.langs.textmate.registry.FileProviderRegistry
import io.github.rosemoe.sora.langs.textmate.registry.GrammarRegistry
import io.github.rosemoe.sora.langs.textmate.registry.ThemeRegistry
import io.github.rosemoe.sora.langs.textmate.registry.model.ThemeModel
import io.github.rosemoe.sora.langs.textmate.registry.provider.AssetsFileResolver
import io.legado.app.R
import io.legado.app.base.BaseViewModel
import io.legado.app.data.appDb
import io.legado.app.exception.NoStackTraceException
import io.legado.app.help.CacheManager
import io.legado.app.help.config.AppConfig
import io.legado.app.help.http.BackstageWebView
import io.legado.app.help.webView.WebJsExtensions.Companion.nameCache
import io.legado.app.utils.GSON
import io.legado.app.utils.printOnDebug
import io.legado.app.utils.toastOnUi
import org.eclipse.tm4e.core.registry.IThemeSource
import org.jsoup.Jsoup
import splitties.init.appCtx

/**
 * 代码编辑视图模型
 * 管理代码编辑器的语言、主题、格式化等功能
 * 支持 TextMate 语法高亮和代码格式化
 */
class CodeEditViewModel(application: Application) : BaseViewModel(application) {
    private val themeFileNames = arrayOf(
        "d_monokai_dimmed",
        "d_monokai",
        "d_modern",
        "l_modern",
        "d_solarized",
        "l_solarized",
        "d_abyss",
        "l_quiet"
    )

    var initialText = ""
    var cursorPosition = 0
    var language: SourceEditorLanguage? = null
    var languageName = "source.js"
    var initialLanguageName = "source.js"  // 调用方提示，识别不确定时回退
    var automaticLanguage = true

    /** 默认模式重新识别当前内容，手动模式保持用户选择。 */
    fun resolveLanguage(text: CharSequence, reset: Boolean = false) {
        if (reset) automaticLanguage = true
        if (automaticLanguage) {
            languageName = EditorLanguageDetector.detect(
                text, initialLanguageName, fieldKey, jsSourceUrl != null
            )
        }
        language = SourceEditorLanguage(
            TextMateLanguage.create(languageName, AppConfig.editAutoComplete),
            languageName == EditorLanguageDetector.JAVASCRIPT
        )
    }
    private val themeRegistry: ThemeRegistry = ThemeRegistry.getInstance()
    var writable = true
    var title: String? = null
    // 源类型标识，如 "bookSource" 表示书源，"rssSource" 表示订阅源
    var sourceType: String? = null
    // 源的完整JSON字符串，用于切换字段时获取其他字段的值
    var sourceJson: String? = null
    // 当前编辑的字段标识，如 "author" 表示作者字段
    var fieldKey: String? = null
    // 当前编辑的板块标识，如 "info" 表示详情板块
    var tabKey: String? = null
    /**
     * 非空表示当前页面是「直接编辑某个 JS 书源的主脚本」，保存时由本页写库
     * （[io.legado.app.model.jsSource.JsSourceUpsert]），而不是把文本回传给调用方。
     */
    var jsSourceUrl: String? = null

    /**
     * 初始化 Sora 编辑器
     * 加载 TextMate 语法和主题配置
     */
    fun initSora() {
        //初始化sora加载
        FileProviderRegistry.getInstance().addFileProvider(
            AssetsFileResolver(appCtx.assets)
        )
        GrammarRegistry.getInstance().loadGrammars("textmate/languages.json")
    }

    /**
     * 初始化数据
     * 从 Intent 或缓存中加载文本内容，设置语言类型
     * @param intent 包含初始化数据的 Intent
     * @param success 初始化成功回调
     */
    fun initData(
        intent: Intent, success: () -> Unit
    ) {
        execute {
            val targetSourceUrl = intent.getStringExtra(CodeEditActivity.EXTRA_JS_SOURCE_URL)
                ?.takeIf(String::isNotBlank)
            if (targetSourceUrl != null) {
                // 直接编辑 JS 书源：脚本来自数据库，保存也由本页负责
                val source = appDb.bookSourceDao.getBookSource(targetSourceUrl)
                    ?: throw NoStackTraceException(
                        appCtx.getString(R.string.js_source_error_not_found)
                    )
                jsSourceUrl = targetSourceUrl
                initialText = source.mainJs.orEmpty()
                title = source.bookSourceName
                languageName = "source.js"
                sourceType = "bookSource"
                sourceJson = GSON.toJson(source)
            } else {
                val cacheKey = intent.getStringExtra("cacheKey")
                if (cacheKey != null) {
                    // 只读预览（TextDialog 等）:从内存取,保持 writable = false;读后即删防滞留
                    val cacheText = CacheManager.getFromMemory(cacheKey) as? String
                        ?: throw Exception(appCtx.getString(R.string.js_source_error_empty))
                    CacheManager.deleteMemory(cacheKey)
                    writable = false
                    initialText = cacheText
                } else {
                    // 可编辑文本:小文本走 "text" 直传,大文本走 CodeEditLauncher 内存中转(读后即删)
                    initialText = CodeEditLauncher.readText(intent)
                        ?: throw Exception(appCtx.getString(R.string.js_source_error_empty))
                }
                intent.getStringExtra("languageName")?.let { languageName = it }
                title = intent.getStringExtra("title")
                sourceType = intent.getStringExtra("sourceType")
                fieldKey = intent.getStringExtra("fieldKey")
                tabKey = intent.getStringExtra("tabKey")
                val sourceKey = intent.getStringExtra("sourceKey")
                if (!sourceKey.isNullOrBlank()) {
                    when (sourceType) {
                        "bookSource" -> appDb.bookSourceDao.getBookSource(sourceKey)?.let {
                            sourceJson = GSON.toJson(it)
                        }

                        "rssSource" -> appDb.rssSourceDao.getByKey(sourceKey)?.let {
                            sourceJson = GSON.toJson(it)
                        }
                    }
                } else {
                    sourceJson = intent.getStringExtra("sourceJson")
                }
            }
            initialLanguageName = languageName
            resolveLanguage(initialText, reset = true)
            cursorPosition = intent.getIntExtra("cursorPosition", 0)
        }.onSuccess {
            success.invoke()
        }.onError {
            context.toastOnUi("error\n${it.localizedMessage}")
            it.printOnDebug()
        }
    }

    /**
     * 加载 TextMate 主题
     * @param index 主题索引
     */
    fun loadTextMateThemes(index: Int) {
        val theme = themeFileNames.getOrElse(index) { "d_monokai" }
        val themeModel = themeRegistry.findThemeByFileName(theme)
        if (themeModel == null) {
            val themeAssetsPath = "textmate/$theme.json"
            val themeSource = IThemeSource.fromInputStream(
                FileProviderRegistry.getInstance().tryGetInputStream(themeAssetsPath),
                themeAssetsPath,
                null
            )
            themeRegistry.loadTheme(ThemeModel(themeSource, theme).apply {
                isDark = theme.startsWith("d_")
            })
        } else {
            themeRegistry.setTheme(themeModel)
        }
    }

    /**
     * 格式化代码
     * JavaScript 使用内置 js-beautify 离线格式化，JSON 与 HTML 使用本地解析器整理缩进。
     * @param text 主线程捕获的文档快照
     * @param syntax 本次格式化固定使用的语法
     * @param wholeScript 是否为纯脚本，混合规则仅格式化显式 JS 片段
     */
    suspend fun formatCode(text: String, syntax: String, wholeScript: Boolean): String {
        if (text.isBlank() || syntax == EditorLanguageDetector.MARKDOWN) return text
        if (syntax == EditorLanguageDetector.JSON) return EditorCodeFormatter.formatJson(text)
        return if (syntax == EditorLanguageDetector.HTML) {
            formatCodeHtml(text) ?: error("HTML 格式化未返回结果")
        } else {
            EditorCodeFormatter.formatJavaScript(text, wholeScript) { webFormatCode(it) }
        }
    }

    // 随 APK 打包，避免首次格式化依赖 CDN；只缓存库源码，不缓存用户代码。
    private val javaScriptBeautifier by lazy {
        appCtx.assets.open("beautify.js").bufferedReader().use { it.readText() }
    }

    /**
     * 使用 WebView 运行内置 JavaScript 格式化器，不请求网络脚本。
     * 用户代码通过缓存桥接传入，避免字符串或结束标签被当作 HTML 执行。
     * @param jsCode JavaScript 代码
     * @return 格式化后的代码
     */
    private suspend fun webFormatCode(jsCode: String): String {
        val cacheKey = "web_format_code_${java.util.UUID.randomUUID()}"
        CacheManager.putMemory(cacheKey, jsCode)
        try {
            val result = BackstageWebView(
                url = null,
                html = """<html><body><script>$javaScriptBeautifier</script>
                <script>
                window.re = JSON.stringify({code: js_beautify($nameCache.getFromMemory('$cacheKey'), {
                indent_size: 4,
                indent_char: ' ',
                preserve_newlines: true,
                max_preserve_newlines: 5,
                brace_style: 'collapse',
                space_before_conditional: true,
                unescape_strings: false,
                jslint_happy: false,
                end_with_newline: false,
                wrap_line_length: 0,
                comma_first: false
                })});
                </script></body></html>""".trimIndent(),
                javaScript = "window.re",
                cacheFirst = true,
                timeout = 5000,
                isRule = true
            ).getStrResponse().body
            check(!result.isNullOrBlank()) { "JS 格式化未返回有效结果" }
            // 用结构化结果区分有效源码 null/undefined 与 WebView 无返回值。
            val formatted = com.google.gson.JsonParser.parseString(result).asJsonObject.get("code")
            check(formatted != null && formatted.isJsonPrimitive && formatted.asJsonPrimitive.isString) {
                "JS 格式化未返回有效代码"
            }
            return formatted.asString
        } finally {
            CacheManager.deleteMemory(cacheKey)
        }
    }

    /**
     * 格式化 HTML 代码
     * 使用 Jsoup 库进行格式化
     * @param html HTML 代码
     * @return 格式化后的 HTML
     */
    private fun formatCodeHtml(html: String): String? {
        val doc = Jsoup.parse(html)
        doc.outputSettings()
            .indentAmount(4)
            .prettyPrint(true)
        return doc.outerHtml()
    }

}