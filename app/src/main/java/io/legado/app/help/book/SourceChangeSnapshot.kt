package io.legado.app.help.book

import io.legado.app.data.entities.Book

/** 换源前隔离阅读配置，并保留 Book.copy() 不会复制的解析结果；文件类书源不再请求目录。 */
internal fun Book.snapshotForSourceChange(): Book = copy(readConfig = readConfig?.copy()).also {
    it.tocHtml = tocHtml
    it.infoHtml = infoHtml
    it.downloadUrls = downloadUrls?.toList()
}
