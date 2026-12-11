package io.legado.app.ui.book.cacheSelector

import android.app.Application
import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import io.legado.app.base.BaseViewModel
import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.R
import io.legado.app.constant.AppLog
import io.legado.app.domain.gateway.BookCacheGroupGateway
import io.legado.app.domain.model.BookCacheGroup
import io.legado.app.help.book.BookHelp
import io.legado.app.help.book.BookCacheSnapshot
import io.legado.app.help.book.CacheManifestHelper
import io.legado.app.help.storage.BookCacheIndex
import io.legado.app.help.storage.BookCacheSelectorConfig
import io.legado.app.utils.ConvertUtils
import io.legado.app.utils.GSON
import io.legado.app.utils.compress.ZipUtils
import io.legado.app.utils.createFolderIfNotExist
import io.legado.app.utils.isContentScheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import splitties.init.appCtx
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

data class BookCacheItem(
    val book: Book,
    val cacheSize: Long,
    val formattedSize: String,
    val isSelected: Boolean
)

// 缓存索引数据类（BookCacheIndex / ChapterCacheInfo）统一在 io.legado.app.help.storage 中定义，
// 此处不再重复声明，避免两份定义字段不一致导致备份/恢复解析失败

sealed class BookCacheSelectorUiState {
    object Loading : BookCacheSelectorUiState()
    data class Exporting(val message: String) : BookCacheSelectorUiState()
    object Idle : BookCacheSelectorUiState()
    data class Error(val message: String) : BookCacheSelectorUiState()
}

