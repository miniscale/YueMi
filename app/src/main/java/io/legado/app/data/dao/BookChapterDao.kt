package io.legado.app.data.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import io.legado.app.constant.BookType
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.domain.model.TocRefreshResult

/**
 * 书章节数据访问接口
 */
@Dao
interface BookChapterDao {

    @Query("SELECT * FROM chapters where bookUrl = :bookUrl and title like '%'||:key||'%' order by `index`")
    fun search(bookUrl: String, key: String): List<BookChapter>

    @Query("SELECT * FROM chapters where bookUrl = :bookUrl and `index` >= :start and `index` <= :end and title like '%'||:key||'%' order by `index`")
    fun search(bookUrl: String, key: String, start: Int, end: Int): List<BookChapter>

    @Query("select * from chapters where bookUrl = :bookUrl order by `index`")
    fun getChapterList(bookUrl: String): List<BookChapter>

    @Query("select * from chapters where bookUrl = :bookUrl and `index` >= :start and `index` <= :end order by `index`")
    fun getChapterList(bookUrl: String, start: Int, end: Int): List<BookChapter>

    @Query("select * from chapters where bookUrl = :bookUrl and `index` = :index")
    fun getChapter(bookUrl: String, index: Int): BookChapter?

    @Query("select * from chapters where bookUrl = :bookUrl and `title` = :title")
    fun getChapter(bookUrl: String, title: String): BookChapter?

    @Query("select count(url) from chapters where bookUrl = :bookUrl")
    fun getChapterCount(bookUrl: String): Int

    @Query("select bookUrl, count(url) as count from chapters where isVolume = 0 group by bookUrl")
    suspend fun getChapterCounts(): List<BookChapterCount>

    /**
     * 单本的真实章节数（不含卷标题）
     *
     * 与 [getChapterCounts] 同口径：列表里的"已缓存 x/y"两侧都不该把卷标题算进去
     */
    @Query("select count(url) from chapters where bookUrl = :bookUrl and isVolume = 0")
    fun getChapterCountWithoutVolume(bookUrl: String): Int

    /** 每本书的章节数（一次查全，避免逐本读章节表） */
    data class BookChapterCount(val bookUrl: String, val count: Int)

    @Query("SELECT count(*) FROM chapters WHERE bookUrl = :bookUrl AND `index` >= :prefixSize")
    fun countChapterTail(bookUrl: String, prefixSize: Int): Int

    @Query(
        "SELECT EXISTS(SELECT 1 FROM chapters WHERE bookUrl = :bookUrl " +
            "AND `index` >= :prefixSize AND url IN (:urls))",
    )
    fun hasChapterInTail(bookUrl: String, prefixSize: Int, urls: List<String>): Boolean

    /**
     * 目录和刷新后的书籍信息必须一起提交，防止并发刷新混合目录或写入失败清空旧目录。
     * [incremental] 只接受从零开始的累计前缀。无法保留旧尾部时返回 false，不写库，等待后续批次。
     */
    @Transaction
    fun replaceForBook(
        book: Book,
        chapters: List<BookChapter>,
        oldBookUrl: String = book.bookUrl,
        incremental: Boolean = false,
    ): Boolean {
        val moved = oldBookUrl != book.bookUrl
        var rows = chapters
        if (incremental) {
            val tailCount = countChapterTail(oldBookUrl, chapters.size)
            // REPLACE 可同时删除旧序号行和旧 URL 行。必须在改书籍主键或摘要前检查整个前缀。
            val safe = canMergeChapterPrefix(chapters) { urls ->
                tailCount > 0 && hasChapterInTail(oldBookUrl, chapters.size, urls)
            }
            if (!safe) return false
            if (moved && tailCount > 0) {
                // 删除旧书会级联删章，迁址仅需带走尚未覆盖的尾部。
                val tail = getChapterList(oldBookUrl, chapters.size, Int.MAX_VALUE)
                rows = chapters + tail.onEach { it.bookUrl = book.bookUrl }
            }
            book.totalChapterNum = chapters.size + tailCount
        }
        // URL 改变时先在事务内释放旧书的名称/作者唯一键，失败仍由事务恢复旧记录。
        if (moved) deleteBook(oldBookUrl)
        // 不用 REPLACE 写书籍，避免外键级联删除渐进加载尚未覆盖的旧章节。
        insertBookIfAbsent(book)
        updateBook(book)
        if (!incremental) delByBook(book.bookUrl)
        insert(*rows.toTypedArray())
        return true
    }

