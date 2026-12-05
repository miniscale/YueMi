package io.legado.app.help.book

import io.legado.app.constant.AppLog
import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.help.exoplayer.ExoPlayerHelper
import io.legado.app.help.globalExecutor
import io.legado.app.utils.GSON
import io.legado.app.utils.fromJsonObject
import java.io.File
import java.util.LinkedHashMap

/**
 * 书籍缓存清单（book_cache/<书>/cache_manifest.json）
 *
 * 存在的意义：缓存目录里的文件无法自证"属于哪本书、哪一章"。清单把书籍信息与章节列表
 * 落在缓存目录内，于是：
 * - 书已从书架删除、只剩缓存时，缓存管理页仍能列出书名/章节数，并支持"加回书架/使用缓存"；
 * - 目录刷新把章节行的 resourceUrl 清掉后，可用清单里记录的历史地址把它补回来，
 *   避免已缓存的音视频变成无法播放的孤儿缓存。
 *
 * 清单只在"章节列表变化、缓存完成、缓存被删"等时机刷新（见各调用点），
 * 不在每次保存正文时写，避免大书目录频繁序列化。
 */
object CacheManifestHelper {

    const val MANIFEST_FILE_NAME = "cache_manifest.json"

    fun manifestFile(book: Book): File = File(BookHelp.getCacheDir(book), MANIFEST_FILE_NAME)

    fun hasManifest(cacheDir: File): Boolean = File(cacheDir, MANIFEST_FILE_NAME).isFile ||
        rebuildManagedManifest(cacheDir) != null

    fun read(book: Book): CacheBookManifest? = read(manifestFile(book))

    /**
     * 读取并按磁盘签名、托管缓存代际复用清单快照。缺少清单时仅从完整校验的托管记录重建内存视图，
     * 不自动落盘；目录/损坏记录不能因此变成可管理书籍。磁盘解析在锁外进行。
     */
    fun read(file: File): CacheBookManifest? {
        val memoVersion = synchronized(manifestMemoLock) { memoGeneration }
        val path = file.absolutePath
        val cacheDir = file.parentFile ?: return null
        val managedGeneration = ManagedChapterCache.generation(cacheDir)
        if (!file.isFile) {
            synchronized(manifestMemoLock) {
                manifestMemo.remove(path)?.let {
                    memoWeight -= it.weight
                    memoGeneration++
                }
            }
            return rebuildManagedManifest(cacheDir)
        }
        val modified = file.lastModified()
        val length = file.length()
        synchronized(manifestMemoLock) {
            if (memoVersion == memoGeneration) {
                manifestMemo[path]?.let { entry ->
                    if (entry.modified == modified && entry.length == length &&
                        entry.managedGeneration == managedGeneration
                    ) entry.manifest?.let { return it }
                }
            }
        }
        val manifest = runCatching {
            GSON.fromJsonObject<CacheBookManifest>(file.readText()).getOrNull()
        }.getOrNull()
            // 清单字段靠 GSON 反射按名字匹配，混淆包里字段被混淆（见 proguard-rules 的保留规则）
            // 会反序列化出 LinkedTreeMap 之类的坏数据；在这里摸一遍就地失败成 null（当没有清单），
            // 避免到迭代时才 ClassCastException 崩溃；这里只验证可访问性，不拒绝负序号
            ?.takeIf { parsed -> runCatching { parsed.chapters.forEach { it.index >= 0 } }.isSuccess }
        if (file.isFile && file.lastModified() == modified && file.length() == length &&
            ManagedChapterCache.generation(cacheDir) == managedGeneration
        ) {
            rememberMemo(path, modified, length, managedGeneration, manifest, memoVersion)
        }
        return manifest ?: rebuildManagedManifest(cacheDir)
    }

