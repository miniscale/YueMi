package io.legado.app.api.controller

import kotlinx.coroutines.delay

/**
 * 正文接口只为已存在的书等待目录入库；查询由旧接口传入，不在此引入新的数据层依赖。
 * 保留首次查询加最多 30 次一秒轮询，取消时由 delay 向上传播，不吞掉取消异常。
 */
internal suspend fun <B : Any, C : Any> awaitBookContentContext(
    findBook: () -> B?,
    findChapter: () -> C?,
): Pair<B, C>? {
    val book = findBook() ?: return null
    var chapter = findChapter()
    var wait = 0
    while (chapter == null && wait < 30) {
        delay(1000)
        chapter = findChapter()
        wait++
    }
    return chapter?.let { book to it }
}
