package io.legado.app.model

import io.legado.app.domain.model.ReviewCardDiagnostic
import io.legado.app.domain.model.ReviewCardResult

/**
 * 进程内有界诊断记录，只保存身份键与过滤后的诊断码，不保存卡片正文、脚本或凭据。
 *
 * 调用者须先确认阅读请求仍有效；此处再次校验书源及认证指纹，隔离规则或账号变更前的结果。
 * 最多保留 32 个身份键，每键最多 16 条诊断，重新发布会将该键移至淘汰队列末尾。
 */
object NativeReviewCardDiagnostics {
    data class Key(val sourceUrl: String, val bookUrl: String, val chapterUrl: String,
        val chapterIndex: Int, val contextFingerprint: String)
    private val entries = linkedMapOf<Key, List<ReviewCardDiagnostic>>()

    /** 指纹为空或与结果不符时忽略；诊断字段仅接受最多 64 字符的字母、数字和下划线。 */
    @Synchronized fun publish(key: Key, result: ReviewCardResult) {
        if (key.contextFingerprint.isBlank() || result.contextFingerprint != key.contextFingerprint) return
        val safe = result.diagnostics.take(16).map { diagnostic ->
            diagnostic.copy(kind = diagnostic.kind.safeCode(), status = diagnostic.status.safeCode(),
                reason = diagnostic.reason.safeCode())
        }
        entries.remove(key)
        entries[key] = safe
        while (entries.size > 32) entries.remove(entries.keys.first())
    }

    /** 返回此精确身份键的诊断副本；null 表示尚无记录，本方法不会发起请求。 */
    @Synchronized fun latest(key: Key): List<ReviewCardDiagnostic>? = entries[key]?.toList()

    private fun String.safeCode(): String = takeIf { length <= 64 && all { it.isLetterOrDigit() || it == '_' } }.orEmpty()
}
