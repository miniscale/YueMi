package io.legado.app.help.book

import java.io.File
import java.io.IOException

/**
 * 编辑书名时的同目录迁移。只使用 rename，避免复制一半后删除源文件；目标存在时拒绝覆盖。
 * 返回的补偿必须在数据库提交失败时调用；进程终止不在此内存补偿的保障范围内。
 */
object BookEditCacheMigration {
    fun move(
        source: File,
        target: File,
        release: (File) -> Unit = {},
        invalidate: (File) -> Unit = {}
    ): () -> Unit {
        if (source == target || !source.exists()) return {}
        if (source.parentFile != target.parentFile || target.exists()) {
            throw IOException("缓存目标目录已存在或不在同一目录，无法安全迁移")
        }
        release(source)
        if (!source.renameTo(target)) throw IOException("缓存目录迁移失败")
        val rollback: () -> Unit = {
            release(target)
            if (source.exists() || !target.renameTo(source)) {
                throw IOException("缓存目录恢复失败：${target.absolutePath} -> ${source.absolutePath}")
            }
            invalidate(source)
            invalidate(target)
        }
        try {
            invalidate(source)
            invalidate(target)
        } catch (failure: Throwable) {
            try {
                rollback()
            } catch (rollbackFailure: Throwable) {
                failure.addSuppressed(rollbackFailure)
            }
            throw failure
        }
        return rollback
    }
}
