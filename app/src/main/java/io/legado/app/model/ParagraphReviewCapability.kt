package io.legado.app.model

import io.legado.app.domain.model.ParagraphReviewContext
import kotlinx.coroutines.CancellationException

/**
 * 阅读页导航与仓库上下文解析共用的主动启用门禁。
 *
 * 三个协议函数均存在后才查询上下文；函数存在本身不代表已启用，关闭原生段评的书源应返回 null。
 * 脚本执行由调用者提供并安排线程，此对象本身不切换线程，也不持有阅读页。
 */
object ParagraphReviewCapability {
    const val CONTEXT_SCRIPT = """
        typeof getNativeParagraphReviewContext === 'function' &&
        typeof getNativeParagraphReviews === 'function' &&
        typeof getNativeParagraphReplies === 'function'
            ? getNativeParagraphReviewContext(__paragraphId) : null
    """

    /** 书源必须原样返回请求的段落标识，包括标题等哨兵值，避免打开错误段落。 */
    fun parseContext(paragraphId: String, json: String?): ParagraphReviewContext? =
        json?.let(ParagraphReviewProtocol::parseContext)?.takeIf { it.paragraphId == paragraphId }

    /** 先解析能力，再检查页面仍有效后执行导航；普通解析错误回退旧页面，协程取消直接向上传播。 */
    internal suspend fun route(
        paragraphId: String,
        evaluate: suspend () -> String?,
        isActive: () -> Boolean,
        openNative: (ParagraphReviewContext) -> Boolean,
        openLegacy: () -> Unit,
    ) {
        val context = try {
            parseContext(paragraphId, evaluate())
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
        if (!isActive()) return
        if (context == null || !openNative(context)) openLegacy()
    }
}