    private fun rebuildManagedManifest(cacheDir: File): CacheBookManifest? {
        val generation = ManagedChapterCache.generation(cacheDir)
        val entries = ManagedChapterCache.entries(cacheDir)
        if (entries.isEmpty()) return null
        val identity = entries.asSequence().map { it.metadata.bookJson }
            .firstOrNull { it.isNotBlank() } ?: return null
        val book = runCatching { Book.Converters.readConfigGson.fromJson(identity, Book::class.java) }.getOrNull()
            ?.takeIf { it.bookUrl.isNotBlank() } ?: return null
        val chapters = entries.asSequence()
            .filter { it.kind == ManagedChapterCache.Kind.TEXT && it.metadata.chapterUrl.isNotBlank() }
            .distinctBy { it.metadata.chapterUrl }
            .map { entry ->
                CacheChapterManifest(
                    index = entry.metadata.index,
                    title = entry.metadata.title,
                    url = entry.metadata.chapterUrl,
                    cached = true,
                )
            }
            .sortedBy { it.index }
            .toList()
        if (ManagedChapterCache.generation(cacheDir) != generation) return null
        return CacheBookManifest(
            bookUrl = book.bookUrl,
            tocUrl = book.tocUrl,
            origin = book.origin,
            originName = book.originName,
            name = book.name,
            author = book.author,
            kind = book.kind,
            coverUrl = book.coverUrl,
            intro = book.intro,
            type = book.type,
            folderName = cacheDir.name,
            latestChapterTitle = book.latestChapterTitle,
            totalChapterNum = maxOf(book.totalChapterNum, chapters.size),
            updatedAt = 0L,
            chapters = chapters,
        )
    }

    /**
     * 解析结果按最近使用顺序限量持有。权重估算包含字符内容、章节对象和惰性索引，
     * 不是实际堆大小；最小权重同时将条目限制在 32 项，大清单仍可读取但不驻留全局缓存。
     */
    private const val MAX_MEMO_WEIGHT = 8L * 1024 * 1024
    private const val MIN_MEMO_WEIGHT = 256L * 1024
    private val manifestMemoLock = Any()
    private data class ManifestMemoEntry(
        val modified: Long,
        val length: Long,
        val managedGeneration: ManagedChapterCache.Generation,
        val manifest: CacheBookManifest?,
        val weight: Long,
    )
    private val manifestMemo = LinkedHashMap<String, ManifestMemoEntry>(32, 0.75f, true)
    private var memoWeight = 0L
    private var memoGeneration = 0L

    private fun rememberMemo(
        path: String,
        modified: Long,
        length: Long,
        managedGeneration: ManagedChapterCache.Generation,
        manifest: CacheBookManifest?,
        generation: Long,
    ) {
        val weight = (length * 2 + (manifest?.chapters?.size ?: 0) * 256L + path.length * 2L + 512)
            .coerceAtLeast(MIN_MEMO_WEIGHT)
        synchronized(manifestMemoLock) {
            // 删除/清空与解析可以并行；旧读取不得在失效完成后重新持有旧快照。
            if (generation != memoGeneration) return
            manifestMemo.remove(path)?.let { memoWeight -= it.weight }
            if (weight > MAX_MEMO_WEIGHT) return
            manifestMemo[path] = ManifestMemoEntry(modified, length, managedGeneration, manifest, weight)
            memoWeight += weight
            val iterator = manifestMemo.entries.iterator()
            while (memoWeight > MAX_MEMO_WEIGHT && iterator.hasNext()) {
                memoWeight -= iterator.next().value.weight
                iterator.remove()
            }
        }
    }

    private fun invalidateMemo(file: File) {
        synchronized(manifestMemoLock) {
            memoGeneration++
            manifestMemo.remove(file.absolutePath)?.let { memoWeight -= it.weight }
        }
    }

    /** 清除某个缓存目录对应的清单快照，供删除目录的统一入口使用。 */
    internal fun invalidateCacheDir(cacheDir: File) {
        invalidateMemo(File(cacheDir, MANIFEST_FILE_NAME))
    }

    /** 清空清单快照；不会触发磁盘 IO 或额外后台任务。 */
    internal fun clearMemoryCache() {
        synchronized(manifestMemoLock) {
            memoGeneration++
            manifestMemo.clear()
            memoWeight = 0L
        }
    }

    fun listManifests(): List<CacheBookManifest> = listManifests(listCacheDirs())

    fun listCacheDirs(): List<File> {
        val root = File(BookHelp.cachePath)
        return root.listFiles()
            ?.asSequence()
            ?.filter { it.isDirectory }
            ?.toList()
            .orEmpty()
    }

