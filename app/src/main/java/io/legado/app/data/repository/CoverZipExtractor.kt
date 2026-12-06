package io.legado.app.data.repository

import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.util.zip.ZipInputStream

/**
 * 在独占暂存目录解压封面；依据实际读取量计费，连被忽略的条目也不能绕过配额。
 * 调用方负责成功后的发布；失败时清除本次全部暂存文件，不接触已有图集。
 */
internal object CoverZipExtractor {
    const val MAX_IMAGE_BYTES = 16L * 1024 * 1024
    const val MAX_TOTAL_BYTES = 128L * 1024 * 1024
    const val MAX_ENTRIES = 1000
    const val MAX_IMAGES = 200
    private val extensions = setOf("jpg", "jpeg", "png", "webp", "gif", "bmp", "heic", "heif")

    fun extract(
        input: InputStream,
        directory: File,
        validateImage: (File) -> Boolean,
        maxImageBytes: Long = MAX_IMAGE_BYTES,
        maxTotalBytes: Long = MAX_TOTAL_BYTES,
        maxEntries: Int = MAX_ENTRIES,
        maxImages: Int = MAX_IMAGES,
        checkActive: () -> Unit = {}
    ): List<File> {
        val files = arrayListOf<File>()
        var totalBytes = 0L
        var entries = 0
        try {
            ZipInputStream(input).use { zip ->
                val buffer = ByteArray(8192)
                while (true) {
                    checkActive()
                    val entry = zip.nextEntry ?: break
                    require(++entries <= maxEntries) { "ZIP条目超过上限（$maxEntries）" }
                    val extension = entry.name.substringAfterLast('.', "").lowercase()
                    val isImage = !entry.isDirectory && extension in extensions
                    if (isImage) require(files.size < maxImages) { "图片超过上限（${maxImages}张）" }
                    // 不使用归档路径，避免目录穿越及重名覆盖。
                    val target = if (isImage) File(directory, "${files.size}.$extension") else null
                    val output = target?.let { FileOutputStream(it) }
                    var entryBytes = 0L
                    try {
                        while (true) {
                            checkActive()
                            val count = zip.read(buffer)
                            if (count < 0) break
                            entryBytes += count
                            totalBytes += count
                            require(totalBytes <= maxTotalBytes) { "ZIP实际解压总量超过上限（128 MiB）" }
                            require(!isImage || entryBytes <= maxImageBytes) { "单张图片超过上限（16 MiB）" }
                            output?.write(buffer, 0, count)
                        }
                    } finally {
                        output?.close()
                    }
                    if (target != null) {
                        require(validateImage(target)) { "ZIP包含无效或不支持的图片" }
                        files.add(target)
                    }
                    zip.closeEntry()
                }
            }
            require(files.isNotEmpty()) { "zip包里没有可导入的图片" }
            return files
        } catch (error: Throwable) {
            directory.listFiles()?.forEach { it.deleteRecursively() }
            throw error
        }
    }
}
