package io.legado.app.domain.model

/** 显式的稳定身份，绝不从可变的阅读器单例推断。 */
data class ReviewSettingsIdentity(val sourceUrl: String, val bookUrl: String, val chapterUrl: String, val chapterIndex: Int)

/** 本地能力快照；选定 provider 不代表已获取数据。 */
data class ReviewSettingsContext(
    val identity: ReviewSettingsIdentity,
    val sourceName: String,
    val bookName: String,
    val chapterName: String,
    val providers: List<String>,
    val fingerprint: String,
    val diagnostic: String? = null,
    val dataFingerprint: String = fingerprint,
)
