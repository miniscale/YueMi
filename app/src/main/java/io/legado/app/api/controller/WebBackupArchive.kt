package io.legado.app.api.controller

import java.io.File
import java.io.FilterInputStream
import java.io.InputStream
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 持有一次打包的不可变归档。请求必须在加入任务时保留引用，开流后将该引用交给响应流；
 * 超时、开流失败或响应关闭时释放，后台完成且最后一个引用释放后删除归档。
 */
internal class WebBackupArchive {
    private var references = 0
    private var completed = false
    private var archive: File? = null

    @Synchronized
    fun retain() {
        check(!completed) { "不能加入已完成的备份任务" }
        references++
    }

    @Synchronized
    fun complete(file: File?) {
        check(!completed)
        archive = file
        completed = true
        cleanIfUnused()
    }

    @Synchronized
    fun release() {
        check(references > 0)
        references--
        cleanIfUnused()
    }

    /** 开流成功后调用方不得再释放原引用；开流失败则仍由调用方释放。 */
    @Synchronized
    fun openStream(): InputStream {
        check(completed && references > 0)
        val file = checkNotNull(archive) { "备份文件生成失败" }
        check(file.length() > 0) { "备份文件生成失败" }
        return object : FilterInputStream(file.inputStream()) {
            private val closed = AtomicBoolean(false)

            override fun close() {
                if (closed.compareAndSet(false, true)) {
                    try {
                        super.close()
                    } finally {
                        release()
                    }
                }
            }
        }
    }

    @Synchronized
    fun length(): Long = archive?.length() ?: 0L

    private fun cleanIfUnused() {
        if (completed && references == 0) {
            archive?.let { file ->
                check(!file.exists() || file.delete()) { "无法清理备份归档: ${file.name}" }
            }
            archive = null
        }
    }
}
