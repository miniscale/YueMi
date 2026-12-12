package io.legado.app.model

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.drawable.Drawable
import androidx.annotation.Keep
import com.bumptech.glide.Glide
import com.bumptech.glide.RequestBuilder
import com.bumptech.glide.load.DataSource
import com.bumptech.glide.load.Transformation
import com.bumptech.glide.load.engine.DiskCacheStrategy
import com.bumptech.glide.load.engine.GlideException
import com.bumptech.glide.load.model.GlideUrl
import com.bumptech.glide.load.resource.bitmap.CenterCrop
import com.bumptech.glide.load.resource.drawable.DrawableTransitionOptions
import com.bumptech.glide.request.RequestListener
import com.bumptech.glide.request.RequestOptions
import com.bumptech.glide.request.target.Target
import com.bumptech.glide.request.target.Target.SIZE_ORIGINAL
import com.bumptech.glide.signature.ObjectKey
import io.legado.app.R
import io.legado.app.constant.PreferKey
import io.legado.app.data.entities.BaseSource
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookSource
import io.legado.app.data.entities.SearchBook
import io.legado.app.data.repository.CoverGalleryRepository
import io.legado.app.help.CacheManager
import io.legado.app.help.DefaultData
import io.legado.app.help.book.isLocal
import io.legado.app.help.config.CoverHtmlTemplateConfig
import io.legado.app.help.config.AppConfig
import io.legado.app.help.glide.BlurTransformation
import io.legado.app.help.glide.ImageLoader
import io.legado.app.help.glide.OkHttpModelLoader
import io.legado.app.model.analyzeRule.AnalyzeRule
import io.legado.app.model.analyzeRule.AnalyzeRule.Companion.setCoroutineContext
import io.legado.app.model.analyzeRule.AnalyzeUrl
import io.legado.app.ui.book.manga.MangaImageSession
import io.legado.app.utils.BitmapUtils
import io.legado.app.utils.GSON
import io.legado.app.utils.fromJsonObject
import io.legado.app.utils.getPrefBoolean
import io.legado.app.utils.getPrefString
import io.legado.app.utils.isAbsUrl
import io.legado.app.utils.isDataUrl
import kotlinx.coroutines.currentCoroutineContext
import splitties.init.appCtx
import androidx.core.graphics.drawable.toDrawable

/**
 * 统一普通封面、漫画图片和模糊背景的加载配置，并管理封面规则与默认封面。
 *
 * 展示封面先通过 [CoverGalleryRepository] 查找图集；图片请求在调用方提交后才执行。
 */
@Keep
@Suppress("ConstPropertyName")
object BookCover {

    private const val coverRuleConfigKey = "legadoCoverRuleConfig"
    private val coverGalleryRepository by lazy { CoverGalleryRepository() }

    const val configFileName = "coverRule.json"

    var drawBookName = true
        private set

    var drawBookAuthor = true
        private set

    lateinit var defaultDrawable: Drawable
        private set

    init {
        upDefaultCover()
    }

    /** 从封面图集中获取默认封面路径，未匹配则返回 null */
    fun getGalleryDefaultCover(identity: String? = null, originalCoverPath: String? = null): String? {
        return coverGalleryRepository.getDefaultCoverPath(identity, originalCoverPath)
    }

    /** 获取书籍展示封面：优先封面图集，回退到原始封面 */
    fun getDisplayCover(book: Book): String? {
        val originalCover = book.getDisplayCover()
        return getGalleryDefaultCover(book.bookUrl, originalCover) ?: originalCover
    }

    /** 获取搜索结果书籍的展示封面：优先封面图集，回退到原始封面 */
    fun getDisplayCover(searchBook: SearchBook): String? {
        val identity = buildString {
            append(searchBook.bookUrl)
            append('|')
            append(searchBook.origin)
            append('|')
            append(searchBook.name)
            append('|')
            append(searchBook.author)
        }
        return getGalleryDefaultCover(identity, searchBook.coverUrl) ?: searchBook.coverUrl
    }

