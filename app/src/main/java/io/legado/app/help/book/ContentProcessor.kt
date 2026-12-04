package io.legado.app.help.book

import android.os.Build
import io.legado.app.constant.AppLog
import io.legado.app.constant.AppPattern
import io.legado.app.constant.AppPattern.spaceRegex
import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.ReplaceRule
import io.legado.app.exception.RegexTimeoutException
import io.legado.app.help.config.AppConfig
import io.legado.app.help.config.ReadBookConfig
import io.legado.app.model.ReaderVideoParser
import io.legado.app.utils.ChineseUtils
import io.legado.app.utils.escapeRegex
import io.legado.app.utils.replace
import io.legado.app.utils.stackTraceStr
import io.legado.app.utils.toastOnUi
import kotlinx.coroutines.CancellationException
import splitties.init.appCtx
import java.lang.ref.WeakReference
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.regex.Matcher
import java.util.regex.Pattern

/**
 * 按书名与来源维护标题、正文替换规则，并将原始正文转换为排版段落。
 * 处理顺序为首部标题去重、可选重分段、简繁转换、正文替换、补标题及缩进整理。
 * 实例由弱引用缓存复用；处理结果不直接覆盖原始正文缓存。
 */
class ContentProcessor private constructor(
    private val bookName: String,
    private val bookOrigin: String,
) {

    companion object {
        private val processors = ConcurrentHashMap<String, WeakReference<ContentProcessor>>()
        private val isAndroid8 = Build.VERSION.SDK_INT in 26..27

        fun get(book: Book) = get(book.name, book.origin)

        /**
         * 按书名与来源拼接键复用仍存活的处理器，弱引用失效时重新创建并加载替换规则。
         */
        fun get(bookName: String, bookOrigin: String): ContentProcessor {
            val processorWr = processors[bookName + bookOrigin]
            var processor: ContentProcessor? = processorWr?.get()
            if (processor == null) {
                processor = ContentProcessor(bookName, bookOrigin)
                processors[bookName + bookOrigin] = WeakReference(processor)
            }
            return processor
        }

        fun upReplaceRules() {
            processors.forEach {
                it.value.get()?.upReplaceRules()
            }
        }
    }

    private val titleReplaceRules = CopyOnWriteArrayList<ReplaceRule>()
    private val contentReplaceRules = CopyOnWriteArrayList<ReplaceRule>()
    val removeSameTitleCache = hashSetOf<String>()

    init {
        upReplaceRules()
    }

    /**
     * 重新从数据库加载本书适用的启用规则，分别维护标题和正文作用范围。
     */
    fun upReplaceRules() {
        titleReplaceRules.run {
            clear()
            addAll(appDb.replaceRuleDao.findEnabledByTitleScope(bookName, bookOrigin))
        }
        contentReplaceRules.run {
            clear()
            addAll(appDb.replaceRuleDao.findEnabledByContentScope(bookName, bookOrigin))
        }
    }

    /**
     * 重新扫描整本书缓存目录以填充 removeSameTitleCache。
     *
     * 注意：此方法会扫描整本书的缓存目录，开销较大，不再在 init 中自动调用。
     * removeSameTitleCache 现在仅在 [BookHelp.setRemoveSameTitle] 被用户调用时增量更新，
     * [getContent] 中的去除重复标题判断已改为按单章按需检查 .nr 文件，
     * 避免每次进入正文都扫描整本书的缓存目录。
     */
    private fun upRemoveSameTitle() {
        val book = appDb.bookDao.getBookByOrigin(bookName, bookOrigin) ?: return
        removeSameTitleCache.clear()
        val files = BookHelp.getChapterFiles(book).filter {
            it.endsWith("nr")
        }
        removeSameTitleCache.addAll(files)
    }

    fun getTitleReplaceRules(): List<ReplaceRule> = titleReplaceRules

    @Suppress("MemberVisibilityCanBePrivate")
    fun getContentReplaceRules(): List<ReplaceRule> = contentReplaceRules

    /**
     * 生成供阅读、导出等场景使用的段落内容，并返回标题去重结果和实际生效的替换规则。
     *
     * @param includeTitle 是否在处理后补上显示标题；标题本身不在此做视觉分段
     * @param useReplace 是否允许替换规则，还需书籍设置同时开启
     * @param chineseConvert 是否对正文执行全局配置的简繁转换；补入标题走自身显示逻辑
     * @param reSegment 是否允许重新分段，还需书籍配置同时开启
     * @param forceRemoveTitle 常规去重未命中时尝试首行包含匹配，仍受单章 nr 禁用标记约束
     */
    fun getContent(
        book: Book,
        chapter: BookChapter,
        content: String,
        includeTitle: Boolean = true,
        useReplace: Boolean = true,
        chineseConvert: Boolean = true,
        reSegment: Boolean = true,
        forceRemoveTitle: Boolean = false,
    ): BookContent {
        // 视频属性不是可替换正文；从标题去重到简繁转换、重分段结束前始终保留原值。
        val videos = ReaderVideoParser.protect(content)
        var mContent = videos.text
        var sameTitleRemoved = false
        var effectiveReplaceRules: ArrayList<ReplaceRule>? = null
        val replaceBook by lazy { book.toReplaceBook() }
        if (content != "null") {
            // 去除重复标题
            // 按单章按需检查 .nr 文件，避免在 init 中扫描整本书缓存目录
            if (BookHelp.removeSameTitle(book, chapter)) {
                try {
                    val name = Pattern.quote(book.name)
                    var title = chapter.title.escapeRegex().replace(spaceRegex, "\\\\s*")
                    var matcher = Pattern.compile("^(\\s|\\p{P}|$name)*$title(\\s)*")
                        .matcher(mContent)
                    if (matcher.find()) {
                        mContent = mContent.substring(matcher.end())
                        sameTitleRemoved = true
                    } else if (useReplace && book.getUseReplaceRule()) {
                        title = Pattern.quote(
                            chapter.getDisplayTitle(
                                titleReplaceRules,
                                chineseConvert = false,
                                replaceBook = replaceBook,
                            ),
                        )
                        matcher = Pattern.compile("^(\\s|\\p{P}|$name)*$title(\\s)*")
                            .matcher(mContent)
                        if (matcher.find()) {
                            mContent = mContent.substring(matcher.end())
                            sameTitleRemoved = true
                        }
                    }
                    // 如果正则匹配失败且强制移除标题，尝试移除第一行
                    if (!sameTitleRemoved && forceRemoveTitle) {
                        val firstLine = mContent.lines().firstOrNull()?.trim() ?: ""
                        val chapterTitle = chapter.title.trim()
                        val displayTitle = chapter.getDisplayTitle(
                            titleReplaceRules,
                            useReplace = useReplace && book.getUseReplaceRule(),
                            chineseConvert = false,
                            replaceBook = replaceBook,
                        ).trim()
                        // 按相等或双向包含判断首行；不计算相似度，沿用 trim 后的首行尝试移除前缀。
                        if (firstLine.isNotEmpty() &&
                            (
                                firstLine == chapterTitle ||
                                    firstLine == displayTitle ||
                                    firstLine.contains(chapterTitle) ||
                                    chapterTitle.contains(firstLine) ||
                                    firstLine.contains(displayTitle) ||
                                    displayTitle.contains(firstLine)
                                )
                        ) {
                            mContent = mContent.removePrefix(firstLine).trimStart()
                            sameTitleRemoved = true
                        }
                    }
                } catch (e: Exception) {
                    AppLog.put("去除重复标题出错\n${e.localizedMessage}", e)
                }
            }
            if (reSegment && book.getReSegment()) {
                // 重新分段
                // 先保护 img 标签，避免被分段算法破坏引号和空格
                val imgMap = mutableMapOf<String, String>()
                val imgMatcher = AppPattern.imgPattern.matcher(mContent)
                val imgSb = StringBuffer() // 使用 Matcher 的 StringBuffer 重载，兼容低于 API 26 的系统。
                while (imgMatcher.find()) {
                    val placeholder = "图片占位符${imgMap.size}号"
                    imgMap[placeholder] = imgMatcher.group()
                    imgMatcher.appendReplacement(imgSb, Matcher.quoteReplacement(placeholder))
                }
                imgMatcher.appendTail(imgSb)
                mContent = imgSb.toString()
                mContent = ContentHelp.reSegment(mContent, chapter.title)
                // 还原 img 标签
                imgMap.forEach { (placeholder, original) ->
                    mContent = mContent.replace(placeholder, original)
                }
            }
            if (chineseConvert) {
                // 简繁转换
                try {
                    when (AppConfig.chineseConverterType) {
                        1 -> mContent = ChineseUtils.t2s(mContent)
                        2 -> mContent = ChineseUtils.s2t(mContent)
                    }
                } catch (_: Exception) {
                    appCtx.toastOnUi("简繁转换出错")
                }
            }
            val useHtmlMap = mutableMapOf<String, String>()
            if (AppConfig.adaptSpecialStyle) { // 保护特殊 HTML 片段，正文替换后再还原
                mContent = AppPattern.useHtmlRegex.replace(mContent) { matchResult ->
                    val placeholder = "特殊格式的占位不应该被看见${useHtmlMap.size}。"
                    useHtmlMap[placeholder] = "\n${matchResult.value.replace("\n","")}\n"
                    placeholder
                }
            }
            if (useReplace && book.getUseReplaceRule()) {
                // 依次应用规则，只记录确实改变正文的规则；超时规则会被禁用并写回数据库。
                effectiveReplaceRules = arrayListOf()
                mContent = mContent.lines().joinToString("\n") { it.trim() }
                getContentReplaceRules().forEach { item ->
                    if (item.pattern.isEmpty()) {
                        return@forEach
                    }
                    try {
                        val tmp = if (item.isRegex) {
                            mContent.replace(
                                item.name,
                                item.regex,
                                item.replacement,
                                item.getValidTimeoutMillisecond(),
                                chapter,
                                replaceBook,
                            )
                        } else {
                            mContent.replace(item.pattern, item.replacement)
                        }
                        if (mContent != tmp) {
                            effectiveReplaceRules.add(item)
                            mContent = tmp
                        }
                    } catch (e: RegexTimeoutException) {
                        item.isEnabled = false
                        appDb.replaceRuleDao.update(item)
                        mContent = item.name + e.stackTraceStr
                    } catch (_: CancellationException) {
                    } catch (e: Exception) {
                        AppLog.put("替换净化: 规则 ${item.name}替换出错.\n$mContent", e)
                        appCtx.toastOnUi("替换净化: 规则 ${item.name}替换出错")
                    }
                }
            }
            useHtmlMap.forEach { (placeholder, originalContent) ->
                mContent = mContent.replace(placeholder, originalContent)
            }
        }
        if (includeTitle) {
            // 重新添加标题
            mContent = chapter.getDisplayTitle(
                getTitleReplaceRules(),
                useReplace = useReplace && book.getUseReplaceRule(),
                replaceBook = replaceBook,
            ) + "\n" + mContent
        }
        if (isAndroid8) {
            mContent = mContent.replace('\u00A0', ' ')
        }
        mContent = videos.restore(mContent)
        val contents = arrayListOf<String>()
        // 保留空行：原文的空行以空段落的形式进 textList，排版时按一行高度留白
        val keepBlankLine = AppConfig.keepBlankLine
        mContent.split("\n").forEach { str ->
            val paragraph = str.trim {
                it.code <= 0x20 || it == '　'
            }
            if (paragraph.isNotEmpty()) {
                if (contents.isEmpty() && includeTitle) {
                    contents.add(paragraph)
                } else {
                    contents.add("${ReadBookConfig.paragraphIndent}$paragraph")
                }
            } else if (keepBlankLine && contents.isNotEmpty()) {
                // 尚未产生任何段落时忽略空行；已加入标题后，标题与正文之间的空行也可保留。
                contents.add("")
            }
        }
        if (keepBlankLine) {
            // 章节末尾同样不留空白：正文末尾的换行/空标签会被 format 还原成空段落，
            // 不清理的话每章结尾都会多出一到两个空行
            while (contents.isNotEmpty() && contents.last().isEmpty()) {
                contents.removeAt(contents.lastIndex)
            }
        }
        return BookContent(sameTitleRemoved, contents, effectiveReplaceRules)
    }
}
