package io.legado.app.help.book

import io.legado.app.constant.AppLog
import io.legado.app.data.entities.BookChapter
import java.io.File

/**
 * 目录刷新时接力迁移章节缓存，以章节 URL 保持多次标题/序号变化后的归属。
 *
 * 传统正文及 nr 仍按原规则改名；托管正文是不可变完成态，只推进逻辑名，不重命名 payload。
 * 捕获创建时的生命周期票据，删除之后的旧目录刷新不得重新操作这本书的缓存。
 */
class ChapterCacheMigrator(
    folderPath: String,
    oldChapters: List<BookChapter>
) {

    private val folder = File(folderPath)
    private val generation = ManagedChapterCache.generation(folder)
    private val currentNameMap = HashMap<String, String>(oldChapters.size)

    init {
        oldChapters.forEach {
            currentNameMap[it.url] = it.getFileName()
        }
    }

    /** 当前调用只处理文件操作；调用者的目录解析和数据库更新在生命周期门外完成。 */
    fun migrate(chapters: List<BookChapter>) {
        val chapterSnapshot = chapters.map { it.copy() }
        var migratedCount = 0
        kotlin.runCatching {
            ManagedChapterCache.withLock {
                if (ManagedChapterCache.generation(folder) != generation) return@withLock
                val managedByUrl = ManagedChapterCache.entries(folder, ManagedChapterCache.Kind.TEXT)
                    .filter { it.metadata.chapterUrl.isNotBlank() }
                    .associateBy { it.metadata.chapterUrl }
                managedByUrl.forEach { (url, entry) ->
                    currentNameMap.putIfAbsent(url, entry.logicalName)
                }
                chapterSnapshot.forEach { chapter ->
                    val oldName = currentNameMap[chapter.url] ?: return@forEach
                    val newName = chapter.getFileName()
                    if (oldName == newName) return@forEach
                    if (renameFile(oldName, newName)) {
                        currentNameMap[chapter.url] = newName
                        migratedCount++
                    } else if (managedByUrl.containsKey(chapter.url) || !File(folder, oldName).exists()) {
                        // 托管历史名通过 URL 解析，不把 payload 当顶层正文改名。
                        currentNameMap[chapter.url] = newName
                    }
                }
                CacheManifestHelper.invalidateCacheDir(folder)
            }
        }.onFailure {
            AppLog.put("迁移章节缓存失败", it)
        }
        if (migratedCount > 0) {
            AppLog.putReaderDebug("目录刷新: 已按章节地址迁移${migratedCount}个章节的缓存文件")
        }
    }

    private fun renameFile(oldName: String, newName: String): Boolean {
        val oldFile = File(folder, oldName)
        if (!oldFile.exists()) return false
        val newFile = File(folder, newName)
        if (newFile.exists()) return false
        if (!oldFile.renameTo(newFile)) return false
        // 同步迁移传统正文去除重复标题的标记文件。
        val oldNrFile = File(folder, oldName.substringBeforeLast('.') + NR_SUFFIX)
        if (oldNrFile.exists()) {
            val newNrFile = File(folder, newName.substringBeforeLast('.') + NR_SUFFIX)
            if (!newNrFile.exists()) {
                oldNrFile.renameTo(newNrFile)
            }
        }
        return true
    }

    companion object {
        private const val NR_SUFFIX = ".nr"
    }
}
