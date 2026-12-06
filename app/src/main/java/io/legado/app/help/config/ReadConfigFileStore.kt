package io.legado.app.help.config

import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/**
 * 排版和分享配置的可恢复双文件提交。仅供 ReadBookConfig 的串行 IO 临界区调用。
 * 两份暂存与旧副本均落盘后才创建日志；日志存在就回滚，删除日志才表示整批提交完成。
 * 因而进程在两个目标替换之间退出时，下次读取前仍可恢复完整旧版本。
 */
internal class ReadConfigFileStore(
    directory: File,
    private val replace: (File, File) -> Unit = { source, target ->
        if (!source.renameTo(target)) throw IOException("无法发布配置：${target.name}")
    },
    private val checkpoint: (String) -> Unit = {},
) {
    private val targets = listOf("readConfig.json", "shareReadConfig.json").map { File(directory, it) }
    private val pending = File(directory, "readConfig.pending")
    private fun staged(file: File) = File(file.path + ".new")
    private fun backup(file: File) = File(file.path + ".previous")

    /** 必须先恢复，再读取任意一个配置；恢复失败保留日志和副本以便下次重试。 */
    fun recover() {
        if (!pending.exists()) return
        targets.forEach { target ->
            val previous = backup(target)
            if (previous.exists()) {
                writeSynced(staged(target), previous.readBytes())
                publish(staged(target), target)
            } else {
                deleteChecked(target)
            }
        }
        deleteChecked(pending)
    }

    /** 失败抛出原异常；回滚也失败时将其附加，并保留恢复日志。 */
    fun save(read: String, share: String) {
        recover()
        try {
            targets.zip(listOf(read, share)).forEach { (target, content) ->
                deleteChecked(backup(target))
                writeSynced(staged(target), content.toByteArray(Charsets.UTF_8))
                if (target.exists()) writeSynced(backup(target), target.readBytes())
            }
            checkpoint("staged")
            writeSynced(pending, byteArrayOf())
            publish(staged(targets[0]), targets[0])
            checkpoint("firstPublished")
            publish(staged(targets[1]), targets[1])
            deleteChecked(pending)
        } catch (failure: Exception) {
            try {
                recover()
            } catch (recovery: Exception) {
                failure.addSuppressed(recovery)
            }
            throw failure
        }
        // 提交点之后清理失败不影响已提交的结果，残留在下一次暂存前覆盖。
        targets.forEach { backup(it).delete() }
    }

    private fun writeSynced(file: File, bytes: ByteArray) {
        FileOutputStream(file).use { output ->
            output.write(bytes)
            output.fd.sync()
        }
    }

    private fun publish(source: File, target: File) {
        // 同目录直接替换；平台若拒绝覆盖就报错并恢复，绝不先删除仍可读的目标。
        replace(source, target)
    }

    private fun deleteChecked(file: File) {
        if (file.exists() && !file.delete()) throw IOException("无法删除配置文件：${file.name}")
    }
}
