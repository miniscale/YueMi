package io.legado.app.data.repository

import io.legado.app.data.dao.BookDao
import io.legado.app.domain.gateway.AudioProgressGateway
import io.legado.app.domain.model.AudioProgress

/** Only writes owned progress columns; unrelated book settings remain untouched. */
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
