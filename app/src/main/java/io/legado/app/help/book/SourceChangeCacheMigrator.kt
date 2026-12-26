package io.legado.app.help.book

import io.legado.app.constant.AppLog
import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.help.config.AppConfig
import java.io.File
import java.io.IOException
import kotlin.math.abs

/**
 * 整书换源时的章节缓存迁移器
 *
 * 换源会同时换掉 bookUrl：缓存目录名（书名 + bookUrl 的 md5）与章节缓存文件名（序号 + 标题 md5）
 * 都会变，旧书源已缓存的正文在新书源下既读不到、也不算"已缓存"，还会在缓存管理页留成孤儿目录。
 * 使用旧目录或提交前取得的快照把可匹配的章节缓存复制到新书源目录：
 * - 正文与图片逐文件复制，以独占目录和完成标记发布，不覆盖新书源已有文件；旧目录保留以便失败恢复；
 * - 章节配对方式由用户当场选（见 [MODE_NONE]/[MODE_INDEX]/[MODE_TITLE]），
 *   按标题配时纯名对不上再按章节序号 + 标题相似度兜底，仍匹配不到就不迁——串章比不迁更糟；
 * - 迁移完成后重写新书的缓存清单，缓存管理页的"已缓存"与磁盘保持一致；复制需额外磁盘空间，旧目录留待清理。
 *
 * 只处理在线文本：漫画按图片地址、音视频按媒体地址做缓存 key，换源后地址全变，迁移没有意义。
 * 单章换源不走这里（它只换章节地址，书籍与缓存目录都不变）。
 */
internal object SourceChangeCacheMigrator {

    /** 不迁移：旧缓存原样留在原书源目录 */
    const val MODE_NONE = 0

    /** 按章节顺序一一对应迁移，不看标题；适合同一本书两边目录顺序一致的情况 */
    const val MODE_INDEX = 1

    /** 按去掉"第X章"写法差异后的章节标题配对，标题对不上的不迁移 */
    const val MODE_TITLE = 2

    /** 序号相同也只是"可能是同一章"：纯章节名相似度低于该值就不迁移 */
    private const val MIN_NUM_MATCH_SIMILARITY = 0.5

    /** 与 BookHelp 的图片缓存目录同名；图片文件名是图片地址的 md5，正文一起搬走后仍能对上 */
    private const val IMAGE_FOLDER_NAME = "images"

    private const val NR_SUFFIX = ".nr"

    /**
     * 把 [oldBook] 已缓存的正文迁移到 [newBook]，[newChapters] 是新书源解析出的目录
     *
     * 在换源事务成功后调用时，必须传入提交前取得的 [oldChapterSnapshot]，否则旧章节已被删除。
     *
     * @return 迁移成功的章节数
     */
    fun migrate(
        oldBook: Book,
        newBook: Book,
        newChapters: List<BookChapter>,
        mode: Int = AppConfig.changeSourceMigrateMode,
        oldChapterSnapshot: List<BookChapter>? = null,
    ): Int {
        if (mode == MODE_NONE) return 0
        if (!newBook.canMigrateChapterCache()) return 0
        if (newChapters.isEmpty()) return 0
        if (oldBook.bookUrl == newBook.bookUrl) return 0
        val oldDir = BookHelp.getCacheDir(oldBook)
        if (!oldDir.isDirectory) return 0
        val oldGeneration = ManagedChapterCache.generation(oldDir)
        val newDir = BookHelp.getCacheDir(newBook)
        val newGeneration = ManagedChapterCache.generation(newDir)
        val bookJson = Book.Converters.readConfigGson.toJson(newBook)
        val oldChapters = oldChapterSnapshot ?: appDb.bookChapterDao.getChapterList(oldBook.bookUrl)
        val cachedChapters = cachedChapters(oldBook, oldChapters)
        if (cachedChapters.isEmpty()) return 0
        val migrated = runCatching {
            try {
                val oldChapterCount = oldChapters.count { !it.isVolume }
                migrateFiles(oldDir, newDir, cachedChapters, newChapters, mode, oldChapterCount,
                    bookJson = bookJson, oldGeneration = oldGeneration, newGeneration = newGeneration)
            } finally {
                // 本地清单会复用内存快照，复制缓存或部分迁移失败后也必须使两侧快照失效。
                CacheManifestHelper.invalidateCacheDir(oldDir)
                CacheManifestHelper.invalidateCacheDir(newDir)
            }
        }.onFailure {
            AppLog.put("换源迁移缓存失败 ${oldBook.name}\n${it.localizedMessage}", it)
        }.getOrDefault(0)
        if (migrated > 0) {
            CacheManifestHelper.refresh(newBook, newChapters, expectedGeneration = newGeneration)
            val modeName = if (mode == MODE_INDEX) "序号" else "标题"
            runCatching {
                AppLog.putReaderDebug("换源: 按${modeName}迁移了${migrated}个章节的缓存到新书源")
            }
        }
        return migrated
    }

