package io.legado.app.domain.model

import java.security.MessageDigest

/** 稳定的数据库键与原始书源操作；绝不放入 Intent。 */
data class ParagraphReviewLocator(
    val bookUrl: String,
    val sourceUrl: String,
    val chapterUrl: String,
    val chapterIndex: Int,
    val paragraphId: String,
    val context: ParagraphReviewContext? = null,
    val legacySrc: String = "",
    val legacyClick: String = "",
    // 仅作离线收藏展示快照；定位校验、令牌和收藏主键都不依赖书名与章节名。
    val bookName: String = "",
    val chapterName: String = "",
) {
    /** 使用固定的操作标签；URL、登录状态与书源脚本绝不能进入日志上下文。 */
    fun diagnosticContext(operation: String): String =
        "operation=$operation sourceHash=${sourceUrl.diagnosticHash()} " +
            "bookHash=${bookUrl.diagnosticHash()} chapterHash=${chapterUrl.diagnosticHash()} " +
            "chapterIndex=$chapterIndex paragraphId=$paragraphId"

    private fun String.diagnosticHash(): String =
        MessageDigest.getInstance("SHA-256").digest(toByteArray(Charsets.UTF_8))
            .take(6).joinToString("") { byte ->
                val value = byte.toInt() and 0xff
                "0123456789abcdef"[value ushr 4].toString() + "0123456789abcdef"[value and 0x0f]
            }
}
