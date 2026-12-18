package io.legado.app.api.controller

import android.content.SharedPreferences
import fi.iki.elonen.NanoHTTPD
import io.legado.app.api.ReturnData
import io.legado.app.constant.PreferKey
import io.legado.app.data.appDb
import io.legado.app.help.config.NativeReviewCardSettings
import io.legado.app.help.storage.Backup
import io.legado.app.help.storage.BackupItemCatalog
import io.legado.app.help.config.AppConfig
import io.legado.app.help.config.LocalConfig
import io.legado.app.help.storage.BackupExportSecurity
import io.legado.app.help.storage.BackupCredentialPolicy
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import io.legado.app.help.storage.BackupAES
import io.legado.app.help.storage.BookCacheSelectorConfig
import io.legado.app.model.VideoPlay.VIDEO_PREF_NAME
import io.legado.app.ui.book.read.config.highlight.HighlightRuleStore
import io.legado.app.utils.FileUtils
import io.legado.app.utils.GSON
import io.legado.app.utils.compress.ZipUtils
import io.legado.app.utils.createFolderIfNotExist
import io.legado.app.utils.defaultSharedPreferences
import io.legado.app.utils.externalFiles
import io.legado.app.utils.getFile
import io.legado.app.utils.getSharedPreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import splitties.init.appCtx
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import androidx.core.content.edit

/**
 * Web端备份控制器
 * 提供一键备份功能，支持下载ZIP备份文件
 *
 * 独立于Backup.backupLocked实现，因为backupLocked会在完成后删除临时文件
 * 这里自行控制备份流程：ZIP打包到临时文件后以文件流返回，不在内存中持有整个压缩包
 */
object BackupController {

    private val backupScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    data class BackupItemInfo(
        val fileName: String,
        val displayName: String,
        val description: String,
        val count: Int,
        val size: Long,
    )

    data class BackupOverview(
        val fileName: String,
        val totalSize: Long,
        val createTime: Long,
        val items: List<BackupItemInfo>,
    )

    internal data class CompletedWebBackup(val archive: File, val overview: BackupOverview)

    /** 清理暂存目录前固定条目大小；总大小使用最终下载文件，包含整包加密开销。 */
    internal fun captureBackupResult(
        archive: File,
        createOverview: () -> BackupOverview,
    ): CompletedWebBackup = CompletedWebBackup(
        archive,
        createOverview().copy(totalSize = archive.length()),
    )

    /** Web备份专用临时目录 */
    private val webBackupPath: String by lazy {
        appCtx.filesDir.getFile("web_backup").createFolderIfNotExist().absolutePath
    }

    /** 进行中的备份任务；并发请求共享同一次备份，避免重复打包和临时目录被并发清理 */
    private var inFlight: InFlightBackup? = null

    /** 缓存最近一次备份的概览信息 */
    @Volatile
    private var cachedBackupOverview: BackupOverview? = null

    /**
     * 一次备份任务的共享状态，并发请求通过同一个latch等待同一次打包完成
     */
    private class InFlightBackup {
        val latch = CountDownLatch(1)
        val error = AtomicReference<Throwable?>(null)

        val archive = WebBackupArchive()
    }

    /**
     * 执行备份并返回ZIP文件
     * 同步等待打包完成后以文件流返回；已有备份进行中时共享该次备份而不是重新打包
     */
    fun backup(): NanoHTTPD.Response {
        val flight = synchronized(this) {
            val task = inFlight ?: InFlightBackup().also {
                inFlight = it
                startBackup(it)
            }
            task.archive.retain()
            task
        }

        var transferredToResponse = false
        try {
            // 书籍缓存多时打包可能分钟级；等待超时只释放本请求引用，后台完成后按剩余引用清理。
            val completed = flight.latch.await(600, TimeUnit.SECONDS)

            if (!completed) {
                return NanoHTTPD.newFixedLengthResponse(
                    NanoHTTPD.Response.Status.INTERNAL_ERROR,
                    "application/json",
                    GSON.toJson(ReturnData().setErrorMsg("备份超时，书籍缓存较多时耗时较长，请稍后重试")),
                )
            }

            val error = flight.error.get()
            if (error != null) {
                return NanoHTTPD.newFixedLengthResponse(
                    NanoHTTPD.Response.Status.INTERNAL_ERROR,
                    "application/json",
                    GSON.toJson(ReturnData().setErrorMsg("备份失败: ${error.message ?: "未知错误"}")),
                )
            }

            transferredToResponse = true
            return flight.archive.createDownloadResponse()
        } finally {
            if (!transferredToResponse) flight.archive.release()
        }
    }

