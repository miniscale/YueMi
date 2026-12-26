package io.legado.app.ui.book.import.local

import android.app.Application
import io.legado.app.base.BaseViewModel
import io.legado.app.constant.AppLog
import io.legado.app.constant.AppPattern.archiveFileRegex
import io.legado.app.constant.AppPattern.bookFileRegex
import io.legado.app.constant.PreferKey
import io.legado.app.model.localBook.LocalBook
import io.legado.app.model.localBook.processLocalFiles
import io.legado.app.utils.AlphanumComparator
import io.legado.app.utils.FileDoc
import io.legado.app.utils.delete
import io.legado.app.utils.getPrefInt
import io.legado.app.utils.list
import io.legado.app.utils.mapParallel
import io.legado.app.utils.toastOnUi
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.Dispatchers.Main
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.Channel.Factory.UNLIMITED
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.consumeAsFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.withContext
import java.util.Collections

class ImportBookViewModel(application: Application) : BaseViewModel(application) {
    private var batchRunning = false
    var rootDoc: FileDoc? = null
    val subDocs = arrayListOf<FileDoc>()
    var sort = context.getPrefInt(PreferKey.localBookImportSort)
    var dataCallback: DataCallback? = null
    var dataFlowStart: (() -> Unit)? = null
    var filterKey: String? = null
    val dataFlow = callbackFlow<List<ImportBook>> {

        val list = Collections.synchronizedList(ArrayList<ImportBook>())

        val callback = object : DataCallback {
            private var selectionCallback: ((Set<ImportBook>) -> Unit)? = null

            override fun setSelectionCallback(callback: (Set<ImportBook>) -> Unit) {
                selectionCallback = callback
            }

            override fun setItems(fileDocs: List<FileDoc>) {
                list.clear()
                fileDocs.mapTo(list) {
                    ImportBook(it)
                }
                trySend(list)
            }

            override fun addItems(fileDocs: List<FileDoc>) {
                fileDocs.mapTo(list) {
                    ImportBook(it)
                }
                trySend(list)
            }

            override fun clear() {
                list.clear()
                trySend(emptyList())
            }

            override fun applySuccesses(books: Set<ImportBook>, delete: Boolean) {
                list.applySuccessfulBooks(books, delete)
                trySend(list)
                selectionCallback?.invoke(books)
            }

            override fun upAdapter() {
                trySend(list)
            }
        }
        dataCallback = callback

        withContext(Main) {
            dataFlowStart?.invoke()
        }

        awaitClose {
            if (dataCallback === callback) dataCallback = null
        }

    }.map { docList ->
        val docList = synchronized(docList) { docList.toList() }
        val filterKey = filterKey
        val skipFilter = filterKey.isNullOrBlank()
        val comparator = when (sort) {
            2 -> compareBy<ImportBook>({ !it.isDir }, { -it.lastModified })
            1 -> compareBy({ !it.isDir }, { -it.size })
            else -> compareBy { !it.isDir }
        } then compareBy(AlphanumComparator) { it.name }
        docList.asSequence().filter {
            skipFilter || it.name.contains(filterKey)
        }.sortedWith(comparator).toList()
    }.flowOn(IO)

    /** 只回传本次成功加入书架的文件。 */
    fun addToBookshelf(books: Set<ImportBook>) {
        processSelection(books, delete = false)
    }

    /** 只回传文件系统确认已删除的文件。 */
    fun deleteDoc(books: Set<ImportBook>) {
        processSelection(books, delete = true)
    }

    private fun processSelection(
        books: Set<ImportBook>,
        delete: Boolean
    ) {
        if (batchRunning || books.isEmpty()) return
        val snapshot = books.toList()
        val action = if (delete) "删除文件" else "添加书架"
        batchRunning = true
        executeLazy {
            val result = processLocalFiles(snapshot) { book ->
                ensureActive()
                if (delete) book.file.delete() else LocalBook.importFiles(book.file.uri).isNotEmpty()
            }
            result.failures.forEach { (book, error) ->
                AppLog.put("${action}失败：${book.name}\n${error.localizedMessage}", error)
            }
            result
        }.onSuccess { result ->
            if (result.succeeded.isNotEmpty()) {
                dataCallback?.applySuccesses(result.succeeded, delete)
            }
            val message = when {
                result.failures.isEmpty() -> "${action}成功"
                result.succeeded.isEmpty() -> "${action}失败，请检查文件或权限后重试"
                else -> "${action}成功 ${result.succeeded.size} 项，失败 ${result.failures.size} 项，可重试"
            }
            context.toastOnUi(message)
        }.onError {
            context.toastOnUi("${action}失败，请检查文件或权限后重试")
            AppLog.put("${action}失败\n${it.localizedMessage}", it)
        }.onFinally {
            batchRunning = false
        }.start()
    }

    fun loadDoc(fileDoc: FileDoc) {
        execute {
            val docList = fileDoc.list { item ->
                when {
                    item.name.startsWith(".") -> false
                    item.isDir -> true
                    else -> item.name.matches(bookFileRegex) || item.name.matches(archiveFileRegex)
                }
            }
            dataCallback?.setItems(docList!!)
        }.onError {
            context.toastOnUi("获取文件列表出错\n${it.localizedMessage}")
        }
    }

    suspend fun scanDoc(fileDoc: FileDoc) {
        dataCallback?.clear()
        val channel = Channel<FileDoc>(UNLIMITED)
        var n = 1
        channel.trySend(fileDoc)
        val list = arrayListOf<FileDoc>()
        channel.consumeAsFlow()
            .mapParallel(16) { fileDoc ->
                fileDoc.list()!!
            }.onEach { fileDocs ->
                n--
                list.clear()
                fileDocs.forEach {
                    if (it.isDir) {
                        n++
                        channel.trySend(it)
                    } else if (it.name.matches(bookFileRegex)
                        || it.name.matches(archiveFileRegex)
                    ) {
                        list.add(it)
                    }
                }
                dataCallback?.addItems(list)
            }.takeWhile {
                n > 0
            }.catch {
                context.toastOnUi("扫描文件夹出错\n${it.localizedMessage}")
            }.collect()
    }

    fun updateCallBackFlow(filterKey: String?) {
        this.filterKey = filterKey
        dataCallback?.upAdapter()
    }

    interface DataCallback {

        fun setItems(fileDocs: List<FileDoc>)

        fun addItems(fileDocs: List<FileDoc>)

        fun clear()

        fun applySuccesses(books: Set<ImportBook>, delete: Boolean)

        fun setSelectionCallback(callback: (Set<ImportBook>) -> Unit)

        fun upAdapter()

    }

}

/** 在筛选前的原列表应用结果。上架状态参与哈希计算，不能原地修改选中集合中的对象。 */
internal fun MutableList<ImportBook>.applySuccessfulBooks(books: Set<ImportBook>, delete: Boolean) {
    if (delete) {
        removeAll(books)
    } else {
        replaceAll { if (it in books) it.copy(isOnBookShelf = true) else it }
    }
}