    fun listManifests(cacheDirs: List<File>): List<CacheBookManifest> = cacheDirs
        .asSequence()
        .mapNotNull { read(File(it, MANIFEST_FILE_NAME)) }
        .toList()

    /**
     * 重写清单。[isChapterCached] 由调用方给出该章的缓存判定（文本/漫画看文件，音视频看媒体缓存）
     */
    fun write(
        book: Book,
        chapters: List<BookChapter>,
        isChapterCached: (BookChapter) -> Boolean,
    ): CacheBookManifest? {
        val file = manifestFile(book)
        val cacheDir = file.parentFile ?: return null
        val expectedGeneration = ManagedChapterCache.generation(cacheDir)
        val bookSnapshot = book.copy()
        val realChapters = chapters.filterNot { it.isVolume }.map { it.copy() }
        // 判定回调可能读媒体缓存；先在生命周期锁外计算，再在提交前核验代际。
        val cachedByIndex = realChapters.associate { it.index to isChapterCached(it) }
        return ManagedChapterCache.withLock {
            if (ManagedChapterCache.generation(cacheDir) != expectedGeneration) return@withLock null
            persistManifest(bookSnapshot, realChapters, cachedByIndex, file)
        }
    }

    private fun persistManifest(
        book: Book,
        realChapters: List<BookChapter>,
        cachedByIndex: Map<Int, Boolean>,
        file: File,
    ): CacheBookManifest? {
        invalidateMemo(file)
        val cachedCount = cachedByIndex.values.count { it }
        // 没有已缓存章节时才删清单，且必须确认缓存目录真的空了：
        // 目录里还有内容说明缓存仍在（只是文件名对不上章节，比如书名/章节变动过），
        // 这份清单是"这本书还有缓存"的唯一凭据，删了就再也管不到它
        if (cachedCount <= 0 && !book.isAudio && !book.isVideo) {
            if (!file.parentFile.hasContent()) {
                delete(book)
            }
            return null
        }
        val cacheDir = file.parentFile ?: return null
        if (!cacheDir.exists()) {
            // 缓存目录已经被清掉（用户清缓存）时不重建空目录
            if (cachedCount <= 0) return null
            cacheDir.mkdirs()
        }
        val manifest = CacheBookManifest(
            bookUrl = book.bookUrl,
            tocUrl = book.tocUrl,
            origin = book.origin,
            originName = book.originName,
            name = book.name,
            author = book.author,
            kind = book.kind,
            coverUrl = book.coverUrl,
            intro = book.intro,
            type = book.type,
            folderName = book.getFolderName(),
            latestChapterTitle = book.latestChapterTitle,
            totalChapterNum = realChapters.size.takeIf { it > 0 } ?: book.totalChapterNum,
            updatedAt = System.currentTimeMillis(),
            chapters = realChapters.map { chapter ->
                CacheChapterManifest(
                    index = chapter.index,
                    title = chapter.title,
                    url = chapter.url,
                    baseUrl = chapter.baseUrl,
                    isVip = chapter.isVip,
                    isPay = chapter.isPay,
                    resourceUrl = chapter.resourceUrl,
                    tag = chapter.tag,
                    wordCount = chapter.wordCount,
                    start = chapter.start,
                    end = chapter.end,
                    startFragmentId = chapter.startFragmentId,
                    endFragmentId = chapter.endFragmentId,
                    variable = chapter.variable,
                    imgUrl = chapter.imgUrl,
                    cached = cachedByIndex[chapter.index] == true,
                )
            },
        )
        try {
            file.writeText(GSON.toJson(manifest))
        } finally {
            // 写入期间可能有旧文件读取完成；成功或失败都不能复用那份快照。
            invalidateMemo(file)
        }
        return manifest
    }

    /**
     * 按当前章节与实际缓存状态重建清单，普通失败记录日志并返回 null。
     * 章节为空时只在目录无其他缓存内容时删除清单；音视频会保留仍可命中的历史资源地址。
     */
    fun refresh(
        book: Book,
        chapters: List<BookChapter>? = null,
    ): CacheBookManifest? {
        val expectedGeneration = ManagedChapterCache.generation(BookHelp.getCacheDir(book))
        val bookSnapshot = book.copy()
        val chapterSnapshot = (chapters ?: appDb.bookChapterDao.getChapterList(bookSnapshot.bookUrl))
            .map { it.copy() }
        return refresh(bookSnapshot, chapterSnapshot, expectedGeneration)
    }

