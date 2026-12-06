package io.legado.app.help.storage

import io.legado.app.data.appDb
import io.legado.app.help.DirectLinkUpload
import io.legado.app.help.config.ReadBookConfig
import io.legado.app.help.config.ThemeConfig
import io.legado.app.model.BookCover
import io.legado.app.ui.book.read.config.highlight.HighlightRuleStore
import io.legado.app.utils.GSON
import io.legado.app.utils.writeToOutputStream
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import splitties.init.appCtx
import java.io.File

/** 手机与 Web 共用的项目描述和暂存导出；入口继续持有选择策略、偏好过滤和 ZIP 生命周期。 */
object BackupItemCatalog {
    data class Item(
        val fileName: String,
        val displayName: String,
        val description: String,
        val readList: (suspend () -> List<Any>)? = null,
        val readValue: (() -> Any?)? = null,
        val config: Boolean = false,
        val counter: () -> Int,
    )

    val items = listOf(
        Item(HighlightRuleStore.backupFileName, readValue = { HighlightRuleStore.backupData(appCtx) }, displayName = "高亮规则", description = "阅读高亮规则和分组配置") {
            HighlightRuleStore.load(appCtx).size
        },
        Item("bookshelf.json", readList = { appDb.bookDao.all }, displayName = "书架书籍", description = "书架上的所有书籍信息") {
            appDb.bookDao.allBookCount
        },
        Item("bookmark.json", readList = { appDb.bookmarkDao.all }, displayName = "书签", description = "书籍阅读书签") {
            appDb.bookmarkDao.count
        },
        Item("bookGroup.json", readList = { appDb.bookGroupDao.all }, displayName = "书籍分组", description = "书架分组信息") {
            appDb.bookGroupDao.count
        },
        Item("bookSource.json", readList = { appDb.bookSourceDao.all }, displayName = "书源", description = "网络小说书源") {
            appDb.bookSourceDao.allCount()
        },
        Item("rssSources.json", readList = { appDb.rssSourceDao.all }, displayName = "订阅源", description = "订阅源") {
            appDb.rssSourceDao.size
        },
        Item("rssStar.json", readList = { appDb.rssStarDao.all }, displayName = "订阅收藏", description = "订阅收藏内容") {
            appDb.rssStarDao.count
        },
        Item("replaceRule.json", readList = { appDb.replaceRuleDao.all }, displayName = "替换规则", description = "正文替换净化规则") {
            appDb.replaceRuleDao.count
        },
        Item("readRecord.json", readList = { Backup.mergeReadRecordsForLegacyCompat(appDb.readRecordDao.all) }, displayName = "阅读记录", description = "阅读时长统计记录") {
            appDb.readRecordDao.count
        },
        Item("readRecordDetail.json", readList = { appDb.readRecordDao.getAllDetailsList() }, displayName = "阅读详情", description = "每本书每天的阅读统计") {
            appDb.readRecordDao.getDetailsCount()
        },
        Item("readRecordSession.json", readList = { appDb.readRecordDao.getAllSessionsList() }, displayName = "阅读时段", description = "时间线视图的阅读会话记录") {
            appDb.readRecordDao.getSessionsCount()
        },
        Item("searchHistory.json", readList = { appDb.searchKeywordDao.all }, displayName = "搜索历史", description = "搜索关键词历史") {
            appDb.searchKeywordDao.count
        },
        Item("txtTocRule.json", readList = { appDb.txtTocRuleDao.all }, displayName = "TXT目录规则", description = "本地TXT目录解析规则") {
            appDb.txtTocRuleDao.count
        },
        Item("httpTTS.json", readList = { appDb.httpTTSDao.all }, displayName = "TTS配置", description = "在线朗读引擎配置") {
            appDb.httpTTSDao.count
        },
        Item("keyboardAssists.json", readList = { appDb.keyboardAssistsDao.all }, displayName = "键盘辅助", description = "键盘快捷输入配置") {
            appDb.keyboardAssistsDao.count
        },
        Item("dictRule.json", readList = { appDb.dictRuleDao.all }, displayName = "词典规则", description = "长按查词规则") {
            appDb.dictRuleDao.count
        },
        Item("servers.json", readList = { appDb.serverDao.all }, displayName = "服务器配置", description = "远程服务器配置（加密）") {
            appDb.serverDao.count
        },

        Item(ReadBookConfig.configFileName, "阅读样式配置", "阅读界面样式配置", readValue = { ReadBookConfig.getBackupConfigList() }, config = true) { 1 },
        Item(ReadBookConfig.shareConfigFileName, "共享阅读配置", "跨设备共享的阅读配置", readValue = { ReadBookConfig.getBackupShareConfig() }, config = true) { 1 },
        Item(ThemeConfig.configFileName, "主题配置", "界面主题样式配置", readValue = { ThemeConfig.configList }, config = true) { 1 },
        Item(BookCover.configFileName, "封面规则", "自定义封面生成规则", readValue = { BookCover.getConfig() }, config = true) { 1 },
        Item(DirectLinkUpload.ruleFileName, "直链上传配置", "直链上传规则配置", readValue = { DirectLinkUpload.getConfig() }, config = true) { 1 },
    )

