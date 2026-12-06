package io.legado.app.help.book

import io.legado.app.data.entities.BookChapter
import io.legado.app.help.storage.ChapterCacheInfo
import java.io.File
import java.io.IOException

/**
 * 传统缓存与已提交托管缓存的统一只读投影。
 *
 * 物化全过程持有合作文件门，避免枚举后被普通 writer/删除改动；调用者在门外准备章节表和清单。
 * 导出只包含传统协议文件，不暴露 reservation、record 或未提交 payload，不访问数据库或网络。
 */
internal object BookCacheSnapshot {
    data class Text(
        val file: File,
        val logicalName: String,
        val nrPresent: Boolean,
        val metadata: ManagedChapterCache.Metadata? = null,
    )

    data class Snapshot(val chapters: List<ChapterCacheInfo>, val size: Long)
    private data class Projection(val files: Map<String, File>, val markers: Set<String>, val chapters: List<ChapterCacheInfo>)

    /**
     * 传统当前、传统历史全部缺失后才读取托管当前/历史。
     * 存在但为空、目录或不可读的传统目标仍返回给 reader，不能以托管内容掩盖原行为/错误。
     */
    fun resolveText(
        bookDir: File,
        currentName: String,
        chapterUrl: String = "",
        historicalNames: List<String> = emptyList(),
    ): Text? = ManagedChapterCache.withLock {
        val names = (listOf(currentName) + historicalNames).distinct()
        names.forEach { name ->
            val file = child(bookDir, name)
            if (file.exists()) return@withLock Text(file, name, nrFile(bookDir, name).exists())
        }
        ManagedChapterCache.findText(bookDir, currentName, chapterUrl, historicalNames)?.let {
            Text(it.file, it.logicalName, it.nrPresent, it.metadata)
        }
    }

    /** 统计与物化使用同一逻辑投影；size 不包含隐藏内部记录和未提交内容。 */
    fun capture(
        bookDir: File,
        chapters: List<BookChapter> = emptyList(),
        manifest: CacheBookManifest? = null,
    ): Snapshot = ManagedChapterCache.withLock {
        val projection = project(bookDir.canonicalFile, chapters, manifest)
        Snapshot(projection.chapters, projection.files.values.sumOf { it.length() })
    }

    /**
     * 将完整快照复制到调用方独占的空目录；可传入尚不存在的目录。失败直接抛出，不能把缺章包报成功。
     * 已有非空目录不属于本次快照，拒绝覆盖或清理。
     */
    fun materialize(
        bookDir: File,
        exportDir: File,
        chapters: List<BookChapter> = emptyList(),
        manifest: CacheBookManifest? = null,
    ): Snapshot = ManagedChapterCache.withLock {
        val source = bookDir.canonicalFile
        val target = exportDir.canonicalFile
        require(target != source && !target.path.startsWith(source.path + File.separator)) {
            "快照目录不能位于原缓存目录内"
        }
        if (!source.isDirectory) throw IOException("缓存目录不存在: $source")
        if (target.exists() && (!target.isDirectory || target.list()?.isEmpty() != true)) {
            throw IOException("快照目标必须是独占空目录: $target")
        }
        if (!target.isDirectory && !target.mkdirs()) throw IOException("无法创建快照目录: $target")
        val projection = project(source, chapters, manifest)
        projection.files.forEach { (name, file) ->
            val output = File(target, name)
            val parent = output.parentFile!!
            if (!parent.isDirectory && !parent.mkdirs()) throw IOException("无法创建快照目录: $parent")
            file.copyTo(output, overwrite = false)
        }
        projection.markers.forEach { name -> File(target, name).writeText("") }
        Snapshot(projection.chapters, projection.files.keys.sumOf { File(target, it).length() })
    }