    /** 已有异步迁移时传入启动前票据，避免删除后旧任务获取新票据并重建目录。 */
    internal fun refresh(
        book: Book,
        chapters: List<BookChapter>,
        expectedGeneration: ManagedChapterCache.Generation,
    ): CacheBookManifest? {
        val bookSnapshot = book.copy()
        val chapterSnapshot = chapters.map { it.copy() }
        val cacheDir = BookHelp.getCacheDir(bookSnapshot)
        val file = File(cacheDir, MANIFEST_FILE_NAME)
        return runCatching {
            val oldManifest = read(bookSnapshot)
            val textManifest = oldManifest ?: CacheBookManifest()
            // 媒体引擎可能访问数据库；先在文件生命周期锁外物化地址及判定。
            val mediaUrls = if (bookSnapshot.isAudio || bookSnapshot.isVideo) {
                chapterSnapshot.associate { it.index to cachedMediaUrl(bookSnapshot, it, oldManifest) }
            } else emptyMap()
            val manifestChapters = chapterSnapshot.filterNot { it.isVolume }.map { chapter ->
                mediaUrls[chapter.index]?.let { chapter.copy(resourceUrl = it) } ?: chapter
            }
            ManagedChapterCache.withLock {
                if (ManagedChapterCache.generation(cacheDir) != expectedGeneration) return@withLock null
                if (manifestChapters.isEmpty()) {
                    if (!cacheDir.hasContent()) delete(bookSnapshot)
                    return@withLock null
                }
                val names = cacheDir.list()?.toSet().orEmpty()
                // 托管条目只枚举/校验一次；不为每一章重扫整书和重复计算摘要。
                val managed = if (bookSnapshot.isLocal || bookSnapshot.isAudio || bookSnapshot.isVideo) {
                    emptyList()
                } else ManagedChapterCache.entries(cacheDir, ManagedChapterCache.Kind.TEXT)
                val managedByUrl = managed.filter { it.metadata.chapterUrl.isNotBlank() }
                    .groupBy { it.metadata.chapterUrl }
                val managedByName = managed.associateBy { it.logicalName }
                val cachedByIndex = manifestChapters.associate { chapter ->
                    val cached = when {
                        bookSnapshot.isLocal -> false
                        bookSnapshot.isAudio || bookSnapshot.isVideo -> mediaUrls[chapter.index] != null
                        else -> legacyCachedTextFileName(bookSnapshot, chapter, textManifest, names) != null ||
                            managedByUrl.containsKey(chapter.url) ||
                            managedByName[chapter.getFileName()]?.let {
                                it.metadata.chapterUrl.isEmpty() || it.metadata.chapterUrl == chapter.url
                            } == true
                    }
                    chapter.index to cached
                }
                persistManifest(bookSnapshot, manifestChapters, cachedByIndex, file)
            }
        }.onFailure {
            AppLog.put("刷新缓存清单失败 ${book.name}\n${it.localizedMessage}", it)
        }.getOrNull()
    }

    /**
     * 后台刷新清单：调用点在章节列表/缓存状态变化处，不阻塞当前流程
     */
    fun refreshAsync(
        book: Book,
        chapters: List<BookChapter>? = null,
    ) {
        val expectedGeneration = ManagedChapterCache.generation(BookHelp.getCacheDir(book))
        val bookSnapshot = book.copy()
        val chapterSnapshot = chapters?.map { it.copy() }
        globalExecutor.execute {
            val loaded = chapterSnapshot ?: appDb.bookChapterDao.getChapterList(bookSnapshot.bookUrl)
            refresh(bookSnapshot, loaded, expectedGeneration)
        }
    }

    /**
     * 只删除该书清单并使内存快照失效，不删除章节或媒体缓存。
     */
    fun delete(book: Book) {
        val file = manifestFile(book)
        try {
            file.delete()
        } finally {
            invalidateMemo(file)
        }
    }

