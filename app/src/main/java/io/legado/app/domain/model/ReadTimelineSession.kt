package io.legado.app.domain.model

/** 时间线原始片段快照；数据层在边界映射，领域层不持有数据库实体。 */
data class ReadTimelineRecord(
    val id: Long = 0,
    val deviceId: String = "",
    val bookName: String = "",
    val bookAuthor: String = "",
    val startTime: Long = 0,
    val endTime: Long = 0,
    val words: Long = 0,
    val durChapterTitle: String = "",
)

data class ReadTimelineQuery(val query: String, val date: String?)
data class ReadTimelineCursor(val startTime: Long, val id: Long)

/** 展示区间保留原始成员；删除始终针对这些成员，不根据合并后的时间范围推断。 */
data class ReadTimelineSession(
    val session: ReadTimelineRecord,
    val members: List<ReadTimelineRecord> = listOf(session),
) {
    val id get() = session.id
    val deviceId get() = session.deviceId
    val bookName get() = session.bookName
    val bookAuthor get() = session.bookAuthor
    val startTime get() = session.startTime
    val endTime get() = session.endTime
    val durChapterTitle get() = session.durChapterTitle
}

/** 只合并同设备、同书籍的相邻片段，日边界由调用方分组保证。 */
fun mergeTimelineSessions(sessions: List<ReadTimelineRecord>): List<ReadTimelineSession> {
    val result = mutableListOf<ReadTimelineSession>()
    sessions.sortedWith(compareBy<ReadTimelineRecord> { it.startTime }.thenBy { it.id })
        .forEach { current ->
            val last = result.lastOrNull()
            if (last != null && last.deviceId == current.deviceId &&
                last.bookName == current.bookName && last.bookAuthor == current.bookAuthor &&
                current.startTime - last.endTime <= 20 * 60 * 1000L
            ) {
                result[result.lastIndex] = last.copy(
                    session = last.session.copy(
                        endTime = maxOf(last.endTime, current.endTime),
                        words = last.session.words + current.words,
                        durChapterTitle = current.durChapterTitle.ifBlank { last.durChapterTitle },
                    ),
                    members = last.members + current,
                )
            } else result += ReadTimelineSession(current)
        }
    return result.asReversed()
}
