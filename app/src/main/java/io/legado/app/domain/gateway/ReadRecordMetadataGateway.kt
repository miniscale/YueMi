package io.legado.app.domain.gateway

import io.legado.app.domain.model.ReadRecordBookKey

/** 阅读记录使用的书籍元数据边界，不向展示层暴露数据库实体。 */
interface ReadRecordMetadataGateway {
    /** 批量准备一页的书籍元数据，后续章节和封面查询复用同一缓存。 */
    suspend fun prepareReadRecordMetadata(keys: List<ReadRecordBookKey>)

    /** 失效当前元数据代次，旧任务不再写入新代缓存。 */
    fun invalidateReadRecordMetadata()

    suspend fun getChapterTitle(bookName: String, bookAuthor: String, chapterIndex: Int): String?
    suspend fun getBookDurChapterTitle(bookName: String, bookAuthor: String): String?
    suspend fun getBookCoverByNameAndAuthor(bookName: String, bookAuthor: String): String?
    suspend fun getAuthorByBookName(bookName: String): String?
    fun getConfiguredDefaultCover(): String?
}
