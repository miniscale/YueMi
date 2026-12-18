package io.legado.app.help.storage

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.UUID
import java.nio.file.Files

/** 在目标目录内暂存并校验完整副本，发布失败时保留可恢复的旧归档。 */
internal object BackupPublication {
    interface Store<T> {
        fun find(name: String): T?
        fun create(name: String): T
        fun read(node: T): InputStream
        fun write(node: T): OutputStream
        fun rename(node: T, name: String): T
        /** 发布到最终名称时不得覆盖并发创建的目标。 */
        fun renameNoReplace(node: T, name: String): T = rename(node, name)
        fun delete(node: T)
    }

    class FileStore(private val directory: File) : Store<File> {
        override fun find(name: String) = File(directory, name).takeIf { it.exists() }
        override fun create(name: String) = File(directory, name).also {
            check(directory.isDirectory || directory.mkdirs()) { "无法创建备份目录" }
            check(it.createNewFile()) { "备份暂存文件已存在" }
        }
        override fun read(node: File) = node.inputStream()
        override fun write(node: File) = node.outputStream()
        override fun rename(node: File, name: String): File = File(directory, name).also {
            check(node.renameTo(it)) { "无法发布备份文件" }
        }
        override fun renameNoReplace(node: File, name: String): File = File(directory, name).also {
            // 同目录硬链接创建是“目标已存在即失败”的原子占位，随后删除暂存名。
            // 不能退回到 renameTo，否则并发创建的目标可能被静默覆盖。
            Files.createLink(it.toPath(), node.toPath())
            Files.delete(node.toPath())
        }
        override fun delete(node: File) { check(node.delete()) { "无法清理备份暂存文件" } }
    }

    /** 只在副本完整且可读后才替换目标；失败时尽力将旧目标恢复原名。 */
    fun <T> publish(
        source: File,
        name: String,
        store: Store<T>,
        onCleanupFailure: (Exception) -> Unit = {}
    ) {
        val suffix = UUID.randomUUID().toString()
        val stagedName = ".$name.$suffix.part"
        val extension = name.substringAfterLast('.', "zip")
        val previousName = "$name.recovery-$suffix.$extension"
        var staged: T? = null
        var previous: T? = null
        var oldMoved = false
        var published = false
        try {
            staged = store.create(stagedName)
            source.inputStream().use { input -> store.write(staged).use { output -> input.copyTo(output) } }
            if (!source.contentEquals(staged, store)) throw IOException("备份副本校验失败")

            val old = store.find(name)
            if (old != null) {
                previous = store.rename(old, previousName)
                oldMoved = true
            }
            store.renameNoReplace(staged, name)
            staged = null
            published = true
            if (oldMoved) {
                try {
                    store.delete(previous!!)
                    previous = null
                } catch (cleanupFailure: Exception) {
                    onCleanupFailure(cleanupFailure)
                }
            }
        } catch (failure: Exception) {
            if (!published && !oldMoved) {
                // 某些 SAF provider 可能已经完成重命名后才返回失败，按恢复名重新探测副作用。
                previous = previous ?: store.find(previousName)
                oldMoved = previous != null
            }
            if (oldMoved && !published) {
                try {
                    // 不覆盖意外出现的新目标；旧备份保留为可见的 recovery 文件。
                    if (store.find(name) == null) {
                        store.rename(previous!!, name)
                        previous = null
                    }
                } catch (restoreFailure: Exception) {
                    failure.addSuppressed(restoreFailure)
                }
            }
            throw failure
        } finally {
            staged?.let {
                try {
                    store.delete(it)
                } catch (cleanupFailure: Exception) {
                    onCleanupFailure(cleanupFailure)
                }
            }
            // 恢复失败的旧副本使用可见 recovery 名称保留，便于人工恢复。
        }
    }

    private fun <T> File.contentEquals(candidate: T, store: Store<T>): Boolean {
        val expected = digest(inputStream())
        val actual = digest(store.read(candidate))
        return MessageDigest.isEqual(expected, actual)
    }

    private fun digest(input: InputStream): ByteArray = input.use {
        val md = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        while (true) {
            val count = it.read(buffer)
            if (count < 0) break
            md.update(buffer, 0, count)
        }
        md.digest()
    }
}
