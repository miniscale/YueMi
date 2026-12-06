package io.legado.app.model

import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import io.legado.app.constant.AppLog
import io.legado.app.data.appDb
import io.legado.app.data.repository.ParagraphReviewReaderContext
import io.legado.app.data.repository.ParagraphReviewRepository
import io.legado.app.domain.gateway.ParagraphReviewGateway
import io.legado.app.domain.model.ParagraphReviewLocator
import io.legado.app.ui.book.read.paragraphReview.ParagraphReviewDialogFragment
import java.lang.ref.WeakReference
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 只有阅读页宿主负责旧页面操作；导航器仅以弱引用保留桥接，避免令 Activity 延长生命周期。 */
interface ParagraphReviewLegacyHost {
    fun isParagraphReviewContextActive(locator: ParagraphReviewLocator): Boolean
    fun openLegacyParagraphReview(locator: ParagraphReviewLocator): Boolean
}

/** 主动启用的段评导航；使用有界进程内令牌缓存，不把脚本放进 Intent extra。 */
object ParagraphReviewNavigator {
    const val EXTRA_TOKEN = "paragraphReviewToken"
    private val cache = ParagraphReviewTokenCache<ParagraphReviewDestination>()
    private val clickPattern = Regex("""\s*showBrowser\s*\(\s*(-10|-1|[0-9]{1,24})\s*\)\s*;?\s*""")

    /** 校验显式标记或旧标题气泡的固定动作；原生开关仍由书源能力门禁决定。 */
    fun matchingClick(src: String, click: String? = null): String? {
        val paragraphId = ParagraphReviewProtocol.readerParagraphId(src) ?: return null
        val action = click?.takeIf { it.isNotBlank() }
            ?: ParagraphReviewProtocol.markerClick(src)
            ?: ParagraphReviewProtocol.legacyTitleClick(src) ?: return null
        return action.takeIf { clickPattern.matchEntire(it)?.groupValues?.get(1) == paragraphId }
    }

    /** dp/SVG 被渲染为软件气泡时，仅把协议身份和已校验动作带入新载体。 */
    fun preserveMarker(src: String, bubbleUrl: String): String {
        val paragraphId = ParagraphReviewProtocol.readerParagraphId(src) ?: return bubbleUrl
        val click = matchingClick(src) ?: return bubbleUrl
        // 只保留已校验的固定动作，绝不携带任意选项脚本。
        val options = com.google.gson.JsonObject().apply {
            addProperty("nativeReview", ParagraphReviewProtocol.MARKER)
            addProperty("paragraphId", paragraphId)
            addProperty("pclick", click)
            addProperty("click", click)
        }
        // 分隔符让 JSON 后缀不会混入渲染器最终的查询值。
        return "$bubbleUrl&,$options"
    }

    /** 在导航边界捕获书源、书籍和章节；UI 与 ViewModel 只接收网关，不直接持有可变阅读状态。 */
    fun openFromReader(
        activity: AppCompatActivity,
        locator: ParagraphReviewLocator,
        host: ParagraphReviewLegacyHost,
    ): Boolean {
        val source = ReadBook.bookSource ?: return false
        val book = ReadBook.book ?: return false
        val chapter = ReadBook.curTextChapter?.chapter ?: return false
        if (matchingClick(locator.legacySrc, locator.legacyClick) == null ||
            ParagraphReviewProtocol.readerParagraphId(locator.legacySrc) != locator.paragraphId ||
            !host.isParagraphReviewContextActive(locator)
        ) return false
        val readerContext = ParagraphReviewReaderContext(source, book, chapter)
        activity.lifecycleScope.launch {
            ParagraphReviewCapability.route(
                paragraphId = locator.paragraphId,
                evaluate = { readerContext.evaluateNativeCapability(locator.paragraphId) },
                isActive = {
                    !activity.isFinishing && !activity.isDestroyed &&
                        host.isParagraphReviewContextActive(locator)
                },
                openNative = { context -> open(activity, locator.copy(context = context), host, readerContext) },
                openLegacy = { host.openLegacyParagraphReview(locator) },
            )
        }
        return true
    }

    /** 仅在共享能力门禁通过后打开；首屏数据加载由 Fragment/网关生命周期负责。 */
    private fun open(
        activity: AppCompatActivity,
        locator: ParagraphReviewLocator,
        host: ParagraphReviewLegacyHost,
        initialContext: ParagraphReviewReaderContext? = null,
    ): Boolean {
        if (locator.context?.paragraphId != locator.paragraphId ||
            matchingClick(locator.legacySrc, locator.legacyClick) == null ||
            ParagraphReviewProtocol.readerParagraphId(locator.legacySrc) != locator.paragraphId
        ) return false
        if (activity.isFinishing || activity.isDestroyed || !host.isParagraphReviewContextActive(locator)) return false
        val fragmentManager = activity.supportFragmentManager
        if (fragmentManager.isStateSaved) return false
        if (fragmentManager.findFragmentByTag(ParagraphReviewDialogFragment.TAG) != null) return true
        var token: String? = null
        return try {
            // 预检只批准这一次 UI 启动；仓库会按当前账号身份重新解析，避免门禁与首个请求之间
            // 发生登录或设置变化时复用旧上下文。
            val createdToken = cache.put(ParagraphReviewDestination(locator.copy(context = null), host, initialContext))
            token = createdToken
            ParagraphReviewDialogFragment.newInstance(createdToken)
                .showNow(fragmentManager, ParagraphReviewDialogFragment.TAG)
            true
        } catch (error: Exception) {
            token?.let { cache.release(it) }
            AppLog.put("AppTag.ParagraphReview: ${locator.diagnosticContext("launch")}", error)
            false
        }
    }

