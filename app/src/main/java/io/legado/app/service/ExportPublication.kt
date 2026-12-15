package io.legado.app.service

import io.legado.app.utils.FileDoc
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** 只在同目录提交，文件系统不支持原子替换时保留旧文件并报告失败。 */
internal suspend fun publishFile(target: File, write: suspend (File) -> Unit) {
    val tmp = File.createTempFile("export-", ".part", target.absoluteFile.parentFile)
    try {
        write(tmp)
        if (tmp.length() == 0L) throw IOException("导出文件为空")
        currentCoroutineContext().ensureActive()
        Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    } catch (error: Throwable) {
        runCatching { Files.deleteIfExists(tmp.toPath()) }.onFailure(error::addSuppressed)
        throw error
    }
}

/** 文档提供器没有原子替换保证。创建新文档，由提供器解决重名，绝不打开旧件写入。 */
internal suspend fun FileDoc.publishExport(name: String, write: suspend (FileDoc) -> Unit): FileDoc {
    asFile()?.let { dir ->
        val target = File(dir, name)
        publishFile(target) { write(FileDoc.fromFile(it)) }
        return FileDoc.fromFile(target)
    }
    val parent = asDocumentFile() ?: throw IOException("导出目录不可用")
    val old = parent.findFile(name)
    val unique = if (old == null) name else name.substringBeforeLast('.') + "-${java.util.UUID.randomUUID()}." + name.substringAfterLast('.')
    val mime = if (name.endsWith(".txt")) "text/plain" else "application/epub+zip"
    val fresh = parent.createFile(mime, unique) ?: throw IOException("无法创建导出文档")
    if (fresh.uri == old?.uri) throw IOException("无法另存同名文档")
    try {
        write(FileDoc.fromDocumentFile(fresh))
        currentCoroutineContext().ensureActive()
        return FileDoc.fromDocumentFile(fresh)
    } catch (error: Throwable) {
        runCatching { if (!fresh.delete()) throw IOException("无法清理导出文档") }.onFailure(error::addSuppressed)
        throw error
    }
}
