package io.legado.app.help.glide

import android.graphics.Bitmap
import androidx.collection.LruCache

/**
 * 两种封面加载器共用的进程内缓存。
 *
 * 缓存键由加载器沿用既有算法生成；容量按条目计数，延迟到首次使用时创建。
 * 全清必须先失效 HTML，再清文字位图和绘制标记；仅清 HTML 不影响文字封面。
 */
object CoverCacheStore {
    val nameBitmapCache by lazy { LruCache<String, Bitmap>(33) }
    val needNameBitmap by lazy { LruCache<String, Boolean>(99) }

    /** 模板改变时只失效 HTML，保留文字封面。 */
    fun clearHtmlCoverCache() {
        HtmlCoverRenderer.clearCache()
    }

    /** 恢复封面规则时按既有顺序使所有派生封面失效。 */
    fun clearAllCache() {
        clearHtmlCoverCache()
        nameBitmapCache.evictAll()
        needNameBitmap.evictAll()
    }
}
