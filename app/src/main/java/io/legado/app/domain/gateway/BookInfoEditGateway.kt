package io.legado.app.domain.gateway

import io.legado.app.domain.model.BookInfoEditCommand
import io.legado.app.domain.model.BookInfoEditSnapshot

/** 书籍编辑的数据契约；实现须在提交数据库与缓存后才返回成功。 */
interface BookInfoEditGateway {
    suspend fun load(bookUrl: String): BookInfoEditSnapshot?
    suspend fun save(command: BookInfoEditCommand): BookInfoEditSnapshot
}
