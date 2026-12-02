package io.legado.app.model

import android.content.Context
import android.content.Intent
import io.legado.app.help.CacheManager
import io.legado.app.model.analyzeRule.AnalyzeUrl.Companion.paramPattern
import io.legado.app.ui.book.read.nativeReview.NativeReviewActivity
import io.legado.app.utils.GSON
import io.legado.app.utils.fromJsonObject
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * 原生评论详情页的入口判定。
 *
 * 小型协议通过 Intent 传递；大型协议改走进程内存缓存，避免把正文放进 Binder 事务。
 * 含书源动作或无法完整解析的内容继续走阅读页原有 click/js 处理链。
 */
object NativeReviewPage {
    /** 留出 Binder 事务余量，避免接近系统事务大小上限。 */
    const val MAX_INTENT_SOURCE_SIZE = 32_000
    private const val CACHE_KEY_PREFIX = "native-review-page-"
    private val cacheReferences = ConcurrentHashMap<String, AtomicInteger>()

    fun retainCachedSource(key: String): String? {
        cacheReferences.computeIfAbsent(key) { AtomicInteger() }.incrementAndGet()
        return CacheManager.getFromMemory(key)?.toString()
    }

    fun releaseCachedSource(key: String) {
        val references = cacheReferences[key] ?: return
        if (references.decrementAndGet() <= 0) {
            cacheReferences.remove(key, references)
            CacheManager.deleteMemory(key)
        }
    }

    fun canOpen(rawSrc: String): Boolean {
        if (NativeReviewCard.parse(rawSrc) == null) return false
        val matcher = paramPattern.matcher(rawSrc)
        if (!matcher.find()) return true
        val options = GSON.fromJsonObject<Map<String, String>>(rawSrc.substring(matcher.end())).getOrNull()
            ?: return false
        return options.keys.none { it == "click" || it == "pclick" || it == "js" }
    }

    fun shouldUseMemoryCache(rawSrc: String): Boolean = rawSrc.length > MAX_INTENT_SOURCE_SIZE

    fun open(context: Context, rawSrc: String): Boolean {
        if (!canOpen(rawSrc)) return false
        val intent = Intent(context, NativeReviewActivity::class.java)
        val cacheKey = if (shouldUseMemoryCache(rawSrc)) {
            (CACHE_KEY_PREFIX + UUID.randomUUID().toString()).also { key ->
                CacheManager.putMemory(key, rawSrc)
                intent.putExtra(NativeReviewActivity.EXTRA_SOURCE_CACHE_KEY, key)
            }
        } else {
            intent.putExtra(NativeReviewActivity.EXTRA_SOURCE, rawSrc)
            null
        }
        try {
            context.startActivity(intent)
        } catch (_: Exception) {
            cacheKey?.let(CacheManager::deleteMemory)
            return false
        }
        return true
    }
}
