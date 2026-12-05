package io.legado.app.data.repository

import android.app.Application
import android.database.sqlite.SQLiteConstraintException
import android.database.sqlite.SQLiteDiskIOException
import androidx.lifecycle.viewModelScope
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.legado.app.base.BaseViewModel
import io.legado.app.data.AppDatabase
import io.legado.app.data.dao.ServerDao
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.Server
import io.legado.app.domain.model.BookInfoEditCommand
import io.legado.app.domain.model.ServerConfigSnapshot
import io.legado.app.help.book.BookEditCacheMigration
import io.legado.app.model.ReadBook
import io.legado.app.ui.book.import.remote.ServerConfigViewModel
import io.legado.app.ui.book.info.edit.BookInfoEditViewModel
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** 使用真实 Room 事务及独立文件夹覆盖编辑失败的副作用。 */
@RunWith(AndroidJUnit4::class)
class MetadataEditTransactionTest {
    private lateinit var database: AppDatabase
    private lateinit var root: File
    private val original = Book(bookUrl = "edit-a", name = "Alpha", author = "Author", durChapterIndex = 7)

    @Before
    fun setUp() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        database = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        root = File(context.cacheDir, "metadata-edit-${System.nanoTime()}").apply { mkdirs() }
        File(root, "old").mkdirs()
        File(root, "old/chapter.txt").writeText("offline chapter")
        database.bookDao.insert(original)
    }

    @After
    fun tearDown() {
        database.close()
        root.deleteRecursively()
    }

    private fun migrate(): () -> Unit = BookEditCacheMigration.move(File(root, "old"), File(root, "new"))

    private fun repository(failMigration: Boolean = false) = BookInfoEditRepository(
        database, database.bookDao,
        migrateCache = { _, _ ->
            if (failMigration) throw IOException("injected rename failure")
            migrate()
        }
    )

    private fun command(name: String) = BookInfoEditCommand(
        original.bookUrl, name, original.author, original.type, original.customCoverUrl, original.customIntro
    )

    private fun BookInfoEditRepository.saveName(name: String) = runBlocking { save(command(name)) }

    // 失败注入局限于测试 DAO；调用与 Room 生成 DAO 相同的默认事务体。
    private fun serverRepository(failInsert: () -> Boolean) = ServerConfigRepository(
        object : ServerDao by database.serverDao {
            override fun insert(vararg server: Server) {
                if (failInsert()) throw SQLiteDiskIOException("injected insert failure")
                database.serverDao.insert(*server)
            }

            override fun replace(previousId: Long?, replacement: Server) {
                database.runInTransaction { super<ServerDao>.replace(previousId, replacement) }
            }
        }
    )

    @Test
    fun nameConflictDoesNotTouchCacheOrOriginal() {
        database.bookDao.insert(Book(bookUrl = "edit-b", name = "Beta", author = "Author"))
        assertThrows(SQLiteConstraintException::class.java) { repository().saveName("Beta") }
        assertEquals("Alpha", original.name)
        assertEquals("Alpha", database.bookDao.getBook(original.bookUrl)?.name)
        assertEquals("offline chapter", File(root, "old/chapter.txt").readText())
        assertFalse(File(root, "new").exists())
    }

    @Test
    fun successfulRenamePreservesOfflineContentAndLatestProgress() {
        database.bookDao.update(original.copy(durChapterIndex = 19))
        val saved = repository().saveName("Beta")
        assertEquals("Beta", saved.name)
        assertEquals(19, database.bookDao.getBook(original.bookUrl)?.durChapterIndex)
        assertEquals("Alpha", original.name)
        assertEquals("offline chapter", File(root, "new/chapter.txt").readText())
    }

    @Test
    fun migrationFailureRollsBackMetadata() {
        assertThrows(IOException::class.java) { repository(true).saveName("Beta") }
        assertEquals("Alpha", database.bookDao.getBook(original.bookUrl)?.name)
        assertEquals("offline chapter", File(root, "old/chapter.txt").readText())
    }

    @Test
    fun existingCacheTargetRollsBackMetadataWithoutOverwrite() {
        File(root, "new").mkdirs()
        File(root, "new/chapter.txt").writeText("other content")
        assertThrows(IOException::class.java) { repository().saveName("Beta") }
        assertEquals("Alpha", database.bookDao.getBook(original.bookUrl)?.name)
        assertEquals("offline chapter", File(root, "old/chapter.txt").readText())
        assertEquals("other content", File(root, "new/chapter.txt").readText())
    }

    @Test
    fun transactionFailureAfterRenameRestoresCache() {
        val repo = BookInfoEditRepository(database, database.bookDao,
            migrateCache = { _, _ -> migrate() },
            transaction = { block ->
                database.runInTransaction {
                    block()
                    throw SQLiteDiskIOException("injected commit failure")
                }
            })
        assertThrows(SQLiteDiskIOException::class.java) { repo.saveName("Beta") }
        assertEquals("Alpha", database.bookDao.getBook(original.bookUrl)?.name)
        assertEquals("offline chapter", File(root, "old/chapter.txt").readText())
    }

    @Test
    fun compensationFailureIsAttachedToOriginalFailure() {
        val commitFailure = SQLiteDiskIOException("injected commit failure")
        val compensationFailure = IOException("injected compensation failure")
        var compensationCalls = 0
        val repo = BookInfoEditRepository(database, database.bookDao,
            migrateCache = { _, _ ->
                val undo: () -> Unit = {
                    compensationCalls++
                    throw compensationFailure
                }
                undo
            },
            transaction = { block ->
                database.runInTransaction {
                    block()
                    throw commitFailure
                }
            })
        val error = assertThrows(SQLiteDiskIOException::class.java) { repo.saveName("Beta") }
        // Debug 协程栈恢复可复制异常，原异常及 suppressed 保留在 cause 链，不能只检查最外层。
        val propagatedFailures = generateSequence<Throwable>(error) { it.cause }
        assertTrue("原事务异常必须继续传播", propagatedFailures.any { it === commitFailure })
        assertEquals(1, compensationCalls)
        assertEquals(1, commitFailure.suppressed.size)
        assertSame(compensationFailure, commitFailure.suppressed.single())
        assertEquals("Alpha", database.bookDao.getBook(original.bookUrl)?.name)
    }

    @Test
    fun serverInsertIoFailurePreservesPreviousRow() {
        database.serverDao.insert(Server(id = 11, name = "old"))
        val repo = serverRepository { true }
        assertThrows(SQLiteDiskIOException::class.java) {
            runBlocking { repo.save(11, ServerConfigSnapshot(id = 12, name = "new")) }
        }
        assertEquals("old", database.serverDao.get(11)?.name)
        assertNull(database.serverDao.get(12))
    }

    @Test
    fun serverReplacementAndCreationCommit() = runBlocking {
        // 此处直接使用 Room 生成 DAO，覆盖真正的 @Transaction 入口。
        val repo = ServerConfigRepository(database.serverDao)
        repo.save(null, ServerConfigSnapshot(id = 11, name = "old"))
        repo.save(11, ServerConfigSnapshot(id = 12, name = "new"))
        assertNull(database.serverDao.get(11))
        assertEquals("new", database.serverDao.get(12)?.name)
        // REPLACE 普通主键冲突仍应成功，不能当成 I/O 失败测试。
        repo.save(null, ServerConfigSnapshot(id = 12, name = "replaced"))
        assertEquals("replaced", database.serverDao.get(12)?.name)
    }

    private fun awaitSave(viewModel: BaseViewModel, save: () -> Unit) {
        var jobs = emptyList<Job>()
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            save()
            jobs = viewModel.viewModelScope.coroutineContext[Job]!!.children.toList()
        }
        runBlocking { withTimeout(10_000) { jobs.joinAll() } }
    }

    private val application: Application
        get() = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as Application

    @Test
    fun failedBookSaveDoesNotPublishReaderOrSuccessAndCanRetry() {
        val previousReader = ReadBook.book
        val repo = repository()
        val viewModel = BookInfoEditViewModel(application, repo)
        val draft = runBlocking { repo.load(original.bookUrl) }
        var successful = false
        database.bookDao.insert(Book(bookUrl = "edit-b", name = "Beta", author = "Author"))
        try {
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                ReadBook.book = original
                viewModel.book = draft
            }
            awaitSave(viewModel) { viewModel.saveBook(command("Beta")) { successful = true } }
            assertFalse(successful)
            assertSame(original, ReadBook.book)
            assertEquals("Alpha", viewModel.book?.name)
            awaitSave(viewModel) { viewModel.saveBook(command("Gamma")) { successful = true } }
            assertTrue(successful)
            assertEquals("Gamma", ReadBook.book?.name)
            assertEquals(7, ReadBook.book?.durChapterIndex)
        } finally {
            InstrumentationRegistry.getInstrumentation().runOnMainSync { ReadBook.book = previousReader }
        }
    }

    @Test
    fun failedServerSaveDoesNotPublishMemoryOrSuccessAndCanRetry() {
        val old = ServerConfigSnapshot(id = 11, name = "old")
        database.serverDao.insert(Server(id = old.id, name = old.name))
        var failInsert = true
        val viewModel = ServerConfigViewModel(application, serverRepository { failInsert })
        var successful = false
        InstrumentationRegistry.getInstrumentation().runOnMainSync { viewModel.server = old }
        awaitSave(viewModel) { viewModel.save(ServerConfigSnapshot(id = 12, name = "new")) { successful = true } }
        assertFalse(successful)
        assertSame(old, viewModel.server)
        assertEquals("old", database.serverDao.get(11)?.name)
        failInsert = false
        awaitSave(viewModel) { viewModel.save(ServerConfigSnapshot(id = 12, name = "new")) { successful = true } }
        assertTrue(successful)
        assertEquals("new", viewModel.server?.name)
        assertNull(database.serverDao.get(11))
    }
}
