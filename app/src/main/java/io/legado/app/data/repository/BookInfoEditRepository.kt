package io.legado.app.data.repository

import android.database.sqlite.SQLiteConstraintException
import androidx.room.RoomDatabase
import io.legado.app.data.appDb
import io.legado.app.data.dao.BookDao
import io.legado.app.data.entities.Book
import io.legado.app.domain.gateway.BookInfoEditGateway
import io.legado.app.domain.model.BookInfoEditCommand
import io.legado.app.domain.model.BookInfoEditSnapshot
import io.legado.app.help.book.BookHelp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 书籍编辑持久化边界，Entity 仅在数据层及缓存协作层使用。
 * 此事务需协调 DB 与文件系统，故在仓储编排；不是多个普通表写入的 DAO 事务。
 */
class BookInfoEditRepository(
    database: RoomDatabase,
    private val bookDao: BookDao,
    private val migrateCache: (Book, Book) -> (() -> Unit) = BookHelp::migrateEditCacheFolder,
    private val transaction: (() -> Unit) -> Unit = { database.runInTransaction(it) }
) : BookInfoEditGateway {
    companion object {
        fun createDefault(): BookInfoEditGateway = BookInfoEditRepository(appDb, appDb.bookDao)
    }

    /** 在 IO 线程读取不含实体可变配置的独立编辑快照。 */
    override suspend fun load(bookUrl: String): BookInfoEditSnapshot? = withContext(Dispatchers.IO) {
        bookDao.getBook(bookUrl)?.toSnapshot()
    }

    /**
     * 在 IO 线程提交页面字段，保留编辑期间更新的阅读进度等数据。
     * 唯一冲突拒绝保存；迁移失败回滚 DB，提交失败反向迁移缓存。
     * 补偿失败附加到原异常，调用方不可发布成功；进程死亡窗口需要额外的持久化恢复日志。
     */
    override suspend fun save(command: BookInfoEditCommand): BookInfoEditSnapshot = withContext(Dispatchers.IO) {
        var rollbackCache: (() -> Unit)? = null
        var saved: BookInfoEditSnapshot? = null
        try {
            transaction {
                val previous = checkNotNull(bookDao.getBook(command.bookUrl)) { "书籍已被删除" }
                val duplicate = bookDao.getBook(command.name, command.author)
                if (duplicate != null && duplicate.bookUrl != command.bookUrl) {
                    throw SQLiteConstraintException("存在相同书名作者书籍")
                }
                val updated = previous.copy(
                    name = command.name, author = command.author, type = command.type,
                    customCoverUrl = command.customCoverUrl, customIntro = command.customIntro
                )
                // @Update 的唯一索引仍是并发冲突的最终保护，不能用 REPLACE 覆盖另一条书籍。
                bookDao.update(updated)
                rollbackCache = migrateCache(previous, updated)
                saved = updated.toSnapshot()
            }
        } catch (failure: Throwable) {
            try {
                rollbackCache?.invoke()
            } catch (rollbackFailure: Throwable) {
                failure.addSuppressed(rollbackFailure)
            }
            throw failure
        }
        checkNotNull(saved)
    }

    private fun Book.toSnapshot() = BookInfoEditSnapshot(
        bookUrl, name, author, type, customCoverUrl, customIntro, coverUrl, intro, origin, originName
    )
}
