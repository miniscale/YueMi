package io.legado.app.service

import android.app.DownloadManager
import androidx.annotation.Keep
import io.legado.app.constant.AppLog
import io.legado.app.model.Download
import io.legado.app.utils.GSON
import io.legado.app.utils.fromJsonArray
import io.legado.app.utils.getPrefString
import io.legado.app.utils.putPrefString
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import splitties.init.appCtx
import splitties.systemservices.downloadManager

/**
 * 下载任务，同时作为本地历史记录的序列化模型。
 * @param id 系统 DownloadManager 返回的任务 ID
 * @param url 下载 URL
 * @param fileName 文件名
 * @param notificationId 通知 ID
 * @param startTime 开始时间
 * @param status 下载状态
 * @param progress 下载进度（0-100）
 * @param totalSize 文件总大小（字节）
 * @param downloadedSize 已下载大小（字节）
 */
@Keep
data class DownloadTask(
    val id: Long,
    val url: String,
    val fileName: String,
    val notificationId: Int,
    val startTime: Long,
    val status: DownloadStatus = DownloadStatus.PENDING,
    val progress: Int = 0,
    val totalSize: Long = 0L,
    val downloadedSize: Long = 0L,
    val speed: Long = 0,
    val sourceUrl: String = "",
    val downloadUrl: String = ""
)

/** 下载状态；枚举名称写入历史记录，混淆时必须保留。 */
@Keep
enum class DownloadStatus {
    PENDING,
    RUNNING,
    PAUSED,
    SUCCESSFUL,
    FAILED
}

/** 统一「进行中」统计口径；暂停任务未完成，但仍保留独立筛选入口。 */
val DownloadStatus.isInProgress: Boolean
    get() = this == DownloadStatus.PENDING ||
        this == DownloadStatus.RUNNING ||
        this == DownloadStatus.PAUSED

/**
 * 应用级下载状态入口。
 * 历史独立于服务与通知生命周期保存，只有用户明确移除记录时才删除。
 */
object DownloadState : DownloadTaskState(
    readHistory = {
        GSON.fromJsonArray<DownloadTask>(appCtx.getPrefString("downloadHistory", "[]"))
            .onFailure { AppLog.put("读取下载记录失败", it) }
            .getOrDefault(emptyList())
    },
    saveHistory = { appCtx.putPrefString("downloadHistory", GSON.toJson(it)) },
    onQueryFailure = { AppLog.put("查询下载状态失败，稍后重试", it) }
)

/**
 * 下载任务状态容器，通过存储回调隔离持久化依赖，便于验证进程重建后的恢复行为。
 * 所有读写使用同一把锁，避免服务更新与页面查询、清理交错覆盖历史。
 * 仅任务增删和状态/来源变更写入存储，进度轮询不重复写盘。
 */