    /**
     * 更新默认封面
     * 
     * 根据当前主题（日间/夜间）选择图集或配置路径，解码失败时使用内置封面，
     * 并更新是否在封面上绘制书名和作者的设置。
     */
    @SuppressLint("UseCompatLoadingForDrawables")
    fun upDefaultCover() {
        var path: String?
        val isNightTheme = AppConfig.isNightTheme
        if (isNightTheme) {
            drawBookName = appCtx.getPrefBoolean(PreferKey.coverShowNameN, true)
            drawBookAuthor = appCtx.getPrefBoolean(PreferKey.coverShowAuthorN, true)
            path = getGalleryDefaultCover("default-night", appCtx.getPrefString(PreferKey.defaultCoverDark))
                ?: appCtx.getPrefString(PreferKey.defaultCoverDark)
        } else {
            drawBookName = appCtx.getPrefBoolean(PreferKey.coverShowName, true)
            drawBookAuthor = appCtx.getPrefBoolean(PreferKey.coverShowAuthor, true)
            path = getGalleryDefaultCover("default-day", appCtx.getPrefString(PreferKey.defaultCover))
                ?: appCtx.getPrefString(PreferKey.defaultCover)
        }
        defaultDrawable = runCatching {
            BitmapUtils.decodeBitmap(path!!, 600, 900)!!.toDrawable(appCtx.resources)
        }.getOrDefault(appCtx.resources.getDrawable(R.drawable.image_cover_default, null))
    }

    /**
     * 加载书籍封面
     * 
     * @param context 上下文
     * @param path 封面图片路径或URL
     * @param loadOnlyWifi 是否仅在WiFi下加载
     * @param sourceOrigin 书源来源标识
     * @param onLoadFinish 普通路径请求成功或失败时回调；强制默认封面的分支不注册此回调
     * @return Glide请求构建器
     */
    fun load(
        context: Context,
        path: String?,
        loadOnlyWifi: Boolean = false,
        sourceOrigin: String? = null,
        onLoadFinish: (() -> Unit)? = null,
    ): RequestBuilder<Drawable> {
        if (AppConfig.useDefaultCover) {
            return ImageLoader.load(context, defaultDrawable)
                .centerCrop()
        }
        var options = RequestOptions().set(OkHttpModelLoader.loadOnlyWifiOption, loadOnlyWifi)
        if (sourceOrigin != null) {
            options = options.set(OkHttpModelLoader.sourceOriginOption, sourceOrigin)
        }
        var builder = ImageLoader.load(context, path)
            .apply(options)
        if (onLoadFinish != null) {
            builder = builder.addListener(object : RequestListener<Drawable> {
                override fun onLoadFailed(
                    e: GlideException?,
                    model: Any?,
                    target: Target<Drawable?>,
                    isFirstResource: Boolean,
                ): Boolean {
                    onLoadFinish.invoke()
                    return false
                }

                override fun onResourceReady(
                    resource: Drawable,
                    model: Any,
                    target: Target<Drawable?>?,
                    dataSource: DataSource,
                    isFirstResource: Boolean,
                ): Boolean {
                    onLoadFinish.invoke()
                    return false
                }
            })
        }
        return builder.placeholder(defaultDrawable)
            .error(defaultDrawable)
            .centerCrop()
    }

