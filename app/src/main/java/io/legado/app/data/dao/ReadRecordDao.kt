package io.legado.app.data.dao

import androidx.room.*
import io.legado.app.data.entities.readRecord.ReadRecord
import io.legado.app.data.entities.readRecord.ReadRecordDetail
import io.legado.app.data.entities.readRecord.ReadRecordSession
import io.legado.app.domain.model.RecordSelection
import kotlinx.coroutines.flow.Flow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * 阅读记录数据访问接口
 */
@Dao
interface ReadRecordDao {

    /** 整书删除覆盖三张表，孤立明细也不能在重建汇总时复活。 */
    @Transaction
    suspend fun deleteHistoryByNameAndAuthor(bookName: String, bookAuthor: String): Int {
        val count = countHistoryByNameAndAuthor(bookName, bookAuthor)
        deleteByNameAndAuthor(bookName, bookAuthor)
        deleteHistoryDetailsByNameAndAuthor(bookName, bookAuthor)
        deleteHistorySessionsByNameAndAuthor(bookName, bookAuthor)
        return count
    }

    @Query("SELECT count(*) FROM readRecord WHERE bookName = :bookName AND bookAuthor = :bookAuthor")
    suspend fun countHistoryByNameAndAuthor(bookName: String, bookAuthor: String): Int

    @Query("DELETE FROM readRecordDetail WHERE bookName = :bookName AND bookAuthor = :bookAuthor")
    suspend fun deleteHistoryDetailsByNameAndAuthor(bookName: String, bookAuthor: String)

