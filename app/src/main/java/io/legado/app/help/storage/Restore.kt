package io.legado.app.help.storage

import android.content.Context
import android.net.Uri
import android.util.Xml
import androidx.core.content.edit
import androidx.documentfile.provider.DocumentFile
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import io.legado.app.BuildConfig
import io.legado.app.R
import io.legado.app.constant.AppLog
import io.legado.app.constant.BookType
import io.legado.app.constant.EventBus
import io.legado.app.constant.PreferKey
import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.BookGroup
import io.legado.app.data.entities.BookSource
import io.legado.app.data.entities.Bookmark
import io.legado.app.data.entities.Cache
import io.legado.app.data.entities.CoverGalleryGroup
import io.legado.app.data.entities.CoverGalleryImage
import io.legado.app.data.entities.DictRule
import io.legado.app.data.entities.HttpTTS
import io.legado.app.data.entities.HomepageCustomSet
import io.legado.app.data.entities.HomepageModule
import io.legado.app.data.entities.KeyboardAssist
import io.legado.app.data.entities.readRecord.ReadRecord
import io.legado.app.data.entities.readRecord.ReadRecordDetail
import io.legado.app.data.entities.readRecord.ReadRecordSession
import io.legado.app.data.repository.ReadRecordRepository
import io.legado.app.data.entities.ReplaceRule
import io.legado.app.data.entities.RssSource
import io.legado.app.data.entities.RssStar
import io.legado.app.data.entities.RuleSub
import io.legado.app.data.entities.SearchKeyword
import io.legado.app.ui.book.read.websearch.SearchEngine
import io.legado.app.ui.book.read.websearch.SearchEngineHelper
import io.legado.app.data.entities.Server
import io.legado.app.data.entities.TxtTocRule
import io.legado.app.help.AppCacheManager
import io.legado.app.help.config.AppConfig
import io.legado.app.help.exoplayer.ExoPlayerHelper
import io.legado.app.model.CacheBook
import io.legado.app.exception.NoStackTraceException
import io.legado.app.help.CacheManager
import io.legado.app.help.DirectLinkUpload
import io.legado.app.help.LauncherIconHelp
import io.legado.app.help.book.isLocal
import io.legado.app.help.book.upType
import io.legado.app.help.book.BookHelp
import io.legado.app.help.book.ManagedChapterCache
import io.legado.app.help.book.CacheManifestHelper
import java.io.IOException
import io.legado.app.help.config.LocalConfig
import io.legado.app.help.config.NativeReviewCardSettings
import io.legado.app.help.config.NavigationBarConfig
import io.legado.app.help.config.ReadBookConfig
import io.legado.app.help.config.ThemeConfig
import io.legado.app.model.VideoPlay.VIDEO_PREF_NAME
import io.legado.app.model.BookCover
import io.legado.app.model.ImageProvider
import io.legado.app.model.localBook.LocalBook
import io.legado.app.data.repository.CoverGalleryRepository
import io.legado.app.ui.book.read.config.highlight.HighlightRuleStore
import io.legado.app.help.glide.CoverCacheStore
import io.legado.app.help.firstMatchIndex
import io.legado.app.utils.ACache
import io.legado.app.utils.FileUtils
import io.legado.app.utils.GSON
import io.legado.app.utils.LogUtils
import io.legado.app.utils.compress.ZipUtils
import io.legado.app.utils.createFolderIfNotExist
import io.legado.app.utils.defaultSharedPreferences
import io.legado.app.utils.externalFiles
import io.legado.app.utils.fromJsonArray
import io.legado.app.utils.fromJsonObject
import io.legado.app.utils.getFile
import io.legado.app.utils.getPrefBoolean
import io.legado.app.utils.getPrefInt
import io.legado.app.utils.getPrefString
import io.legado.app.utils.putPrefInt
import io.legado.app.utils.putPrefString
import io.legado.app.utils.isContentScheme
import io.legado.app.utils.isJsonArray
import io.legado.app.utils.openInputStream
import io.legado.app.utils.postEvent
import io.legado.app.utils.toastOnUi
import androidx.room.withTransaction
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers.Main
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import splitties.init.appCtx
import java.io.File
import java.io.FileInputStream

/**
 * 恢复管理类
 *
 * 负责从备份文件恢复应用数据，包括：
 * - 解压备份ZIP文件
 * - 恢复数据库数据（书籍、书签、书源等）
 * - 恢复SharedPreferences配置
 * - 恢复自定义配置文件
 *
 * 恢复流程：
 * 1. 解压ZIP文件到临时目录
 * 2. 读取JSON文件并导入数据库
 * 3. 恢复SharedPreferences配置
 * 4. 应用主题和阅读配置
 * 5. 清理临时文件
 *
 * 特殊处理：
 * - 书籍数据：支持忽略本地书籍，更新已存在书籍
 * - 阅读记录：恢复前清空本地记录，再导入备份记录
 * - 服务器配置：需要解密
 * - WebDav密码：需要解密
 */
object Restore {
    private const val runtimeSourceCacheFileName = "runtimeSourceCache.json"
    private const val bookCacheFolderName = "book_cache"
    private const val bookCacheIndexFileName = "bookCacheIndex.json"
    private const val bookCacheBooksFileName = "bookCacheBooks.json"

    private const val TAG = "Restore"
    private val themeRestorePrefKeys = arrayOf(
        PreferKey.dThemeName,
        PreferKey.dNThemeName,
        PreferKey.cPrimary,
        PreferKey.cAccent,
        PreferKey.cBackground,
        PreferKey.cBBackground,
        PreferKey.bgImage,
        PreferKey.bgImageBlurring,
        PreferKey.tNavBar,
        PreferKey.cNPrimary,
        PreferKey.cNAccent,
        PreferKey.cNBackground,
        PreferKey.cNBBackground,
        PreferKey.bgImageN,
        PreferKey.bgImageNBlurring,
        PreferKey.tNavBarN,
    )

    /**
     * 从URI恢复备份。
     *
     * 支持 SAF 与普通文件路径；默认合并策略，只补不删。
     *
     * @param policy 冲突策略，默认 [RestorePolicy.Merge]
     */
    suspend fun restore(
        context: Context,
        uri: Uri,
        policy: RestorePolicy = RestorePolicy.fromKey(AppConfig.restorePolicyKey),
        onProgress: ((String) -> Unit)? = null,
    ): RestoreResult {
        LogUtils.d(TAG, "开始恢复备份 uri:$uri policy:${policy.key}")
        val digest = kotlin.runCatching {
            prepareRestore(context, uri, onProgress)
        }.getOrElse {
            if (it is CancellationException) throw it
            AppLog.put("复制解压文件出错\n${it.localizedMessage}", it, toast = true)
            return RestoreResult(listOf(RestoreItemResult("unzipBackup", RestoreItemStatus.Failure, it)))
        }
        return kotlin.runCatching {
            restorePrepared(Backup.backupPath, digest, null, policy, onProgress)
        }.getOrElse {
            if (it is CancellationException) throw it
            AppLog.put("恢复备份出错\n${it.localizedMessage}", it, toast = true)
            RestoreResult(listOf(RestoreItemResult("restore", RestoreItemStatus.Failure, it)))
        }
    }

    /** 选择器与直接恢复共用输入阶段；加密认证完成后才解压。 */
    suspend fun prepareRestore(context: Context, uri: Uri, onProgress: ((String) -> Unit)? = null): String {
        return Backup.workMutex.withLock {
            onProgress?.invoke(BackupInfoHelper.getDisplayName("unzipBackup"))
            FileUtils.delete(Backup.backupPath)
            val source = File(Backup.zipFilePath)
            val decrypted = File("${Backup.zipFilePath}.dec")
            try {
                FileUtils.delete(source.absolutePath)
                if (uri.isContentScheme()) {
                    DocumentFile.fromSingleUri(context, uri)?.openInputStream()?.use { input ->
                        source.outputStream().use { output -> input.copyTo(output) }
                    } ?: error("无法读取备份文件")
                } else {
                    File(requireNotNull(uri.path)).copyTo(source, overwrite = true)
                }
                val scope = currentCoroutineContext()
                scope.ensureActive()
                val zip = if (BackupCrypto.isEncrypted(source)) {
                    val password = LocalConfig.password
                        ?: throw NoStackTraceException("备份已加密，请先设置备份密码")
                    BackupCrypto.decrypt(source, decrypted, password) { scope.ensureActive() }
                    decrypted
                } else source
                ZipUtils.unZipToPath(zip, Backup.backupPath, ZipUtils.ExtractionLimits(), { scope.ensureActive() })
            } catch (error: Throwable) {
                FileUtils.delete(Backup.backupPath)
                throw error
            } finally {
                FileUtils.delete(decrypted.absolutePath)
                FileUtils.delete(source.absolutePath)
            }
            sourceDigest(File(Backup.backupPath))
        }
    }

    /** 云端输入阶段与本地共用预算、解密和清理；保留目录供选择器与失败重试使用。 */
    suspend fun prepareWebDavRestore(name: String) = Backup.workMutex.withLock {
        prepareWebDavRestoreLocked(name)
        sourceDigest(File(Backup.backupPath))
    }

    private suspend fun prepareWebDavRestoreLocked(name: String) {
        val source = File(Backup.zipFilePath)
        val decrypted = File("${source.path}.dec")
        val scope = currentCoroutineContext()
        FileUtils.delete(Backup.backupPath)
        try {
            io.legado.app.help.AppWebDav.downloadBackup(name, source)
            scope.ensureActive()
            val zip = if (BackupCrypto.isEncrypted(source)) {
                val password = LocalConfig.password ?: error("备份已加密，请先设置备份密码")
                BackupCrypto.decrypt(source, decrypted, password) { scope.ensureActive() }
                decrypted
            } else source
            ZipUtils.unZipToPath(zip, Backup.backupPath, ZipUtils.ExtractionLimits(), { scope.ensureActive() })
        } catch (error: Throwable) {
            FileUtils.delete(Backup.backupPath)
            throw error
        } finally {
            FileUtils.delete(decrypted.path)
            FileUtils.delete(source.path)
        }
    }