    fun repository(
        locator: ParagraphReviewLocator,
        initialContext: ParagraphReviewReaderContext? = null,
        isInitialContextActive: suspend () -> Boolean = { true },
    ): ParagraphReviewGateway = ParagraphReviewRepository(
        appDb.bookDao,
        appDb.bookChapterDao,
        appDb.bookSourceDao,
        locator,
        initialContext = initialContext,
        isInitialContextActive = isInitialContextActive,
    )

    fun retain(token: String): ParagraphReviewLocator? = cache.retain(token)?.locator

    /** 阅读页能力预检成功后，由 VM 通过此网关负责加载页面。 */
    fun gateway(token: String): ParagraphReviewGateway? =
        cache.peek(token)?.let { destination ->
            repository(destination.locator, destination.takeInitialContext()) {
                withContext(Dispatchers.Main.immediate) {
                    destination.isActive()
                }
            }
        }

    /** 阅读页重建且书章恢复后重新绑定宿主；令牌所有权和协议定位保持不变。 */
    fun rebind(token: String, host: ParagraphReviewLegacyHost): Boolean =
        cache.peek(token)?.rebind(host) == true

    fun openLegacy(token: String): Boolean = cache.peek(token)?.openLegacy() == true

    fun release(token: String, keepForRecreation: Boolean = false) = cache.release(token, keepForRecreation)
}

/** 保留的令牌可跟随重建后的阅读页，同时不强引用任一 Activity。 */
internal class ParagraphReviewDestination(
    val locator: ParagraphReviewLocator,
    host: ParagraphReviewLegacyHost,
    initialContext: ParagraphReviewReaderContext? = null,
) {
    private var host = WeakReference(host)
    private val initialContext = java.util.concurrent.atomic.AtomicReference(initialContext)

    fun takeInitialContext(): ParagraphReviewReaderContext? = initialContext.getAndSet(null)

    fun isActive(): Boolean = host.get()?.isParagraphReviewContextActive(locator) == true

    fun rebind(candidate: ParagraphReviewLegacyHost): Boolean {
        if (!candidate.isParagraphReviewContextActive(locator)) return false
        host = WeakReference(candidate)
        return true
    }

    fun openLegacy(): Boolean {
        val current = host.get() ?: return false
        if (!current.isParagraphReviewContextActive(locator)) return false
        return current.openLegacyParagraphReview(locator)
    }
}

/** 带引用计数的不透明令牌：活跃页面保留至释放，待重建条目在 TTL 到期后清理。 */
internal class ParagraphReviewTokenCache<T>(
    private val maxEntries: Int = 8,
    private val ttlMillis: Long = 10 * 60 * 1000L,
    private val now: () -> Long = { System.nanoTime() / 1_000_000 },
) {
    private data class Entry<T>(val value: T, var expires: Long, var owners: Int = 0)
    private val entries = linkedMapOf<String, Entry<T>>()

    /** 缓存容量和存活时间必须为正，避免令牌立即失效或无限增长。 */
    init { require(maxEntries > 0 && ttlMillis > 0) }

    @Synchronized fun put(value: T): String {
        prune()
        if (entries.size >= maxEntries) {
            val victim = entries.entries.firstOrNull { it.value.owners == 0 }?.key
                ?: error("Paragraph review navigation capacity reached")
            entries.remove(victim)
        }
        return UUID.randomUUID().toString().also { entries[it] = Entry(value, now() + ttlMillis) }
    }

    @Synchronized fun retain(token: String): T? {
        prune()
        return entries[token]?.also { it.owners++ }?.value
    }

    @Synchronized fun peek(token: String): T? { prune(); return entries[token]?.value }

    @Synchronized fun release(token: String, keepForRecreation: Boolean = false) {
        val entry = entries[token] ?: return
        entry.owners = (entry.owners - 1).coerceAtLeast(0)
        if (entry.owners == 0) {
            if (keepForRecreation) entry.expires = now() + ttlMillis else entries.remove(token)
        }
        prune()
    }

    @Synchronized fun size(): Int { prune(); return entries.size }

    private fun prune() { entries.entries.removeAll { it.value.owners == 0 && it.value.expires <= now() } }
}
