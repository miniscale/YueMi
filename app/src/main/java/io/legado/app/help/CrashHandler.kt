package io.legado.app.help

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Debug
import android.os.Looper
import android.webkit.WebSettings
import io.legado.app.constant.AppConst
import io.legado.app.constant.AppLog
import io.legado.app.exception.NoStackTraceException
import io.legado.app.help.config.AppConfig
import io.legado.app.help.config.LocalConfig
import io.legado.app.model.ReadAloud
import io.legado.app.utils.FileDoc
import io.legado.app.utils.FileUtils
import io.legado.app.utils.createFileIfNotExist
import io.legado.app.utils.createFolderReplace
import io.legado.app.utils.externalCache
import io.legado.app.utils.getFile
import io.legado.app.utils.longToastOnUiLegacy
import io.legado.app.utils.sendToClip
import io.legado.app.utils.stackTraceStr
import io.legado.app.utils.writeText
import splitties.init.appCtx
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.concurrent.TimeUnit

/**
 * 安装进程级未捕获异常处理器，记录设备信息与异常堆栈，并衔接安装前的默认处理器。
 *
 * 已识别的系统广播异常仅记入应用日志后重新进入消息循环；其余异常先停止朗读，
 * 再保存崩溃信息并委托原处理器。日志与堆转储受用户设置及存储可用性约束。
 */
class CrashHandler(val context: Context) : Thread.UncaughtExceptionHandler {

    /**
     * 安装本处理器前的默认处理器；普通崩溃处理完成后交还给它。
     */
    private var mDefaultHandler = Thread.getDefaultUncaughtExceptionHandler()

    init {
        // 保存旧处理器后再接管进程默认入口，供普通崩溃继续执行系统收尾。
        Thread.setDefaultUncaughtExceptionHandler(this)
    }

    /**
     * 分流可吸收的系统异常与普通崩溃；普通路径完成记录后调用原处理器。
     */
    override fun uncaughtException(thread: Thread, ex: Throwable) {
        if (shouldAbsorb(ex)) {
            AppLog.put("发生未捕获的异常\n${ex.localizedMessage}", ex)
            Looper.loop()
        } else {
            ReadAloud.stop(context)
            handleException(ex)
            mDefaultHandler?.uncaughtException(thread, ex)
        }
    }

    /** 仅匹配已知系统广播投递异常或特定权限错误；不把其他安全异常一并吞掉。 */
    private fun shouldAbsorb(e: Throwable): Boolean {
        return when {
            e::class.simpleName == "CannotDeliverBroadcastException" -> true
            e is SecurityException && e.message?.contains(
                "nor current process has android.permission.OBSERVE_GRANT_REVOKE_PERMISSIONS",
                true
            ) == true -> true

            else -> false
        }
    }

    /**
     * 标记本次崩溃，尝试保存日志，并按设置复制到剪贴板或在内存不足时导出堆快照。
     * 显示异常提示后等待三秒，再由外层委托默认处理器。
     */
    private fun handleException(ex: Throwable?) {
        if (ex == null) return
        LocalConfig.appCrash = true
        //保存日志文件
        saveCrashInfo2File(ex)
        //复制到剪贴板
        if (AppConfig.copyCrashLog) {
            copyCrashLogToClipboard(ex)
        }
        if ((ex is OutOfMemoryError || ex.cause is OutOfMemoryError) && AppConfig.recordHeapDump) {
            doHeapDump()
        }
        context.longToastOnUiLegacy(ex.stackTraceStr)
        Thread.sleep(3000)
    }

    /**
     * 复制崩溃日志到剪贴板
     */
    private fun copyCrashLogToClipboard(ex: Throwable) {
        kotlin.runCatching {
            context.sendToClip(generateCrashLog(ex))
        }
    }