open class DownloadTaskState(
    readHistory: () -> List<DownloadTask> = { emptyList() },
    private val saveHistory: (List<DownloadTask>) -> Unit = {},
    private val readSystemStatus: (Long) -> DownloadStatus? = ::querySystemDownloadStatus,
    private val removeSystemDownload: (Long) -> Unit = { downloadManager.remove(it) },
    private val onQueryFailure: (Exception?) -> Unit = {}
) {
    private val taskMap = readHistory().associateByTo(mutableMapOf()) { it.id }
    private val _tasks = MutableStateFlow(taskMap.values.sortedByDescending { it.startTime })
    val tasks: StateFlow<List<DownloadTask>> = _tasks.asStateFlow()
    private val lastDownloadedMap = mutableMapOf<Long, Long>()
    private val missing = mutableMapOf<Long, MissingDownload>()
    private var queryFailed = false

    private class MissingDownload(var lastCheck: Long, var checks: Int = 1)

    /** 添加并保存任务，确保下载在页面或应用关闭后仍可恢复。 */
    @Synchronized
    fun addTask(
        id: Long,
        url: String,
        fileName: String,
        notificationId: Int,
        sourceUrl: String = "",
        downloadUrl: String = ""
    ) {
        taskMap[id] = DownloadTask(
            id = id,
            url = url,
            fileName = fileName,
            notificationId = notificationId,
            startTime = System.currentTimeMillis(),
            sourceUrl = sourceUrl,
            downloadUrl = downloadUrl
        )
        missing.remove(id)
        lastDownloadedMap.remove(id)
        updateFlow(persist = true)
    }

    /** 更新状态与进度；终态保存最终字节数，速度只保留在当前进程。 */
    @Synchronized
    fun updateTask(
        id: Long,
        status: DownloadStatus,
        progress: Int = 0,
        totalSize: Long = 0L,
        downloadedSize: Long = 0L,
        sourceUrl: String? = null,
        downloadUrl: String? = null
    ) {
        missing.remove(id)
        taskMap[id]?.let { existing ->
            val lastDownloaded = lastDownloadedMap[id] ?: 0L
            val speed = if (status == DownloadStatus.RUNNING && downloadedSize > lastDownloaded) {
                downloadedSize - lastDownloaded
            } else if (status == DownloadStatus.RUNNING) {
                existing.speed
            } else {
                0L
            }
            lastDownloadedMap[id] = downloadedSize
            val updated = existing.copy(
                status = status,
                progress = progress,
                totalSize = totalSize,
                downloadedSize = downloadedSize,
                speed = speed,
                sourceUrl = sourceUrl ?: existing.sourceUrl,
                downloadUrl = downloadUrl ?: existing.downloadUrl
            )
            taskMap[id] = updated
            updateFlow(persist = existing.status != status ||
                existing.sourceUrl != updated.sourceUrl || existing.downloadUrl != updated.downloadUrl)
        }
    }

    /** 只移除历史记录，不删除已下载文件。 */
    @Synchronized
    fun removeTask(id: Long) = removeTasks(listOf(id))

    /** 批量移除历史时只保存一次，避免逐条重写整份记录。 */
    @Synchronized
    fun removeTasks(ids: Collection<Long>) {
        var changed = false
        ids.forEach { id ->
            if (taskMap.remove(id) != null) changed = true
            lastDownloadedMap.remove(id)
            missing.remove(id)
        }
        if (changed) updateFlow(persist = true)
    }

    @Synchronized
    fun getTask(id: Long): DownloadTask? = taskMap[id]

    @Synchronized
    fun getAllTasks(): List<DownloadTask> = taskMap.values.toList()

    @Synchronized
    fun hasTask(url: String): Boolean = taskMap.values.any { it.url == url }

    /** 清空历史记录，不删除已下载文件。 */
    @Synchronized
    fun clear() {
        taskMap.clear()
        lastDownloadedMap.clear()
        missing.clear()
        updateFlow(persist = true)
    }

    private fun updateFlow(persist: Boolean) {
        val snapshot = taskMap.values.sortedByDescending { it.startTime }
        if (persist) saveHistory(snapshot.map { it.copy(speed = 0L) })
        _tasks.value = snapshot
    }

    /**
     * 取消未完成下载；完成记录仅移除历史，避免系统同时删除文件。
     * @param onlyIfActive 通知划除只取消活跃任务，保留已完成或失败的历史。
     * @return 是否移除了任务；终态通知划除返回 false。
     */
    @Synchronized
    fun cancelDownload(id: Long, onlyIfActive: Boolean = false): Boolean {
        val savedStatus = taskMap[id]?.status
        val systemStatus = if (savedStatus == DownloadStatus.SUCCESSFUL) null else readSystemStatus(id)
        // 页面和服务轮询有先后，进程退出期间系统也可能已经完成下载。
        val status = if (savedStatus == DownloadStatus.SUCCESSFUL) {
            savedStatus
        } else {
            systemStatus ?: savedStatus
        }
        if (onlyIfActive && (status == DownloadStatus.SUCCESSFUL || status == DownloadStatus.FAILED)) {
            return false
        }
        if (status != DownloadStatus.SUCCESSFUL &&
            !(savedStatus == DownloadStatus.FAILED && systemStatus == null)
        ) {
            removeSystemDownload(id)
        }
        removeTask(id)
        return true
    }

    /** 移除旧任务后重新启动下载。 */
    @Synchronized
    fun retryDownload(context: android.content.Context, id: Long) {
        val task = taskMap[id] ?: return
        cancelDownload(id)
        Download.start(context, task.url, task.fileName, task.sourceUrl.ifEmpty { null })
    }

    /**
     * 根据系统状态刷新记录，包括应用未运行期间完成的任务。
     * 系统查询为空时仍返回本地历史，防止系统清理记录后页面显示为空。
     */
    @Synchronized
    fun queryAllTaskStatus(): List<DownloadTask> {
        if (taskMap.isEmpty()) return emptyList()
        pollDownloads(taskMap.keys.toSet())
        return getAllTasks()
    }

    /**
     * 服务和管理页共用同一批次的查询与状态更新，只返回本轮可确认的任务。
     * 整个游标读取成功后才能判定缺行；异常或 null 游标中断连续缺失，不能据此结束下载。
     */
    @Synchronized
    internal fun pollDownloads(
        activeIds: Set<Long>,
        nowMillis: Long = System.nanoTime() / 1_000_000L,
        query: (Set<Long>) -> Map<Long, DownloadSnapshot>? = ::querySystemDownloads
    ): Map<Long, DownloadSnapshot> {
        if (activeIds.isEmpty()) return emptyMap()
        var failure: Exception? = null
        val snapshots = try {
            query(activeIds)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            failure = error
            null
        }
        if (snapshots == null) {
            activeIds.forEach { missing.remove(it) }
            if (!queryFailed) onQueryFailure(failure)
            queryFailed = true
            return emptyMap()
        }
        queryFailed = false

        val resolved = mutableMapOf<Long, DownloadSnapshot>()
        for (id in activeIds) {
            val snapshot = snapshots[id]
            if (snapshot != null) {
                updateTask(
                    id,
                    snapshot.status ?: DownloadStatus.PENDING,
                    DownloadProgress.calculate(snapshot.downloadedSize, snapshot.totalSize),
                    snapshot.totalSize,
                    snapshot.downloadedSize
                )
                resolved[id] = snapshot
            } else {
                resolved[id] = resolveMissing(id, nowMillis) ?: continue
            }
        }
        return resolved
    }

    /**
     * 页面刷新、入队和完成广播可能同时触发查询，每秒最多计一次，连续三次缺失才解锁重试。
     * 只改变旧 ID 的本地状态，不删除系统文件，也不重建用户已清除的历史。
     */
    private fun resolveMissing(id: Long, nowMillis: Long): DownloadSnapshot? {
        val task = taskMap[id]
        if (task != null && !task.status.isInProgress) {
            return DownloadSnapshot(task.status, task.totalSize, task.downloadedSize)
        }
        val gap = missing.getOrPut(id) { MissingDownload(nowMillis) }
        if (nowMillis - gap.lastCheck < DownloadPollingPolicy.MISSING_CHECK_INTERVAL_MS) return null
        gap.lastCheck = nowMillis
        if (++gap.checks < DownloadPollingPolicy.MISSING_CHECKS) return null

        val total = task?.totalSize ?: 0L
        val downloaded = task?.downloadedSize ?: 0L
        updateTask(id, DownloadStatus.FAILED, task?.progress ?: 0, total, downloaded)
        return DownloadSnapshot(DownloadStatus.FAILED, total, downloaded)
    }
}

