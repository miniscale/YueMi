package io.legado.app.ui.book.info.edit

import android.app.Application
import android.database.sqlite.SQLiteConstraintException
import androidx.lifecycle.MutableLiveData
import io.legado.app.base.BaseViewModel
import io.legado.app.constant.AppLog
import io.legado.app.data.repository.BookInfoEditRepository
import io.legado.app.domain.gateway.BookInfoEditGateway
import io.legado.app.domain.model.BookInfoEditCommand
import io.legado.app.domain.model.BookInfoEditSnapshot

/** 持有独立编辑快照，仅在数据库与缓存提交后发布阅读状态。 */
class BookInfoEditViewModel(
    application: Application,
    private val gateway: BookInfoEditGateway
) : BaseViewModel(application) {
    constructor(application: Application) : this(application, BookInfoEditRepository.createDefault())

    var book: BookInfoEditSnapshot? = null
    val bookData = MutableLiveData<BookInfoEditSnapshot>()
    private var saving = false

    fun loadBook(bookUrl: String) {
        executeLazy {
            gateway.load(bookUrl)
        }.onSuccess {
            book = it
            it?.let { bookData.value = it }
        }.start()
    }

    fun saveBook(command: BookInfoEditCommand, success: (() -> Unit)?) {
        if (saving) return
        saving = true
        executeLazy {
            gateway.save(command)
        }.onSuccess { saved ->
            book = saved.copy()
            publishBookInfoEdit(saved)
            success?.invoke()
        }.onError {
            if (it is SQLiteConstraintException) {
                AppLog.put("书籍信息保存失败，存在相同书名作者书籍\n$it", it, true)
            } else {
                AppLog.put("书籍信息保存失败\n$it", it, true)
            }
        }.onFinally {
            saving = false
        }.start()
    }
}