    companion object {
        /**
         * 首次生成日志时采集设备、版本与堆上限信息，后续日志复用同一份进程内快照。
         */
        private val paramsMap by lazy {
            val map = LinkedHashMap<String, String>()
            kotlin.runCatching {
                //获取系统信息
                map["MANUFACTURER"] = Build.MANUFACTURER
                map["BRAND"] = Build.BRAND
                map["MODEL"] = Build.MODEL
                map["SDK_INT"] = Build.VERSION.SDK_INT.toString()
                map["RELEASE"] = Build.VERSION.RELEASE
                map["WebViewUserAgent"] = try {
                    WebSettings.getDefaultUserAgent(appCtx)
                } catch (e: Throwable) {
                    e.toString()
                }
                map["packageName"] = appCtx.packageName
                map["heapSize"] = Runtime.getRuntime().maxMemory().toString()
                //获取app版本信息
                AppConst.appInfo.let {
                    map["versionName"] = it.versionName
                    map["versionCode"] = it.versionCode.toString()
                }
            }
            map
        }

        /**
         * 格式化时间
         */
        @SuppressLint("SimpleDateFormat")
        private val format = SimpleDateFormat("yyyy-MM-dd-HH-mm-ss")

        /**
         * 生成崩溃日志字符串
         */
        private fun generateCrashLog(ex: Throwable): String {
            val sb = StringBuilder()
            for ((key, value) in paramsMap) {
                sb.append(key).append("=").append(value).append("\n")
            }

            val writer = StringWriter()
            val printWriter = PrintWriter(writer)
            ex.printStackTrace(printWriter)
            var cause: Throwable? = ex.cause
            while (cause != null) {
                cause.printStackTrace(printWriter)
                cause = cause.cause
            }
            printWriter.close()
            sb.append(writer.toString())
            return sb.toString()
        }

        /**
         * 日志内容和文件名准备完成后，先尝试写入备份目录；该路径的 Exception 被忽略后继续尝试外部缓存。
         * 外部缓存会先尝试删除七天前的崩溃文件，清理与写入异常由 runCatching 忽略。
         * 日志生成、时间格式化及备份路径抛出的 Error 不在捕获范围内，会向调用方传播。
         *
         * @param ex 用于生成日志内容的未捕获异常。
         */
        fun saveCrashInfo2File(ex: Throwable) {
            val crashLog = generateCrashLog(ex)
            val timestamp = System.currentTimeMillis()
            val time = format.format(Date())
            val fileName = "crash-$time-$timestamp.log"
            try {
                val backupPath = AppConfig.backupPath
                    ?: throw NoStackTraceException("备份路径未配置")
                val uri = Uri.parse(backupPath)
                val fileDoc = FileDoc.fromUri(uri, true)
                fileDoc.createFileIfNotExist(fileName, "crash")
                    .writeText(crashLog)
            } catch (_: Exception) {
            }
            kotlin.runCatching {
                appCtx.externalCacheDir?.let { rootFile ->
                    val exceedTimeMillis = System.currentTimeMillis() - TimeUnit.DAYS.toMillis(7)
                    rootFile.getFile("crash").listFiles()?.forEach {
                        if (it.lastModified() < exceedTimeMillis) {
                            it.delete()
                        }
                    }
                    FileUtils.createFileIfNotExist(rootFile, "crash", fileName)
                        .writeText(crashLog)
                }
            }
        }

        /**
         * 重建外部缓存的堆快照目录后写入 HPROF，目录中的旧内容不会保留。
         * 转储异常不会在本函数内捕获，由调用方决定如何处理。
         *
         * @param manually 仅决定文件名是否附带手动标记，不改变转储方式。
         */
        fun doHeapDump(manually: Boolean = false) {
            val heapDir = appCtx
                .externalCache
                .getFile("heapDump")
            heapDir.createFolderReplace()
            val fileName = if (manually) {
                "heap-dump-manually-${System.currentTimeMillis()}.hprof"
            } else {
                "heap-dump-${System.currentTimeMillis()}.hprof"
            }
            val heapFile = heapDir.getFile(fileName)
            val heapDumpName = heapFile.absolutePath
            Debug.dumpHprofData(heapDumpName)
        }

    }

}
