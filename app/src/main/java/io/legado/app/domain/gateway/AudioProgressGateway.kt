package io.legado.app.domain.gateway

import io.legado.app.domain.model.AudioProgress

/** Short coordinate writes; caller runs these on its ordered IO dispatcher. */
interface AudioProgressGateway {
    suspend fun save(progress: AudioProgress)
    suspend fun saveTitle(bookUrl: String, chapterIndex: Int, title: String)

    /** The serialized configuration is an immutable call-time snapshot. */
    suspend fun saveReadConfig(bookUrl: String, readConfig: String)
}
