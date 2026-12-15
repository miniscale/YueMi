package io.legado.app.help.book

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

internal fun File.usableChapter() = isFile && canRead() && length() > 0

/** 同目录写完再替换，避免中途断写的非空文件被下次下载当成完整章节。 */
internal fun File.commitChapter(write: (File) -> Unit) {
    val directory = requireNotNull(parentFile)
    directory.mkdirs()
    val temp = File.createTempFile("chapter-", ".part", directory)
    try {
        write(temp)
        if (!temp.usableChapter()) throw IOException("章节未写入")
        Files.move(temp.toPath(), toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    } catch (error: Throwable) {
        runCatching { Files.deleteIfExists(temp.toPath()) }.onFailure(error::addSuppressed)
        throw error
    }
}