    /**
     * 该章节"确实还有缓存"的媒体地址
     *
     * 缓存是按**缓存当时的地址**做 key 的，而章节表里的 `resourceUrl` 之后可能被新解析结果覆盖、
     * 或者地址本身带了会过期的时间签名；清单里留着缓存时用的那个地址。
     * 两个都试一遍，只要有一个在缓存里，这章就还能离线播——否则会出现
     * "缓存明明在磁盘上，却因为地址变了读不到、点使用缓存也救不回来"。
     *
     * @param manifest 已知清单时传入，避免逐章重复读文件
     */
    fun cachedMediaUrl(
        book: Book,
        chapter: BookChapter,
        manifest: CacheBookManifest? = read(book),
    ): String? {
        if (!book.isAudio && !book.isVideo) return null
        val current = chapter.resourceUrl?.takeIf { it.isNotBlank() }
        if (current != null && isMediaCached(current, book)) return current
        // 当前地址命中就不查清单；正文文件是最后一道兜底，不能提前读。
        val recorded = manifest?.let { manifestMediaUrl(it, chapter) }
        if (recorded != null && recorded != current && isMediaCached(recorded, book)) {
            return recorded
        }
        // contentMediaUrl 已逐个核对正文里的候选地址，不再重复核对命中的地址。
        return contentMediaUrl(book, chapter)
    }

    /**
     * 缓存正文里记着的媒体地址
     *
     * 音视频章节的缓存正文就是缓存当时的媒体地址（见 BookHelp.saveContent）。清单功能之前缓存的老书、
     * 或清单里的地址已被新解析结果覆盖时，缓存 key 是磁盘上仅存的地址痕迹，缓存正文是另一处，
     * 靠它把地址捞回来，已下好的媒体才不会变成判定不到的孤儿缓存。
     */
    private fun contentMediaUrl(book: Book, chapter: BookChapter): String? {
        // 按当前章节直接算缓存正文的文件名去读（不列目录、不查清单）：
        // 逐章判定的热路径上，为"找回地址"多付一次目录扫描不值得，标题/序号变过的情况由清单兜底
        val file = File(BookHelp.getCacheDir(book), chapter.getFileName())
        if (!file.isFile) return null
        val content = runCatching { file.readText() }.getOrNull() ?: return null
        return ExoPlayerHelper.mediaUrlsOf(content).firstOrNull { isMediaCached(it, book) }
    }

    /** 清单里记录的该章媒体地址（缓存时缓存用的那个） */
    fun manifestMediaUrl(manifest: CacheBookManifest, chapter: BookChapter): String? {
        val recorded = manifestChapter(manifest, chapter) ?: return null
        return (recorded.resourceUrl ?: recorded.url).takeIf { it.isNotBlank() }
    }

    /** 地址在该书的媒体缓存里是否完整可用 */
    fun isMediaCached(url: String, book: Book): Boolean = when {
        book.isVideo -> ExoPlayerHelper.isVideoCached(url, book)
        book.isAudio -> ExoPlayerHelper.isMediaCached(url, book)
        else -> false
    }

    /** 清单里记录的该章（缓存当时的序号与标题） */
    fun manifestChapter(manifest: CacheBookManifest?, chapter: BookChapter): CacheChapterManifest? =
        manifest?.findChapter(chapter.index, chapter.url)

    /** 用清单记录的信息拼一个最小章节对象（只用于按清单取文件名 / 判定缓存） */
    fun toChapter(recorded: CacheChapterManifest, bookUrl: String): BookChapter = BookChapter(
        url = recorded.url,
        title = recorded.title,
        bookUrl = bookUrl,
        index = recorded.index,
    )

