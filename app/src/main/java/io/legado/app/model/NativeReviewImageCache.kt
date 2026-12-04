package io.legado.app.model

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File

/**
 * 每个原生来源只保留一份完整 PNG 和对应的渲染指纹，样式变化时复用同一缓存位置。
 *
 * 应在 IO 线程调用。仅在渲染成功后发布临时图片；指纹过期或缺失时重新生成。
 * 串行化发布过程，避免并发预览将图片与其他渲染指纹错误配对。
 */
internal object NativeReviewImageCache {
    private val lock = Mutex()

    /**
     * 在锁内校验缓存指纹，必要时渲染并发布 PNG。
     *
     * [render] 将临时文件作为参数，只有成功生成非空文件后才会替换缓存；渲染或发布失败会向上传递，
     * 且临时文件会在结束时清理。调用方应在 IO 线程执行。
     */
    suspend fun write(file: File, renderKey: String, render: (File) -> Unit): File = lock.withLock {
        val keyFile = File(file.path + ".native-key")
        require(renderKey.length in 1..256)
        if (file.isFile && file.length() > 0 && keyFile.isFile && keyFile.length() in 1..256 &&
            keyFile.readText() == renderKey
        ) return@withLock file
        file.parentFile?.mkdirs()
        val staging = File.createTempFile("native-review-", ".png", file.parentFile)
        try {
            render(staging)
            check(staging.length() > 0)
            // 先使旧指纹失效，确保发布中断时不会把新图片误认为旧指纹对应的有效缓存。
            check(!keyFile.exists() || keyFile.delete())
            if (!staging.renameTo(file)) {
                // 部分文件系统不能直接替换已有目标；删除旧文件后若发布失败，缺失的指纹会触发重试，
                // 不完整的图片不会被当作缓存命中。
                check(!file.exists() || file.delete())
                check(staging.renameTo(file))
            }
            keyFile.writeText(renderKey)
            file
        } finally {
            staging.delete()
        }
    }
}
