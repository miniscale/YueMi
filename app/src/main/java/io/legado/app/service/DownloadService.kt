package io.legado.app.service

import android.annotation.SuppressLint
import android.app.DownloadManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.Environment
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import io.legado.app.R
import io.legado.app.base.BaseService
import io.legado.app.constant.AppConst
import io.legado.app.constant.AppLog
import io.legado.app.constant.IntentAction
import io.legado.app.constant.NotificationId
import io.legado.app.model.Download
import io.legado.app.utils.IntentType
import io.legado.app.utils.openFileUri
import io.legado.app.utils.servicePendingIntent
import io.legado.app.utils.toastOnUi
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import splitties.init.appCtx
import java.lang.ref.WeakReference
import splitties.systemservices.downloadManager
import splitties.systemservices.notificationManager

/**
 * 下载文件
 */
class DownloadService : BaseService() {
    private val groupKey = "${appCtx.packageName}.download"
    private val downloads = hashMapOf<Long, DownloadInfo>()
    private val completeDownloads = hashSetOf<Long>()
    private val failedDownloads = hashSetOf<Long>()
    private var nextNotificationId = NotificationId.Download
    private var upStateJob: Job? = null
    private val downloadReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (!queryState()) {
                upStateJob?.cancel()
                upStateJob = null
            }
        }
    }

    companion object {
        @Volatile
        private var activeService = WeakReference<DownloadService>(null)

        fun getAllTasks(): List<DownloadTask> = DownloadState.getAllTasks()
        fun getTasksFlow() = DownloadState.tasks
        fun cancelDownload(id: Long) {
            val service = activeService.get()
            if (service != null && service.hasDownload(id)) {
                service.removeDownload(id)
            } else {
                val task = DownloadState.getTask(id)
                DownloadState.cancelDownload(id)
                task?.let { notificationManager.cancel(it.notificationId) }
            }
        }

        fun retryDownload(context: Context, id: Long) {
            val task = DownloadState.getTask(id) ?: return
            cancelDownload(id)
            Download.start(context, task.url, task.fileName, task.sourceUrl.ifEmpty { null })
        }

        /** 清除已完成任务的通知与服务内存状态，但保留下载文件。 */
        fun clearCompletedTasks(tasks: List<DownloadTask>) {
            val service = activeService.get()
            if (service != null) {
                service.removeCompletedTasks(tasks)
            } else {
                tasks.forEach { notificationManager.cancel(it.notificationId) }
            }
        }

        fun clearAllTasks() = DownloadState.clear()
    }

    @SuppressLint("UnspecifiedRegisterReceiverFlag")
    override fun onCreate() {
        super.onCreate()
        activeService = WeakReference(this)
        nextNotificationId = DownloadState.getAllTasks().maxOfOrNull { it.notificationId }
            ?.let { maxOf(NotificationId.Download, it + 1) } ?: NotificationId.Download
        ContextCompat.registerReceiver(
            this,
            downloadReceiver,
            IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE),
            ContextCompat.RECEIVER_EXPORTED
        )
    }

    override fun onDestroy() {
        super.onDestroy()
        if (activeService.get() === this) {
            activeService = WeakReference(null)
        }
        unregisterReceiver(downloadReceiver)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            IntentAction.start -> startDownload(
                intent.getStringExtra("url"),
                intent.getStringExtra("fileName"),
                intent.getStringExtra("sourceUrl")
            )

            IntentAction.play -> {
                val id = intent.getLongExtra("downloadId", 0)
                val task = DownloadState.getTask(id)
                if (completeDownloads.contains(id) || task?.status == DownloadStatus.SUCCESSFUL) {
                    openDownload(id, task?.fileName ?: downloads[id]?.fileName)
                } else {
                    toastOnUi("未完成,下载的文件夹Download")
                }
            }

            IntentAction.stop -> {
                val downloadId = intent.getLongExtra("downloadId", 0)
                // 兼容已发出的通知，移除前还要核对进程退出期间变化的系统状态。
                removeDownload(downloadId, onlyIfActive = true)
            }
        }
        return super.onStartCommand(intent, flags, startId)
    }

    /**
     * 开始下载
     */
    @Synchronized
    private fun startDownload(url: String?, fileName: String?, sourceUrl: String?) {
        if (url == null || fileName == null) {
            if (downloads.isEmpty()) {
                stopSelf()
            }
            return
        }
        if (downloads.any { (id, download) ->
                download.url == url && id !in completeDownloads && id !in failedDownloads
            }
        ) {
            toastOnUi("已在下载列表")
            return
        }
        kotlin.runCatching {
            // 指定下载地址
            val request = DownloadManager.Request(Uri.parse(url))
            // 设置通知
            request.setNotificationVisibility(DownloadManager.Request.VISIBILITY_HIDDEN)
            // 设置下载文件保存的路径和文件名
            request.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, fileName)
            // 添加一个下载任务
            val downloadId = downloadManager.enqueue(request)
            val notificationId = nextNotificationId++
            downloads[downloadId] = DownloadInfo(url, fileName, notificationId)
            DownloadState.addTask(
                downloadId, url, fileName, notificationId,
                sourceUrl = sourceUrl ?: "",
                downloadUrl = url
            )
            AppLog.put("📥开始下载: $fileName\nURL: $url")
            if (queryState() && upStateJob?.isActive != true && hasNonTerminalDownloads()) {
                checkDownloadState()
            }
        }.onFailure {
            it.printStackTrace()
            val msg = when (it) {
                is SecurityException -> "下载出错,没有存储权限"
                else -> "下载出错,${it.localizedMessage}"
            }
            toastOnUi(msg)
            AppLog.put(msg, it)
        }
    }

    /**
     * 取消下载
     */
    @Synchronized
    private fun hasDownload(downloadId: Long): Boolean = downloadId in downloads

    @Synchronized
    private fun removeDownload(downloadId: Long, onlyIfActive: Boolean = false) {
        if (!DownloadState.cancelDownload(downloadId, onlyIfActive)) {
            if (downloads.isEmpty()) stopSelf()
            return
        }
        val info = downloads.remove(downloadId)
        completeDownloads.remove(downloadId)
        failedDownloads.remove(downloadId)
        info?.let { notificationManager.cancel(it.notificationId) }
        if (downloads.isEmpty()) {
            upStateJob?.cancel()
            upStateJob = null
            stopSelf()
        } else if (!hasNonTerminalDownloads()) {
            upStateJob?.cancel()
            upStateJob = null
        }
    }

    /**
     * 从服务追踪集合移除已完成项，避免轮询再次发布通知；不调用 DownloadManager.remove，
     * 因为成功任务对应的文件仍由用户保留。
     */
    @Synchronized
    private fun removeCompletedTasks(tasks: List<DownloadTask>) {
        tasks.forEach { task ->
            downloads.remove(task.id)
            completeDownloads.remove(task.id)
            failedDownloads.remove(task.id)
            notificationManager.cancel(task.notificationId)
        }
        if (downloads.isEmpty()) {
            upStateJob?.cancel()
            upStateJob = null
            stopSelf()
        } else if (!hasNonTerminalDownloads()) {
            upStateJob?.cancel()
            upStateJob = null
        }
    }

    /**
     * 下载成功
     */
    @Synchronized
    private fun successDownload(downloadId: Long) {
        if (!completeDownloads.contains(downloadId)) {
            completeDownloads.add(downloadId)
            val fileName = downloads[downloadId]?.fileName
            AppLog.put("✅下载完成: $fileName")
            openDownload(downloadId, fileName)
        }
    }

    private fun hasNonTerminalDownloads(): Boolean {
        return downloads.keys.any { id ->
            id !in completeDownloads && id !in failedDownloads
        }
    }

    private fun checkDownloadState() {
        if (upStateJob?.isActive == true) return
        val job = lifecycleScope.launch(start = CoroutineStart.LAZY) {
            while (isActive && queryState()) {
                if (!hasNonTerminalDownloads()) break
                delay(1000)
            }
        }
        upStateJob = job
        job.start()
    }

    /**
     * 查询下载进度
     */
    @Synchronized
    private fun queryState(): Boolean {
        if (downloads.isEmpty()) {
            stopSelf()
            return false
        }
        val trackedIds = downloads.keys.filterTo(mutableSetOf()) { id ->
            id !in completeDownloads && id !in failedDownloads
        }
        if (trackedIds.isEmpty()) return false
        val query = DownloadManager.Query()
        query.setFilterById(*trackedIds.toLongArray())
        val observedIds = mutableSetOf<Long>()
        downloadManager.query(query).use { cursor ->
            if (cursor.moveToFirst()) {
                val idIndex = cursor.getColumnIndex(DownloadManager.COLUMN_ID)
                val progressIndex =
                    cursor.getColumnIndex(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR)
                val fileSizeIndex = cursor.getColumnIndex(DownloadManager.COLUMN_TOTAL_SIZE_BYTES)
                val statusIndex = cursor.getColumnIndex(DownloadManager.COLUMN_STATUS)
                do {
                    val id = cursor.getLong(idIndex)
                    observedIds.add(id)
                    val progress = cursor.getLong(progressIndex)
                    val max = cursor.getLong(fileSizeIndex)
                    val statusInt = cursor.getInt(statusIndex)
                    val alreadyReportedTerminal = when (statusInt) {
                        DownloadManager.STATUS_SUCCESSFUL -> id in completeDownloads
                        DownloadManager.STATUS_FAILED -> id in failedDownloads
                        else -> false
                    }
                    val status = when (statusInt) {
                        DownloadManager.STATUS_PAUSED -> getString(R.string.pause)
                        DownloadManager.STATUS_PENDING -> getString(R.string.wait_download)
                        DownloadManager.STATUS_RUNNING -> getString(R.string.downloading)
                        DownloadManager.STATUS_SUCCESSFUL -> {
                            successDownload(id)
                            getString(R.string.download_success)
                        }
                        DownloadManager.STATUS_FAILED -> {
                            if (!failedDownloads.contains(id)) {
                                failedDownloads.add(id)
                                val failedFileName = downloads[id]?.fileName
                                AppLog.put("❌下载失败: $failedFileName")
                            }
                            getString(R.string.download_error)
                        }
                        else -> getString(R.string.unknown_state)
                    }
                    val dlStatus = when (statusInt) {
                        DownloadManager.STATUS_PAUSED -> DownloadStatus.PAUSED
                        DownloadManager.STATUS_PENDING -> DownloadStatus.PENDING
                        DownloadManager.STATUS_RUNNING -> DownloadStatus.RUNNING
                        DownloadManager.STATUS_SUCCESSFUL -> DownloadStatus.SUCCESSFUL
                        DownloadManager.STATUS_FAILED -> DownloadStatus.FAILED
                        else -> DownloadStatus.PENDING
                    }
                    val progressPercent = DownloadProgress.calculate(progress, max)
                    DownloadState.updateTask(id, dlStatus, progressPercent, max, progress)
                    if (!alreadyReportedTerminal) {
                        downloads[id]?.let { downloadInfo ->
                            upDownloadNotification(
                                id,
                                downloadInfo.notificationId,
                                "${downloadInfo.fileName} $status",
                                max,
                                progress,
                                downloadInfo.startTime,
                                dlStatus
                            )
                        }
                    }
                } while (cursor.moveToNext())
            }
        }
        return !DownloadPollingPolicy.allTrackedDownloadsTerminal(
            activeIds = trackedIds,
            observedIds = observedIds,
            terminalIds = completeDownloads + failedDownloads
        )
    }

    /**
     * 打开下载文件
     */
    private fun openDownload(downloadId: Long, fileName: String?) {
        kotlin.runCatching {
            downloadManager.getUriForDownloadedFile(downloadId)?.let { uri ->
                val type = IntentType.from(fileName)
                openFileUri(uri, type)
            }
        }.onFailure {
            AppLog.put("打开下载文件${fileName}出错", it)
        }
    }

    override fun startForegroundNotification() {
        val notification = NotificationCompat.Builder(this, AppConst.channelIdDownload)
            .setSmallIcon(R.drawable.ic_download)
            .setSubText(getString(R.string.action_download))
            .setGroup(groupKey)
            .setGroupSummary(true)
            .setOngoing(true)
            .build()
        startForeground(NotificationId.DownloadService, notification)
    }

    /**
     * 更新通知
     */
    private fun upDownloadNotification(
        downloadId: Long,
        notificationId: Int,
        content: String,
        max: Long,
        progress: Long,
        startTime: Long,
        status: DownloadStatus
    ) {
        val notificationBuilder = NotificationCompat.Builder(this, AppConst.channelIdDownload)
            .setSmallIcon(R.drawable.ic_download)
            .setSubText(getString(R.string.action_download))
            .setContentTitle(content)
            .setOnlyAlertOnce(true)
            .setContentIntent(
                servicePendingIntent<DownloadService>(IntentAction.play, downloadId.toInt()) {
                    putExtra("downloadId", downloadId)
                }
            )
            .setDeleteIntent(
                if (status == DownloadStatus.SUCCESSFUL || status == DownloadStatus.FAILED) {
                    null
                } else {
                    servicePendingIntent<DownloadService>(IntentAction.stop, downloadId.toInt()) {
                        putExtra("downloadId", downloadId)
                    }
                }
            )
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setGroup(groupKey)
            .setWhen(startTime)
        if (max > 0L && progress < max) {
            notificationBuilder.setProgress(100, DownloadProgress.calculate(progress, max), false)
        }
        notificationManager.notify(notificationId, notificationBuilder.build())
    }

    private data class DownloadInfo(
        val url: String,
        val fileName: String,
        val notificationId: Int,
        val startTime: Long = System.currentTimeMillis()
    )

}

internal object DownloadPollingPolicy {
    fun allTrackedDownloadsTerminal(
        activeIds: Set<Long>,
        observedIds: Set<Long>,
        terminalIds: Set<Long>
    ): Boolean {
        return activeIds.isNotEmpty() && activeIds.all { id ->
            id in observedIds && id in terminalIds
        }
    }
}
