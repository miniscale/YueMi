package io.legado.app.help.book

import io.legado.app.data.entities.BookChapter

/** 目录搜索同时匹配标题和可见标记，不搜索任意章节变量。 */
object ChapterSearch {
    /** 图片、视频关键词可命中只有图标的章节，其余文字按标题或完整徽标匹配。 */
    fun matches(chapter: BookChapter, query: String): Boolean {
        val key = query.trim()
        if (key.isEmpty() || chapter.title.contains(key, ignoreCase = true)) return true
        if (chapter.isVolume) return false
        val markers = ChapterMarkers.from(chapter)
        return markers.badge.contains(key, ignoreCase = true) || when (key) {
            "图片", "圖片" -> markers.hasImage
            "视频", "視頻" -> markers.hasVideo
            else -> false
        }
    }
}