/** 一条系统查询结果；未知状态仍代表任务存在，服务通知按未知状态展示。 */
internal data class DownloadSnapshot(
    val status: DownloadStatus?,
    val totalSize: Long,
    val downloadedSize: Long
)

private fun querySystemDownloads(ids: Set<Long>): Map<Long, DownloadSnapshot>? {
    val result = mutableMapOf<Long, DownloadSnapshot>()
    val query = DownloadManager.Query().setFilterById(*ids.toLongArray())
    val rows = downloadManager.query(query) ?: return null
    rows.use { cursor ->
        if (!cursor.moveToFirst()) return result
        val idIndex = cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_ID)
        val progressIndex = cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR)
        val fileSizeIndex = cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES)
        val statusIndex = cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)
        do {
            result[cursor.getLong(idIndex)] = DownloadSnapshot(
                status = downloadStatus(cursor.getInt(statusIndex)),
                totalSize = cursor.getLong(fileSizeIndex),
                downloadedSize = cursor.getLong(progressIndex)
            )
        } while (cursor.moveToNext())
    }
    return result
}

/** 移除任务前核对系统状态，避免用过期的内存状态删除已完成文件。 */
private fun querySystemDownloadStatus(id: Long): DownloadStatus? {
    val query = DownloadManager.Query().setFilterById(id)
    downloadManager.query(query).use { cursor ->
        if (!cursor.moveToFirst()) return null
        return downloadStatus(cursor.getInt(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)))
    }
}

private fun downloadStatus(status: Int): DownloadStatus? = when (status) {
    DownloadManager.STATUS_PAUSED -> DownloadStatus.PAUSED
    DownloadManager.STATUS_PENDING -> DownloadStatus.PENDING
    DownloadManager.STATUS_RUNNING -> DownloadStatus.RUNNING
    DownloadManager.STATUS_SUCCESSFUL -> DownloadStatus.SUCCESSFUL
    DownloadManager.STATUS_FAILED -> DownloadStatus.FAILED
    else -> null
}
