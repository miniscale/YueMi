package io.legado.app.ui.book.read.paragraphReview

import io.legado.app.domain.model.ParagraphReviewItem
import io.legado.app.domain.model.ParagraphReviewLocator
import java.security.MessageDigest

/** 本机保存的评论快照；只记录定位、展示内容和保存时间，不携带登录态或书源凭据。 */
internal data class ReviewFavorite(
    val key: String,
    val sourceUrl: String,
    val bookUrl: String,
    val bookName: String,
    val chapterUrl: String,
    val chapterIndex: Int,
    val chapterName: String,
    val paragraphId: String,
    val quote: String,
    val item: ParagraphReviewItem,
    val savedAt: Long,
    /** 回复所属主评 id；根评论为 null。旧收藏文件缺省该字段时按根评论读取。 */
    val rootId: String? = null,
)

/** 以长度前缀隔离各定位字段后取摘要，避免分隔符歧义，也不把原始 URL 拼成可读主键。 */
internal fun reviewFavoriteKey(
    locator: ParagraphReviewLocator,
    itemId: String,
    rootId: String? = null,
): String {
    val normalizedRootId = normalizeFavoriteRootId(rootId)
    val digest = MessageDigest.getInstance("SHA-256")
    val fields = mutableListOf(
        "v1",
        locator.sourceUrl,
        locator.bookUrl,
        locator.chapterUrl,
        locator.chapterIndex.toString(),
        locator.paragraphId,
        itemId,
    )
    // 根评论保持旧 v1 摘要，确保历史收藏的 key 继续命中；回复追加所属主评，避免跨主评同名 id 冲突。
    if (normalizedRootId != null) {
        fields += "reply"
        fields += normalizedRootId
    }
    fields.forEach { field ->
        val bytes = field.toByteArray(Charsets.UTF_8)
        digest.update(bytes.size.toString().toByteArray(Charsets.UTF_8))
        digest.update(':'.code.toByte())
        digest.update(bytes)
    }
    return "rf1:" + digest.digest().toHex()
}

internal fun normalizeFavoriteRootId(rootId: String?): String? =
    rootId?.takeIf { it.isNotBlank() }

/** 与段评惰性列表行的稳定 key 保持一致：根评论与各主评下的回复使用不同 identity。 */
internal fun reviewFavoriteIdentity(itemId: String, rootId: String?): String {
    val normalizedRootId = normalizeFavoriteRootId(rootId)
    return if (normalizedRootId == null) "root:$itemId" else "reply:$normalizedRootId:$itemId"
}

/** 构造可离线回看的快照；回复只保留数量，不把嵌套正文复制进收藏文件。 */
internal fun makeReviewFavorite(
    locator: ParagraphReviewLocator,
    bookName: String,
    chapterName: String,
    quote: String,
    item: ParagraphReviewItem,
    now: Long,
    rootId: String? = null,
): ReviewFavorite = ReviewFavorite(
    key = reviewFavoriteKey(locator, item.id, rootId),
    sourceUrl = locator.sourceUrl,
    bookUrl = locator.bookUrl,
    bookName = bookName,
    chapterUrl = locator.chapterUrl,
    chapterIndex = locator.chapterIndex,
    chapterName = chapterName,
    paragraphId = locator.paragraphId,
    quote = quote,
    item = item.copy(
        replies = emptyList(),
        badges = item.badges.toList(),
        badgeDetails = item.badgeDetails.toList(),
    ),
    savedAt = now,
    rootId = normalizeFavoriteRootId(rootId),
)

private const val HEX_DIGITS = "0123456789abcdef"

private fun ByteArray.toHex(): String = buildString(size * 2) {
    for (byte in this@toHex) {
        val value = byte.toInt() and 0xff
        append(HEX_DIGITS[value ushr 4])
        append(HEX_DIGITS[value and 0x0f])
    }
}