    /**
     * 文本/漫画章节已缓存时对应的文件名
     *
     * 文本缓存的文件名 = 章节序号 + 标题 md5，所以"目录刷新改了标题""源在中间插了章节让序号整体偏移"
     * 之后，按当前章节算出的名字就对不上磁盘上的文件了——缓存明明还在，却判定成没缓存、还会重下。
     * 清单里记着缓存当时的序号与标题，用它再算一遍就能找回来。
     *
     * @param cacheNames 该书的缓存文件集合，批量判定时传入可避免逐章列目录
     */
    fun cachedTextFileName(
        book: Book,
        chapter: BookChapter,
        manifest: CacheBookManifest? = null,
        cacheNames: Set<String>? = null,
    ): String? {
        legacyCachedTextFileName(book, chapter, manifest, cacheNames)?.let { return it }
        val cacheDir = BookHelp.getCacheDir(book)
        val currentName = chapter.getFileName()
        val historicalNames = historicalTextNames(manifest ?: read(book), chapter)
        return ManagedChapterCache.findText(cacheDir, currentName, chapter.url, historicalNames)
            ?.let { currentName }
    }

    /** 纯传统解析内核；不得回调正文 resolver，避免托管回退和清单解析互相递归。 */
    internal fun legacyCachedTextFileName(
        book: Book,
        chapter: BookChapter,
        manifest: CacheBookManifest? = null,
        cacheNames: Set<String>? = null,
    ): String? {
        val cacheDir = BookHelp.getCacheDir(book)
        val fileName = chapter.getFileName()
        // 空文件、目录和读错误都必须交给传统读取路径，不能被解释成托管 miss。
        if (File(cacheDir, fileName).exists()) return fileName
        val names = cacheNames ?: cacheDir.list()?.toSet().orEmpty()
        if (fileName in names) return fileName
        val history = manifest ?: if (cacheNames == null) read(book) else null
        return historicalTextNames(history, chapter)
            .firstOrNull { it in names || File(cacheDir, it).exists() }
    }

    /** 文本历史按 URL 定位，不拿刷新后已属于另一章的旧序号串章。 */
    internal fun historicalTextNames(manifest: CacheBookManifest?, chapter: BookChapter): List<String> {
        val recorded = if (chapter.url.isNotBlank()) manifest?.findChapterByUrl(chapter.url) else {
            manifestChapter(manifest, chapter)
        }
        return recorded?.takeIf { it.cached }
            ?.let { listOf(toChapter(it, chapter.bookUrl).getFileName()) }.orEmpty()
    }

    /**
     * 找回"清单功能之前"缓存的媒体地址
     *
     * 那时缓存按当时的地址存，章节表里的地址之后被新解析结果覆盖了：缓存 key 虽然还是那个地址，
     * 但"哪个 key 属于哪一章"没有任何记录可查（完成标记的文件名也只是 url 的 md5）。
     * 该书只有一章时这份缓存必然全属于它——缓存里不管几个 key（HLS 会带一堆切片）都从里面
     * 挑能当章节地址用的那个（[ExoPlayerHelper.pickPlayableCachedUrl]，播放列表优先）。
     *
     * 推断出来后把地址写回章节表并刷新清单，播放、判定、章节弹窗与缓存管理页的计数就都正常了。
     *
     * 注意这里有副作用：会写章节表并触发清单刷新（调用方在并行批次里也会调到，写库本身线程安全，
     * 但同一章节可能被并发写同一个值）。若该章地址已被目录刷新换掉，更新可能命中 0 行，
     * 此时仍返回地址——调用方直接用它读缓存，显示不会错，只是章节表要等下次播放或
     * 打开章节弹窗时再对齐。
     *
     * @return 找回来的媒体地址；没能确定时返回 null
     */
    fun recoverLegacyMediaUrl(book: Book): String? {
        if (!book.isVideo && !book.isAudio) return null
        // 先做最便宜的判断：整库绝大多数书没有媒体缓存，不必为它们查章节表与缓存内容
        if (!ExoPlayerHelper.hasDownloadedMedia(book)) return null
        val chapters = appDb.bookChapterDao.getChapterList(book.bookUrl).filterNot { it.isVolume }
            .ifEmpty {
                // 书已不在书架、只剩缓存：章节按清单里的来
                read(book)?.let { toChapters(it).filterNot { c -> c.isVolume } }.orEmpty()
            }
        if (chapters.size != 1) return null
        val chapter = chapters.first()
        val entries = ExoPlayerHelper.cachedMediaEntries(book)
        val url = ExoPlayerHelper.pickPlayableCachedUrl(entries.map { it.second }, book) ?: return null
        if (chapter.resourceUrl != url) {
            appDb.bookChapterDao.upResourceUrl(book.bookUrl, chapter.url, url)
            AppLog.put("按缓存找回媒体地址 ${book.name}\n$url")
            // 把地址与"已缓存"记进清单：之后缓存管理页计数、使用缓存、播放都不用再反推一遍
            refreshAsync(book)
        }
        return url
    }

