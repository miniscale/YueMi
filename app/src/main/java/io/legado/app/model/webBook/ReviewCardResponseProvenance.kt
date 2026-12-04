package io.legado.app.model.webBook

import java.lang.ref.WeakReference
import java.security.MessageDigest

/** 以有界记录关联同一书籍对象、原始 HTML 摘要及请求时捕获的账号指纹，供复用时核对。 */
internal class ReviewCardResponseProvenance(private val maxEntries: Int = 16) {
    private data class Entry(val owner: WeakReference<Any>, val context: String,
        val fingerprint: String, val rawHash: String, val responseBase: String)
    private val entries = ArrayDeque<Entry>()

    @Synchronized
    fun remember(owner: Any, context: String, fingerprint: String, raw: String, responseBase: String) {
        entries.removeAll { it.owner.get() == null || it.owner.get() === owner }
        if (fingerprint.isBlank() || raw.length > 2 * 1024 * 1024 || maxEntries <= 0) return
        entries.addLast(Entry(WeakReference(owner), context, fingerprint, hash(raw), responseBase))
        while (entries.size > maxEntries) entries.removeFirst()
    }

    @Synchronized
    fun responseBase(owner: Any, context: String, fingerprint: String, raw: String): String? {
        entries.removeAll { it.owner.get() == null }
        val entry = entries.lastOrNull { it.owner.get() === owner } ?: return null
        if (entry.context != context || entry.fingerprint != fingerprint || raw.length > 2 * 1024 * 1024) return null
        return entry.responseBase.takeIf { entry.rawHash == hash(raw) }
    }

    // 直接对 UTF-16 代码单元计算摘要，避免为原始响应额外分配完整字节数组。
    private fun hash(raw: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
        raw.forEach { digest.update((it.code shr 8).toByte()); digest.update(it.code.toByte()) }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
