package io.legado.app.domain.gateway

import io.legado.app.domain.model.AudioProgress

/** 进度坐标等字段的短时写入接口；调用方在有序的 IO 调度器上执行。 */
interface AudioProgressGateway {
    suspend fun save(progress: AudioProgress)
    suspend fun saveTitle(bookUrl: String, chapterIndex: Int, title: String)

    /** 序列化配置是调用时捕获的不可变快照。 */
    suspend fun saveReadConfig(bookUrl: String, readConfig: String)
}