    /**
     * 后台执行一次备份并回填任务状态
     * finally 中必须先在锁内清空inFlight再countDown：保证失败/成功后新请求都能开启新备份，
     * 且清空与置位持有同一把锁，避免出现永远等待的孤儿任务
     */
    private fun startBackup(flight: InFlightBackup) {
        backupScope.launch {
            var archive: File? = null
            try {
                val result = executeWebBackup()
                archive = result?.archive
                if (result == null) {
                    flight.error.set(RuntimeException("ZIP打包失败"))
                } else {
                    cachedBackupOverview = result.overview
                }
            } catch (e: Throwable) {
                flight.error.set(e)
            } finally {
                try {
                    synchronized(this@BackupController) {
                        try {
                            flight.archive.complete(archive)
                        } finally {
                            if (inFlight === flight) inFlight = null
                        }
                    }
                } finally {
                    flight.latch.countDown()
                }
            }
        }
    }

    /**
     * 获取备份内容预览
     */
    fun getBackupPreview(): ReturnData {
        val returnData = ReturnData()
        return try {
            val overview = cachedBackupOverview ?: generateBackupOverview()
            returnData.setData(overview)
        } catch (e: Exception) {
            returnData.setErrorMsg("获取备份预览失败: ${e.message}")
        }
    }

