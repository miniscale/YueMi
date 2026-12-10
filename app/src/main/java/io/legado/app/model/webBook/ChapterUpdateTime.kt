package io.legado.app.model.webBook

import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.help.book.ChapterMarkers

/**
 * 书架更新时间取目录中最后一个有效章节的原始时间；未适配书源保留发现时间。
 * 使用章节变量传递，避免从缺少年份、混有字数的展示文本反推日期。
 */
object ChapterUpdateTime {
    const val VARIABLE = "chapterUpdateTime"

    /** 在替换总章节数之前调用；即使没有新增章节，也允许校正历史发现时间。 */
    fun update(
        book: Book,
        chapters: List<BookChapter>,
        now: Long = System.currentTimeMillis(),
        previousChapterCount: Int = book.totalChapterNum,
    ) {
        val sourceTime = chapters.asReversed().firstNotNullOfOrNull { chapter ->
            if (chapter.isVolume || ChapterMarkers.from(chapter).isEasterEgg) null
            else parse(chapter.variableMap[VARIABLE], now)
        }
        if (sourceTime != null) {
            book.latestChapterTime = sourceTime
        } else if (previousChapterCount < chapters.size) {
            book.latestChapterTime = now
        }
    }

    private fun parse(value: String?, now: Long): Long? {
        val text = value?.trim() ?: return null
        val number = text.toLongOrNull() ?: return null
        // 仅接受当代 Unix 秒或毫秒，排除 0、日期文本、溢出及未来时间。
        val time = when (text.length) {
            10 -> number * 1000
            13 -> number
            else -> return null
        }
        return time.takeIf { it > 0 && it <= now }
    }
}
