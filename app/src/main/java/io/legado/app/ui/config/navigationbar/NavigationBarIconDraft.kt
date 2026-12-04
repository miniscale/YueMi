package io.legado.app.ui.config.navigationbar

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.UUID

/**
 * 管理一次编辑所拥有的新图标；已有配置的资产永远不在清理集合里。
 * 会话在选择器启动前捕获，取消或保存后返回的异步结果不能进入下一份草稿。
 */
internal class NavigationBarIconDraft(private val discard: (File) -> Unit = { it.delete(); Unit }) {
    var session: String? = null
        private set
    private val files = mutableSetOf<File>()

    /** 开始新选图会话；先丢弃上次会话中尚未提交的文件，再生成供异步回调用的令牌。 */
    fun begin(): String {
        finish()
        return UUID.randomUUID().toString().also { session = it }
    }

    /**
     * 接收选图异步结果。仅接受与当前会话令牌相同的文件；过期或取消后返回的文件立即交给丢弃回调。
     *
     * @return 文件归当前草稿所有时为 `true`；令牌不匹配、已调用丢弃回调时为 `false`。
     */
    fun accept(requestSession: String, file: File): Boolean {
        if (requestSession != session) {
            discard(file)
            return false
        }
        files.add(file)
        return true
    }

    private val pendingSaves = mutableSetOf<Save>()

    /** 结束选图会话，但在持久化成功前继续持有文件所有权。仅在主线程调用。 */
    fun prepareSave(retainedPaths: Set<String>): Save {
        session = null
        val save = Save(files.toSet(), retainedPaths) { completed ->
            synchronized(pendingSaves) { pendingSaves.remove(completed) }
        }
        files.clear()
        synchronized(pendingSaves) { pendingSaves.add(save) }
        return save
    }

    /** 取消当前编辑，不影响已确认、正在保存的其他快照。仅在主线程调用。 */
    fun finish() {
        session = null
        files.forEach(discard)
        files.clear()
    }

    /** 销毁宿主时取消尚未开始的保存；已开始的写入自行提交或回滚所有权。 */
    fun close() {
        finish()
        val saves = synchronized(pendingSaves) { pendingSaves.toList() }
        saves.forEach { it.cancel(discard) }
    }

    /** 文件与一份待保存快照绑定，避免 scope 取消、回调未执行时遗失清理责任。 */
    class Save internal constructor(
        private val files: Set<File>,
        private val retainedPaths: Set<String>,
        private val onFinished: (Save) -> Unit,
    ) {
        private enum class State { PENDING, WRITING, FINISHED }
        private var state = State.PENDING

        /**
         * 在 IO 线程执行同步落盘。仅 PENDING 状态能执行 [write]；重复执行或已取消时返回 `false`。
         * 成功后仅保留绝对路径在 retainedPaths 中的文件；写入抛异常（含取消）则清理全部文件，异常继续传播。
         * 已开始写入后不能提前取消清理，必须等真实写入结果确定文件所有权。
         */
        fun persist(write: () -> Unit): Boolean {
            synchronized(this) {
                if (state != State.PENDING) return false
                state = State.WRITING
            }
            var saved = false
            try {
                write()
                saved = true
                return true
            } finally {
                synchronized(this) { state = State.FINISHED }
                try {
                    files.filterNot { saved && it.absolutePath in retainedPaths }
                        .forEach { it.delete() }
                } finally {
                    onFinished(this)
                }
            }
        }

        internal fun cancel(discard: (File) -> Unit) {
            synchronized(this) {
                // 正在落盘时不能提前删除：写入可能已经提交引用，必须等实际结果。
                if (state != State.PENDING) return
                state = State.FINISHED
            }
            try {
                files.forEach(discard)
            } finally {
                onFinished(this)
            }
        }
    }
}

/**
 * 在 [directory] 中创建独立临时文件并复制选中图标，不覆盖或截断正式资产。
 * 扩展名仅接受 1–10 位 ASCII 字母或数字，否则回退为 `png`；打开或复制失败时尝试删除半写文件，再重新抛出异常。
 * 调用方须在 IO 线程执行。
 */
internal fun copyNavigationBarIcon(
    directory: File,
    extension: String,
    openInput: () -> InputStream?,
): File {
    check(directory.isDirectory || directory.mkdirs()) { "Cannot create icon directory" }
    val safeExtension = extension.takeIf { it.matches(Regex("[a-zA-Z0-9]{1,10}")) } ?: "png"
    val file = File.createTempFile("icon_", ".$safeExtension", directory)
    try {
        val input = openInput() ?: throw IOException("Cannot open selected icon")
        input.use { source -> file.outputStream().use { source.copyTo(it) } }
        return file
    } catch (error: Throwable) {
        file.delete()
        throw error
    }
}
