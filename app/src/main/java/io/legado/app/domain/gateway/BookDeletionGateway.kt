package io.legado.app.domain.gateway

/** 按书籍 URL 删除持久化记录，不向领域层暴露实体或 DAO。 */
fun interface BookDeletionGateway {
    fun delete(bookUrl: String)
}
