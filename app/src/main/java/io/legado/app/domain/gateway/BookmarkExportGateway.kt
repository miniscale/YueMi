package io.legado.app.domain.gateway

import java.io.OutputStream

/** 导出书签，不向调用方暴露数据库实体。 */
interface BookmarkExportGateway {

    /** 写入 JSON；输出流由调用方创建和关闭。 */
    suspend fun exportJson(outputStream: OutputStream)

    /** 按书名、作者分组写入 Markdown；输出流由调用方创建和关闭。 */
    suspend fun exportMarkdown(outputStream: OutputStream)
}