    /**
     * 加载漫画图片
     * 
     * 与普通封面加载不同，漫画图片：
     * - 请求宽度使用传入上下文的屏幕像素宽度，高度使用 SIZE_ORIGINAL
     * - 在线书复用书籍图片缓存，回看使用 Glide 内存缓存
     * - 其他资源保留 Glide 磁盘缓存；最终显示比例由变换和显示控件决定
     * 
     * @param context 上下文
     * @param path 图片路径或URL
     * @param loadOnlyWifi 是否仅在WiFi下加载
     * @param sourceOrigin 源来源标识
     * @param transformation 图片变换（如缩放、裁剪等）
     * @param book 提交页面时捕获的书籍快照
     * @param bookSource 提交页面时捕获的书源快照
     * @param forceReload 用户显式重试时跳过旧漫画缓存，成功后原子替换
     * @return Glide请求构建器
     */
    fun loadManga(
        context: Context,
        path: String?,
        loadOnlyWifi: Boolean = false,
        sourceOrigin: String? = null,
        transformation: Transformation<Bitmap>? = null,
        book: Book? = ReadManga.book?.copy(),
        bookSource: BookSource? = ReadManga.bookSource?.let {
            it.copy(ruleContent = it.ruleContent?.copy())
        },
        forceReload: Boolean = false,
    ): RequestBuilder<Drawable> {
        val origin = sourceOrigin ?: book?.origin ?: bookSource?.bookSourceUrl
        var options = RequestOptions().set(OkHttpModelLoader.loadOnlyWifiOption, loadOnlyWifi)
            .set(OkHttpModelLoader.mangaOption, true)
            .set(OkHttpModelLoader.mangaForceReloadOption, forceReload)
            .skipMemoryCache(forceReload)
            .signature(ObjectKey(MangaImageSession.cacheKey(
                book?.bookUrl.orEmpty(), origin.orEmpty(), path.orEmpty()
            )))
        if (origin != null) {
            options = options.set(OkHttpModelLoader.sourceOriginOption, origin)
        }
        if (bookSource != null) {
            options = options.set(OkHttpModelLoader.mangaSourceOption, bookSource)
        }
        val cachedBook = book?.takeIf {
            (path?.isDataUrl() == true || (!it.isLocal && path?.isAbsUrl() == true)) && origin == it.origin
        }
        if (cachedBook != null) {
            options = options.set(OkHttpModelLoader.mangaBookOption, cachedBook)
        }
        // 漫画页可能在 Activity 销毁后的回调中继续触发加载，使用 appCtx 避免 Glide 绑定已销毁的 Activity。
        val builder = if (cachedBook != null && path?.isDataUrl() == true) {
            // 显式模型绕过读取全局书源的 data: loader，与网络图片共用快照及书籍缓存。
            Glide.with(appCtx).load(GlideUrl(path))
        } else {
            ImageLoader.load(appCtx, path)
        }
        return builder
            .apply(options)
            .override(context.resources.displayMetrics.widthPixels, SIZE_ORIGINAL)
            .diskCacheStrategy(if (cachedBook != null) DiskCacheStrategy.NONE else DiskCacheStrategy.ALL)
            .let {
                if (transformation != null) {
                    it.transform(transformation)
                } else {
                    it
                }
            }
    }

    /**
     * 加载模糊封面
     * 
     * 用于书籍详情页背景等场景，对封面进行高斯模糊处理，
     * 普通路径请求配置 1.5 秒淡入；强制默认封面的分支直接返回模糊默认图请求。
     * 
     * @param context 上下文
     * @param path 封面图片路径或URL
     * @param loadOnlyWifi 是否仅在WiFi下加载
     * @param sourceOrigin 源来源标识
     * @return Glide请求构建器
     */
    fun loadBlur(
        context: Context,
        path: String?,
        loadOnlyWifi: Boolean = false,
        sourceOrigin: String? = null,
    ): RequestBuilder<Drawable> {
        val loadBlur = ImageLoader.load(context, defaultDrawable)
            .transform(BlurTransformation(25), CenterCrop())
        if (AppConfig.useDefaultCover) {
            return loadBlur
        }
        var options = RequestOptions().set(OkHttpModelLoader.loadOnlyWifiOption, loadOnlyWifi)
        if (sourceOrigin != null) {
            options = options.set(OkHttpModelLoader.sourceOriginOption, sourceOrigin)
        }
        return ImageLoader.load(context, path)
            .apply(options)
            .transform(BlurTransformation(25), CenterCrop())
            .transition(DrawableTransitionOptions.withCrossFade(1500))
            .thumbnail(loadBlur)
    }

