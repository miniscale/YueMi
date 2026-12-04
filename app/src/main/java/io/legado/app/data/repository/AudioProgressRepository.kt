package io.legado.app.data.repository

import io.legado.app.data.dao.BookDao
import io.legado.app.domain.gateway.AudioProgressGateway
import io.legado.app.domain.model.AudioProgress

/** 仅更新各操作负责的列，避免覆盖无关的书籍设置。 */
class AudioProgressRepository(private val bookDao: BookDao) : AudioProgressGateway {
    override suspend fun save(progress: AudioProgress) {
        bookDao.saveAudioProgress(progress.bookUrl, progress.chapterIndex, progress.position, progress.savedAt, progress.variable)
    }

    override suspend fun saveTitle(bookUrl: String, chapterIndex: Int, title: String) {
        bookDao.saveAudioChapterTitle(bookUrl, chapterIndex, title)
    }

    override suspend fun saveReadConfig(bookUrl: String, readConfig: String) {
        bookDao.saveAudioReadConfig(bookUrl, readConfig)
    }
}