    val webFileNames: Set<String> get() = items.map { it.fileName }.toSet()

    /** 不决定打包范围；手机省略空表，Web 保留空表 JSON，敏感字段统一拒绝明文降级。 */
    suspend fun stage(
        selected: Collection<String>,
        path: String,
        password: String?,
        emitEmpty: Boolean,
        onProgress: ((String) -> Unit)? = null,
    ) {
        val readingNames = setOf(ReadBookConfig.configFileName, ReadBookConfig.shareConfigFileName)
        val pair = if (selected.any { it in readingNames }) ReadBookConfig.getBackupConfigPair() else null
        val snapshotItems = items.map { item ->
            when (item.fileName) {
                ReadBookConfig.configFileName -> item.copy(readValue = { pair?.first })
                ReadBookConfig.shareConfigFileName -> item.copy(readValue = { pair?.second })
                else -> item
            }
        }
        stageItems(snapshotItems, selected, path, password, emitEmpty, onProgress)
    }

    internal suspend fun stageItems(
        definitions: List<Item>,
        selected: Collection<String>,
        path: String,
        password: String?,
        emitEmpty: Boolean,
        onProgress: ((String) -> Unit)? = null,
    ) {
        for (item in definitions) {
            if (item.fileName !in selected) continue
            currentCoroutineContext().ensureActive()
            onProgress?.invoke(BackupInfoHelper.getDisplayName(item.fileName))
            val list = item.readList?.invoke()
            if (item.fileName == "servers.json") {
                val json = GSON.toJson(requireNotNull(list))
                writeText(path, item.fileName, if (json == "[]") json else BackupAES(password.orEmpty()).encryptBase64(json))
            } else if (list != null) {
                writeList(list, item.fileName, path, emitEmpty)
            } else {
                item.readValue?.invoke()?.let { writeText(path, item.fileName, GSON.toJson(it)) }
            }
        }
    }

    internal suspend fun writeList(list: List<Any>, name: String, path: String, emitEmpty: Boolean) {
        currentCoroutineContext().ensureActive()
        if (list.isEmpty() && !emitEmpty) return
        val file = File(path, name)
        check(file.parentFile!!.isDirectory || file.parentFile!!.mkdirs()) { "无法创建备份暂存目录" }
        file.outputStream().buffered().use { GSON.writeToOutputStream(it, list) }
    }

    private fun writeText(path: String, name: String, text: String) {
        val file = File(path, name)
        check(file.parentFile!!.isDirectory || file.parentFile!!.mkdirs()) { "无法创建备份暂存目录" }
        file.writeText(text)
    }
}
