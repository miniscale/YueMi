package io.legado.app.service

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import io.legado.app.constant.AppLog
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING

/** 非流式朗读文件缓存的原子写入边界。 */
internal object HttpReadAloudFileCache {

    fun isReusable(file: File): Boolean = file.isFile && file.length() > 0L

    /**
     * 先写入目标目录中的临时文件，完整复制并关闭输入流后再发布。
     * [publish] 必须原子发布或抛错；默认要求文件系统支持原子移动，不回退到原地覆盖。
     */
    suspend fun writeAtomically(
        target: File,
        inputStream: InputStream,
        deleteTemporary: (File) -> Boolean = File::delete,
        onCleanupFailure: (File) -> Unit = { file ->
            AppLog.put("无法清理朗读音频暂存文件: ${file.path}")
        },
        publish: (temporary: File, target: File) -> Boolean = { temporary, destination ->
            Files.move(temporary.toPath(), destination.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
            true
        },
    ): File {
        var temporary: File? = null
        try {
            val staging = inputStream.use { input ->
                val directory = target.parentFile ?: throw IOException("朗读缓存目标没有父目录")
                if (!directory.exists() && !directory.mkdirs()) {
                    throw IOException("无法创建朗读缓存目录")
                }
                if (!directory.isDirectory) throw IOException("朗读缓存父路径不是目录")

                val staging = File.createTempFile("http-tts-", ".part", directory)
                temporary = staging
                FileOutputStream(staging).use { output ->
                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val count = input.read(buffer)
                        if (count < 0) break
                        if (count > 0) output.write(buffer, 0, count)
                    }
                }
                staging
            }

            // use 块结束时输入流和文件输出流都已关闭，之后才允许发布最终路径。
            currentCoroutineContext().ensureActive()
            if (!staging.isFile || staging.length() == 0L) {
                throw IOException("朗读音频为空")
            }

            // 并发任务若已发布完整缓存，保留它，丢弃本次临时内容。
            if (isReusable(target)) return target
            if (!publish(staging, target)) {
                throw IOException("无法发布朗读缓存文件")
            }
            if (!isReusable(target)) {
                throw IOException("朗读缓存发布后文件为空")
            }
            return target
        } finally {
            temporary?.let { file ->
                // 原子发布后暂存路径已不存在，不应把正常移动误报为清理失败。
                if (file.exists() && !deleteTemporary(file)) onCleanupFailure(file)
            }
        }
    }
}
