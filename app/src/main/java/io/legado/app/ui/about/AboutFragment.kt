package io.legado.app.ui.about

import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.view.View
import androidx.annotation.StringRes
import androidx.lifecycle.lifecycleScope
import androidx.preference.Preference
import androidx.preference.PreferenceFragmentCompat
import io.legado.app.R
import io.legado.app.constant.AppConst.appInfo
import io.legado.app.constant.AppLog
import io.legado.app.help.CrashHandler
import io.legado.app.help.config.AppConfig
import io.legado.app.help.coroutine.Coroutine
import io.legado.app.help.storage.BackupPublication
import io.legado.app.help.update.AppUpdate
import io.legado.app.ui.widget.dialog.TextDialog
import io.legado.app.ui.widget.dialog.WaitDialog
import io.legado.app.utils.FileDoc
import io.legado.app.utils.compress.ZipUtils
import io.legado.app.utils.createFileIfNotExist
import io.legado.app.utils.delete
import io.legado.app.utils.externalCache
import io.legado.app.utils.find
import io.legado.app.utils.list
import io.legado.app.utils.openInputStream
import io.legado.app.utils.openOutputStream
import io.legado.app.utils.openUrl
import io.legado.app.utils.sendMail
import io.legado.app.utils.sendToClip
import io.legado.app.utils.showDialogFragment
import io.legado.app.utils.toastOnUi
import kotlinx.coroutines.delay
import splitties.init.appCtx
import java.io.File
import java.nio.file.Files
import java.util.UUID

class AboutFragment : PreferenceFragmentCompat() {

