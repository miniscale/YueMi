package io.legado.app.help.config

import io.legado.app.model.NativeReviewCardTemplate
import java.util.UUID

/**
 * 旧包模板的进程内一次性导入请求。导航仅传短 token；进程死亡后失效，不落入包或全局偏好。
 * 接收方必须先处理已有脏草稿，确认后仅将 [Request.template] 载入草稿，仍由用户应用。
 */
object NativeReviewCardTemplateImportRequests {
    const val EXTRA_TOKEN = "nativeReviewCardTemplateImportToken"
    private val store = Store()

    data class Request(
        val template: NativeReviewCardTemplate.Config,
        val packageId: String,
        val packageName: String,
    )

    /** 仅接受非空严格 v1 模板；无效内容抛出 [IllegalArgumentException]，绝不降级为默认值。 */
    fun stage(templateText: String, packageId: String, packageName: String): String =
        store.stage(templateText, packageId, packageName)

    /** 供待确认界面按短 token 恢复；不消费请求，同样遵守时效，不允许据此直接应用 SSOT。 */
    fun peek(token: String?): Request? = store.peek(token)

    /** 最多消费一次；未知、超时或进程重建后的请求返回 null，由调用方提示重新打开旧包。 */
    fun consume(token: String?): Request? = store.consume(token)

    /** 请求最多保留 10 分钟、共 8 条；新增时超出容量会淘汰最早加入的请求。 */
    internal class Store(private val nowNanos: () -> Long = System::nanoTime) {
        private data class Entry(val request: Request, val createdAt: Long)
        private val entries = LinkedHashMap<String, Entry>()

        @Synchronized
        fun stage(templateText: String, packageId: String, packageName: String): String {
            require(templateText.isNotBlank())
            val template = requireNotNull(NativeReviewCardTemplate.parse(templateText))
            val now = nowNanos()
            prune(now)
            while (entries.size >= MAX_REQUESTS) entries.remove(entries.keys.first())
            val token = UUID.randomUUID().toString()
            entries[token] = Entry(Request(template, packageId, packageName), now)
            return token
        }

        @Synchronized
        fun peek(token: String?): Request? {
            prune(nowNanos())
            return entries[token]?.request
        }

        @Synchronized
        fun consume(token: String?): Request? {
            prune(nowNanos())
            return entries.remove(token)?.request
        }

        private fun prune(now: Long) {
            entries.entries.removeAll { now - it.value.createdAt >= TTL_NANOS }
        }
    }

    private const val MAX_REQUESTS = 8
    private const val TTL_NANOS = 600_000_000_000L
}