    private fun project(bookDir: File, chapters: List<BookChapter>, manifest: CacheBookManifest?): Projection {
        val files = linkedMapOf<String, File>()
        val markers = linkedSetOf<String>()
        val infos = linkedMapOf<String, ChapterCacheInfo>()
        val managed = ManagedChapterCache.entries(bookDir)
        val textEntries = managed.filter { it.kind == ManagedChapterCache.Kind.TEXT }
        val byName = textEntries.associateBy { it.logicalName }
        val byUrl = textEntries.filter { it.metadata.chapterUrl.isNotEmpty() }.groupBy { it.metadata.chapterUrl }
        val usedNames = hashSetOf<String>()
        fun add(name: String, file: File, nr: Boolean, index: Int, title: String) {
            if (!file.isFile) throw IOException("正文缓存不是普通文件: $file")
            files[name] = file
            if (nr) markers += name.removeSuffix(".nb") + ".nr"
            infos[name] = ChapterCacheInfo(index, title, name.removeSuffix(".nb").substringAfter('-', ""), name)
        }
        chapters.filterNot { it.isVolume }.forEach { chapter ->
            val current = chapter.getFileName()
            val historical = CacheManifestHelper.manifestChapter(manifest, chapter)?.takeIf { it.cached }
                ?.let { CacheManifestHelper.toChapter(it, chapter.bookUrl).getFileName() }
            val names = listOfNotNull(current, historical).distinct()
            val legacy = names.firstOrNull { child(bookDir, it).exists() }
            val entry = if (legacy == null) names.asSequence().mapNotNull { byName[it] }
                .firstOrNull { it.metadata.chapterUrl.isEmpty() || it.metadata.chapterUrl == chapter.url }
                ?: byUrl[chapter.url]?.firstOrNull() else null
            if (legacy != null) {
                add(current, child(bookDir, legacy), legacyNr(bookDir, legacy), chapter.index, chapter.title)
            } else if (entry != null) {
                add(current, entry.file, entry.nrPresent, chapter.index, chapter.title)
            }
            // 当前与所有历史别名属于同一章，不能把被遮住的备用正文另当一章导出。
            usedNames += names
            byUrl[chapter.url].orEmpty().forEach { usedNames += it.logicalName }
        }
        val children = if (!bookDir.exists()) emptyList() else
            (bookDir.listFiles() ?: throw IOException("无法枚举缓存目录: $bookDir")).toList()
        children.sortedBy { it.name }.forEach { file ->
            if (!file.name.startsWith('.') && file.name.endsWith(".nb") && file.name !in usedNames) {
                val name = file.name
                add(name, child(bookDir, name), legacyNr(bookDir, name),
                    name.substringBefore('-').toIntOrNull() ?: 0, "")
                usedNames += name
            }
        }
        textEntries.filter { it.logicalName !in usedNames }.forEach { entry ->
            // 传统同名对象（包括目录/空文件）始终优先，不从托管正文绕过。
            val legacy = child(bookDir, entry.logicalName)
            if (!legacy.exists()) add(entry.logicalName, entry.file, entry.nrPresent, entry.metadata.index, entry.metadata.title)
        }
        children.sortedBy { it.name }.forEach { file ->
            if (file.name.startsWith('.') || file.name.endsWith(".nb") || file.name.endsWith(".nr") ||
                file.name == CacheManifestHelper.MANIFEST_FILE_NAME) return@forEach
            collectLegacy(bookDir, file, files)
        }
        managed.filter { it.kind == ManagedChapterCache.Kind.IMAGE }.forEach { entry ->
            val relative = "images/${entry.logicalName}"
            val legacy = File(bookDir, relative)
            if (!legacy.exists()) files[relative] = entry.file
        }
        // 单独一份清单不是缓存正文，不能把 reservation-only 目录算成有缓存的用户书籍。
        val manifestFile = File(bookDir, CacheManifestHelper.MANIFEST_FILE_NAME)
        if (files.isNotEmpty() && manifestFile.isFile) collectLegacy(bookDir, manifestFile, files)
        return Projection(files, markers, infos.values.sortedWith(compareBy({ it.index }, { it.fileName })))
    }

    private fun collectLegacy(root: File, file: File, files: MutableMap<String, File>) {
        if (file.canonicalFile != file.absoluteFile) throw IOException("缓存路径发生重定向: $file")
        if (file.name.startsWith('.')) return
        if (file.isFile) files[file.relativeTo(root).invariantSeparatorsPath] = file
        else if (file.isDirectory) {
            val children = file.listFiles() ?: throw IOException("无法读取缓存目录: $file")
            children.sortedBy { it.name }.forEach { collectLegacy(root, it, files) }
        }
    }

    private fun child(parent: File, name: String): File {
        require(name.isNotEmpty() && name != "." && name != ".." && name.none { it == '/' || it == '\\' || it == ':' })
        // 父目录可能是系统路径别名，只拒绝缓存子项自身的重定向。
        val file = File(parent.canonicalFile, name)
        if (file.canonicalFile != file.absoluteFile) throw IOException("缓存路径发生重定向: $file")
        return file
    }

    private fun legacyNr(bookDir: File, name: String): Boolean {
        val file = nrFile(bookDir, name)
        if (file.exists() && !file.isFile) throw IOException("正文标记不是普通文件: $file")
        return file.isFile
    }

    private fun nrFile(bookDir: File, name: String): File = child(bookDir, name.removeSuffix(".nb") + ".nr")
}