    /**
     * 获取封面规则
     * @return 封面规则，若未配置则返回默认规则
     */
    fun getCoverRule(): CoverRule {
        return getConfig() ?: DefaultData.coverRule
    }

    /**
     * 获取配置
     * @return 封面规则配置，若不存在或解析失败则返回 null
     */
    fun getConfig(): CoverRule? {
        return GSON.fromJsonObject<CoverRule>(CacheManager.get(coverRuleConfigKey))
            .getOrNull()
    }

    /**
     * 搜索封面
     * 
     * 根据配置的封面规则，通过书名在网络搜索并提取封面URL
     * 
     * @param book 书籍信息
     * @return 规则未启用或缺少搜索、提取规则时返回 null，否则返回规则提取结果
     * @throws Exception 网络请求或规则解析异常向调用方传播，本方法不统一转换为 null
     */
    suspend fun searchCover(book: Book): String? {
        val config = getCoverRule()
        if (!config.enable || config.searchUrl.isBlank() || config.coverRule.isBlank()) {
            return null
        }
        val analyzeUrl = AnalyzeUrl(
            config.searchUrl,
            book.name,
            source = config,
            coroutineContext = currentCoroutineContext(),
            hasLoginHeader = false
        )
        val res = analyzeUrl.getStrResponseAwait()
        val analyzeRule = AnalyzeRule(book, config)
        analyzeRule.setCoroutineContext(currentCoroutineContext())
        analyzeRule.setContent(res.body)
        analyzeRule.setRedirectUrl(res.url)
        return analyzeRule.getString(config.coverRule, isUrl = true)
    }

    /**
     * 保存封面规则
     * @param config 封面规则配置对象
     */
    fun saveCoverRule(config: CoverRule) {
        val json = GSON.toJson(config)
        saveCoverRule(json)
    }

    /**
     * 保存封面规则
     * @param json JSON字符串
     */
    fun saveCoverRule(json: String) {
        CacheManager.put(coverRuleConfigKey, json)
    }

    /**
     * 删除封面规则
     */
    fun delCoverRule() {
        CacheManager.delete(coverRuleConfigKey)
    }

    /**
     * 渲染HTML模板
     * 
     * 按顺序直接替换书名、作者占位符，不执行 HTML 转义或模板语法解析。
     * 
     * @param template HTML模板
     * @param bookName 书名
     * @param author 作者
     * @return 渲染后的HTML字符串
     */
    fun renderHtmlTemplate(template: String, bookName: String, author: String): String {
        return template
            .replace("{{bookName}}", bookName)
            .replace("{{author}}", author)
    }

    /**
     * 封面规则配置类
     * 
     * 用于定义自动搜索封面的规则，实现 BaseSource 接口
     * 以复用书源的规则解析能力
     * 
     * @property enable 是否启用此规则
     * @property searchUrl 搜索URL模板，支持书名变量
     * @property coverRule 从搜索结果页面提取封面URL的规则
     * @property concurrentRate 并发限制
     * @property loginUrl 登录地址
     * @property loginUi 登录界面配置
     * @property header 请求头配置
     * @property jsLib JS库
     * @property enabledCookieJar 是否启用Cookie管理
     */
    @Keep
    data class CoverRule(
        var enable: Boolean = true,
        var searchUrl: String,
        var coverRule: String,
        override var concurrentRate: String? = null,
        override var loginUrl: String? = null,
        override var loginUi: String? = null,
        override var header: String? = null,
        override var jsLib: String? = null,
        override var enabledCookieJar: Boolean? = false,
    ) : BaseSource {

        override fun getTag(): String {
            return "CoverRule"
        }

        override fun getKey(): String {
            return searchUrl
        }
    }

}