    /**
     * 仅刷新仍存在的原书。调用方传入独立的解析结果，成功后用回填了最新用户状态的 [book] 通知阅读器。
     * 书已删除、换源或新地址已被占用时返回 false，不应再迁移缓存或发布结果。
     * [incremental] 为 true 时前缀冲突也返回 false。连续收集多批请用 [refreshBatchForBook] 区分原因。
     * [previous] 为请求前或上一批提交的快照，防止过期响应覆盖已刷新的目录。
     * [updateTocRule] 仅供用户主动修改本地分章规则，允许更新长章拆分选项。
     */
    fun refreshForBook(
        book: Book,
        chapters: List<BookChapter>,
        oldBookUrl: String = book.bookUrl,
        incremental: Boolean = false,
        previous: Book? = null,
        updateTocRule: Boolean = false,
    ): Boolean = refreshBatchForBook(
        book, chapters, oldBookUrl, incremental, previous, updateTocRule,
    ) == TocRefreshResult.COMMITTED

    /** 前缀冲突只推迟本批；书籍或版本变化则拒绝整次刷新。最后一批必须传完整目录。 */
    @Transaction
    fun refreshBatchForBook(
        book: Book,
        chapters: List<BookChapter>,
        oldBookUrl: String,
        incremental: Boolean,
        previous: Book?,
        updateTocRule: Boolean = false,
    ): TocRefreshResult {
        val current = getBookForRefresh(oldBookUrl) ?: return TocRefreshResult.REJECTED
        if (current.origin != book.origin) return TocRefreshResult.REJECTED
        if (previous != null && !current.matchesTocSnapshot(previous)) return TocRefreshResult.REJECTED
        val moved = oldBookUrl != book.bookUrl
        if (moved && getBookForRefresh(book.bookUrl) != null) return TocRefreshResult.REJECTED
        require(chapters.all { it.bookUrl == book.bookUrl }) { "目录包含其他书籍的章节" }

        // 解析期间可能发生翻页、同步、移出书架或修改阅读设置，不能直接写回请求开始时的副本。
        if (incremental || book.durChapterIndex != current.durChapterIndex ||
            book.durChapterTime != current.durChapterTime || book.durChapterPos != current.durChapterPos
        ) {
            book.durChapterTitle = current.durChapterTitle
        }
        book.durChapterIndex = current.durChapterIndex
        book.durChapterPos = current.durChapterPos
        book.durChapterTime = current.durChapterTime
        book.durVolumeIndex = current.durVolumeIndex
        book.chapterInVolumeIndex = current.chapterInVolumeIndex
        book.syncTime = current.syncTime
        val splitLongChapter = book.readConfig?.splitLongChapter == true
        book.readConfig = current.readConfig
        if (updateTocRule) book.setSplitLongChapter(splitLongChapter)
        book.group = current.group
        book.order = current.order
        book.originOrder = current.originOrder
        book.canUpdate = current.canUpdate
        book.customTag = current.customTag
        book.customIntro = current.customIntro
        book.customCoverUrl = current.customCoverUrl
        if (previous != null) {
            if (previous.variable != current.variable) book.variable = current.variable
            if (previous.charset != current.charset) book.charset = current.charset
            if (previous.coverUrl != current.coverUrl) book.coverUrl = current.coverUrl
            if (previous.intro != current.intro) book.intro = current.intro
            if (previous.kind != current.kind) book.kind = current.kind
            if (previous.wordCount != current.wordCount) book.wordCount = current.wordCount
        }
        val refreshedFlags = BookType.allBookType or BookType.updateError
        book.type = (current.type and refreshedFlags.inv()) or (book.type and refreshedFlags)

        return if (replaceForBook(book, chapters, oldBookUrl, incremental)) {
            TocRefreshResult.COMMITTED
        } else {
            TocRefreshResult.DEFERRED
        }
    }