class BookCacheSelectorViewModel(
    application: Application,
    private val groupGateway: BookCacheGroupGateway,
) : BaseViewModel(application) {

    private val _uiState = MutableStateFlow<BookCacheSelectorUiState>(BookCacheSelectorUiState.Loading)
    val uiState: StateFlow<BookCacheSelectorUiState> = _uiState.asStateFlow()

    private val _bookItems = MutableStateFlow<List<BookCacheItem>>(emptyList())
    val bookItems: StateFlow<List<BookCacheItem>> = _bookItems.asStateFlow()

    private val _selectedCount = MutableStateFlow(0)
    val selectedCount: StateFlow<Int> = _selectedCount.asStateFlow()

    private val _totalSelectedSize = MutableStateFlow(0L)
    val totalSelectedSize: StateFlow<Long> = _totalSelectedSize.asStateFlow()

    private val _groups = MutableStateFlow<List<BookCacheGroup>>(emptyList())

    /** 书架中已定义的分组（含隐藏组），保持书架排序；null 筛选项表示全部。 */
    val groups: StateFlow<List<BookCacheGroup>> = _groups.asStateFlow()

    init {
        observeGroups()
        loadBooks()
    }

    private fun observeGroups() {
        execute {
            groupGateway.observeGroups().collect { _groups.value = it }
        }.onError { error ->
            _groups.value = emptyList()
            AppLog.put(appCtx.getString(R.string.bcs_group_load_error), error, toast = true)
        }
    }

    /**
     * 从当前列表按书架分组与搜索词筛选，不改变全局选择状态。
     * [groupId] 为 null 时显示全部；未分组按所有已定义用户组计算，忽略已删除分组的残留位。
     */
    fun filterBookCacheItems(
        items: List<BookCacheItem>,
        groupId: Long?,
        searchKey: String = "",
    ): List<BookCacheItem> {
        val userGroupMask = _groups.value.asSequence()
            .filter { it.groupId > 0 }
            .fold(0L) { mask, group -> mask or group.groupId }
        return items.filter { item ->
            matchesBookCacheGroup(item.book.group, item.book.type, groupId, userGroupMask) &&
                matchesBookCacheSearch(item.book.name, item.book.getRealAuthor(), searchKey)
        }
    }

    fun loadBooks() {
        execute {
            _uiState.value = BookCacheSelectorUiState.Loading
            try {
                val books = withContext(Dispatchers.IO) {
                    BookCacheSelectorConfig.getBooksWithCache()
                }

                // 在子作用域汇合大小计算，子任务失败先退出作用域，再由外层转成可重试错误。
                val items = kotlinx.coroutines.coroutineScope {
                    books.map { book ->
                        async(Dispatchers.IO) {
                            val size = calculateBookCacheSize(book)
                            BookCacheItem(
                                book = book,
                                cacheSize = size,
                                formattedSize = ConvertUtils.formatFileSize(size),
                                isSelected = BookCacheSelectorConfig.isSelected(book)
                            )
                        }
                    }.awaitAll()
                }

                _bookItems.value = items
                updateSelectionSummary()
                _uiState.value = BookCacheSelectorUiState.Idle
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                AppLog.put("AppTag.BookCacheSelector: 加载缓存书籍失败", e)
                _uiState.value = BookCacheSelectorUiState.Error(
                    e.localizedMessage ?: appCtx.getString(R.string.load_error_retry)
                )
            }
        }
    }

    fun toggleSelect(book: Book) {
        val current = _bookItems.value.toMutableList()
        val index = current.indexOfFirst { it.book.bookUrl == book.bookUrl }
        if (index == -1) return

        val item = current[index]
        val newSelected = !item.isSelected
        current[index] = item.copy(isSelected = newSelected)
        BookCacheSelectorConfig.setSelected(book, newSelected)
        _bookItems.value = current
        updateSelectionSummary()
    }

    fun selectAll() {
        val current = _bookItems.value.map { item ->
            BookCacheSelectorConfig.setSelected(item.book, true)
            item.copy(isSelected = true)
        }
        _bookItems.value = current
        updateSelectionSummary()
    }

    fun selectBooks(books: List<Book>) {
        val bookUrls = books.map { it.bookUrl }.toHashSet()
        if (bookUrls.isEmpty()) return
        val current = _bookItems.value.map { item ->
            if (item.book.bookUrl in bookUrls) {
                BookCacheSelectorConfig.setSelected(item.book, true)
                item.copy(isSelected = true)
            } else {
                item
            }
        }
        _bookItems.value = current
        updateSelectionSummary()
    }

    fun deselectAll() {
        BookCacheSelectorConfig.deselectAll()
        val current = _bookItems.value.map { item ->
            item.copy(isSelected = false)
        }
        _bookItems.value = current
        updateSelectionSummary()
    }

    fun deselectBooks(books: List<Book>) {
        val bookUrls = books.map { it.bookUrl }.toHashSet()
        if (bookUrls.isEmpty()) return
        val current = _bookItems.value.map { item ->
            if (item.book.bookUrl in bookUrls) {
                BookCacheSelectorConfig.setSelected(item.book, false)
                item.copy(isSelected = false)
            } else {
                item
            }
        }
        _bookItems.value = current
        updateSelectionSummary()
    }

    fun isAllSelected(): Boolean {
        return _bookItems.value.isNotEmpty() && _bookItems.value.all { it.isSelected }
    }

    fun isAllSelected(items: List<BookCacheItem>): Boolean {
        return items.isNotEmpty() && items.all { it.isSelected }
    }

    fun saveSelection() {
        BookCacheSelectorConfig.save()
    }

    fun exportSelectedBooks(context: Context, targetUri: Uri) {
        execute {
            _uiState.value = BookCacheSelectorUiState.Exporting("准备导出...")

            val selectedBooks = BookCacheSelectorConfig.getSelectedBooks()
            if (selectedBooks.isEmpty()) {
                _uiState.value = BookCacheSelectorUiState.Idle
                return@execute
            }

            val cacheDir = File(BookHelp.cachePath)
            if (!cacheDir.exists()) {
                _uiState.value = BookCacheSelectorUiState.Idle
                return@execute
            }

            val timestamp = LocalDateTime.now().format(
                DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss")
            )
            val zipName = "书籍缓存${timestamp}.zip"

            // 临时目录：先拷贝缓存文件 + 索引，再打包
            val tempDir = File.createTempFile("book_cache_export_", "", appCtx.cacheDir)
            check(tempDir.delete() && tempDir.mkdir()) { "无法创建缓存导出临时目录" }

            try {
                val bookCacheIndexList = mutableListOf<BookCacheIndex>()
                val bookCacheBooks = mutableListOf<Book>()
                val allChapters = mutableListOf<BookChapter>()
                val zipSources = mutableListOf<File>()
                // book_cache 子目录
                val tempCacheDir = File(tempDir, "book_cache").createFolderIfNotExist()

                selectedBooks.forEachIndexed { index, book ->
                    _uiState.value = BookCacheSelectorUiState.Exporting(
                        "导出中 (${index + 1}/${selectedBooks.size}): ${book.name}"
                    )

                    try {
                        val folderName = book.getFolderName()
                        val bookFolder = File(cacheDir, folderName)
                        if (!bookFolder.exists() || !bookFolder.isDirectory) return@forEachIndexed

                        val chapterList = appDb.bookChapterDao.getChapterList(book.bookUrl)
                        allChapters.addAll(chapterList)

                        // 使用与自动备份相同的传统目录物化规则，避免把托管内部记录写进用户 ZIP。
                        val targetBookDir = File(tempCacheDir, folderName)
                            .createFolderIfNotExist()
                        val snapshot = BookCacheSnapshot.materialize(
                            bookFolder,
                            targetBookDir,
                            chapterList,
                            CacheManifestHelper.read(book),
                        )
                        if (snapshot.size <= 0L && snapshot.chapters.isEmpty()) {
                            targetBookDir.deleteRecursively()
                            return@forEachIndexed
                        }
                        bookCacheIndexList.add(
                            BookCacheIndex(
                                bookUrl = book.bookUrl,
                                bookName = book.name,
                                author = book.author ?: "",
                                folderName = folderName,
                                chapters = snapshot.chapters,
                            )
                        )
                        bookCacheBooks.add(book)
                    } catch (e: Exception) {
                        // 任一已选书籍物化失败时中止整个导出，不能把缺章包报为成功。
                        throw e
                    }
                }

                // 写索引文件到临时目录
                if (tempCacheDir.exists()) {
                    zipSources.add(tempCacheDir)
                }

                if (bookCacheIndexList.isNotEmpty()) {
                    val indexFile = File(tempDir, "bookCacheIndex.json")
                    indexFile.writeText(GSON.toJson(bookCacheIndexList))
                    zipSources.add(indexFile)
                    val booksFile = File(tempDir, "bookCacheBooks.json")
                    booksFile.writeText(GSON.toJson(bookCacheBooks))
                    zipSources.add(booksFile)
                }
                if (allChapters.isNotEmpty()) {
                    val chapterFile = File(tempDir, "bookChapterCache.json")
                    chapterFile.writeText(GSON.toJson(allChapters))
                    zipSources.add(chapterFile)
                }

                // 打包为 zip
                _uiState.value = BookCacheSelectorUiState.Exporting("正在打包...")
                val tempZip = File(tempDir, zipName)
                ZipUtils.zipFiles(zipSources, tempZip)

                // 写入目标位置
                _uiState.value = BookCacheSelectorUiState.Exporting("正在写入文件...")
                writeZipToTarget(context, targetUri, tempZip, zipName)
            } finally {
                tempDir.deleteRecursively()
            }

            _uiState.value = BookCacheSelectorUiState.Idle
        }.onError { error ->
            _uiState.value = BookCacheSelectorUiState.Error(error.localizedMessage ?: "缓存导出失败")
            AppLog.put("缓存导出失败", error, toast = true)
        }
    }

    private fun writeZipToTarget(
        context: Context, targetUri: Uri, zipFile: File, zipName: String
    ) {
        if (targetUri.isContentScheme()) {
            val targetDir = DocumentFile.fromTreeUri(context, targetUri)!!
            val docFile = targetDir.findFile(zipName)
                ?: targetDir.createFile("application/zip", zipName)
                ?: return
            context.contentResolver.openOutputStream(docFile.uri)!!.use { output ->
                zipFile.inputStream().use { input ->
                    input.copyTo(output)
                }
            }
        } else {
            zipFile.copyTo(File(targetUri.path!!, zipName), overwrite = true)
        }
    }

    private fun updateSelectionSummary() {
        val items = _bookItems.value
        val selected = items.filter { it.isSelected }
        _selectedCount.value = selected.size
        _totalSelectedSize.value = selected.sumOf { it.cacheSize }
    }

    private fun calculateBookCacheSize(book: Book): Long {
        val cacheDir = File(BookHelp.cachePath, book.getFolderName())
        val chapters = appDb.bookChapterDao.getChapterList(book.bookUrl)
        return BookCacheSnapshot.capture(cacheDir, chapters, CacheManifestHelper.read(book)).size
    }

    private fun calculateDirSize(dir: File): Long {
        if (!dir.exists()) return 0L
        var size = 0L
        try {
            val stack = ArrayDeque<File>()
            stack.addLast(dir)
            while (stack.isNotEmpty()) {
                val current = stack.removeLast()
                current.listFiles()?.forEach { file: File ->
                    if (file.isFile) {
                        size += file.length()
                    } else if (file.isDirectory) {
                        stack.addLast(file)
                    }
                }
            }
        } catch (e: Exception) {
            // ignore
        }
        return size
    }
}
