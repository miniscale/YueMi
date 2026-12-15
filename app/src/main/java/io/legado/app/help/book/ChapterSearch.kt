package io.legado.app.help.book

import io.legado.app.data.entities.BookChapter
import java.util.EnumMap

/** 目录搜索同时匹配标题和可见标记，不搜索任意章节变量。 */
object ChapterSearch {
    enum class Filter { IMAGE, VIDEO, EASTER_EGG, EXTRA }

    /** 目录刷新时一次建索引。各类型共用原章节，保留目录顺序和跳转所需的原索引。 */
    class Catalog(val chapters: List<BookChapter>) {
        private val groups = EnumMap<Filter, MutableList<BookChapter>>(Filter::class.java)

        init {
            for (chapter in chapters) {
                if (chapter.isVolume) continue
                val markers = ChapterMarkers.from(chapter)
                // 彩蛋也会显示电视图标，只有书源明确标注有视频才计入视频。
                if (markers.hasImage) add(Filter.IMAGE, chapter)
                if (markers.hasVideo) add(Filter.VIDEO, chapter)
                if ("彩蛋" in markers.badge || "彩蛋" in chapter.title) add(Filter.EASTER_EGG, chapter)
                if ("番外" in markers.badge || "番外" in chapter.title) add(Filter.EXTRA, chapter)
            }
        }

        val counts = groups.mapValues { it.value.size }

        private fun add(filter: Filter, chapter: BookChapter) {
            groups.getOrPut(filter) { mutableListOf() }.add(chapter)
        }

        /** 在所选类型中沿用目录搜索规则，未选类型时保留原有的卷名搜索。 */
        fun search(filter: Filter?, query: String): List<BookChapter> {
            val candidates = if (filter == null) chapters else groups[filter].orEmpty()
            if (query.isBlank()) return candidates
            return candidates.filter { matches(it, query) }
        }
    }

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