    /**
     * 旧书里确实有缓存文件的章节（按章节顺序）
     *
     * 换源前用它判断"有没有东西可迁"，没有就不必弹窗打扰用户。
     */
    fun cachedChapters(
        oldBook: Book,
        chapterSnapshot: List<BookChapter> = appDb.bookChapterDao.getChapterList(oldBook.bookUrl),
    ): List<CachedChapter> {
        if (!oldBook.canMigrateChapterCache()) return emptyList()
        val oldDir = BookHelp.getCacheDir(oldBook)
        if (!oldDir.isDirectory) return emptyList()
        val oldChapters = chapterSnapshot.filterNot { it.isVolume }
        if (oldChapters.isEmpty()) return emptyList()
        val manifest = CacheManifestHelper.read(oldBook)
        return ManagedChapterCache.withLock {
            val oldFileNames = oldDir.list()?.toHashSet().orEmpty()
            if (oldFileNames.isEmpty()) return@withLock emptyList()
            // 批量校验一次；大量缺章不能逐章重新遍历并校验整本托管正文。
            val managed = ManagedChapterCache.entries(oldDir, ManagedChapterCache.Kind.TEXT)
            val byName = managed.associateBy { it.logicalName }
            val byUrl = managed.filter { it.metadata.chapterUrl.isNotEmpty() }.groupBy { it.metadata.chapterUrl }
            oldChapters.mapIndexedNotNull { realIndex, chapter ->
                val legacy = CacheManifestHelper.legacyCachedTextFileName(oldBook, chapter, manifest, oldFileNames)
                val names = listOf(chapter.getFileName()) + CacheManifestHelper.historicalTextNames(manifest, chapter)
                val entry = if (legacy == null) names.asSequence().mapNotNull { byName[it] }
                    .firstOrNull { it.metadata.chapterUrl.isEmpty() || it.metadata.chapterUrl == chapter.url }
                    ?: byUrl[chapter.url]?.firstOrNull() else null
                val fileName = legacy ?: entry?.logicalName ?: return@mapIndexedNotNull null
                CachedChapter(chapter, realIndex, fileName)
            }
        }
    }

    /**
     * 迁移的主体：先按章节内容配对，再搬文件
     *
     * 目录与章节都由调用方给出，方便单独验证"配对 + 改名"这一段。
     *
     * @param cachedChapters 旧书里确实有缓存文件的章节（附带缓存当时的文件名）
     * @return 迁移成功的章节数
     */
    internal fun migrateFiles(
        oldDir: File,
        newDir: File,
        cachedChapters: List<CachedChapter>,
        newChapters: List<BookChapter>,
        mode: Int,
        oldChapterCount: Int = (cachedChapters.maxOfOrNull { it.realIndex } ?: -1) + 1,
        beforePublish: ((File, File) -> Unit)? = null,
        bookJson: String = "",
        oldGeneration: ManagedChapterCache.Generation = ManagedChapterCache.generation(oldDir),
        newGeneration: ManagedChapterCache.Generation = ManagedChapterCache.generation(newDir),
    ): Int {
        if (cachedChapters.isEmpty()) return 0
        val plan = buildMatchPlan(cachedChapters, newChapters, mode, oldChapterCount)
        if (plan.isEmpty()) return 0
        // 数据库与书籍身份快照均在门外取得；门内只协调文件，避免 DB→FS 与 FS→DB 反向等待。
        return ManagedChapterCache.withLock {
            if (ManagedChapterCache.generation(oldDir) != oldGeneration ||
                ManagedChapterCache.generation(newDir) != newGeneration
            ) return@withLock 0
            if (!newDir.isDirectory && !newDir.mkdirs() && !newDir.isDirectory) {
                throw IOException("无法创建换源缓存目录: $newDir")
            }
            copyImageFolder(oldDir, newDir, newGeneration)
            var migrated = 0
            val chaptersByName = cachedChapters.associateBy { it.fileName }
            plan.forEach { (newChapter, oldFileName) ->
                val targetName = newChapter.getFileName()
                val target = File(newDir, targetName)
                if (target.exists()) return@forEach
                val legacySource = File(oldDir, oldFileName)
                val oldChapter = chaptersByName.getValue(oldFileName).chapter
                val managedSource = if (legacySource.exists()) null else
                    ManagedChapterCache.findText(oldDir, oldFileName, oldChapter.url)
                val source = managedSource?.file ?: legacySource
                if (!source.isFile) throw IOException("旧章节缓存不存在: $source")
                val sourceNr = File(oldDir, oldFileName.substringBeforeLast('.') + NR_SUFFIX)
                val nrPresent = managedSource?.nrPresent ?: sourceNr.isFile
                // 该栅栏用于确定性重现下载与迁移相遇；不负责实际发布，也不改变默认生产协议。
                beforePublish?.invoke(source, target)
                val entry = ManagedChapterCache.publish(
                    newDir, ManagedChapterCache.Kind.TEXT, targetName, source,
                    metadata = ManagedChapterCache.Metadata(newChapter.url, newChapter.index,
                        newChapter.title, bookJson),
                    nrPresent = nrPresent, expectedGeneration = newGeneration,
                )
                if (entry != null) migrated++
            }
            migrated
        }
    }