    /** 文本/漫画章节已缓存的正文文件 */
    fun cachedTextFile(
        book: Book,
        chapter: BookChapter,
        manifest: CacheBookManifest? = null,
    ): File? {
        val dir = BookHelp.getCacheDir(book)
        return ManagedChapterCache.withLock {
            legacyCachedTextFileName(book, chapter, manifest)?.let { return@withLock File(dir, it) }
            ManagedChapterCache.findText(
                dir, chapter.getFileName(), chapter.url, historicalTextNames(manifest ?: read(book), chapter),
            )?.file
        }
    }

    /**
     * 按清单目录名删除清单；目录名缺失时由书籍信息推导，不删除实际缓存内容。
     */
    fun delete(manifest: CacheBookManifest) {
        val folderName = manifest.folderName.takeIf { it.isNotBlank() }
            ?: toBook(manifest).getFolderName()
        val file = File(File(BookHelp.cachePath), folderName).resolve(MANIFEST_FILE_NAME)
        try {
            file.delete()
        } finally {
            invalidateMemo(file)
        }
    }

    /**
     * 清单 -> 书籍实体：书已不在书架时，缓存管理页靠它列出书名/作者/封面
     */
    fun toBook(manifest: CacheBookManifest): Book = Book(
        bookUrl = manifest.bookUrl,
        tocUrl = manifest.tocUrl,
        origin = manifest.origin,
        originName = manifest.originName,
        name = manifest.name,
        author = manifest.author,
        kind = manifest.kind,
        coverUrl = manifest.coverUrl,
        intro = manifest.intro,
        type = manifest.type,
        latestChapterTitle = manifest.latestChapterTitle,
        totalChapterNum = manifest.totalChapterNum,
        canUpdate = false,
    )

    /**
     * 按清单序号排序并还原章节对象，可指定目标书籍地址；清单不含卷标题，恢复时统一为非卷章节。
     */
    fun toChapters(
        manifest: CacheBookManifest,
        targetBookUrl: String = manifest.bookUrl,
    ): List<BookChapter> = manifest.chapters
        .sortedBy { it.index }
        .map { chapter ->
            BookChapter(
                url = chapter.url,
                title = chapter.title,
                isVolume = false,
                baseUrl = chapter.baseUrl,
                bookUrl = targetBookUrl,
                index = chapter.index,
                isVip = chapter.isVip,
                isPay = chapter.isPay,
                resourceUrl = chapter.resourceUrl,
                tag = chapter.tag,
                wordCount = chapter.wordCount,
                start = chapter.start,
                end = chapter.end,
                startFragmentId = chapter.startFragmentId,
                endFragmentId = chapter.endFragmentId,
                variable = chapter.variable,
                imgUrl = chapter.imgUrl,
            )
        }

    /**
     * 把章节行的媒体地址对齐成"确实有缓存的地址"（缓存管理页的「使用缓存」走这里）
     *
     * 目录刷新会把章节行的 resourceUrl 覆盖为空或换成新的签名，已缓存的音视频会因此变成
     * 判定不到、也播不了的孤儿缓存。地址来源与播放判定共用 [cachedMediaUrl]：章节表里的地址、
     * 清单里记的地址、缓存正文里记的地址，取第一个确实还有缓存的。
     *
     * 修改传入章节对象的 resourceUrl；常规修改由调用方持久化，旧缓存恢复分支另有写库副作用。
     *
     * @return 是否有传入章节的资源地址被改过
     */
    fun mergeResourceUrls(
        book: Book,
        chapters: List<BookChapter>,
        manifest: CacheBookManifest? = read(book),
    ): Boolean {
        if (!book.isAudio && !book.isVideo) return false
        var changed = false
        // 清单与缓存正文都对不上时的兜底：清单功能之前的老缓存只能按缓存内容反推（仅一章的书能确定），
        // 一本只反推一次
        var legacyUrl: String? = null
        var legacyTried = false
        fun legacyFallback(): String? {
            if (!legacyTried) {
                legacyTried = true
                legacyUrl = recoverLegacyMediaUrl(book)
            }
            return legacyUrl
        }
        chapters.forEach { chapter ->
            val cachedUrl = cachedMediaUrl(book, chapter, manifest) ?: legacyFallback() ?: return@forEach
            if (chapter.resourceUrl == cachedUrl) return@forEach
            chapter.resourceUrl = cachedUrl
            changed = true
        }
        return changed
    }
}

