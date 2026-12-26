package io.legado.app.help.storage

import io.legado.app.help.book.ManagedChapterCache
import io.legado.app.utils.LogUtils
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.util.UUID

/**
 * 单本书的恢复批次。仅在缓存文件门内使用；内存只保留路径，不保留正文和图片内容。
 * 旧文件及托管目录先改为隐藏的同级恢复名，整批发布成功才清理。只补偿可捕获的失败，
 * 不保证进程被强杀时的跨文件原子性，也不参与数据库事务。
 */
internal class BookCacheRestoreBatch : Closeable {
    private class Change(val target: File, var staged: File? = null) {
        var previous: File? = null
        var installed = false
    }

    private val changes = linkedMapOf<File, Change>()

    /** 不拆散 owner、记录和完成标志，回滚时整目录归位。 */
    fun retireManaged(book: File, kind: ManagedChapterCache.Kind, name: String) {
        val entry = ManagedChapterCache.entryDirectory(book, kind, name)
        if (entry.exists()) changes.getOrPut(entry) { Change(entry) }
    }

    /** 别名也可能是另一章的恢复目标，不能撤销已经排入本批的新正文或标记。 */
    fun retireLegacy(target: File) {
        checkTarget(target)
        if (target.exists()) changes.getOrPut(target) { Change(target) }
    }

    /** 同目录写完并关闭后才允许发布。空文件是合法标记；null 表示最后选中的正文没有标记。 */
    fun stage(source: File?, target: File) {
        checkTarget(target)
        if (source == null) {
            changes[target]?.let { change ->
                change.staged?.let { Files.delete(it.toPath()) }
                change.staged = null
            }
            if (target.exists()) changes.getOrPut(target) { Change(target) }
            return
        }
        if (!source.isFile) throw IOException("备份缓存不是普通文件: $source")
        val parent = requireNotNull(target.parentFile)
        if (!parent.isDirectory && !parent.mkdirs()) throw IOException("无法创建缓存恢复目录: $parent")
        val change = changes.getOrPut(target) { Change(target) }
        val temp = change.staged ?: File.createTempFile(".restore-", ".part", parent).also { change.staged = it }
        val size = source.length()
        source.inputStream().use { input -> temp.outputStream().use { input.copyTo(it) } }
        if (temp.length() != size || source.length() != size) throw IOException("缓存副本长度不符: $source")
    }

    private fun checkTarget(target: File) {
        if (target.canonicalFile != target.absoluteFile || (target.exists() && !target.isFile)) {
            throw IOException("缓存恢复目标不是普通文件或发生重定向: $target")
        }
    }

    /** 发布失败按相反顺序补偿；补偿失败保留旧副本，并将错误附加到首个异常。 */
    fun commit(publish: (File, File) -> Unit = ::move) {
        val applied = mutableListOf<Change>()
        try {
            changes.values.forEach { change ->
                val target = change.target
                applied.add(change)
                if (target.exists()) {
                    val previous = File(target.parentFile, ".restore-${UUID.randomUUID()}.previous")
                    move(target, previous)
                    change.previous = previous
                }
                change.staged?.let { staged ->
                    publish(staged, target)
                    change.installed = true
                }
            }
        } catch (failure: Throwable) {
            applied.asReversed().forEach { change ->
                runCatching {
                    val previous = change.previous
                    if (previous != null) {
                        if (!change.installed && change.target.exists()) {
                            throw IOException("目标被占用，保留缓存恢复副本: $previous")
                        }
                        Files.move(previous.toPath(), change.target.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
                    } else if (change.installed) {
                        Files.delete(change.target.toPath())
                    }
                }.onFailure(failure::addSuppressed)
            }
            throw failure
        }
        // 提交点之后不能再回滚，否则已清掉旧副本的部分会与回滚部分混用。
        applied.forEach { change ->
            val previous = change.previous ?: return@forEach
            if (!previous.deleteRecursively()) {
                LogUtils.e("AppTag.BookCacheRestoreBatch", "无法清理缓存恢复副本: $previous")
            }
        }
    }

    private fun move(source: File, target: File) {
        if (target.exists()) throw IOException("缓存恢复目标已被占用: $target")
        Files.move(source.toPath(), target.toPath(), ATOMIC_MOVE)
    }

    override fun close() {
        var error: IOException? = null
        for (change in changes.values) {
            val staged = change.staged ?: continue
            if (change.installed) continue
            try {
                Files.deleteIfExists(staged.toPath())
            } catch (failure: IOException) {
                if (error == null) error = failure else error.addSuppressed(failure)
            }
        }
        error?.let { throw it }
    }
}

/** 从历史别名采样到提交或回滚共用文件门，不让合作读者看到正文与标记的中间状态。 */
internal fun <T> restoreCacheBatch(book: File, prepare: (BookCacheRestoreBatch) -> T): T =
    ManagedChapterCache.withLock {
        BookCacheRestoreBatch().use { batch ->
            val result = prepare(batch)
            ManagedChapterCache.invalidate(book)
            batch.commit()
            result
        }
    }