    @Query("DELETE FROM readRecordSession WHERE bookName = :bookName AND bookAuthor = :bookAuthor")
    suspend fun deleteHistorySessionsByNameAndAuthor(bookName: String, bookAuthor: String)


    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(vararg readRecord: ReadRecord)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(readRecords: List<ReadRecord>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertDetail(detail: ReadRecordDetail)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAllDetails(details: List<ReadRecordDetail>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSession(session: ReadRecordSession)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAllSessions(sessions: List<ReadRecordSession>)

    @Update
    suspend fun update(vararg record: ReadRecord)

    @Update
    suspend fun updateSession(session: ReadRecordSession)

    @Delete
    suspend fun delete(vararg record: ReadRecord)

    @Delete
    suspend fun deleteDetail(detail: ReadRecordDetail)

    @Delete
    suspend fun deleteSession(session: ReadRecordSession)

    @Query("DELETE FROM readRecord")
    suspend fun clear()

    @Query("DELETE FROM readRecordDetail")
    suspend fun clearDetails()

    @Query("DELETE FROM readRecordSession")
    suspend fun clearSessions()

    @Query("DELETE FROM readRecord WHERE bookName = :bookName AND bookAuthor = :bookAuthor")
    suspend fun deleteByNameAndAuthor(bookName: String, bookAuthor: String)

    @Query("SELECT * FROM readRecord WHERE deviceId = :deviceId AND bookName = :bookName AND bookAuthor = :bookAuthor")
    suspend fun getReadRecord(deviceId: String, bookName: String, bookAuthor: String): ReadRecord?

    @Query("SELECT * FROM readRecord")
    suspend fun getAllReadRecordsList(): List<ReadRecord>

    @Query("SELECT * FROM readRecord WHERE bookName = :bookName")
    suspend fun getReadRecordsByName(bookName: String): List<ReadRecord>

    @Query("SELECT * FROM readRecord WHERE bookName = :bookName AND NOT (deviceId = :excludeDeviceId AND bookAuthor = :excludeAuthor)")
    suspend fun getReadRecordsByNameExcludingTarget(bookName: String, excludeDeviceId: String, excludeAuthor: String): List<ReadRecord>

    @Query("SELECT SUM(readTime) FROM readRecord")
    fun getTotalReadTime(): Flow<Long?>

    /**
     * 计算总阅读时间（复刻 applyDetailReadTimes 逻辑）。
     * 对每本书取 max(readRecord.readTime, 该书所有 detail 的 readTime 之和)，再汇总。
     * 始终基于全量数据，不受搜索过滤影响。
     */
    @Query(
        "SELECT COALESCE(SUM(" +
            "CASE WHEN detail_sums.total_detail_time IS NOT NULL " +
            "AND detail_sums.total_detail_time > readRecord.readTime " +
            "THEN detail_sums.total_detail_time " +
            "ELSE readRecord.readTime END), 0) " +
            "FROM readRecord " +
            "LEFT JOIN (SELECT deviceId, bookName, bookAuthor, SUM(readTime) AS total_detail_time " +
            "FROM readRecordDetail GROUP BY deviceId, bookName, bookAuthor) detail_sums " +
            "ON readRecord.deviceId = detail_sums.deviceId " +
            "AND readRecord.bookName = detail_sums.bookName " +
            "AND readRecord.bookAuthor = detail_sums.bookAuthor"
    )
    fun getCalculatedTotalReadTime(): Flow<Long>

    @Query("SELECT readTime FROM readRecord WHERE deviceId = :deviceId AND bookName = :bookName AND bookAuthor = :bookAuthor")
    fun getReadTimeFlow(deviceId: String, bookName: String, bookAuthor: String): Flow<Long?>

    @Query("SELECT readTime FROM readRecord WHERE deviceId = :deviceId AND bookName = :bookName AND bookAuthor = :bookAuthor")
    suspend fun getReadTime(deviceId: String, bookName: String, bookAuthor: String): Long?

    @Query("SELECT * FROM readRecord ORDER BY lastRead DESC")
    fun getAllReadRecordsSortedByLastRead(): Flow<List<ReadRecord>>

    @get:Query("SELECT * FROM readRecord")
    val all: List<ReadRecord>

    @get:Query("SELECT COUNT(*) FROM readRecord")
    val count: Int

    @Query("SELECT * FROM readRecord WHERE bookName LIKE '%' || :query || '%' OR bookAuthor LIKE '%' || :query || '%' ORDER BY lastRead DESC")
    fun searchReadRecordsByLastRead(query: String): Flow<List<ReadRecord>>

    @Query("SELECT * FROM readRecordDetail WHERE deviceId = :deviceId AND bookName = :bookName AND bookAuthor = :bookAuthor AND date = :date")
    suspend fun getDetail(deviceId: String, bookName: String, bookAuthor: String, date: String): ReadRecordDetail?

    @Query("SELECT * FROM readRecordDetail WHERE deviceId = :deviceId AND bookName = :bookName AND bookAuthor = :bookAuthor")
    suspend fun getDetailsByBook(deviceId: String, bookName: String, bookAuthor: String): List<ReadRecordDetail>

    @Query("SELECT * FROM readRecordDetail ORDER BY date DESC")
    fun getAllDetails(): Flow<List<ReadRecordDetail>>

    /**
     * 轻量级查询，仅返回详情总数，用作 Flow 触发器。
     * 用于替代直接 getAllDetails() 的 Flow，避免大数据量时 CursorWindow 溢出。
     */
    @Query("SELECT COUNT(*) FROM readRecordDetail")
    fun detailsCountFlow(): Flow<Int>

    /**
     * 分页查询详情记录，每页数据量小，不会超出 CursorWindow 的 2MB 限制。
     */
    @Query("SELECT * FROM readRecordDetail ORDER BY date DESC LIMIT :limit OFFSET :offset")
    suspend fun getDetailsPage(limit: Int, offset: Int): List<ReadRecordDetail>

    @Query("SELECT * FROM readRecordDetail")
    suspend fun getAllDetailsList(): List<ReadRecordDetail>

    @Query("SELECT COUNT(*) FROM readRecordDetail")
    fun getDetailsCount(): Int

    @Query("SELECT * FROM readRecordDetail WHERE bookName LIKE '%' || :query || '%' OR bookAuthor LIKE '%' || :query || '%' ORDER BY date DESC")
    fun searchDetails(query: String): Flow<List<ReadRecordDetail>>

    @Query("DELETE FROM readRecordDetail WHERE deviceId = :deviceId AND bookName = :bookName AND bookAuthor = :bookAuthor")
    suspend fun deleteDetailsByBook(deviceId: String, bookName: String, bookAuthor: String)

    @Query("SELECT * FROM readRecordSession ORDER BY startTime DESC")
    fun getAllSessions(): Flow<List<ReadRecordSession>>

    /**
     * 轻量级查询，仅返回会话总数，用作 Flow 触发器。
     * 用于替代直接 getAllSessions() 的 Flow，避免大数据量时 CursorWindow 溢出。
     */
    @Query("SELECT COUNT(*) FROM readRecordSession")
    fun sessionsCountFlow(): Flow<Int>

    /**
     * 分页查询会话记录，每页数据量小，不会超出 CursorWindow 的 2MB 限制。
     */
    @Query("SELECT * FROM readRecordSession ORDER BY startTime DESC LIMIT :limit OFFSET :offset")
    suspend fun getSessionsPage(limit: Int, offset: Int): List<ReadRecordSession>

    @Query("SELECT * FROM readRecordSession")
    suspend fun getAllSessionsList(): List<ReadRecordSession>

    @Query("SELECT COUNT(*) FROM readRecordSession")
    fun getSessionsCount(): Int

    /**
     * 按时间范围 + 搜索/日期过滤分页查询 sessions。
     * 按 (startTime,id) 稳定降序游标分页，LIMIT :limit。
     * 用于时间线视图的分页懒加载。
     */
    @Query(
        "SELECT * FROM readRecordSession " +
            "WHERE (:query = '' OR bookName LIKE '%' || :query || '%' OR bookAuthor LIKE '%' || :query || '%') " +
            "AND (:dateFilter IS NULL OR date(startTime / 1000, 'unixepoch', 'localtime') = :dateFilter) " +
            "AND (:beforeTimestamp IS NULL OR startTime < :beforeTimestamp OR (startTime = :beforeTimestamp AND id < :beforeId)) " +
            "ORDER BY startTime DESC, id DESC LIMIT :limit"
    )
    suspend fun getFilteredSessionsBefore(
        query: String,
        dateFilter: String?,
        beforeTimestamp: Long?,
        limit: Int,
        beforeId: Long? = null
    ): List<ReadRecordSession>

    @Query("SELECT * FROM readRecordSession WHERE deviceId = :deviceId AND bookName = :bookName AND bookAuthor = :bookAuthor ORDER BY startTime DESC")
    fun getSessionsByBookFlow(deviceId: String, bookName: String, bookAuthor: String): Flow<List<ReadRecordSession>>

    @Query("SELECT * FROM readRecordSession WHERE deviceId = :deviceId AND bookName = :bookName AND bookAuthor = :bookAuthor")
    suspend fun getSessionsByBook(deviceId: String, bookName: String, bookAuthor: String): List<ReadRecordSession>

    @Query("SELECT * FROM readRecordSession WHERE deviceId = :deviceId AND bookName = :bookName AND bookAuthor = :bookAuthor AND date(startTime / 1000, 'unixepoch', 'localtime') = :date ORDER BY startTime DESC")
    suspend fun getSessionsByBookAndDate(deviceId: String, bookName: String, bookAuthor: String, date: String): List<ReadRecordSession>

    @Query(
        "SELECT * FROM readRecordSession " +
            "WHERE deviceId = :deviceId AND bookName = :bookName AND bookAuthor = :bookAuthor " +
            "AND startTime = :startTime AND endTime = :endTime AND words = :words LIMIT 1"
    )
    suspend fun getSessionExact(
        deviceId: String,
        bookName: String,
        bookAuthor: String,
        startTime: Long,
        endTime: Long,
        words: Long
    ): ReadRecordSession?

    @Query("SELECT DISTINCT deviceId, bookName, bookAuthor FROM readRecordSession")
    suspend fun getDistinctSessionIdentities(): List<SessionIdentity>

    @Query("SELECT * FROM readRecordSession WHERE id IN (:ids)")
    suspend fun getSessionsByIds(ids: List<Long>): List<ReadRecordSession>

    @Query("DELETE FROM readRecordSession WHERE id IN (:ids)")
    suspend fun deleteSessionsByIds(ids: List<Long>)

    /**
     * 在同一事务内按原始成员 ID 删除并重建日/书籍统计。
     * 身份和日期以库内重读结果为准；500 条分批保留旧 SQLite 参数余量。
     */
    @Transaction
    suspend fun deleteSessionsAndRebuild(memberIds: List<Long>) {
        val ids = memberIds.filter { it > 0L }.distinct()
        if (ids.isEmpty()) return
        val stored = ids.chunked(500).flatMap { getSessionsByIds(it) }
        if (stored.isEmpty()) return
        stored.map { it.id }.chunked(500).forEach { deleteSessionsByIds(it) }
        val dateFormat = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).apply {
            timeZone = TimeZone.getDefault()
        }
        stored.groupBy { SessionIdentity(it.deviceId, it.bookName, it.bookAuthor) }
            .forEach { (identity, members) ->
                val (deviceId, bookName, bookAuthor) = identity
                members.map { dateFormat.format(Date(it.startTime)) }.distinct().forEach { date ->
                    val remaining = getSessionsByBookAndDate(deviceId, bookName, bookAuthor, date)
                    if (remaining.isEmpty()) {
                        getDetail(deviceId, bookName, bookAuthor, date)?.let { deleteDetail(it) }
                    } else {
                        insertDetail(
                            ReadRecordDetail(
                                deviceId = deviceId,
                                bookName = bookName,
                                bookAuthor = bookAuthor,
                                date = date,
                                readTime = remaining.sumOf { (it.endTime - it.startTime).coerceAtLeast(0L) },
                                readWords = remaining.sumOf { it.words },
                                firstReadTime = remaining.minOf { it.startTime },
                                lastReadTime = remaining.maxOf { it.endTime },
                            ),
                        )
                    }
                }
                rebuildTotal(deviceId, bookName, bookAuthor)
            }
    }

    /** 日期行共享一次重算，时间线沿用按原始片段删除的事务。 */
    @Transaction
    suspend fun deleteSelection(rows: Set<RecordSelection>) {
        rows.filterIsInstance<RecordSelection.Book>().forEach { (device, name, author) ->
            getReadRecord(device, name, author)?.let { deleteReadRecord(it) }
            deleteDetailsByBook(device, name, author)
            deleteSessionsByBook(device, name, author)
        }
        rows.filterIsInstance<RecordSelection.Day>().groupBy { SessionIdentity(it.device, it.name, it.author) }
            .forEach { (key, days) ->
                val (device, name, author) = key
                days.forEach { day ->
                    getDetail(device, name, author, day.date)?.let { deleteDetail(it) }
                    deleteSessionsByBookAndDate(device, name, author, day.date)
                }
                rebuildTotal(device, name, author)
            }
        val ids = rows.filterIsInstance<RecordSelection.Sessions>().flatMap { it.ids }
        if (ids.isNotEmpty()) deleteSessionsAndRebuild(ids)
    }

    private suspend fun rebuildTotal(deviceId: String, bookName: String, bookAuthor: String) {
        val allRemainingSessions = getSessionsByBook(deviceId, bookName, bookAuthor)
        val allRemainingDetails = getDetailsByBook(deviceId, bookName, bookAuthor)
        if (allRemainingSessions.isEmpty() && allRemainingDetails.isEmpty()) {
            getReadRecord(deviceId, bookName, bookAuthor)?.let { deleteReadRecord(it) }
        } else {
            val sessionTotalTime = allRemainingSessions.sumOf { it.endTime - it.startTime }
            val detailTotalTime = allRemainingDetails.sumOf { it.readTime }
            val totalTime = maxOf(sessionTotalTime, detailTotalTime, 0L)
            val sessionLastRead = allRemainingSessions.maxOfOrNull { it.endTime } ?: 0L
            val detailLastRead = allRemainingDetails.maxOfOrNull { it.lastReadTime } ?: 0L
            val lastRead = maxOf(sessionLastRead, detailLastRead, 0L)
            val existingRecord = getReadRecord(deviceId, bookName, bookAuthor)
            if (existingRecord != null) {
                update(existingRecord.copy(readTime = totalTime, lastRead = lastRead))
            } else {
                insert(
                    ReadRecord(
                        deviceId = deviceId,
                        bookName = bookName,
                        bookAuthor = bookAuthor,
                        readTime = totalTime,
                        lastRead = lastRead,
                    ),
                )
            }
        }
    }

    @Query("DELETE FROM readRecordSession WHERE deviceId = :deviceId AND bookName = :bookName AND bookAuthor = :bookAuthor")
    suspend fun deleteSessionsByBook(deviceId: String, bookName: String, bookAuthor: String)

    @Query("DELETE FROM readRecordSession WHERE deviceId = :deviceId AND bookName = :bookName AND bookAuthor = :bookAuthor AND date(startTime / 1000, 'unixepoch', 'localtime') = :date")
    suspend fun deleteSessionsByBookAndDate(deviceId: String, bookName: String, bookAuthor: String, date: String)

    // ==================== SQL 聚合查询（方案三：下推到数据库层） ====================

    /**
     * 按日期聚合统计：返回每天的阅读次数和总阅读时间。
     * 用于热力图日历，一次查询替代内存 groupBy。
     */
    @Query(
        "SELECT date, COUNT(*) as readCount, SUM(readTime) as totalReadTime " +
            "FROM readRecordDetail GROUP BY date"
    )
    fun getDailyStats(): Flow<List<DailyReadStat>>

    /**
     * 指定日期的总阅读时间。
     */
    @Query("SELECT COALESCE(SUM(readTime), 0) FROM readRecordDetail WHERE date = :date")
    fun getReadTimeByDate(date: String): Flow<Long>

    /**
     * 指定日期的阅读书籍数（去重）。
     */
    @Query(
        "SELECT COUNT(*) FROM (SELECT DISTINCT deviceId, bookName, bookAuthor " +
            "FROM readRecordDetail WHERE date = :date)"
    )
    fun getBookCountByDate(date: String): Flow<Int>

    /**
     * 分页查询过滤后的详情记录（搜索 + 日期筛选下推到 SQL）。
     * 配合 [detailsCountFlow] 作为触发器使用，避免 CursorWindow 溢出。
     */
    @Query(
        "SELECT * FROM readRecordDetail " +
            "WHERE (:query = '' OR bookName LIKE '%' || :query || '%' OR bookAuthor LIKE '%' || :query || '%') " +
            "AND (:dateFilter IS NULL OR date = :dateFilter) " +
            "ORDER BY date DESC, readTime DESC LIMIT :limit OFFSET :offset"
    )
    suspend fun getFilteredDetailsPage(
        query: String, dateFilter: String?, limit: Int, offset: Int
    ): List<ReadRecordDetail>

    /** 同日同阅读时长以完整主键稳定排序，删除或新增前页不会造成 offset 翻页漂移。 */
    @Query(
        "SELECT * FROM readRecordDetail " +
            "WHERE (:query = '' OR bookName LIKE '%' || :query || '%' OR bookAuthor LIKE '%' || :query || '%') " +
            "AND (:dateFilter IS NULL OR date = :dateFilter) " +
            "AND (:beforeDate IS NULL OR date < :beforeDate " +
            "OR (date = :beforeDate AND readTime < :beforeReadTime) " +
            "OR (date = :beforeDate AND readTime = :beforeReadTime AND deviceId < :beforeDevice) " +
            "OR (date = :beforeDate AND readTime = :beforeReadTime AND deviceId = :beforeDevice AND bookName < :beforeName) " +
            "OR (date = :beforeDate AND readTime = :beforeReadTime AND deviceId = :beforeDevice AND bookName = :beforeName AND bookAuthor < :beforeAuthor)) " +
            "ORDER BY date DESC, readTime DESC, deviceId DESC, bookName DESC, bookAuthor DESC LIMIT :limit"
    )
    suspend fun getFilteredDetailsBefore(
        query: String, dateFilter: String?, limit: Int, beforeDate: String?,
        beforeReadTime: Long?, beforeDevice: String?, beforeName: String?, beforeAuthor: String?,
    ): List<ReadRecordDetail>

    /** 只返回本页涉及日期的完整筛选统计，行数不受详情页大小影响。 */
    @Query(
        "SELECT date, COUNT(*) as readCount, SUM(readTime) as totalReadTime FROM readRecordDetail " +
            "WHERE date IN (:dates) " +
            "AND (:query = '' OR bookName LIKE '%' || :query || '%' OR bookAuthor LIKE '%' || :query || '%') GROUP BY date"
    )
    suspend fun getFilteredDetailDayTotals(query: String, dates: List<String>): List<DailyReadStat>

    /** 页内容和日期头来自同一事务快照。 */
    @Transaction
    suspend fun getDetailPageWithTotals(
        query: String, dateFilter: String?, limit: Int, cursor: io.legado.app.domain.model.ReadDetailCursor?,
    ): DetailPageWithTotals {
        val rows = getFilteredDetailsBefore(query, dateFilter, limit, cursor?.date,
            cursor?.readTime, cursor?.deviceId, cursor?.bookName, cursor?.bookAuthor)
        val totals = if (rows.isEmpty()) emptyList() else getFilteredDetailDayTotals(query, rows.map { it.date }.distinct())
        return DetailPageWithTotals(rows, totals)
    }

    /** 只有显式全选时读取全部匹配主键，保持分页前全选的完整范围。 */
    @Query(
        "SELECT deviceId as device, bookName as name, bookAuthor as author, date FROM readRecordDetail " +
            "WHERE (:query = '' OR bookName LIKE '%' || :query || '%' OR bookAuthor LIKE '%' || :query || '%') " +
            "AND (:dateFilter IS NULL OR date = :dateFilter)"
    )
    suspend fun getFilteredDetailSelection(query: String, dateFilter: String?): List<RecordSelection.Day>

    /**
     * 分页查询过滤后的会话记录（搜索 + 日期筛选下推到 SQL）。
     * 配合 [sessionsCountFlow] 作为触发器使用，避免 CursorWindow 溢出。
     */
    @Query(
        "SELECT * FROM readRecordSession " +
            "WHERE (:query = '' OR bookName LIKE '%' || :query || '%' OR bookAuthor LIKE '%' || :query || '%') " +
            "AND (:dateFilter IS NULL OR date(startTime / 1000, 'unixepoch', 'localtime') = :dateFilter) " +
            "ORDER BY startTime DESC LIMIT :limit OFFSET :offset"
    )
    suspend fun getFilteredSessionsPage(
        query: String, dateFilter: String?, limit: Int, offset: Int
    ): List<ReadRecordSession>

    /**
     * 带详情时间校正的阅读记录列表（无日期筛选时使用）。
     * readTime = MAX(readRecord.readTime, 该书所有 detail 的 readTime 之和)。
     * Room 自动观察 readRecord 和 readRecordDetail 两张表的变化。
     */
    @Query(
        "SELECT r.deviceId, r.bookName, r.bookAuthor, " +
            "MAX(r.readTime, COALESCE(d.totalReadTime, 0)) as readTime, " +
            "r.lastRead, r.durChapterTitle, r.durChapterIndex " +
            "FROM readRecord r " +
            "LEFT JOIN (SELECT deviceId, bookName, bookAuthor, SUM(readTime) AS totalReadTime " +
            "FROM readRecordDetail GROUP BY deviceId, bookName, bookAuthor) d " +
            "ON r.deviceId = d.deviceId AND r.bookName = d.bookName AND r.bookAuthor = d.bookAuthor " +
            "WHERE (:query = '' OR r.bookName LIKE '%' || :query || '%' OR r.bookAuthor LIKE '%' || :query || '%') " +
            "ORDER BY r.lastRead DESC"
    )
    fun getRecordsWithDetailTime(query: String): Flow<List<ReadRecord>>

    /**
     * 指定日期的每本书阅读统计（有日期筛选时使用）。
     * 从 readRecordDetail 按书聚合，JOIN readRecord 获取章节信息。
     */
    @Query(
        "SELECT d.deviceId, d.bookName, d.bookAuthor, " +
            "SUM(d.readTime) as readTime, MAX(d.lastReadTime) as lastRead, " +
            "COALESCE(MAX(r.durChapterTitle), '') as durChapterTitle, " +
            "COALESCE(MAX(r.durChapterIndex), 0) as durChapterIndex " +
            "FROM readRecordDetail d " +
            "LEFT JOIN readRecord r ON d.deviceId = r.deviceId AND d.bookName = r.bookName AND d.bookAuthor = r.bookAuthor " +
            "WHERE d.date = :date " +
            "AND (:query = '' OR d.bookName LIKE '%' || :query || '%' OR d.bookAuthor LIKE '%' || :query || '%') " +
            "GROUP BY d.deviceId, d.bookName, d.bookAuthor " +
            "ORDER BY MAX(d.lastReadTime) DESC"
    )
    fun getRecordsByDate(query: String, date: String): Flow<List<ReadRecord>>

    /**
     * 单本书的阅读时间（SQL 聚合，替代加载全量 details）。
     * 返回 MAX(readRecord.readTime, detail 之和)。
     */
    @Query(
        "SELECT COALESCE(MAX(" +
            "COALESCE((SELECT readTime FROM readRecord WHERE deviceId = :deviceId AND bookName = :bookName AND bookAuthor = :bookAuthor), 0), " +
            "COALESCE((SELECT SUM(readTime) FROM readRecordDetail WHERE deviceId = :deviceId AND bookName = :bookName AND bookAuthor = :bookAuthor), 0)" +
            "), 0)"
    )
    fun getBookReadTimeCalculated(deviceId: String, bookName: String, bookAuthor: String): Flow<Long>

    @Query("SELECT * FROM readRecord WHERE bookAuthor = ''")
    suspend fun getRecordsWithEmptyAuthor(): List<ReadRecord>

    @Query("DELETE FROM readRecord WHERE trim(bookName) = ''")
    suspend fun deleteRecordsWithBlankBookName()

    @Query("DELETE FROM readRecordDetail WHERE trim(bookName) = ''")
    suspend fun deleteDetailsWithBlankBookName()

    @Query("DELETE FROM readRecordSession WHERE trim(bookName) = ''")
    suspend fun deleteSessionsWithBlankBookName()

    @Query("UPDATE readRecord SET bookAuthor = :author WHERE deviceId = :deviceId AND bookName = :bookName AND bookAuthor = ''")
    suspend fun updateAuthorByBookName(deviceId: String, bookName: String, author: String)

    @Query("SELECT bookName, bookAuthor, SUM(readTime) as totalReadTime FROM readRecordDetail GROUP BY bookName, bookAuthor")
    suspend fun getBookReadTimes(): List<BookReadTime>

    @Delete
    suspend fun deleteReadRecord(record: ReadRecord)
}

data class BookReadTime(
    val bookName: String,
    val bookAuthor: String,
    val totalReadTime: Long
)

/**
 * 每日阅读统计聚合结果（SQL GROUP BY 返回）。
 */
data class DailyReadStat(
    val date: String,
    val readCount: Int,
    val totalReadTime: Long
)

data class DetailPageWithTotals(val rows: List<ReadRecordDetail>, val totals: List<DailyReadStat>)

/**
 * 会话表中按 (设备, 书名, 作者) 去重后的书籍标识（DISTINCT 查询 POJO）。
 */
data class SessionIdentity(
    val deviceId: String,
    val bookName: String,
    val bookAuthor: String
)
