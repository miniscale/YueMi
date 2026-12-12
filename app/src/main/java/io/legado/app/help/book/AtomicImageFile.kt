package io.legado.app.help.book

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING

/** 先完整写入同目录临时文件，再原子发布，读者始终只能看到完整的旧图或新图。 */
internal object AtomicImageFile {
    /** 输入流由调用方关闭；写入或发布失败时保留旧文件，且不退回原地复制。 */
    fun write(target: File, input: InputStream) {
        val parent = target.absoluteFile.parentFile ?: throw IOException("图片缓存缺少父目录")
        if (!parent.isDirectory && !parent.mkdirs()) throw IOException("无法创建图片缓存目录: $parent")
        val staging = File.createTempFile(".image-", ".tmp", parent)
        try {
            staging.outputStream().use { input.copyTo(it) }
            Files.move(staging.toPath(), target.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
        } finally {
            staging.delete()
        }
    }
}