    private val waitDialog by lazy {
        WaitDialog(requireContext())
    }

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        addPreferencesFromResource(R.xml.about)
        findPreference<Preference>("update_log")?.summary =
            "${getString(R.string.version)} ${appInfo.versionName}"
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        view.setBackgroundColor(Color.TRANSPARENT)
        listView.setBackgroundColor(Color.TRANSPARENT)
        listView.overScrollMode = View.OVER_SCROLL_NEVER
    }

    override fun onPreferenceTreeClick(preference: Preference): Boolean {
        when (preference.key) {
            "contributors" -> openUrl(R.string.contributors_url)
            "update_log" -> {
                showDialogFragment(TextDialog.updateLog(getString(R.string.update_log)))
            }
            "check_update" -> checkUpdate()
            "mail" -> requireContext().sendMail(getString(R.string.email))
            "license" -> showMdFile(getString(R.string.license), "LICENSE.md")
            "disclaimer" -> showMdFile(getString(R.string.disclaimer), "disclaimer.md")
            "privacyPolicy" -> showMdFile(getString(R.string.privacy_policy), "privacyPolicy.md")
            "gzGzh" -> requireContext().sendToClip(getString(R.string.legado_gzh))
            "crashLog" -> showDialogFragment<CrashLogsDialog>()
            "saveLog" -> saveLog()
            "createHeapDump" -> createHeapDump()
        }
        return super.onPreferenceTreeClick(preference)
    }

    @Suppress("SameParameterValue")
    private fun openUrl(@StringRes addressID: Int) {
        requireContext().openUrl(getString(addressID))
    }

    /**
     * 显示md文件
     */
    private fun showMdFile(title: String, fileName: String) {
        val mdText = String(requireContext().assets.open(fileName).readBytes())
        showDialogFragment(TextDialog(title, mdText, TextDialog.Mode.MD))
    }

    /**
     * 检测更新
     */
    private fun checkUpdate() {
        waitDialog.show()
        AppUpdate.gitHubUpdate.run {
            check(lifecycleScope)
                .onSuccess {
                    showDialogFragment(
                        UpdateDialog(it)
                    )
                }.onError {
                    appCtx.toastOnUi("${getString(R.string.check_update)}\n${it.localizedMessage}")
                }.onFinally {
                    waitDialog.dismiss()
                }
        }
    }


    /**
     * 加入qq群
     */
    private fun joinQQGroup(key: String): Boolean {
        val intent = Intent()
        intent.data =
            Uri.parse("mqqopensdkapi://bizAgent/qm/qr?url=http%3A%2F%2Fqm.qq.com%2Fcgi-bin%2Fqm%2Fqr%3Ffrom%3Dapp%26p%3Dandroid%26k%3D$key")
        // 此Flag可根据具体产品需要自定义，如设置，则在加群界面按返回，返回手Q主界面，不设置，按返回会返回到呼起产品界面
        // intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        kotlin.runCatching {
            startActivity(intent)
            return true
        }.onFailure {
            toastOnUi("添加失败,请手动添加")
        }
        return false
    }

    private fun saveLog() {
        Coroutine.async {
            val backupPath = AppConfig.backupPath ?: let {
                appCtx.toastOnUi("未设置备份目录")
                return@async
            }
            if (!AppConfig.recordLog) {
                appCtx.toastOnUi("未开启日志记录，请去其他设置里打开记录日志")
                delay(3000)
            }
            val doc = FileDoc.fromUri(Uri.parse(backupPath), true)
            copyLogs(doc)
            if (copyHeapDump(doc)) {
                appCtx.toastOnUi("已保存至备份目录")
            } else {
                appCtx.toastOnUi("日志已保存至备份目录，未找到堆转储文件")
            }
        }.onError {
            AppLog.put("保存日志出错\n${it.localizedMessage}", it, true)
            appCtx.toastOnUi("保存日志失败")
        }
    }

    private fun createHeapDump() {
        Coroutine.async {
            val backupPath = AppConfig.backupPath ?: let {
                appCtx.toastOnUi("未设置备份目录")
                return@async
            }
            if (!AppConfig.recordHeapDump) {
                appCtx.toastOnUi("未开启堆转储记录，请去其他设置里打开记录堆转储")
                delay(3000)
            }
            appCtx.toastOnUi("开始创建堆转储")
            System.gc()
            CrashHandler.doHeapDump(true)
            val doc = FileDoc.fromUri(Uri.parse(backupPath), true)
            if (!copyHeapDump(doc)) {
                appCtx.toastOnUi("未找到堆转储文件")
            } else {
                appCtx.toastOnUi("已保存至备份目录")
            }
        }.onError {
            AppLog.put("保存堆转储失败\n${it.localizedMessage}", it)
        }
    }

    private fun copyLogs(doc: FileDoc) {
        val cacheDir = appCtx.externalCache
        val logFiles = File(cacheDir, "logs")
        val crashFiles = File(cacheDir, "crash")
        val logcatFile = File(cacheDir, "logcat.txt")

        val zipFile = File(cacheDir, "logs.zip")
        try {
            check(dumpLogcat(logcatFile)) { "无法导出Logcat" }
            check(ZipUtils.zipFiles(arrayListOf(logFiles, crashFiles, logcatFile), zipFile)) {
                "无法创建诊断日志压缩包"
            }

            publishDiagnosticFile(doc, zipFile, "logs.zip")
        } finally {
            if (zipFile.exists() && !zipFile.delete()) {
                AppLog.put("无法清理本地诊断日志压缩包: ${zipFile.path}")
            }
        }
    }

    private fun copyHeapDump(doc: FileDoc): Boolean {
        val heapFile = FileDoc.fromFile(File(appCtx.externalCache, "heapDump")).list()
            ?.firstOrNull() ?: return false

        val localStaging = File.createTempFile("heapDump-", ".part", appCtx.externalCache)
        val stagingName = ".heapDump-${UUID.randomUUID()}.part"
        val recoveryName = "heapDump.recovery-${UUID.randomUUID()}"
        var oldMoved = false
        try {
            heapFile.openInputStream().getOrThrow().use { input ->
                localStaging.outputStream().use { output -> input.copyTo(output) }
            }

            val stagingDoc = createDiagnosticDirectory(doc, stagingName)
            publishDiagnosticFile(stagingDoc, localStaging, heapFile.name)

            doc.find("heapDump")?.let { old ->
                renameDiagnosticNode(doc, old, recoveryName)
                oldMoved = true
            }
            renameDiagnosticNodeNoReplace(doc, stagingDoc, "heapDump")

            if (oldMoved) {
                val recovery = doc.find(recoveryName)
                    ?: error("无法读取旧堆转储恢复副本")
                try {
                    deleteDiagnosticNode(recovery)
                } catch (cleanupFailure: Exception) {
                    AppLog.put("旧堆转储恢复副本清理失败，已保留恢复文件", cleanupFailure)
                }
                oldMoved = false
            }
        } catch (failure: Exception) {
            // SAF provider 可能在返回失败前已完成重命名，按实际名称检查以尽量恢复旧目录。
            val recovery = doc.find(recoveryName)
            if ((oldMoved || recovery != null) && doc.find("heapDump") == null && recovery != null) {
                try {
                    renameDiagnosticNode(doc, recovery, "heapDump")
                    oldMoved = false
                } catch (restoreFailure: Exception) {
                    failure.addSuppressed(restoreFailure)
                }
            }
            throw failure
        } finally {
            try {
                if (localStaging.exists() && !localStaging.delete()) {
                    AppLog.put("无法清理本地堆转储暂存文件: ${localStaging.path}")
                }
            } catch (cleanupFailure: Exception) {
                AppLog.put("无法清理本地堆转储暂存文件: ${localStaging.path}", cleanupFailure)
            }
            try {
                // 重命名已完成时只按暂存名查找，避免误删已发布目录。
                doc.find(stagingName)?.let(::deleteDiagnosticNode)
            } catch (cleanupFailure: Exception) {
                AppLog.put("无法清理堆转储目录暂存副本", cleanupFailure)
            }
        }
        return true
    }

    private fun createDiagnosticDirectory(parent: FileDoc, name: String): FileDoc {
        check(parent.find(name) == null) { "诊断目录暂存名已存在: $name" }
        val file = parent.asFile()
        if (file != null) {
            check(file.isDirectory || file.mkdirs()) { "无法创建诊断备份目录" }
            val staging = File(file, name)
            check(staging.mkdir()) { "无法创建诊断目录暂存副本" }
            return FileDoc.fromFile(staging)
        }
        val staging = parent.asDocumentFile()!!.createDirectory(name)
            ?: error("无法创建诊断目录暂存副本")
        return FileDoc.fromDocumentFile(staging)
    }

    private fun renameDiagnosticNode(parent: FileDoc, node: FileDoc, name: String): FileDoc {
        val file = node.asFile()
        if (file != null) {
            val target = File(file.parentFile, name)
            check(file.renameTo(target)) { "无法重命名诊断文件: $name" }
            return FileDoc.fromFile(target)
        }
        val document = node.asDocumentFile() ?: error("无法访问待重命名诊断文件")
        check(document.renameTo(name)) { "无法重命名诊断文件: $name" }
        return parent.find(name) ?: error("无法读取重命名后的诊断文件: $name")
    }

    private fun renameDiagnosticNodeNoReplace(parent: FileDoc, node: FileDoc, name: String): FileDoc {
        check(parent.find(name) == null) { "诊断文件目标已存在: $name" }
        return renameDiagnosticNode(parent, node, name)
    }

    private fun deleteDiagnosticNode(node: FileDoc) {
        val file = node.asFile()
        if (file != null) {
            check(file.deleteRecursively()) { "无法删除诊断文件: ${file.name}" }
            return
        }
        val document = node.asDocumentFile() ?: error("无法访问待删除诊断文件")
        check(document.delete()) { "无法删除诊断文件: ${node.name}" }
    }

    private fun publishDiagnosticFile(directory: FileDoc, source: File, name: String) {
        val store = object : BackupPublication.Store<FileDoc> {
            override fun find(name: String): FileDoc? = directory.find(name)

            override fun create(name: String): FileDoc {
                check(find(name) == null) { "诊断文件暂存名已存在: $name" }
                val file = directory.asFile()
                if (file != null) {
                    check(file.isDirectory || file.mkdirs()) { "无法创建诊断备份目录" }
                    return File(file, name).also {
                        check(it.createNewFile()) { "无法创建诊断文件暂存副本" }
                    }.let(FileDoc::fromFile)
                }
                val document = directory.asDocumentFile()!!.createFile("application/octet-stream", name)
                    ?: error("无法创建诊断文件暂存副本")
                return FileDoc.fromDocumentFile(document)
            }

            override fun read(node: FileDoc) = node.openInputStream().getOrThrow()

            override fun write(node: FileDoc) = node.openOutputStream().getOrThrow()

            override fun rename(node: FileDoc, name: String): FileDoc {
                val file = node.asFile()
                if (file != null) {
                    val target = File(file.parentFile, name)
                    check(file.renameTo(target)) { "无法发布诊断文件: $name" }
                    return FileDoc.fromFile(target)
                }
                val document = node.asDocumentFile() ?: error("无法访问待发布诊断文件")
                check(document.renameTo(name)) { "无法重命名诊断文件: $name" }
                return directory.find(name) ?: error("无法读取重命名后的诊断文件: $name")
            }

            override fun renameNoReplace(node: FileDoc, name: String): FileDoc {
                val file = node.asFile()
                if (file != null) {
                    val target = File(file.parentFile, name)
                    Files.createLink(target.toPath(), file.toPath())
                    Files.delete(file.toPath())
                    return FileDoc.fromFile(target)
                }
                check(find(name) == null) { "诊断文件目标已存在: $name" }
                return rename(node, name)
            }

            override fun delete(node: FileDoc) {
                val file = node.asFile()
                if (file != null) {
                    check(file.delete()) { "无法删除诊断文件: ${file.name}" }
                    return
                }
                val document = node.asDocumentFile() ?: error("无法访问待删除诊断文件")
                check(document.delete()) { "无法删除诊断文件: ${node.name}" }
            }
        }
        BackupPublication.publish(source, name, store) {
            AppLog.put("诊断导出旧副本清理失败，已保留恢复文件", it)
        }
    }

    private fun dumpLogcat(file: File): Boolean {
        var process: Process? = null
        try {
            process = ProcessBuilder("logcat", "-d")
                .redirectErrorStream(true)
                .start()
            file.outputStream().use {
                process.inputStream.copyTo(it)
            }
            val exitCode = process.waitFor()
            check(exitCode == 0) { "logcat退出码: $exitCode" }
            return true
        } catch (e: Exception) {
            AppLog.put("保存Logcat失败\n$e", e)
            return false
        } finally {
            process?.destroy()
        }
    }

}
