package io.legado.app.model

import io.legado.app.constant.AppConst
import io.legado.app.constant.AppLog
import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.readRecord.ReadRecordSession
import io.legado.app.data.repository.ReadRecordRepository
import io.legado.app.help.config.AppConfig
import io.legado.app.help.globalExecutor

/** 文本与漫画共用同一时刻更新阅读器和会话。音视频在暂停前另有心跳。 */
internal inline fun recordPageTime(
    book: Book?,
    setStartTime: (Long) -> Unit,
    enabled: Boolean = AppConfig.enableReadRecord,
    device: () -> String = { AppConst.androidId },
    record: (String, String, String, String, Long) -> Unit,
) {
    if (book == null || !enabled) return
    val now = System.currentTimeMillis()
    setStartTime(now)
    record(device(), book.name, book.author, book.durChapterTitle.orEmpty(), now)
}

internal fun flushPageTime() {
    if (AppConfig.enableReadRecord) ReadSessionRecorder.flush()
}

/**
 * 阅读会话缓冲器（单例）。
 *
 * 在内存中合并同一设备、书名和作者的阅读心跳，暂停、退出、换书或跨度达到阈值时投递保存，
 * 避免每次翻页都生成独立记录。章节名使用最近一次非空心跳值。
 *
 * 会话状态由同步方法保护，实际写库投递到 globalExecutor。
 * 投递后不等待写库完成；保存异常只记录日志，本对象不保留失败会话用于重试。
 */
object ReadSessionRecorder {

    /**
     * 心跳触发的分段阈值，不是定时保存周期。
     * 达到阈值时保存截至上次心跳的会话，并从其结束点续开；
     * 长时间没有心跳时不会主动保存，因此不保证异常退出最多只丢失十分钟。
     */
    private const val MAX_SESSION_SPAN = 10 * 60 * 1000L

    private val repository by lazy { ReadRecordRepository(appDb.readRecordDao) }

    private var openSession: ReadRecordSession? = null

    /**
     * 阅读开始或恢复。同设备、书名和作者已有打开会话时直接复用，不推进时间；
     * 其他情况下先投递旧会话，再从当前时刻开启新会话。
     */
    @Synchronized
    fun onReadStart(
        deviceId: String,
        bookName: String,
        bookAuthor: String,
        chapterTitle: String,
        now: Long = System.currentTimeMillis()
    ) {
        val open = openSession
        if (open != null && isSameBook(open, deviceId, bookName, bookAuthor)) {
            return
        }
        if (open != null) {
            saveLocked(open)
        }
        openSession = ReadRecordSession(
            deviceId = deviceId,
            bookName = bookName,
            bookAuthor = bookAuthor,
            startTime = now,
            endTime = now,
            durChapterTitle = chapterTitle
        )
    }

    /**
     * 阅读进行中（翻页/章节切换等）：延长当前会话并刷新章节名。
     * 心跳达到分段阈值时先投递旧会话，再从其结束点续开，当前心跳间隔计入新会话。
     */
    @Synchronized
    fun onReadTick(
        deviceId: String,
        bookName: String,
        bookAuthor: String,
        chapterTitle: String,
        now: Long = System.currentTimeMillis()
    ) {
        var open = openSession
        if (open == null || !isSameBook(open, deviceId, bookName, bookAuthor)) {
            if (open != null) {
                saveLocked(open)
            }
            open = ReadRecordSession(
                deviceId = deviceId,
                bookName = bookName,
                bookAuthor = bookAuthor,
                startTime = now,
                endTime = now,
                durChapterTitle = chapterTitle
            )
            openSession = open
        }
        if (now - open.startTime >= MAX_SESSION_SPAN) {
            saveLocked(open)
            open = open.copy(id = 0, startTime = open.endTime, endTime = open.endTime)
            openSession = open
        }
        openSession = open.copy(
            endTime = maxOf(open.endTime, now),
            durChapterTitle = chapterTitle.ifBlank { open.durChapterTitle }
        )
    }

    /** 阅读暂停、退出或换书时先清空打开会话，再异步投递保存；不等待入库完成。 */
    @Synchronized
    fun flush() {
        val open = openSession ?: return
        openSession = null
        saveLocked(open)
    }

    private fun isSameBook(
        session: ReadRecordSession,
        deviceId: String,
        bookName: String,
        bookAuthor: String
    ): Boolean {
        return session.deviceId == deviceId &&
            session.bookName == bookName &&
            session.bookAuthor == bookAuthor
    }

    private fun saveLocked(session: ReadRecordSession) {
        // 无有效时长的空会话直接丢弃，避免产生 0 秒碎片
        if (session.endTime - session.startTime <= 0L && session.words <= 0L) {
            return
        }
        globalExecutor.execute {
            try {
                kotlinx.coroutines.runBlocking {
                    repository.saveReadSession(session)
                }
            } catch (e: Exception) {
                AppLog.put("保存阅读会话失败", e, true)
            }
        }
    }
}
