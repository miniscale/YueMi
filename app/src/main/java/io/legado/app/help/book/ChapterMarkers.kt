package io.legado.app.help.book

import io.legado.app.data.entities.BookChapter
import io.legado.app.utils.GSON

/** 书源提供的目录标记，使用章节变量持久化，不改变章节表结构。 */
data class ChapterMarkers(
    val hasImage: Boolean = false,
    val hasVideo: Boolean = false,
    val badge: String = "",
) {
    companion object {
        private const val IMAGE = "legado.toc.hasImage"
        private const val VIDEO = "legado.toc.hasVideo"
        private const val BADGE = "legado.toc.chapterBadge"
        private val keys = setOf(IMAGE, VIDEO, BADGE)

        fun from(chapter: BookChapter): ChapterMarkers = with(chapter.variableMap) {
            ChapterMarkers(get(IMAGE) == "true", get(VIDEO) == "true", get(BADGE).orEmpty())
        }

        /** 空值也写入，确保目录刷新能清除之前的标记。 */
        fun set(chapter: BookChapter, hasImage: Boolean, hasVideo: Boolean, badge: String) {
            synchronized(chapter.variableMap) {
                chapter.variableMap[IMAGE] = hasImage.toString()
                chapter.variableMap[VIDEO] = hasVideo.toString()
                chapter.variableMap[BADGE] = badge.trim()
                chapter.variable = GSON.toJson(chapter.variableMap)
            }
        }

        /** 保留历史正文变量，但目录标记必须以本次解析为准。 */
        fun mergeVariables(chapter: BookChapter, oldVariables: Map<String, String>) {
            synchronized(chapter.variableMap) {
                oldVariables.forEach { (key, value) ->
                    if (key !in keys) chapter.variableMap.putIfAbsent(key, value)
                }
                chapter.variable = GSON.toJson(chapter.variableMap)
            }
        }
    }
}