    /**
     * 执行Web备份，返回打包好的ZIP临时文件
     * 独立于Backup.backupLocked，自行控制备份和打包流程；完成文件交给响应引用管理，最后一个响应关闭后清理
     */
    private suspend fun executeWebBackup(): CompletedWebBackup? {
        val password = LocalConfig.password
        val encryptWhole = AppConfig.backupEncrypt
        BackupExportSecurity.checkPassword(
            listOf("servers.json", "config.xml"), encryptWhole, password,
            hasServers = appDb.serverDao.all.isNotEmpty(),
            hasWebDavPassword = !appCtx.defaultSharedPreferences
                .getString(PreferKey.webDavPassword, "").isNullOrEmpty(),
        )
        val aes = BackupAES(password.orEmpty())
        val tempZip = File.createTempFile("web_backup_", ".zip", appCtx.externalFiles)
        var completed = false
        try {
            FileUtils.delete(webBackupPath)
            withContext(Dispatchers.IO) {
                BackupItemCatalog.stage(BackupItemCatalog.webFileNames, webBackupPath, password, emitEmpty = true)

                // 导出SharedPreferences配置
                appCtx.getSharedPreferences(webBackupPath, "config")?.let { sp ->
                    val edit = sp.edit()
                    BackupCredentialPolicy.filterMigratable(appCtx.defaultSharedPreferences.all).forEach { (key, value) ->
                        when (key) {
                            PreferKey.webDavPassword -> {
                                edit.putString(
                                    key,
                                    value.toString().let {
                                        if (it.isEmpty()) it else aes.encryptBase64(it)
                                    },
                                )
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
                    commitMainConfigBackup(edit)
                }

                // 导出视频播放配置
                appCtx.getSharedPreferences(webBackupPath, "videoConfig")?.let { sp ->
                    sp.edit(commit = true) {
                        appCtx.getSharedPreferences(VIDEO_PREF_NAME, android.content.Context.MODE_PRIVATE).all.forEach { (key, value) ->
                            when (value) {
                                is Int -> putInt(key, value)
                                is Boolean -> putBoolean(key, value)
                                is Long -> putLong(key, value)
                                is Float -> putFloat(key, value)
                                is String -> putString(key, value)
                                is Set<*> -> putStringSet(key, value.filterIsInstance<String>().toSet())
                            }
                        }
                    }
                }

                Backup.stageBackgroundImageFiles(webBackupPath)
                Backup.stageHighlightRuleBackgroundFiles(webBackupPath)
                Backup.stageBookCache(webBackupPath)
                Backup.stageBookChapterForCache(webBackupPath)
            }

            // 打包ZIP
            val backupDir = File(webBackupPath)
            val files = backupDir.listFiles()?.toList() ?: return null
            if (files.isEmpty()) return null

            val paths = files.map { it.absolutePath }
            if (ZipUtils.zipFiles(paths, tempZip.absolutePath)) {
                val coroutineContext = currentCoroutineContext()
                BackupExportSecurity.protectArchive(tempZip, encryptWhole, password) {
                    coroutineContext.ensureActive()
                }
                val result = captureBackupResult(tempZip, ::generateBackupOverview)
                completed = true
                return result
            }

            return null
        } finally {
            try {
                FileUtils.delete(webBackupPath)
            } catch (error: Throwable) {
                completed = false
                throw error
            } finally {
                if (!completed) FileUtils.delete(tempZip)
            }
        }
    }

    /** 将独立存储的卡片快照与主配置一起落盘，读取或写入失败时中止备份。 */
    internal fun commitMainConfigBackup(editor: SharedPreferences.Editor) {
        val cardSettings = NativeReviewCardSettings.retryLoad()
        check(NativeReviewCardSettings.loadError() == null) {
            "卡片设置读取失败，未生成不完整的个人配置备份"
        }
        editor.putString(NativeReviewCardSettings.BACKUP_KEY, cardSettings.toJson())
        check(editor.commit()) { "应用配置备份写入失败" }
    }

    /**
     * 生成备份概览信息
     */
    private fun generateBackupOverview(): BackupOverview {
        val items = mutableListOf<BackupItemInfo>()
        var totalSize = 0L

        val backupItems = BackupItemCatalog.items.filter { !it.config }

        backupItems.forEach { item ->
            val count = item.counter()
            val file = File(webBackupPath, item.fileName)
            val size = if (file.exists()) file.length() else 0L
            totalSize += size

            items.add(
                BackupItemInfo(
                    fileName = item.fileName,
                    displayName = item.displayName,
                    description = item.description,
                    count = count,
                    size = size,
                ),
            )
        }

        // 书籍缓存
        val selectedBooks = BookCacheSelectorConfig.getSelectedBooks()
        if (selectedBooks.isNotEmpty()) {
            val cacheDir = File(io.legado.app.help.book.BookHelp.cachePath)
            var bookCacheSize = 0L
            var chapterCount = 0
            if (cacheDir.exists()) {
                selectedBooks.forEach { book ->
                    val folderName = book.getFolderName()
                    val bookFolder = File(cacheDir, folderName)
                    if (bookFolder.exists()) {
                        bookCacheSize += bookFolder.walkTopDown().filter { it.isFile }.sumOf { it.length() }
                        chapterCount += appDb.bookChapterDao.getChapterCount(book.bookUrl)
                    }
                }
            }
            val indexEstimatedSize = selectedBooks.size * 300L
            val chapterEstimatedSize = chapterCount * 200L
            totalSize += bookCacheSize + indexEstimatedSize + chapterEstimatedSize
            items.add(
                BackupItemInfo(
                    fileName = "book_cache",
                    displayName = "书籍缓存",
                    description = "已缓存的章节内容文件",
                    count = selectedBooks.size,
                    size = bookCacheSize,
                ),
            )
            items.add(
                BackupItemInfo(
                    fileName = "bookCacheIndex.json",
                    displayName = "书籍缓存索引",
                    description = "缓存文件的索引信息",
                    count = selectedBooks.size,
                    size = indexEstimatedSize,
                ),
            )
            items.add(
                BackupItemInfo(
                    fileName = "bookChapterCache.json",
                    displayName = "书籍章节目录",
                    description = "缓存书籍的章节目录数据",
                    count = chapterCount,
                    size = chapterEstimatedSize,
                ),
            )
        }

        val configItems = BackupItemCatalog.items.filter { it.config } + listOf(
            BackupItemCatalog.Item("config.xml", "应用设置", "应用程序偏好设置", config = true) { 1 },
            BackupItemCatalog.Item("videoConfig.xml", "视频配置", "视频播放器设置", config = true) { 1 },
        )

        configItems.forEach { item ->
            val file = File(webBackupPath, item.fileName)
            if (file.exists()) {
                totalSize += file.length()
                items.add(
                    BackupItemInfo(
                        fileName = item.fileName,
                        displayName = item.displayName,
                        description = item.description,
                        count = 1,
                        size = file.length(),
                    ),
                )
            }
        }

        val bgFiles = Backup.getBackgroundImageFiles()
        val bgSize = bgFiles.sumOf { it.length() }
        if (bgFiles.isNotEmpty()) {
            totalSize += bgSize
            items.add(
                BackupItemInfo(
                    fileName = "readConfigBgImages",
                    displayName = "背景图片",
                    description = "阅读背景使用的自定义图片文件",
                    count = bgFiles.size,
                    size = bgSize,
                ),
            )
        }

        val highlightRuleBgFiles = HighlightRuleStore.getUsedBgImageFiles(appCtx)
        val highlightRuleBgSize = highlightRuleBgFiles.sumOf { it.length() }
        if (highlightRuleBgFiles.isNotEmpty()) {
            totalSize += highlightRuleBgSize
            items.add(
                BackupItemInfo(
                    fileName = HighlightRuleStore.backupBgDirName,
                    displayName = "高亮背景图片",
                    description = "高亮规则使用的自定义背景图片",
                    count = highlightRuleBgFiles.size,
                    size = highlightRuleBgSize,
                ),
            )
        }

        return BackupOverview(
            fileName = "backup.zip",
            totalSize = totalSize,
            createTime = System.currentTimeMillis(),
            items = items.filter { it.count > 0 || it.size > 0 },
        )
    }
}
