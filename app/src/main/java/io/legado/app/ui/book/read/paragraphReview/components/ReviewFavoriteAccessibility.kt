package io.legado.app.ui.book.read.paragraphReview.components

internal const val FAVORITE_CONTEXT_MAX_CODE_POINTS = 24

private val MULTIPLE_SPACES = Regex(" +")

/** 无障碍操作上下文保持单行并按码点截断，避免长正文或代理对破坏朗读内容。 */
internal fun favoriteContextExcerpt(
    text: String,
    maxCodePoints: Int = FAVORITE_CONTEXT_MAX_CODE_POINTS,
): String {
    require(maxCodePoints > 0) { "maxCodePoints must be positive" }
    if (text.isEmpty()) return ""
    val cleaned = buildString(text.length) {
        for (char in text) {
            append(if (char.isWhitespace() || char.isISOControl()) ' ' else char)
        }
    }
    val normalized = cleaned.trim().replace(MULTIPLE_SPACES, " ")
    if (normalized.isEmpty()) return ""
    if (normalized.codePointCount(0, normalized.length) <= maxCodePoints) return normalized
    val end = normalized.offsetByCodePoints(0, maxCodePoints)
    return normalized.substring(0, end).trimEnd() + "…"
}

/** 卡片上的收藏按钮用作者、楼层与正文开头区分同作者的不同条目。 */
internal fun favoriteCardContext(
    author: String,
    content: String,
    floorLabel: String?,
    noTextLabel: String,
    maxCodePoints: Int = FAVORITE_CONTEXT_MAX_CODE_POINTS,
): String {
    val authorPart = favoriteContextExcerpt(author, maxCodePoints)
    val floorPart = floorLabel?.let { favoriteContextExcerpt(it, maxCodePoints) }.orEmpty()
    val contentPart = favoriteContextExcerpt(content, maxCodePoints)
    val parts = ArrayList<String>(3)
    if (authorPart.isNotEmpty()) parts += authorPart
    if (floorPart.isNotEmpty()) parts += floorPart
    if (contentPart.isNotEmpty()) {
        parts += contentPart
    } else if (floorPart.isEmpty()) {
        noTextLabel.trim().takeIf { it.isNotEmpty() }?.let(parts::add)
    }
    return parts.joinToString(" · ")
}

/** 收藏弹窗的移除操作还需书名与章节，保证同作者跨书章收藏也能被 TalkBack 区分。 */
internal fun favoriteDialogContext(
    author: String,
    book: String,
    chapter: String,
    content: String,
    floorLabel: String?,
    noTextLabel: String,
    maxCodePoints: Int = FAVORITE_CONTEXT_MAX_CODE_POINTS,
): String {
    val parts = ArrayList<String>(5)
    for (value in listOf(author, book, chapter)) {
        favoriteContextExcerpt(value, maxCodePoints).takeIf { it.isNotEmpty() }?.let(parts::add)
    }
    val floorPart = floorLabel?.let { favoriteContextExcerpt(it, maxCodePoints) }.orEmpty()
    val contentPart = favoriteContextExcerpt(content, maxCodePoints)
    if (floorPart.isNotEmpty()) parts += floorPart
    if (contentPart.isNotEmpty()) {
        parts += contentPart
    } else if (floorPart.isEmpty()) {
        noTextLabel.trim().takeIf { it.isNotEmpty() }?.let(parts::add)
    }
    return parts.joinToString(" · ")
}