    /**
     * 换源目录提交：原书快照仍匹配且新地址未占用时，原子替换书籍与完整目录。
     * 与普通目录刷新不同，这里明确允许 origin 变化，但仍以旧书快照做并发校验。
     */
    @Transaction
    fun replaceForSourceChange(
        previous: Book,
        book: Book,
        chapters: List<BookChapter>,
    ): Boolean {
        val current = getBookForRefresh(previous.bookUrl) ?: return false
        if (!current.matchesSourceChangeSnapshot(previous)) return false
        if (previous.bookUrl != book.bookUrl && getBookForRefresh(book.bookUrl) != null) return false
        require(chapters.all { it.bookUrl == book.bookUrl }) { "目录包含其他书籍的章节" }
        replaceForBook(book, chapters, previous.bookUrl)
        return true
    }

    @Query("SELECT * FROM books WHERE bookUrl = :bookUrl")
    fun getBookForRefresh(bookUrl: String): Book?

    /** 仅修改失败标志，避免使用网络请求前的书籍快照覆盖阅读进度。 */
    @Query("UPDATE books SET type = type | " + BookType.updateError +
        " WHERE bookUrl = :bookUrl AND origin = :origin AND lastCheckTime = :lastCheckTime")
    fun markRefreshError(bookUrl: String, origin: String, lastCheckTime: Long)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    fun insertBookIfAbsent(book: Book)

    @Query("delete from books where bookUrl = :bookUrl")
    fun deleteBook(bookUrl: String)

    @Update
    fun updateBook(book: Book)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun insert(vararg bookChapter: BookChapter)

    @Update
    fun update(vararg bookChapter: BookChapter)

    @Query("delete from chapters where bookUrl = :bookUrl")
    fun delByBook(bookUrl: String)

    @Query("update chapters set wordCount = :wordCount where bookUrl = :bookUrl and url = :url")
    fun upWordCount(bookUrl: String, url: String, wordCount: String)

    /** 视频书源解析出的真实媒体地址，离线缓存的判定与播放都依赖它 */
    @Query("update chapters set resourceUrl = :resourceUrl where bookUrl = :bookUrl and url = :url")
    fun upResourceUrl(bookUrl: String, url: String, resourceUrl: String)

}

/** 分批校验累计目录，避免长目录的 IN 查询超出旧版 SQLite 的绑定参数上限。 */
internal fun canMergeChapterPrefix(
    chapters: List<BookChapter>,
    conflictsWithTail: (List<String>) -> Boolean,
): Boolean {
    val urls = LinkedHashSet<String>(chapters.size)
    chapters.forEachIndexed { index, chapter ->
        if (chapter.index != index || !urls.add(chapter.url)) return false
    }
    return urls.asSequence().chunked(500).none(conflictsWithTail)
}

/** 换源前已按旧进度映射新目录，不能像普通刷新一样直接沿用旧书的章节序号。 */
internal fun Book.matchesSourceChangeSnapshot(previous: Book): Boolean =
    matchesTocSnapshot(previous) && durChapterIndex == previous.durChapterIndex &&
        durChapterPos == previous.durChapterPos && durChapterTime == previous.durChapterTime &&
        durChapterTitle == previous.durChapterTitle

/** 比较目录版本及解析依赖，不因翻页或分组变动丢弃仍可用的结果。 */
private fun Book.matchesTocSnapshot(previous: Book): Boolean =
    bookUrl == previous.bookUrl && origin == previous.origin &&
        name == previous.name && author == previous.author && tocUrl == previous.tocUrl &&
        lastCheckTime == previous.lastCheckTime && latestChapterTime == previous.latestChapterTime &&
        totalChapterNum == previous.totalChapterNum &&
        (readConfig?.reverseToc == true) == (previous.readConfig?.reverseToc == true) &&
        (readConfig?.splitLongChapter == true) == (previous.readConfig?.splitLongChapter == true)
