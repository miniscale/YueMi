package io.legado.app.domain.model

/** 编辑页独立快照；不携带阅读进度和可变的实体阅读配置。 */
data class BookInfoEditSnapshot(
    val bookUrl: String,
    var name: String,
    var author: String,
    var type: Int,
    var customCoverUrl: String?,
    var customIntro: String?,
    val coverUrl: String?,
    val intro: String?,
    val origin: String,
    val originName: String
) {
    fun toCommand() = BookInfoEditCommand(bookUrl, name, author, type, customCoverUrl, customIntro)
}

/** 仅允许修改编辑页字段，避免旧快照覆盖后台更新的其他数据。 */
data class BookInfoEditCommand(
    val bookUrl: String,
    val name: String,
    val author: String,
    val type: Int,
    val customCoverUrl: String?,
    val customIntro: String?
)
