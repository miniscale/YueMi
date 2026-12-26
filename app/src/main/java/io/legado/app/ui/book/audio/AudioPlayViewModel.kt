package io.legado.app.ui.book.audio

import android.app.Application
import android.content.Intent
import androidx.lifecycle.MutableLiveData
import io.legado.app.R
import io.legado.app.base.BaseViewModel
import io.legado.app.constant.AppLog
import io.legado.app.constant.BookType
import io.legado.app.constant.EventBus
import io.legado.app.help.book.BookDeletion
import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.BookSource
import io.legado.app.help.book.BookHelp
import io.legado.app.help.book.getBookSource
import io.legado.app.help.book.SourceChangeCacheMigrator
import io.legado.app.help.book.removeType
import io.legado.app.help.book.simulatedTotalChapterNum
import io.legado.app.help.book.snapshotForSourceChange
import io.legado.app.model.AudioPlay
import io.legado.app.model.BookCover
import io.legado.app.model.webBook.WebBook
import io.legado.app.utils.postEvent
import io.legado.app.utils.toastOnUi
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

class AudioPlayViewModel(application: Application) : BaseViewModel(application) {
    val titleData = MutableLiveData<String>()
    val coverData = MutableLiveData<String>()
    val customBtnListData = MutableLiveData<Boolean>()

    fun initData(intent: Intent, success: (() -> Unit)) = AudioPlay.apply {
        execute {
            inBookshelf = intent.getBooleanExtra("inBookshelf", true)
            val bookUrl = intent.getStringExtra("bookUrl") ?: book?.bookUrl ?: return@execute
            val targetBook = appDb.bookDao.getBook(bookUrl) ?: run {
                inBookshelf = false
                book?.also { appDb.bookDao.insert(it) } ?: return@execute
            }
            initBook(targetBook)
        }.onSuccess {
            success.invoke()
        }.onFinally {
            saveRead(true)
        }
    }

    private suspend fun initBook(book: Book) {
        val isSameBook = AudioPlay.book?.bookUrl == book.bookUrl
        if (isSameBook) {
            AudioPlay.upData(book)
        } else {
            AudioPlay.resetData(book)
        }
        customBtnListData.postValue(AudioPlay.bookSource?.customButton == true)
        titleData.postValue(book.name)
        coverData.postValue(BookCover.getDisplayCover(book))
        if (AudioPlay.chapterSize == 0) {
            val parsed = book.copy(readConfig = book.readConfig?.copy()).also {
                it.tocHtml = book.tocHtml
                it.infoHtml = book.infoHtml
            }
            if (parsed.tocUrl.isEmpty() && !loadBookInfo(parsed)) return
            loadChapterList(book, parsed)
        } else if (book.tocUrl.isEmpty()) {
            loadBookInfo(book)
        }
    }

    private suspend fun loadBookInfo(book: Book): Boolean {
        val bookSource = AudioPlay.bookSource ?: return true
        try {
            WebBook.getBookInfoAwait(bookSource, book)
            return true
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            AppLog.put("详情页出错: ${e.localizedMessage}", e, true)
            return false
        }
    }

    private suspend fun loadChapterList(oldBook: Book, book: Book) {
        val bookSource = AudioPlay.bookSource ?: return
        try {
            val cList = WebBook.getChapterListAwait(bookSource, book).getOrThrow()
            currentCoroutineContext().ensureActive()
            if (!appDb.bookChapterDao.refreshForBook(book, cList, oldBook.bookUrl, previous = oldBook)) return
            if (oldBook.bookUrl != book.bookUrl) {
                BookHelp.updateCacheFolder(oldBook, book)
            }
            if (AudioPlay.book?.bookUrl != oldBook.bookUrl) return
            AudioPlay.book = book
            AudioPlay.chapterSize = cList.size
            AudioPlay.simulatedChapterSize = book.simulatedTotalChapterNum()
            AudioPlay.upDurChapter()
        } catch (_: Exception) {
            currentCoroutineContext().ensureActive()
            context.toastOnUi(R.string.error_load_toc)
        }
    }

    fun upSource() {
        execute {
            val book = AudioPlay.book ?: return@execute
            AudioPlay.bookSource = book.getBookSource()?.also {
                customBtnListData.postValue(it.customButton)
            }
        }
    }

    fun changeTo(source: BookSource, book: Book, toc: List<BookChapter>) {
        val previous = AudioPlay.book?.snapshotForSourceChange() ?: return
        val target = book.snapshotForSourceChange()
        val chapters = toc.map { it.copy() }
        execute {
            target.removeType(BookType.updateError)
            val migrated = previous.migrateTo(target, chapters)
            val oldChapterSnapshot = appDb.bookChapterDao.getChapterList(previous.bookUrl)
            if (!appDb.bookChapterDao.replaceForSourceChange(previous, migrated, chapters)) {
                throw IllegalStateException("原书或目标书源已变化，换源结果未提交")
            }
            SourceChangeCacheMigrator.migrate(previous, migrated, chapters, oldChapterSnapshot = oldChapterSnapshot)
            if (AudioPlay.book?.bookUrl != previous.bookUrl) return@execute
            AudioPlay.book = migrated
            AudioPlay.bookSource = source
            AudioPlay.upDurChapter()
        }.onSuccess {
            postEvent(EventBus.SOURCE_CHANGED, target.bookUrl)
        }
    }

    fun removeFromBookshelf(success: (() -> Unit)?) {
        execute {
            AudioPlay.book?.let {
                appDb.bookDao.delete(it)
                // 移出书架要连缓存一起清，否则清单会让这份缓存一直留在磁盘上
                BookHelp.clearCache(it)
            }
        }.onSuccess {
            success?.invoke()
        }
    }
}