    /**
     * 新章节 -> 旧缓存文件名
     *
     * [MODE_INDEX] 走 [buildIndexPlan]；其余情况按标题配：纯章节名相同的直接配上
     * （同名多章时按序号比例最接近的算），纯名对不上时按章节序号配对，但要求标题相似度
     * 达到阈值，避免"第 12 章"配到另一个源的"第 12 章 换了个标题的别的剧情"。
     */
    private fun buildMatchPlan(
        cachedChapters: List<CachedChapter>,
        newChapters: List<BookChapter>,
        mode: Int,
        oldChapterCount: Int,
    ): List<Pair<BookChapter, String>> {
        val realNewChapters = newChapters.filterNot { it.isVolume }
        if (realNewChapters.isEmpty()) return emptyList()
        if (mode == MODE_INDEX) return buildIndexPlan(cachedChapters, realNewChapters)

        // 章节表的 index 可能包含分卷节点，也可能因目录刷新而不连续；这里统一使用去掉分卷后的真实位置。
        // 预先计算标题元数据，避免每个新章节都对所有候选重复执行正则归一化。
        val oldSize = maxOf(
            oldChapterCount,
            (cachedChapters.maxOfOrNull { it.realIndex } ?: -1) + 1,
        ).coerceAtLeast(1)
        val cachedMatches = cachedChapters.map { cached ->
            CachedChapterMatch(
                cached = cached,
                pureName = ChapterTitleMatcher.pureName(cached.chapter.title),
                chapterNum = ChapterTitleMatcher.chapterNum(cached.chapter.title),
            )
        }
        val newMatches = realNewChapters.map { chapter ->
            ChapterMatch(
                chapter = chapter,
                pureName = ChapterTitleMatcher.pureName(chapter.title),
                chapterNum = ChapterTitleMatcher.chapterNum(chapter.title),
            )
        }
        val byPureName = HashMap<String, MutableList<CachedChapterMatch>>(cachedMatches.size)
        val byChapterNum = HashMap<Int, MutableList<CachedChapterMatch>>(cachedMatches.size)
        cachedMatches.forEach { cached ->
            if (cached.pureName.isNotEmpty()) {
                byPureName.getOrPut(cached.pureName) { arrayListOf() }.add(cached)
            }
            if (cached.chapterNum > 0) {
                byChapterNum.getOrPut(cached.chapterNum) { arrayListOf() }.add(cached)
            }
        }
        val plan = ArrayList<Pair<BookChapter, String>>(newMatches.size)
        val usedFileNames = HashSet<String>()
        newMatches.forEachIndexed { newRealIndex, newChapter ->
            // 两边章数常常不同；比例只用于同名多章时选最接近的真实位置，不能使用原始 index。
            val expectIndex = (newRealIndex.toLong() * oldSize / newMatches.size).toInt()
            val sameNameCandidates = byPureName[newChapter.pureName]?.filter { cached ->
                cached.cached.fileName !in usedFileNames &&
                    (newChapter.chapterNum <= 0 || cached.chapterNum <= 0 || cached.chapterNum == newChapter.chapterNum)
            }
            // 有明确章节号时优先同号，避免稀疏缓存把同名的另一章消费掉。
            val sameName = sameNameCandidates
                ?.filter { newChapter.chapterNum > 0 && it.chapterNum == newChapter.chapterNum }
                ?.pickClosest(expectIndex)
                ?: sameNameCandidates?.pickClosest(expectIndex)
            val sameNum = if (sameName != null || newChapter.chapterNum <= 0) {
                null
            } else {
                byChapterNum[newChapter.chapterNum]
                    ?.filter {
                        it.cached.fileName !in usedFileNames &&
                            ChapterTitleMatcher.pureNameSimilarity(it.pureName, newChapter.pureName) >=
                            MIN_NUM_MATCH_SIMILARITY
                    }
                    ?.pickClosest(expectIndex)
            }
            val matched = sameName ?: sameNum ?: return@forEachIndexed
            usedFileNames.add(matched.cached.fileName)
            plan.add(newChapter.chapter to matched.cached.fileName)
        }
        return plan
    }