/**
 * 目录里除清单文件外是否还有缓存内容
 *
 * 只看"目录非空"会把清单自己算进去，导致清空缓存后清单永远删不掉
 */
private fun File?.hasContent(): Boolean {
    if (this == null || !isDirectory) return false
    val hasLegacyContent = listFiles()?.any {
        it.name != CacheManifestHelper.MANIFEST_FILE_NAME && it.name != ManagedChapterCache.DIRECTORY_NAME
    } == true
    return hasLegacyContent || ManagedChapterCache.entries(this).isNotEmpty()
}

/**
 * 缓存目录中的书籍信息与章节快照，用于缓存管理、书籍恢复和历史缓存定位。
 * 章节列表按不可变快照使用；变更时以新列表 copy，避免惰性索引与章节脱节。
 */
data class CacheBookManifest(
    val version: Int = 1,
    val bookUrl: String = "",
    val tocUrl: String = "",
    val origin: String = "",
    val originName: String = "",
    val name: String = "",
    val author: String = "",
    val kind: String? = null,
    val coverUrl: String? = null,
    val intro: String? = null,
    val type: Int = 0,
    val folderName: String = "",
    val latestChapterTitle: String? = null,
    val totalChapterNum: Int = 0,
    val updatedAt: Long = 0L,
    val chapters: List<CacheChapterManifest> = emptyList(),
) {
    /** 索引跟随这一份清单，延迟构建且不写入 JSON；副本会按自己的章节重新构建。 */
    @delegate:Transient
    private val chapterLookup by lazy { ChapterLookup(chapters) }

    /** 序号优先、URL 兜底；重复 key 保留清单中的第一条，与原 firstOrNull 语义一致。 */
    internal fun findChapter(index: Int, url: String): CacheChapterManifest? =
        chapterLookup.byIndex[index] ?: chapterLookup.byUrl[url]

    internal fun findChapterByUrl(url: String): CacheChapterManifest? = chapterLookup.byUrl[url]

    private class ChapterLookup(chapters: List<CacheChapterManifest>) {
        val byIndex = HashMap<Int, CacheChapterManifest>()
        val byUrl = HashMap<String, CacheChapterManifest>()

        init {
            chapters.forEach { chapter ->
                if (!byIndex.containsKey(chapter.index)) byIndex[chapter.index] = chapter
                if (!byUrl.containsKey(chapter.url)) byUrl[chapter.url] = chapter
            }
        }
    }

    val cachedChapterCount: Int
        get() = chapters.count { it.cached }

    /** 已缓存章节的序号集合：列表计数只核对这几章，不必逐章查缓存 */
    val cachedIndexes: Set<Int>
        get() = chapters.asSequence().filter { it.cached }.mapTo(hashSetOf()) { it.index }
}

/**
 * 单章缓存快照，保留生成文件名和恢复章节所需的原始信息。
 * cached 为清单刷新时的判定结果，不保证文件之后仍在；实际使用前仍需核对缓存。
 */
data class CacheChapterManifest(
    val index: Int = 0,
    val title: String = "",
    val url: String = "",
    val baseUrl: String = "",
    val isVip: Boolean = false,
    val isPay: Boolean = false,
    val resourceUrl: String? = null,
    val tag: String? = null,
    val wordCount: String? = null,
    val start: Long? = null,
    val end: Long? = null,
    val startFragmentId: String? = null,
    val endFragmentId: String? = null,
    val variable: String? = null,
    val imgUrl: String? = null,
    val cached: Boolean = false,
)