    /** 下载和提交在同一工作区锁内完成，结果含原会话及失败键。 */
    suspend fun restoreWebDav(name: String, policy: RestorePolicy = RestorePolicy.Merge): RestoreResult =
        Backup.workMutex.withLock {
            prepareWebDavRestoreLocked(name)
            executeRestore(Backup.backupPath, null, policy)
        }

    /**
     * 带锁的恢复方法。
     *
     * @param path 备份文件解压后的目录路径
     * @param policy 冲突策略
     */
    suspend fun restoreLocked(
        path: String,
        policy: RestorePolicy = RestorePolicy.fromKey(AppConfig.restorePolicyKey),
        onProgress: ((String) -> Unit)? = null,
    ): RestoreResult = Backup.workMutex.withLock {
        executeRestore(path, null, policy, onProgress)
    }

    /**
     * 选择性恢复：只恢复用户勾选的条目。
     *
     * @param selectedFiles 包内勾选的文件名集合（与包实际内容取交集）
     */
    suspend fun restoreSelected(
        context: Context,
        path: String,
        selectedFiles: List<String>,
        policy: RestorePolicy = RestorePolicy.fromKey(AppConfig.restorePolicyKey),
        onProgress: ((String) -> Unit)? = null,
    ): RestoreResult = Backup.workMutex.withLock {
        executeRestore(path, selectedFiles.toSet(), policy, onProgress)
    }

    /** 准备和提交之间允许其他任务使用暂存区，必须在同一把锁下重新确认来源。 */
    internal suspend fun restorePrepared(
        path: String, digest: String, selected: List<String>?, policy: RestorePolicy,
        onProgress: ((String) -> Unit)? = null,
    ): RestoreResult = Backup.workMutex.withLock {
        check(sourceDigest(File(path)) == digest) { "备份暂存目录已改变，请重新选择备份" }
        executeRestore(path, selected?.toSet(), policy, onProgress, verifiedDigest = digest)
    }

    /** 重试上次失败的提交边界，成功项不再执行。 */
    suspend fun retryFailed(
        path: String,
        previous: RestoreResult,
        policy: RestorePolicy,
        onProgress: ((String) -> Unit)? = null,
    ): RestoreResult = Backup.workMutex.withLock {
        val session = requireNotNull(previous.session) { "此恢复结果没有可重试的数据包" }
        require(File(path).canonicalPath == session.sourcePath && policy == session.policy) { "恢复来源或策略已改变，请重新选择备份" }
        check(sourceDigest(File(path)) == session.sourceDigest) { "备份暂存目录已改变，请重新选择备份" }
        executeRestore(path, session.selected, session.policy, onProgress, previous)
    }

    /**
     * 统一恢复入口：校验 → 快照 → 按提交边界恢复 → 汇总；不承诺跨存储原子性。
     */
    private suspend fun executeRestore(
        path: String,
        selected: Set<String>?,
        policy: RestorePolicy,
        onProgress: ((String) -> Unit)? = null,
        previous: RestoreResult? = null,
        verifiedDigest: String? = null,
    ): RestoreResult {
        val plan = RestorePlan.build(File(path), selected, policy)
        LogUtils.d(TAG, "恢复计划 ${plan.describe()}")
        fun progress(fileName: String) {
            onProgress?.invoke(BackupInfoHelper.getDisplayName(fileName))
        }

        // P1：按 manifest 校验完整性，损坏的包直接阻断，不做半套恢复
        plan.manifest?.let { manifest ->
            val errors = BackupManifest.validate(plan.dir, manifest)
            if (errors.isNotEmpty()) {
                AppLog.put("备份文件校验失败：${errors.joinToString("；")}")
                throw NoStackTraceException(errors.first())
            }
        }

        val originalSession = previous?.session ?: RestoreSession(
            plan.dir.canonicalPath, verifiedDigest ?: sourceDigest(plan.dir), selected, policy,
            snapshotRequired = AppConfig.preRestoreSnapshot,
        )
        if (originalSession.snapshotRequired) progress(RestoreSnapshotGuard.KEY)
        val protection = RestoreSnapshotGuard.prepare(
            originalSession,
            create = { Backup.createSnapshot(onProgress) },
            validate = { Backup.validateSnapshot(it) },
        )
        val session = protection.session
        protection.failure?.let { failure ->
            AppLog.put("恢复前快照失败，已停止恢复：${failure.error?.localizedMessage}", failure.error, toast = true)
            return RestoreResult(
                previous?.items.orEmpty().filter { it.key != RestoreSnapshotGuard.KEY } + failure,
                session,
            )
        }
        // 保护失败时尚未执行任何恢复项；重试保护成功后应执行原选择的全部项目。
        val dataPrevious = previous?.takeUnless {
            it.items.all { item -> item.key == RestoreSnapshotGuard.KEY }
        }

        // 停止缓存任务并释放 media3 目录锁，避免恢复缓存文件时被占用
        runCatching {
            CacheBook.close()
            ExoPlayerHelper.releaseAllBookCaches()
        }.onFailure {
            if (it is CancellationException) throw it
            AppLog.put("恢复前停止缓存任务失败\n${it.localizedMessage}", it)
        }

        val databaseNames = listOf(
            "bookshelf.json", "bookChapter.json", "bookmark.json", "bookGroup.json",
            "bookSource.json", "rssSources.json", "rssStar.json", "sourceSub.json",
            "homepage.json", "replaceRule.json", "searchHistory.json", "txtTocRule.json",
            "httpTTS.json", "dictRule.json", "keyboardAssists.json", "servers.json",
            runtimeSourceCacheFileName,
        )
        // 这些存量处理器写文件或配置，必须在 Room 事务外独立报告，不能承诺跨存储回滚。
        val fileNames = listOf(
            "webSearchEngines.json", HighlightRuleStore.backupFileName,
            CoverGalleryRepository.backupDirName, DirectLinkUpload.ruleFileName,
            ThemeConfig.configFileName, BookCover.configFileName,
        )
        val recordNames = setOf("readRecord.json", "readRecordDetail.json", "readRecordSession.json")
        val cacheNames = setOf(bookCacheFolderName, bookCacheIndexFileName, bookCacheBooksFileName, "bookChapterCache.json")
        val keys = (databaseNames + fileNames + listOf(ReadBookConfig.configFileName,
            ReadBookConfig.shareConfigFileName, "config.xml", "videoConfig.xml"))
            .filter { plan.has(it) }.toMutableList()
        if (recordNames.any { plan.has(it) }) keys += "readingRecords"
        if (cacheNames.any { plan.has(it) }) keys += "bookCache"
        if (plan.has("config.xml")) keys += "cardSettings"
        val itemPrevious = dataPrevious?.copy(items = dataPrevious.items.filter {
            it.key != "applyRestoreConfig" && it.key != RestoreSnapshotGuard.KEY
        })
        var result = RestoreResult.run(itemPrevious?.retryKeys ?: keys, itemPrevious) { key ->
            progress(key)
            val names = when (key) {
                "readingRecords" -> recordNames.filter { plan.has(it) }.toSet()
                "bookCache" -> cacheNames.filter { plan.has(it) }.toSet()
                else -> setOf(key)
            }
            val itemPlan = plan.copy(selected = names)
            when {
                key == "cardSettings" -> restoreCardSettings(path)
                key in databaseNames || key == "readingRecords" -> appDb.withTransaction {
                    val chapters = if (key == "bookshelf.json") snapshotChapters() else emptyMap()
                    restoreDatabase(itemPlan, onProgress)
                    if (key == "bookshelf.json") refillChapters(itemPlan, chapters)
                }
                key in fileNames -> restoreDatabase(itemPlan, onProgress)
                else -> restoreConfigAndFiles(itemPlan, onProgress)
            }
        }.copy(session = session)
        result.items.filter { it.error != null }.forEach {
            AppLog.put("恢复 ${it.key}: ${it.error?.localizedMessage}", it.error)
        }

        // 派生的内存/界面刷新不重新导入数据；失败也必须保留成功项和可重试会话。
        try {
            progress("applyRestoreConfig")
            ReadBookConfig.apply {
                comicStyleSelect = appCtx.getPrefInt(PreferKey.comicStyleSelect)
                readStyleSelect = appCtx.getPrefInt(PreferKey.readStyleSelect)
                shareLayout = appCtx.getPrefBoolean(PreferKey.shareLayout)
                hideStatusBar = appCtx.getPrefBoolean(PreferKey.hideStatusBar)
                hideNavigationBar = appCtx.getPrefBoolean(PreferKey.hideNavigationBar)
                autoReadSpeed = appCtx.getPrefInt(PreferKey.autoReadSpeed, 46)
            }
            postEvent(EventBus.BOOKSHELF_REFRESH, "")
            withContext(Main) {
                delay(100)
                if (!BuildConfig.DEBUG) {
                    LauncherIconHelp.changeIcon(appCtx.getPrefString(PreferKey.launcherIcon))
                }
                ThemeConfig.applyDayNight(appCtx)
            }
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            AppLog.put("应用恢复配置失败", error)
            result = result.copy(items = result.items + RestoreItemResult("applyRestoreConfig", RestoreItemStatus.Failure, error))
        }
        if (result.status == RestoreStatus.Complete) {
            LocalConfig.lastRestore = System.currentTimeMillis()
            appCtx.toastOnUi(R.string.restore_success)
        }
        return result
    }