    /**
     * 按序号迁移：第 N 个正文章节对第 N 个正文章节，不看标题
     *
     * 两边章数不同（多/少序章）时靠前的会错位，这是用户选"按序号"时接受的取舍。
     */
    private fun buildIndexPlan(
        cachedChapters: List<CachedChapter>,
        realNewChapters: List<BookChapter>,
    ): List<Pair<BookChapter, String>> {
        val byRealIndex = HashMap<Int, CachedChapter>(cachedChapters.size)
        cachedChapters.forEach { cached ->
            byRealIndex.putIfAbsent(cached.realIndex, cached)
        }
        val plan = ArrayList<Pair<BookChapter, String>>(cachedChapters.size)
        realNewChapters.forEachIndexed { index, newChapter ->
            val cached = byRealIndex[index] ?: return@forEachIndexed
            plan.add(newChapter to cached.fileName)
        }
        return plan
    }

    private fun List<CachedChapterMatch>.pickClosest(expectIndex: Int): CachedChapterMatch? =
        minByOrNull { abs(it.cached.realIndex - expectIndex) }

    private data class CachedChapterMatch(
        val cached: CachedChapter,
        val pureName: String,
        val chapterNum: Int,
    )

    private data class ChapterMatch(
        val chapter: BookChapter,
        val pureName: String,
        val chapterNum: Int,
    )

    /**
     * 图片可能由未匹配章节共用，逐文件迁移时只复制，保留旧章节的离线图片。
     */
    private fun copyImageFolder(
        oldDir: File,
        newDir: File,
        generation: ManagedChapterCache.Generation,
    ) {
        val oldImageDir = File(oldDir, IMAGE_FOLDER_NAME)
        if (oldImageDir.exists() && !oldImageDir.isDirectory) {
            throw IOException("图片缓存路径不是目录: $oldImageDir")
        }
        val sources = linkedMapOf<String, File>()
        if (oldImageDir.isDirectory) {
            val images = oldImageDir.listFiles() ?: throw IOException("无法读取图片缓存目录: $oldImageDir")
            images.forEach { if (it.isFile) sources[it.name] = it }
        }
        ManagedChapterCache.entries(oldDir, ManagedChapterCache.Kind.IMAGE).forEach { entry ->
            // 传统同名对象即使不是普通文件，也不能被隐藏条目绕过。
            if (!File(oldImageDir, entry.logicalName).exists()) {
                sources.putIfAbsent(entry.logicalName, entry.file)
            }
        }
        if (sources.isEmpty()) return
        val newImageDir = File(newDir, IMAGE_FOLDER_NAME)
        if (newImageDir.exists() && !newImageDir.isDirectory) {
            throw IOException("图片缓存路径不是目录: $newImageDir")
        }
        sources.forEach { (name, image) ->
            val target = File(newImageDir, name)
            if (target.exists() && !target.isFile) throw IOException("图片缓存目标不是文件: $target")
            if (!target.exists()) ManagedChapterCache.publish(newDir, ManagedChapterCache.Kind.IMAGE,
                name, image, expectedGeneration = generation)
        }
    }

    /** 旧书某章节已缓存的正文文件：章节用于配对，文件名是缓存当时落盘的名字 */
    internal data class CachedChapter(
        val chapter: BookChapter,
        /** 在"去掉分卷后的章节序列"里的位置，按序号迁移时以它为准 */
        val realIndex: Int,
        val fileName: String,
    )
}

/**
 * 章节缓存能否跨书源迁移
 *
 * 只有在线文本的缓存是按"章节正文"落盘的；漫画缓存按图片地址、音视频按媒体地址做 key，
 * 换源后地址全变，搬过去也对不上，界面上也就不该给出这个开关。
 */
internal fun Book.canMigrateChapterCache(): Boolean = !isLocal && !isImage && !isAudio && !isVideo && !isWebFile

/**
 * 整书换源的业务入口：先迁移阅读信息，再按配置迁移旧缓存。
 * 调用方必须在 IO 线程执行；如已删除旧章节记录，需传入删除前取得的 [oldChapterSnapshot]。
 */
internal fun Book.migrateToWithCache(
    newBook: Book,
    toc: List<BookChapter>,
    oldChapterSnapshot: List<BookChapter>? = null,
): Book {
    val migratedBook = migrateTo(newBook, toc)
    SourceChangeCacheMigrator.migrate(this, migratedBook, toc, oldChapterSnapshot = oldChapterSnapshot)
    return migratedBook
}