    /** 对源目录做流式摘要，避免重试时悄悄导入被另一次操作替换的备份。 */
    internal suspend fun sourceDigest(dir: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val scope = currentCoroutineContext()
        val files = dir.walkTopDown().filter { it.isFile }.sortedBy { it.relativeTo(dir).invariantSeparatorsPath }
        files.forEach { file ->
            scope.ensureActive()
            digest.update(file.relativeTo(dir).invariantSeparatorsPath.toByteArray(Charsets.UTF_8))
            digest.update(0.toByte())
            file.inputStream().use { input ->
                val bytes = ByteArray(DEFAULT_BUFFER_SIZE)
                while (true) {
                    scope.ensureActive()
                    val count = input.read(bytes)
                    if (count < 0) break
                    digest.update(bytes, 0, count)
                }
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    /**
     * 数据库恢复。
     *
     * 统一模式：先解析，解析成功后才允许删除；只有显式覆盖策略才 deleteAll。
     * 任何"包内没有"的条目都不会触碰本地数据。
     */
    private suspend fun restoreDatabase(
        plan: RestorePlan,
        onProgress: ((String) -> Unit)? = null,
    ) {
        val aes = BackupAES()
        fun progress(fileName: String) {
            onProgress?.invoke(BackupInfoHelper.getDisplayName(fileName))
        }

        // 书架
        if (plan.has("bookshelf.json")) {
            progress("bookshelf.json")
            fileToListT<Book>(plan.dir.path, "bookshelf.json")?.let { books ->
                if (plan.shouldReplace("bookshelf.json")) {
                    appDb.bookDao.deleteAll()
                }
                books.forEach { book -> book.upType() }
                books.filter { it.isLocal }.forEach { book ->
                    book.coverUrl = LocalBook.getCoverPath(book)
                }
                val ignoreLocalBook = BackupConfig.ignoreLocalBook
                val importBooks = books.filterNot { ignoreLocalBook && it.isLocal }
                upsertBooks(importBooks)
            }
        }

        // 章节目录（先于其他表，保证外键与缓存匹配）
        if (plan.has("bookChapter.json")) {
            progress("bookChapter.json")
            restoreBookChapters(plan.dir.path, replace = plan.shouldReplace("bookChapter.json"))
        }

        // 书签
        if (plan.has("bookmark.json")) {
            progress("bookmark.json")
            fileToListT<Bookmark>(plan.dir.path, "bookmark.json")?.let { list ->
                if (plan.shouldReplace("bookmark.json")) appDb.bookmarkDao.deleteAll()
                appDb.bookmarkDao.insert(*list.toTypedArray())
            }
        }

        // 书籍分组
        if (plan.has("bookGroup.json")) {
            progress("bookGroup.json")
            fileToListT<BookGroup>(plan.dir.path, "bookGroup.json")?.let { list ->
                if (plan.shouldReplace("bookGroup.json")) appDb.bookGroupDao.deleteAll()
                appDb.bookGroupDao.insert(*list.toTypedArray())
            }
        }

        // 书源（兼容旧版本格式）
        if (plan.has("bookSource.json")) {
            progress("bookSource.json")
            val list = try {
                fileToListT<BookSource>(plan.dir.path, "bookSource.json")
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                try {
                    ImportOldData.importOldSource(File(plan.dir, "bookSource.json").readText())
                } catch (legacyError: Exception) {
                    legacyError.addSuppressed(error)
                    throw legacyError
                }
                null
            }
            if (list != null) {
                if (plan.shouldReplace("bookSource.json")) appDb.bookSourceDao.deleteAll()
                appDb.bookSourceDao.insert(*list.toTypedArray())
            }
        }

        // RSS 源
        if (plan.has("rssSources.json")) {
            progress("rssSources.json")
            fileToListT<RssSource>(plan.dir.path, "rssSources.json")?.let { list ->
                if (plan.shouldReplace("rssSources.json")) appDb.rssSourceDao.deleteAll()
                appDb.rssSourceDao.insert(*list.toTypedArray())
            }
        }

        // RSS 收藏
        if (plan.has("rssStar.json")) {
            progress("rssStar.json")
            fileToListT<RssStar>(plan.dir.path, "rssStar.json")?.let { list ->
                if (plan.shouldReplace("rssStar.json")) appDb.rssStarDao.deleteAll()
                appDb.rssStarDao.insert(*list.toTypedArray())
            }
        }

        // 源订阅
        if (plan.has("sourceSub.json")) {
            progress("sourceSub.json")
            fileToListT<RuleSub>(plan.dir.path, "sourceSub.json")?.let { list ->
                if (plan.shouldReplace("sourceSub.json")) appDb.ruleSubDao.deleteAll()
                appDb.ruleSubDao.insert(*list.toTypedArray())
            }
        }

        // 搜索引擎规则（以文件形式存储，直接覆盖）
        if (plan.has("webSearchEngines.json")) {
            progress("webSearchEngines.json")
            File(plan.dir, "webSearchEngines.json").takeIf { it.exists() }?.runCatching {
                GSON.fromJsonArray<SearchEngine>(readText()).getOrThrow()?.let { engines ->
                    SearchEngineHelper.saveSearchEngines(appCtx, engines)
                }
            }?.onFailure {
                throw it
            }
        }

        // 首页模块
        if (plan.has("homepage.json")) {
            progress("homepage.json")
            File(plan.dir, "homepage.json").takeIf { it.exists() }?.runCatching {
                val obj = GSON.fromJsonObject<Map<String, JsonElement>>(readText()).getOrThrow()
                if (obj != null) {
                    if (plan.shouldReplace("homepage.json")) {
                        appDb.homepageModuleDao.deleteAll()
                        appDb.homepageCustomSetDao.deleteAll()
                    }
                    (obj["modules"] as? JsonArray)?.let { array ->
                        GSON.fromJsonArray<HomepageModule>(array.toString()).getOrThrow()
                            ?.let { appDb.homepageModuleDao.upsertAll(it) }
                    }
                    (obj["customSets"] as? JsonArray)?.let { array ->
                        GSON.fromJsonArray<HomepageCustomSet>(array.toString()).getOrThrow()
                            ?.forEach { appDb.homepageCustomSetDao.upsert(it) }
                    }
                }
            }?.onFailure {
                throw it
            }
        }

        // 替换规则
        if (plan.has("replaceRule.json")) {
            progress("replaceRule.json")
            fileToListT<ReplaceRule>(plan.dir.path, "replaceRule.json")?.let { list ->
                if (plan.shouldReplace("replaceRule.json")) appDb.replaceRuleDao.deleteAll()
                appDb.replaceRuleDao.insert(*list.toTypedArray())
            }
        }

        // 高亮规则
        if (plan.has(HighlightRuleStore.backupFileName)) {
            progress(HighlightRuleStore.backupFileName)
            File(plan.dir, HighlightRuleStore.backupFileName).takeIf { it.exists() }?.runCatching {
                GSON.fromJsonObject<HighlightRuleStore.BackupData>(readText()).getOrThrow()?.let {
                    HighlightRuleStore.restoreBackupData(appCtx, it, plan.dir.path)
                }
            }?.onFailure {
                throw it
            }
        }

        // 搜索历史
        if (plan.has("searchHistory.json")) {
            progress("searchHistory.json")
            fileToListT<SearchKeyword>(plan.dir.path, "searchHistory.json")?.let { list ->
                if (plan.shouldReplace("searchHistory.json")) appDb.searchKeywordDao.deleteAll()
                appDb.searchKeywordDao.insert(*list.toTypedArray())
            }
        }

        // TXT 目录规则
        if (plan.has("txtTocRule.json")) {
            progress("txtTocRule.json")
            fileToListT<TxtTocRule>(plan.dir.path, "txtTocRule.json")?.let { list ->
                if (plan.shouldReplace("txtTocRule.json")) appDb.txtTocRuleDao.deleteAll()
                appDb.txtTocRuleDao.insert(*list.toTypedArray())
            }
        }

        // HTTP TTS
        if (plan.has("httpTTS.json")) {
            progress("httpTTS.json")
            fileToListT<HttpTTS>(plan.dir.path, "httpTTS.json")?.let { list ->
                if (plan.shouldReplace("httpTTS.json")) appDb.httpTTSDao.deleteAll()
                appDb.httpTTSDao.insert(*list.toTypedArray())
            }
        }

        // 词典规则
        if (plan.has("dictRule.json")) {
            progress("dictRule.json")
            fileToListT<DictRule>(plan.dir.path, "dictRule.json")?.let { list ->
                if (plan.shouldReplace("dictRule.json")) appDb.dictRuleDao.deleteAll()
                appDb.dictRuleDao.insert(*list.toTypedArray())
            }
        }

        // 键盘辅助
        if (plan.has("keyboardAssists.json")) {
            progress("keyboardAssists.json")
            fileToListT<KeyboardAssist>(plan.dir.path, "keyboardAssists.json")?.let { list ->
                if (plan.shouldReplace("keyboardAssists.json")) appDb.keyboardAssistsDao.deleteAll()
                appDb.keyboardAssistsDao.insert(*list.toTypedArray())
            }
        }

        // 封面图集
        if (plan.has(CoverGalleryRepository.backupDirName)) {
            progress(CoverGalleryRepository.backupDirName)
            restoreCoverGallery(plan.dir.path, replace = plan.shouldReplace(CoverGalleryRepository.backupDirName))
        }

        // 阅读记录：合并时直接导入（主键 REPLACE），覆盖时先清空
        if (plan.hasAny("readRecord.json", "readRecordDetail.json", "readRecordSession.json")) {
            progress("readRecord.json")
            val readRecords = if (plan.has("readRecord.json")) {
                fileToListT<ReadRecord>(plan.dir.path, "readRecord.json").orEmpty()
            } else {
                emptyList()
            }
            val readRecordDetails = if (plan.has("readRecordDetail.json")) {
                fileToListT<ReadRecordDetail>(plan.dir.path, "readRecordDetail.json").orEmpty()
            } else {
                emptyList()
            }
            val readRecordSessions = if (plan.has("readRecordSession.json")) {
                fileToListT<ReadRecordSession>(plan.dir.path, "readRecordSession.json").orEmpty()
            } else {
                emptyList()
            }
            if (readRecords.isNotEmpty() || readRecordDetails.isNotEmpty() || readRecordSessions.isNotEmpty()) {
                val bookAuthorMap = appDb.bookDao.all
                    .mapNotNull { book -> book.author.trim().ifBlank { null }?.let { book.name to it } }
                    .toMap()
                val replaceRecords = plan.policy == RestorePolicy.Replace &&
                    plan.hasAny("readRecord.json", "readRecordDetail.json", "readRecordSession.json")
                appDb.withTransaction {
                    if (replaceRecords) {
                        appDb.readRecordDao.clear()
                        appDb.readRecordDao.clearDetails()
                        appDb.readRecordDao.clearSessions()
                    }
                    ReadRecordRepository(appDb.readRecordDao).apply {
                        importRecords(readRecords, readRecordDetails, readRecordSessions)
                        repairRecords { bookName -> bookAuthorMap[bookName] }
                    }
                }
                appCtx.putPrefInt(
                    PreferKey.readRecordRepairVersion,
                    ReadRecordRepository.CURRENT_REPAIR_VERSION,
                )
            }
        }

        // 服务器配置（需要解密）
        if (plan.has("servers.json")) {
            progress("servers.json")
            File(plan.dir, "servers.json").takeIf { it.exists() }?.runCatching {
                val list = decodeServerSettings(readText(), aes)
                if (plan.shouldReplace("servers.json")) appDb.serverDao.deleteAll()
                appDb.serverDao.insert(*list.toTypedArray())
            }?.onFailure {
                throw it
            }
        }

        // 直链上传配置
        if (plan.has(DirectLinkUpload.ruleFileName)) {
            progress(DirectLinkUpload.ruleFileName)
            File(plan.dir, DirectLinkUpload.ruleFileName).takeIf { it.exists() }?.runCatching {
                if (plan.shouldReplace(DirectLinkUpload.ruleFileName)) {
                    DirectLinkUpload.delConfig()
                }
                ACache.get(cacheDir = false).put(DirectLinkUpload.ruleFileName, readText())
            }?.onFailure {
                throw it
            }
        }

        // 主题配置
        if (plan.has(ThemeConfig.configFileName)) {
            progress(ThemeConfig.configFileName)
            File(plan.dir, ThemeConfig.configFileName).takeIf { it.exists() }?.runCatching {
                val configs = GSON.fromJsonArray<ThemeConfig.Config>(readText()).getOrThrow()
                if (configs != null) {
                    restoreThemeBackgrounds(plan.dir.path, clearExisting = false, includePrefs = false)
                    copyTo(File(ThemeConfig.configFilePath), overwrite = true)
                    ThemeConfig.replaceConfigs(configs)
                    fixThemeConfigBackgroundPaths()
                }
            }?.onFailure {
                throw it
            }
        }

        // 封面规则
        if (plan.has(BookCover.configFileName)) {
            progress(BookCover.configFileName)
            File(plan.dir, BookCover.configFileName).takeIf { it.exists() }?.runCatching {
                if (plan.shouldReplace(BookCover.configFileName)) {
                    BookCover.delCoverRule()
                }
                BookCover.saveCoverRule(readText())
                CoverCacheStore.clearAllCache()
            }?.onFailure {
                throw it
            }
        }

        // 运行时书源缓存
        if (plan.has(runtimeSourceCacheFileName)) {
            progress(runtimeSourceCacheFileName)
            restoreRuntimeSourceCaches(plan.dir.path, replace = plan.shouldReplace(runtimeSourceCacheFileName))
        }
    }

    /**
     * 恢复配置与文件（数据库事务之外）。
     */
    private suspend fun restoreConfigAndFiles(
        plan: RestorePlan,
        onProgress: ((String) -> Unit)? = null,
    ) {
        val aes = BackupAES()
        fun progress(fileName: String) {
            onProgress?.invoke(BackupInfoHelper.getDisplayName(fileName))
        }

        if (BackupConfig.ignoreReadConfig &&
            plan.hasAny(ReadBookConfig.configFileName, ReadBookConfig.shareConfigFileName)) {
            throw RestoreSkippedException("用户忽略阅读配置")
        }
        // 阅读界面配置与背景图
        if (!BackupConfig.ignoreReadConfig &&
            plan.hasAny(ReadBookConfig.configFileName, ReadBookConfig.shareConfigFileName)
        ) {
            progress("backgroundImages")
            restoreReadConfigBackgrounds(
                plan.dir.path,
                clearExisting = false,
                selected = plan.selected,
            )
            val read = if (plan.has(ReadBookConfig.configFileName)) {
                progress(ReadBookConfig.configFileName)
                File(plan.dir, ReadBookConfig.configFileName).takeIf { it.exists() }?.readText()
            } else null
            val share = if (plan.has(ReadBookConfig.shareConfigFileName)) {
                progress(ReadBookConfig.shareConfigFileName)
                File(plan.dir, ReadBookConfig.shareConfigFileName).takeIf { it.exists() }?.readText()
            } else null
            if (read != null || share != null) ReadBookConfig.restoreConfigPair(read, share)
        }

        if (plan.hasAny(ReadBookConfig.configFileName, ReadBookConfig.shareConfigFileName)) {
            fixReadConfigBackgroundPaths()
        }

        // 应用主配置
        if (plan.has("config.xml")) {
            progress("config.xml")
            val allowHighlightKeys = !File(plan.dir, HighlightRuleStore.backupFileName).exists()
            readBackupPrefs(plan.dir.path, "config")?.let { map ->
                val replacePrefs = plan.shouldReplace("config.xml")
                val edit = appCtx.defaultSharedPreferences.edit()
                if (replacePrefs) themeRestorePrefKeys.forEach { edit.remove(it) }
                BackupCredentialPolicy.filterMigratable(map).forEach { (key, value) ->
                    // 专用快照不能作为孤立 SharedPreferences 键写入。
                    if (key == NativeReviewCardSettings.BACKUP_KEY) return@forEach
                    if (BackupConfig.keyIsNotIgnore(key, allowHighlightKeys) || key in themeRestorePrefKeys) {
                        when (key) {
                            PreferKey.webDavPassword -> {
                                edit.putString(key, aes.decryptStr(value.toString()))
                            }

                            else -> when (value) {
                                is Int -> edit.putInt(key, value)
                                is Boolean -> edit.putBoolean(key, value)
                                is Long -> edit.putLong(key, value)
                                is Float -> edit.putFloat(key, value)
                                is String -> edit.putString(key, value)
                                is Set<*> -> edit.putStringSet(key, value.filterIsInstance<String>().toSet())
                            }
                        }
                    }
                }
                check(edit.commit()) { "应用配置写入失败" }
            }
            if (allowHighlightKeys) {
                HighlightRuleStore.clearCache()
            }
        }

        // 底栏自定义图标路径修正：备份里存的是绝对路径，跨包名恢复后仍指向原包名的外部目录
        // （当前进程读是 EACCES），主界面 resume 时加载图标会崩。这里一次性收敛到当前应用目录。
        if (plan.has("config.xml")) {
            runCatching {
                NavigationBarConfig.repairIconPaths(appCtx)
            }.onFailure {
                throw it
            }
        }

        if (plan.has("config.xml")) {
            progress("themeBackgroundImages")
            restoreThemeBackgrounds(plan.dir.path, clearExisting = false, includeThemes = false)
            fixThemeBackgroundPaths()
        }

        // 视频播放配置
        if (plan.has("videoConfig.xml")) {
            progress("videoConfig.xml")
            readBackupPrefs(plan.dir.path, "videoConfig")?.let { map ->
                val edit = appCtx.getSharedPreferences(VIDEO_PREF_NAME, Context.MODE_PRIVATE).edit()
                if (plan.shouldReplace("videoConfig.xml")) {
                    edit.clear()
                }
                map.forEach { (key, value) ->
                    when (value) {
                        is Int -> edit.putInt(key, value)
                        is Boolean -> edit.putBoolean(key, value)
                        is Long -> edit.putLong(key, value)
                        is Float -> edit.putFloat(key, value)
                        is String -> edit.putString(key, value)
                        is Set<*> -> edit.putStringSet(key, value.filterIsInstance<String>().toSet())
                    }
                }
                check(edit.commit()) { "视频配置写入失败" }
            }
        }

        // 书籍缓存与章节目录
        if (plan.hasAny(bookCacheFolderName, bookCacheIndexFileName, bookCacheBooksFileName, "bookChapterCache.json")) {
            progress(bookCacheFolderName)
            restoreBookCache(plan.dir.path)
        }
    }

    /** 服务器数据必须先成功认证并解析，再允许替换数据库记录。 */
    internal fun decodeServerSettings(raw: String, aes: BackupAES): List<Server> {
        val json = if (raw.isJsonArray()) raw else aes.decryptStr(raw)
        return requireNotNull(GSON.fromJsonArray<Server>(json).getOrThrow()) { "服务器配置无效" }
    }

    /** 卡片独立提交，失败重试不会重新导入已成功的主配置。 */
    private fun restoreCardSettings(path: String) {
        val map = readBackupPrefs(path, "config") ?: error("主配置文件不存在")
        if (!map.containsKey(NativeReviewCardSettings.BACKUP_KEY)) {
            throw RestoreSkippedException("旧备份未包含卡片设置，保留当前设置")
        }
        restoreCardSettingsPayload(map[NativeReviewCardSettings.BACKUP_KEY])
        ImageProvider.clear()
        postEvent(EventBus.UP_CONFIG, arrayListOf(5))
    }

    internal fun restoreCardSettingsPayload(raw: Any?) {
        require(raw is String) { "卡片设置备份载荷类型错误" }
        when (val result = NativeReviewCardSettings.restoreBackup(raw)) {
            is NativeReviewCardSettings.ApplyResult.Success -> Unit
            is NativeReviewCardSettings.ApplyResult.Conflict ->
                throw RestoreConflictException("卡片设置版本冲突，当前配置与草稿已保留")
            is NativeReviewCardSettings.ApplyResult.Failure -> error(result.message)
        }
    }

    /** 使用 update 避免 SQLite REPLACE 级联删除已有章节。 */
    private fun upsertBooks(books: List<Book>) {
        if (books.isEmpty()) return
        val existing = appDb.bookDao.all.associateBy { it.bookUrl }
        books.forEach { book ->
            if (existing.containsKey(book.bookUrl)) {
                appDb.bookDao.update(book)
            } else {
                appDb.bookDao.insert(book)
            }
        }
    }

    /**
     * 恢复 bookChapter.json（只包含有缓存目录的书籍）。
     */
    private fun restoreBookChapters(path: String, replace: Boolean) {
        val chapters = fileToListT<BookChapter>(path, "bookChapter.json").orEmpty()
        if (chapters.isEmpty()) return
        chapters.groupBy { it.bookUrl }.forEach { (bookUrl, list) ->
            if (appDb.bookDao.getBook(bookUrl) == null) {
                LogUtils.d(TAG, "章节目录跳过不存在的书籍: $bookUrl")
                return@forEach
            }
            if (replace) {
                appDb.bookChapterDao.delByBook(bookUrl)
            }
            appDb.bookChapterDao.insert(*list.toTypedArray())
        }
    }

    private fun snapshotChapters(): Map<String, List<BookChapter>> = appDb.bookDao.all.associate { book ->
        book.bookUrl to appDb.bookChapterDao.getChapterList(book.bookUrl)
    }.filterValues { it.isNotEmpty() }

    /**
     * 覆盖恢复后，为包内没有目录的书籍回填恢复前的章节。
     */
    private fun refillChapters(plan: RestorePlan, snapshot: Map<String, List<BookChapter>>) {
        val covered = if (plan.has("bookChapter.json")) {
            fileToListT<BookChapter>(plan.dir.path, "bookChapter.json")
                .orEmpty()
                .mapTo(hashSetOf()) { it.bookUrl }
        } else {
            emptySet()
        }
        snapshot.forEach { (bookUrl, chapters) ->
            if (bookUrl in covered) return@forEach
            if (appDb.bookDao.getBook(bookUrl) == null) return@forEach
            if (appDb.bookChapterDao.getChapterCount(bookUrl) > 0) return@forEach
            appDb.bookChapterDao.insert(*chapters.toTypedArray())
            LogUtils.d(TAG, "回填章节目录: $bookUrl, ${chapters.size} 章")
        }
    }

    /**
     * 从JSON文件读取列表数据
     *
     * @param T 数据类型
     * @param path 备份目录路径
     * @param fileName JSON文件名
     * @return 解析后的列表；可选文件不存在返回 null，读取或解析失败保留异常
     */
    private inline fun <reified T> fileToListT(path: String, fileName: String): List<T>? {
        try {
            val file = File(path, fileName)
            if (file.exists()) {
                LogUtils.d(TAG, "阅读恢复备份 $fileName 文件大小 ${file.length()}")
                FileInputStream(file).use {
                    return GSON.fromJsonArray<T>(it).getOrThrow().also { list ->
                        LogUtils.d(TAG, "阅读恢复备份 $fileName 列表大小 ${list.size}")
                    }
                }
            } else {
                LogUtils.d(TAG, "阅读恢复备份 $fileName 文件不存在")
            }
        } catch (e: Exception) {
            throw e
        }
        return null
    }

    private fun restoreRuntimeSourceCaches(path: String, replace: Boolean) {
        val runtimeCacheFile = File(path, runtimeSourceCacheFileName)
        if (!runtimeCacheFile.exists()) return
        val caches = fileToListT<Cache>(path, runtimeSourceCacheFileName).orEmpty()
        if (replace) {
            appDb.cacheDao.deleteAllRuntimeSourceCaches()
            AppCacheManager.clearSourceVariables()
        }
        if (caches.isNotEmpty()) {
            appDb.cacheDao.insert(*caches.toTypedArray())
        }
    }

    private suspend fun restoreCoverGallery(path: String, replace: Boolean) {
        val galleryDir = File(path, CoverGalleryRepository.backupDirName)
        if (!galleryDir.exists() || !galleryDir.isDirectory) return
        val oldGroupIds = appDb.coverGalleryDao.allGroups.map { it.id }

        if (replace) {
            appDb.coverGalleryDao.deleteAllImages()
            appDb.coverGalleryDao.deleteAllGroups()
            appDb.cacheDao.deleteRuntimeSourceCachesByPrefix(CoverGalleryRepository.randomSeedKeyPrefix)
            oldGroupIds.forEach {
                CacheManager.deleteMemory(CoverGalleryRepository.randomSeedKeyPrefix + it)
            }
        }

        val existingGroups = if (replace) emptyList() else appDb.coverGalleryDao.allGroups
        val existingPaths = if (replace) {
            hashSetOf()
        } else {
            appDb.coverGalleryDao.allImages.mapTo(hashSetOf()) { it.path }
        }

        val targetDir = appCtx.externalFiles.getFile("covers").createFolderIfNotExist()
        val usedImageNames = hashSetOf<String>()
        galleryDir.listFiles()
            ?.filter { it.isDirectory }
            ?.sortedBy { it.name }
            ?.forEachIndexed { groupIndex, groupDir ->
                val groupId = existingGroups.firstOrNull { it.name == groupDir.name }?.id
                    ?: appDb.coverGalleryDao.insertGroup(
                        CoverGalleryGroup(
                            name = groupDir.name,
                            order = groupIndex,
                        ),
                    )
                val images = groupDir.listFiles()
                    ?.filter { it.isFile && it.isCoverGalleryImageFile() }
                    ?.sortedBy { it.name }
                    ?.mapIndexed { imageIndex, imageFile ->
                        val targetName = if (replace) {
                            uniqueCoverGalleryImageName(imageFile.name, usedImageNames)
                        } else {
                            imageFile.name
                        }
                        val targetFile = File(targetDir, targetName)
                        if (!replace && !existingPaths.add(targetFile.absolutePath)) {
                            return@mapIndexed null
                        }
                        imageFile.copyTo(targetFile, overwrite = true)
                        CoverGalleryImage(
                            groupId = groupId,
                            path = targetFile.absolutePath,
                            order = imageIndex,
                        )
                    }
                    ?.filterNotNull()
                    .orEmpty()
                if (images.isNotEmpty()) {
                    appDb.coverGalleryDao.insertImages(*images.toTypedArray())
                }
            }

        BookCover.upDefaultCover()
        postEvent(EventBus.BOOKSHELF_REFRESH, "")
    }

    private fun File.isCoverGalleryImageFile(): Boolean = extension.lowercase() in setOf("jpg", "jpeg", "png", "webp", "gif", "bmp", "heic", "heif")

    private fun uniqueCoverGalleryImageName(
        fileName: String,
        usedImageNames: MutableSet<String>,
    ): String {
        val nameWithoutExtension = fileName.substringBeforeLast('.', fileName)
        val extension = fileName.substringAfterLast('.', "")
        var candidate = fileName
        var suffix = 2
        while (!usedImageNames.add(candidate)) {
            candidate = if (extension.isBlank()) {
                "$nameWithoutExtension-$suffix"
            } else {
                "$nameWithoutExtension-$suffix.$extension"
            }
            suffix++
        }
        return candidate
    }

    private fun readBackupPrefs(path: String, fileName: String): Map<String, Any>? {
        val file = File(path, "$fileName.xml")
        if (!file.exists()) return null
        return runCatching {
            val map = linkedMapOf<String, Any>()
            file.inputStream().use { input ->
                val parser = Xml.newPullParser()
                parser.setInput(input, "utf-8")
                var event = parser.eventType
                while (event != org.xmlpull.v1.XmlPullParser.END_DOCUMENT) {
                    if (event == org.xmlpull.v1.XmlPullParser.START_TAG) {
                        val name = parser.getAttributeValue(null, "name")
                        if (!name.isNullOrBlank()) {
                            when (parser.name) {
                                "string" -> map[name] = parser.nextText()
                                "int" -> parser.getAttributeValue(null, "value")?.toIntOrNull()
                                    ?.let { map[name] = it }
                                "long" -> parser.getAttributeValue(null, "value")?.toLongOrNull()
                                    ?.let { map[name] = it }
                                "float" -> parser.getAttributeValue(null, "value")?.toFloatOrNull()
                                    ?.let { map[name] = it }
                                "boolean" -> parser.getAttributeValue(null, "value")?.toBooleanStrictOrNull()
                                    ?.let { map[name] = it }
                                "set" -> {
                                    val values = linkedSetOf<String>()
                                    val setDepth = parser.depth
                                    while (true) {
                                        event = parser.next()
                                        if (event == org.xmlpull.v1.XmlPullParser.END_TAG &&
                                            parser.depth == setDepth && parser.name == "set"
                                        ) {
                                            break
                                        }
                                        if (event == org.xmlpull.v1.XmlPullParser.START_TAG && parser.name == "string") {
                                            values += parser.nextText()
                                        }
                                        if (event == org.xmlpull.v1.XmlPullParser.END_DOCUMENT) {
                                            error("SharedPreferences set 未闭合: $name")
                                        }
                                    }
                                    map[name] = values
                                }
                            }
                        }
                    }
                    event = parser.next()
                }
            }
            map
        }.onFailure {
            throw it
        }.getOrThrow()
    }

    private fun restoreReadConfigBackgrounds(path: String, clearExisting: Boolean, selected: Set<String>?) {
        val bgNames = linkedSetOf<String>()
        File(path, ReadBookConfig.configFileName).takeIf { it.exists() && (selected == null || it.name in selected) }?.runCatching {
            GSON.fromJsonArray<ReadBookConfig.Config>(readText()).getOrThrow()
        }?.getOrThrow()?.forEach { config ->
            collectBgNames(config, bgNames)
        }
        File(path, ReadBookConfig.shareConfigFileName).takeIf { it.exists() && (selected == null || it.name in selected) }?.runCatching {
            GSON.fromJsonObject<ReadBookConfig.Config>(readText()).getOrThrow()
        }?.getOrThrow()?.let { config ->
            collectBgNames(config, bgNames)
        }
        if (clearExisting) {
            clearReadConfigBackgrounds()
        }
        if (bgNames.isEmpty()) return
        val bgDir = appCtx.externalFiles.getFile("bg")
        if (!bgDir.exists()) {
            bgDir.mkdirs()
        }
        bgNames.forEach { bgName ->
            val backupFile = File(path, "bg${File.separator}$bgName")
                .takeIf { it.exists() && it.isFile }
                ?: File(path, bgName).takeIf { it.exists() && it.isFile }
            backupFile?.copyTo(
                File(bgDir, bgName),
                overwrite = true,
            )
        }
    }

    private fun collectBgNames(
        config: ReadBookConfig.Config,
        bgNames: MutableSet<String>,
    ) {
        if (config.bgType == 2) {
            bgNames.add(File(config.bgStr).name)
        }
        if (config.bgTypeNight == 2) {
            bgNames.add(File(config.bgStrNight).name)
        }
    }

    private fun clearReadConfigBackgrounds() {
        val bgDir = appCtx.externalFiles.getFile("bg")
        FileUtils.delete(bgDir)
        bgDir.mkdirs()
    }

    private fun clearThemeBackgrounds() {
        listOf(PreferKey.bgImage, PreferKey.bgImageN).forEach { prefKey ->
            val bgDir = appCtx.externalFiles.getFile(prefKey)
            FileUtils.delete(bgDir)
            bgDir.mkdirs()
        }
    }

    private fun fixReadConfigBackgroundPaths() {
        var updated = false
        ReadBookConfig.configList.forEach { config ->
            if (fixReadConfigBackgroundPath(config)) {
                updated = true
            }
        }
        runCatching { ReadBookConfig.shareConfig }.getOrNull()?.let { shareConfig ->
            if (fixReadConfigBackgroundPath(shareConfig)) {
                updated = true
            }
        }
        if (updated) {
            ReadBookConfig.save()
        }
    }

    private fun fixReadConfigBackgroundPath(config: ReadBookConfig.Config): Boolean {
        var updated = false
        if (config.bgType == 2) {
            val fixedPath = fixReadBgPath(config.bgStr)
            if (fixedPath != config.bgStr) {
                config.bgStr = fixedPath
                updated = true
            }
        }
        if (config.bgTypeNight == 2) {
            val fixedPath = fixReadBgPath(config.bgStrNight)
            if (fixedPath != config.bgStrNight) {
                config.bgStrNight = fixedPath
                updated = true
            }
        }
        return updated
    }

    private fun fixReadBgPath(bgPath: String): String {
        if (bgPath.isBlank()) return bgPath
        val bgName = File(bgPath).name
        val localFile = appCtx.externalFiles.getFile("bg", bgName)
        return if (localFile.exists()) {
            localFile.absolutePath
        } else {
            bgPath
        }
    }

    private fun restoreThemeBackgrounds(
        backupPath: String,
        clearExisting: Boolean,
        includePrefs: Boolean = true,
        includeThemes: Boolean = true,
    ) {
        if (clearExisting) {
            clearThemeBackgrounds()
        }
        // 从 config.xml 中读取主题背景图片路径
        val configPrefs = if (includePrefs) readBackupPrefs(backupPath, "config") else null

        // 恢复白天主题背景
        (configPrefs?.get(PreferKey.bgImage) as? String)?.let { bgPath ->
            restoreThemeBgFile(backupPath, bgPath, PreferKey.bgImage)
        }

        // 恢复夜间主题背景
        (configPrefs?.get(PreferKey.bgImageN) as? String)?.let { bgPath ->
            restoreThemeBgFile(backupPath, bgPath, PreferKey.bgImageN)
        }
        File(backupPath, ThemeConfig.configFileName).takeIf { includeThemes && it.exists() }?.runCatching {
            GSON.fromJsonArray<ThemeConfig.Config>(readText()).getOrThrow()
        }?.getOrThrow()?.forEach { config ->
            val bgPath = config.backgroundImgPath ?: return@forEach
            val prefKey = if (config.isNightTheme) PreferKey.bgImageN else PreferKey.bgImage
            restoreThemeBgFile(backupPath, bgPath, prefKey)
        }
    }

    private fun restoreThemeBgFile(backupPath: String, bgPath: String, prefKey: String) {
        if (bgPath.isBlank()) return

        val bgFile = if (bgPath.startsWith("http")) {
            // 在线图片，文件名从 URL 计算
            val name = ThemeConfig.getUrlToFile(bgPath)
            appCtx.externalFiles.getFile(prefKey, name)
        } else if (bgPath.contains(File.separator)) {
            // 本地路径，提取文件名
            val name = File(bgPath).name
            appCtx.externalFiles.getFile(prefKey, name)
        } else {
            // 已经是文件名
            appCtx.externalFiles.getFile(prefKey, bgPath)
        }

        // 从备份目录复制文件
        val bgName = if (bgPath.startsWith("http")) {
            ThemeConfig.getUrlToFile(bgPath)
        } else {
            File(bgPath).name
        }
        val backupFile = File(backupPath, "$prefKey${File.separator}$bgName")
            .takeIf { it.exists() && it.isFile }
            ?: File(backupPath, bgName).takeIf { it.exists() && it.isFile }
        if (backupFile != null) {
            val targetDir = appCtx.externalFiles.getFile(prefKey)
            if (!targetDir.exists()) {
                targetDir.mkdirs()
            }
            backupFile.copyTo(File(targetDir, bgName), overwrite = true)
            LogUtils.d(TAG, "恢复主题背景: $bgName -> ${bgFile.absolutePath}")
        }
    }

    private fun clearThemeRestorePrefs() {
        appCtx.defaultSharedPreferences.edit {
            themeRestorePrefKeys.forEach(::remove)
        }
    }

    private fun fixThemeBackgroundPaths() {
        // 修正白天主题背景路径
        appCtx.getPrefString(PreferKey.bgImage)?.let { bgPath ->
            val fixedPath = fixThemeBgPath(bgPath, PreferKey.bgImage)
            if (fixedPath != bgPath) {
                appCtx.putPrefString(PreferKey.bgImage, fixedPath)
                LogUtils.d(TAG, "修正白天主题背景路径: $bgPath -> $fixedPath")
            }
        }

        // 修正夜间主题背景路径
        appCtx.getPrefString(PreferKey.bgImageN)?.let { bgPath ->
            val fixedPath = fixThemeBgPath(bgPath, PreferKey.bgImageN)
            if (fixedPath != bgPath) {
                appCtx.putPrefString(PreferKey.bgImageN, fixedPath)
                LogUtils.d(TAG, "修正夜间主题背景路径: $bgPath -> $fixedPath")
            }
        }
    }

    private suspend fun fixThemeConfigBackgroundPaths() {
        var updated = false
        ThemeConfig.configList.forEachIndexed { index, config ->
            val bgPath = config.backgroundImgPath ?: return@forEachIndexed
            val prefKey = if (config.isNightTheme) PreferKey.bgImageN else PreferKey.bgImage
            val fixedPath = fixThemeBgPath(bgPath, prefKey)
            if (fixedPath != bgPath) {
                ThemeConfig.configList[index] = config.copy(backgroundImgPath = fixedPath)
                updated = true
                LogUtils.d(TAG, "修正主题配置背景路径: $bgPath -> $fixedPath")
            }
        }
        if (updated) {
            ThemeConfig.save()
        }
    }

    private fun fixThemeBgPath(bgPath: String, prefKey: String): String {
        if (bgPath.isBlank()) return bgPath
        // 在线图片路径不需要修正
        if (bgPath.startsWith("http")) return bgPath
        // 已经是文件名，不需要修正
        if (!bgPath.contains(File.separator)) return bgPath

        // 提取文件名，拼接新设备路径
        val bgName = File(bgPath).name
        val newFile = appCtx.externalFiles.getFile(prefKey, bgName)
        if (newFile.exists()) {
            return newFile.absolutePath
        }
        // 如果新路径不存在，返回文件名（ThemeConfig.getBgImage 会自动处理）
        return bgName
    }

    /**
     * 恢复书籍缓存
     *
     * 流程：
     * 1. 恢复章节目录（如果有）
     * 2. 读取缓存索引文件
     * 3. 遍历索引，匹配当前设备上的书籍
     * 4. 获取当前书籍的章节列表
     * 5. 根据章节标题匹配，重命名章节文件
     * 6. 复制缓存文件到对应位置
     *
     * 匹配策略：
     * 1. 优先按章节序号精确匹配
     * 2. 其次按章节标题匹配
     */
    private fun restoreBookCache(path: String) {
        LogUtils.d(TAG, "开始恢复书籍缓存，路径: $path")

        if (BackupConfig.ignoreBookCache) {
            throw RestoreSkippedException("用户忽略书籍缓存")
        }

        // 先恢复章节目录
        val indexFile = File(path, bookCacheIndexFileName)
        if (!indexFile.exists()) {
            LogUtils.d(TAG, "书籍缓存索引文件不存在: ${indexFile.absolutePath}")
            AppLog.put("书籍缓存索引文件不存在，无法恢复书籍缓存")

            // 尝试从 bookCacheBooks.json 直接恢复书籍信息
            val booksFile = File(path, bookCacheBooksFileName)
            if (booksFile.exists()) {
                LogUtils.d(TAG, "尝试从 bookCacheBooks.json 直接恢复书籍信息")
                try {
                    ensureDefaultBookGroups()
                    val books = fileToListT<Book>(path, bookCacheBooksFileName)
                        .orEmpty()
                        .mapNotNull { it.sanitizeForCacheRestore() }

                    if (books.isNotEmpty()) {
                        LogUtils.d(TAG, "从 bookCacheBooks.json 读取到 ${books.size} 本书")

                        val localBooks = appDb.bookDao.all
                        LogUtils.d(TAG, "当前数据库中有 ${localBooks.size} 本书")

                        val missingBooks = books.filter { book ->
                            val exists = localBooks.any { it.bookUrl == book.bookUrl || it.name == book.name }
                            LogUtils.d(TAG, "书籍《${book.name}》${if (exists) "已存在" else "不存在"}")
                            !exists
                        }.map { book ->
                            book.copy(
                                group = 0,
                                type = book.type and BookType.notShelf.inv(),
                            )
                        }

                        if (missingBooks.isNotEmpty()) {
                            appDb.bookDao.insert(*missingBooks.toTypedArray())
                            LogUtils.d(TAG, "从 bookCacheBooks.json 恢复书籍: ${missingBooks.size}")
                            AppLog.put("从书籍缓存恢复 ${missingBooks.size} 本书到书架")

                            // 发送书架刷新事件
                            postEvent(EventBus.BOOKSHELF_REFRESH, "")
                        } else {
                            LogUtils.d(TAG, "所有书籍已存在，无需恢复")
                        }
                    }
                } catch (e: Exception) {
                    LogUtils.d(TAG, "从 bookCacheBooks.json 恢复失败: ${e.message}")
                    throw e
                }
            }
            return
        }

        LogUtils.d(TAG, "找到书籍缓存索引文件: ${indexFile.absolutePath}, 大小: ${indexFile.length()}")

        val cacheIndexList = runCatching {
            val json = indexFile.readText()
            LogUtils.d(TAG, "索引文件内容长度: ${json.length}")
            parseBookCacheIndexList(json)
        }.getOrThrow() ?: error("书籍缓存索引文件解析失败")

        if (cacheIndexList.isEmpty()) {
            LogUtils.d(TAG, "书籍缓存索引为空")
            AppLog.put("书籍缓存索引为空")
            return
        }

        LogUtils.d(TAG, "解析到 ${cacheIndexList.size} 个书籍缓存索引")
        cacheIndexList.forEach { index ->
            LogUtils.d(TAG, "  - 《${index.bookName}》作者: ${index.author}, 目录: ${index.folderName}, 章节数: ${index.chapters.size}")
        }

        restoreBookCacheBooks(path, cacheIndexList)
        // 新包已带 bookChapter.json（DB 阶段统一恢复），避免重复 delByBook + insert
        if (!File(path, "bookChapter.json").exists()) {
            restoreBookChapterCache(path)
        }

        val backupCacheDir = resolveBackupCacheDir(path, cacheIndexList)
        if (backupCacheDir == null) {
            LogUtils.d(TAG, "备份缓存目录不存在")
            return
        }

        val targetCacheDir = File(BookHelp.cachePath)
        if (!targetCacheDir.exists()) {
            targetCacheDir.mkdirs()
        }

        val allBooks = appDb.bookDao.all
        var restoredCount = 0
        var chapterRestoredCount = 0

        cacheIndexList.forEach { cacheIndex ->
            val matchedBook = findMatchingBook(cacheIndex, allBooks)
            if (matchedBook == null) {
                LogUtils.d(TAG, "未找到匹配书籍: ${cacheIndex.bookName}")
                return@forEach
            }

            val sourceCacheDir = File(backupCacheDir, cacheIndex.folderName)
            if (!sourceCacheDir.exists()) {
                LogUtils.d(TAG, "备份缓存目录不存在: ${cacheIndex.folderName}")
                return@forEach
            }

            val targetFolderName = matchedBook.getFolderName()
            val targetBookDir = File(targetCacheDir, targetFolderName)
            if (!targetBookDir.exists()) {
                targetBookDir.mkdirs()
            }

            // 获取当前书籍的章节列表
            val currentChapters = appDb.bookChapterDao.getChapterList(matchedBook.bookUrl)
            chapterRestoredCount += restoreBookCacheFiles(
                sourceCacheDir,
                targetBookDir,
                cacheIndex.chapters,
                currentChapters,
            )

            restoredCount++
            LogUtils.d(TAG, "恢复书籍缓存: ${matchedBook.name} -> $targetFolderName")
        }

        LogUtils.d(TAG, "书籍缓存恢复完成，共恢复 $restoredCount 本书，$chapterRestoredCount 个章节")
    }

    /**
     * 将传统备份物化文件恢复到书籍目录，返回复制的正文数。
     *
     * 调用者在门外准备数据库目录；门内只进行文件操作。NR 必须跟随选中的 NB 同步重命名，
     * 正文、标记和图片按书暂存，提交时一并撤销旧托管记录和历史别名；不导入内部记录。
     */
    internal fun restoreBookCacheFiles(
        sourceCacheDir: File,
        targetBookDir: File,
        chapterInfos: List<ChapterCacheInfo>,
        currentChapters: List<BookChapter>,
    ): Int {
        val byIndex = currentChapters.associateBy { it.index }
        val byTitle = currentChapters.associateBy { it.title }
        val bookDir = targetBookDir.canonicalFile
        return restoreCacheBatch(bookDir) { batch ->
            if (sourceCacheDir.canonicalFile == bookDir) {
                throw IOException("备份源目录不能与恢复目录相同")
            }
            if (!sourceCacheDir.isDirectory) throw IOException("备份缓存目录不可读: $sourceCacheDir")
            if (!targetBookDir.isDirectory && !targetBookDir.mkdirs()) {
                throw IOException("无法创建缓存恢复目录: $targetBookDir")
            }
            val historicalByUrl = CacheManifestHelper.read(File(bookDir, CacheManifestHelper.MANIFEST_FILE_NAME))
                ?.chapters.orEmpty().groupBy { it.url }
            val managedByUrl by lazy {
                ManagedChapterCache.entries(bookDir, ManagedChapterCache.Kind.TEXT)
                    .groupBy({ it.metadata.chapterUrl }, { it.logicalName })
            }
            val copied = hashSetOf<String>()
            var count = 0

            fun restoreText(source: File, targetName: String, chapter: BookChapter?) {
                if (!source.isFile) throw IOException("备份正文不是普通文件: $source")
                val sourceNr = File(sourceCacheDir, source.name.removeSuffix(".nb") + ".nr")
                if (sourceNr.exists() && !sourceNr.isFile) {
                    throw IOException("备份正文标记不是普通文件: $sourceNr")
                }
                val names = mutableSetOf(source.name, targetName)
                if (chapter != null) {
                    historicalByUrl[chapter.url]?.forEach {
                        names.add(CacheManifestHelper.toChapter(it, chapter.bookUrl).getFileName())
                    }
                    if (chapter.url.isNotEmpty()) names.addAll(managedByUrl[chapter.url].orEmpty())
                }
                names.forEach { name ->
                    batch.retireManaged(bookDir, ManagedChapterCache.Kind.TEXT, name)
                    if (name != targetName) {
                        batch.retireLegacy(File(bookDir, name))
                        batch.retireLegacy(File(bookDir, name.removeSuffix(".nb") + ".nr"))
                    }
                }
                batch.stage(source, File(bookDir, targetName))
                batch.stage(sourceNr.takeIf { it.isFile }, File(bookDir, targetName.removeSuffix(".nb") + ".nr"))
                copied.add(source.name)
                count++
            }

            chapterInfos.forEach { info ->
                // 索引只允许指向传统顶层正文，不能借文件名导入内部目录。
                if (!info.fileName.endsWith(".nb") || info.fileName.startsWith('.') ||
                    info.fileName.contains('/') || info.fileName.contains('\\')) {
                    throw IOException("非法备份正文名: ${info.fileName}")
                }
                val source = File(sourceCacheDir, info.fileName)
                if (!source.exists() || source.name in copied) return@forEach
                val chapter = byIndex[info.index] ?: byTitle[info.title] ?: return@forEach
                restoreText(source, chapter.getFileName(), chapter)
            }
            val children = sourceCacheDir.listFiles() ?: throw IOException("无法枚举备份目录: $sourceCacheDir")
            children.filter { !it.name.startsWith('.') && it.name.endsWith(".nb") && it.name !in copied }
                .forEach { restoreText(it, it.name, null) }

            val images = File(sourceCacheDir, "images")
            if (images.exists()) {
                if (!images.isDirectory) throw IOException("备份图片目录无效: $images")
                fun restoreImages(directory: File) {
                    val files = directory.listFiles() ?: throw IOException("无法枚举备份图片: $directory")
                    files.filterNot { it.name.startsWith('.') }.forEach { source ->
                        if (source.isDirectory) {
                            restoreImages(source)
                        } else {
                            val logicalName = source.relativeTo(images).invariantSeparatorsPath
                            if ('/' !in logicalName) {
                                batch.retireManaged(bookDir, ManagedChapterCache.Kind.IMAGE, logicalName)
                            }
                            batch.stage(source, File(File(bookDir, "images"), logicalName))
                        }
                    }
                }
                restoreImages(images)
            }
            count
        }
    }

    /**
     * 恢复章节目录
     * 从 bookChapterCache.json 恢复章节目录数据
     *
     * @param path 备份文件解压后的目录路径
     */
    private fun restoreBookCacheBooks(path: String, cacheIndexList: List<BookCacheIndex>) {
        LogUtils.d(TAG, "开始恢复书籍缓存书架信息")

        ensureDefaultBookGroups()
        LogUtils.d(TAG, "已确保默认书籍分组存在")

        val backupBooks = fileToListT<Book>(path, bookCacheBooksFileName)
            .orEmpty()
            .mapNotNull { it.sanitizeForCacheRestore() }

        LogUtils.d(TAG, "从 $bookCacheBooksFileName 读取到 ${backupBooks.size} 本书")

        val books = backupBooks.ifEmpty {
            LogUtils.d(TAG, "使用缓存索引生成最小书籍记录")
            cacheIndexList.map {
                Book(
                    bookUrl = it.bookUrl,
                    name = it.bookName,
                    author = it.author,
                    originName = it.bookName,
                )
            }
        }

        if (books.isEmpty()) {
            LogUtils.d(TAG, "没有需要恢复的书籍")
            return
        }

        val localBooks = appDb.bookDao.all
        LogUtils.d(TAG, "当前数据库中有 ${localBooks.size} 本书")

        val missingBooks = books
            .filter { book ->
                val matched = findMatchingBook(
                    BookCacheIndex(
                        bookUrl = book.bookUrl,
                        bookName = book.name,
                        author = book.author,
                        folderName = book.getFolderName(),
                    ),
                    localBooks,
                )
                val exists = matched != null
                LogUtils.d(TAG, "书籍《${book.name}》${if (exists) "已存在 (匹配: ${matched?.name})" else "不存在，将恢复"}")
                !exists
            }
            .map { book ->
                book.copy(
                    group = 0,
                    type = book.type and BookType.notShelf.inv(),
                )
            }

        if (missingBooks.isNotEmpty()) {
            LogUtils.d(TAG, "准备插入 ${missingBooks.size} 本缺失书籍")
            missingBooks.forEach { book ->
                LogUtils.d(TAG, "  - 《${book.name}》作者: ${book.author}, bookUrl: ${book.bookUrl}, type: ${book.type}, group: ${book.group}")
            }

            appDb.bookDao.insert(*missingBooks.toTypedArray())
            LogUtils.d(TAG, "恢复书籍缓存书架信息: ${missingBooks.size}")
            AppLog.put("从书籍缓存恢复 ${missingBooks.size} 本书到书架")

            // 发送书架刷新事件
            postEvent(EventBus.BOOKSHELF_REFRESH, "")
        } else {
            LogUtils.d(TAG, "所有书籍已存在，无需恢复")
        }
    }

    private fun ensureDefaultBookGroups() {
        val defaults = arrayOf(
            BookGroup(BookGroup.IdAll, appCtx.getString(R.string.all), order = -10, show = true),
            BookGroup(
                BookGroup.IdLocal,
                appCtx.getString(R.string.local),
                order = -9,
                enableRefresh = false,
                show = true,
            ),
            BookGroup(BookGroup.IdAudio, appCtx.getString(R.string.audio), order = -8, show = true),
            BookGroup(
                BookGroup.IdNetNone,
                appCtx.getString(R.string.net_no_group),
                order = -7,
                show = true,
            ),
            BookGroup(
                BookGroup.IdLocalNone,
                appCtx.getString(R.string.local_no_group),
                order = -6,
                show = false,
            ),
            BookGroup(BookGroup.IdVideo, appCtx.getString(R.string.video), order = -5, show = true),
            BookGroup(
                BookGroup.IdError,
                appCtx.getString(R.string.update_book_fail),
                order = -1,
                show = true,
            ),
        ).filter { appDb.bookGroupDao.getByID(it.groupId) == null }

        if (defaults.isNotEmpty()) {
            appDb.bookGroupDao.insert(*defaults.toTypedArray())
        }
    }

    private fun resolveBackupCacheDir(path: String, cacheIndexList: List<BookCacheIndex>): File? {
        val cacheDir = File(path, bookCacheFolderName)
        if (cacheDir.exists()) {
            return cacheDir
        }
        return File(path).takeIf { rootDir ->
            cacheIndexList.any { File(rootDir, it.folderName).exists() }
        }
    }

    private fun restoreBookChapterCache(path: String) {
        val chapterFile = File(path, "bookChapterCache.json")
        if (!chapterFile.exists()) {
            LogUtils.d(TAG, "章节目录文件不存在")
            return
        }

        val chapters = fileToListT<BookChapter>(path, "bookChapterCache.json")
        if (chapters.isNullOrEmpty()) {
            LogUtils.d(TAG, "章节目录为空")
            return
        }

        // 按 bookUrl 分组
        val chaptersByBook = chapters.groupBy { it.bookUrl }
        var restoredBookCount = 0
        var restoredChapterCount = 0

        // 仅在本次兼容恢复首次需要回退时读取快照，保持列表首项的同名优先级。
        val cacheIndexes by lazy {
            val file = File(path, bookCacheIndexFileName)
            if (file.exists()) runCatching {
                parseBookCacheIndexList(file.readText())?.firstMatchIndex { it.bookUrl }
            }.getOrNull() else null
        }
        val booksByName by lazy { appDb.bookDao.all.firstMatchIndex { it.name } }

        chaptersByBook.forEach { (bookUrl, chapterList) ->
            // 检查书籍是否存在
            val book = appDb.bookDao.getBook(bookUrl)
            if (book == null) {
                // 尝试通过缓存索引中的书名匹配
                val cacheIndex = cacheIndexes?.get(bookUrl)
                if (cacheIndex != null) {
                    val matchedBook = booksByName[cacheIndex.bookName]
                    if (matchedBook != null) {
                        // 更新章节的 bookUrl
                        val updatedChapters = chapterList.map { chapter ->
                            chapter.copy(bookUrl = matchedBook.bookUrl)
                        }
                        // 按主键 (bookUrl, index) REPLACE，不删除本地已有章节
                        appDb.bookChapterDao.insert(*updatedChapters.toTypedArray())
                        restoredBookCount++
                        restoredChapterCount += updatedChapters.size
                        LogUtils.d(TAG, "恢复章节目录: ${matchedBook.name}, ${updatedChapters.size} 章")
                    }
                }
            } else {
                // 书籍存在：按主键 REPLACE，保留本地已有的其他章节
                appDb.bookChapterDao.insert(*chapterList.toTypedArray())
                restoredBookCount++
                restoredChapterCount += chapterList.size
                LogUtils.d(TAG, "恢复章节目录: ${book.name}, ${chapterList.size} 章")
            }
        }

        LogUtils.d(TAG, "章节目录恢复完成，共 $restoredBookCount 本书，$restoredChapterCount 章")
    }

    /**
     * 查找匹配的书籍
     *
     * @param cacheIndex 缓存索引信息
     * @param allBooks 所有书籍列表
     * @return 匹配的书籍，未找到返回null
     */
    private fun findMatchingBook(
        cacheIndex: BookCacheIndex,
        allBooks: List<Book>,
    ): Book? {
        // 优先按 bookUrl 精确匹配
        allBooks.find { it.bookUrl == cacheIndex.bookUrl }?.let { return it }

        // 其次按 书名+作者 匹配
        val normalizedAuthor = cacheIndex.author.trim()
        allBooks.filter {
            it.name == cacheIndex.bookName &&
                (it.author?.trim() ?: "") == normalizedAuthor
        }.firstOrNull()?.let { return it }

        // 最后按书名模糊匹配（作者可能为空或不一致）
        allBooks.filter { it.name == cacheIndex.bookName }.firstOrNull()?.let { return it }

        return null
    }

    private fun parseBookCacheIndexList(json: String): List<BookCacheIndex>? {
        return runCatching {
            val root = JsonParser.parseString(json)
            if (!root.isJsonArray) {
                return@runCatching null
            }
            root.asJsonArray.mapNotNull { element ->
                val obj = element.asJsonObjectOrNull() ?: return@mapNotNull null
                val bookUrl = obj.stringOrBlank("bookUrl")
                val bookName = obj.stringOrBlank("bookName")
                val folderName = obj.stringOrBlank("folderName")
                if (folderName.isBlank() || (bookUrl.isBlank() && bookName.isBlank())) {
                    return@mapNotNull null
                }
                BookCacheIndex(
                    bookUrl = bookUrl,
                    bookName = bookName,
                    author = obj.stringOrBlank("author"),
                    folderName = folderName,
                    chapters = obj.arrayOrEmpty("chapters").mapNotNull { chapterElement ->
                        val chapter = chapterElement.asJsonObjectOrNull() ?: return@mapNotNull null
                        val fileName = chapter.stringOrBlank("fileName")
                        if (fileName.isBlank()) {
                            return@mapNotNull null
                        }
                        ChapterCacheInfo(
                            index = chapter.intOrZero("index"),
                            title = chapter.stringOrBlank("title"),
                            titleMD5 = chapter.stringOrBlank("titleMD5"),
                            fileName = fileName,
                        )
                    },
                )
            }.sanitizeBookCacheIndexes()
        }.onFailure {
            throw it
        }.getOrThrow()
    }

    private fun JsonElement.asJsonObjectOrNull(): JsonObject? = takeIf { it.isJsonObject }?.asJsonObject

    private fun JsonObject.stringOrBlank(name: String): String {
        val element = get(name) ?: return ""
        return runCatching {
            if (element.isJsonNull) "" else element.asString ?: ""
        }.getOrDefault("")
    }

    private fun JsonObject.intOrZero(name: String): Int {
        val element = get(name) ?: return 0
        return runCatching {
            if (element.isJsonNull) 0 else element.asInt
        }.getOrDefault(0)
    }

    private fun JsonObject.arrayOrEmpty(name: String): List<JsonElement> {
        val element = get(name) ?: return emptyList()
        return if (element.isJsonArray) element.asJsonArray.toList() else emptyList()
    }

    private fun List<BookCacheIndex>.sanitizeBookCacheIndexes(): List<BookCacheIndex> {
        LogUtils.d(TAG, "开始清理书籍缓存索引，原始数量: ${this.size}")

        return mapNotNull { cacheIndex ->
            @Suppress("USELESS_CAST")
            val bookUrl = (cacheIndex.bookUrl as String?) ?: ""

            @Suppress("USELESS_CAST")
            val bookName = (cacheIndex.bookName as String?) ?: ""

            @Suppress("USELESS_CAST")
            val folderName = (cacheIndex.folderName as String?) ?: ""

            LogUtils.d(TAG, "处理索引: bookUrl='$bookUrl', bookName='$bookName', folderName='$folderName'")

            if (folderName.isBlank() || (bookUrl.isBlank() && bookName.isBlank())) {
                LogUtils.d(TAG, "跳过无效书籍缓存索引: bookUrl=$bookUrl, bookName=$bookName, folderName=$folderName")
                return@mapNotNull null
            }
            @Suppress("USELESS_CAST")
            val chapters = (cacheIndex.chapters as List<ChapterCacheInfo>?)
                .orEmpty()
                .mapNotNull { chapterInfo ->
                    @Suppress("USELESS_CAST")
                    val fileName = (chapterInfo.fileName as String?) ?: ""
                    if (fileName.isBlank()) {
                        return@mapNotNull null
                    }
                    @Suppress("USELESS_CAST")
                    val title = (chapterInfo.title as String?) ?: ""

                    @Suppress("USELESS_CAST")
                    val titleMD5 = (chapterInfo.titleMD5 as String?) ?: ""
                    chapterInfo.copy(
                        title = title,
                        titleMD5 = titleMD5,
                        fileName = fileName,
                    )
                }
            @Suppress("USELESS_CAST")
            cacheIndex.copy(
                bookUrl = bookUrl,
                bookName = bookName,
                author = (cacheIndex.author as String?) ?: "",
                folderName = folderName,
                chapters = chapters,
            )
        }
    }

    private fun Book.sanitizeForCacheRestore(): Book? {
        @Suppress("USELESS_CAST")
        bookUrl = (bookUrl as String?) ?: ""
        @Suppress("USELESS_CAST")
        name = (name as String?) ?: ""
        @Suppress("USELESS_CAST")
        author = (author as String?) ?: ""
        @Suppress("USELESS_CAST")
        originName = (originName as String?) ?: name
        if (bookUrl.isBlank() && name.isBlank()) {
            LogUtils.d(TAG, "跳过无效缓存书籍信息")
            return null
        }
        return this
    }
}
