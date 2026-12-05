package io.legado.app.service

import me.ag2s.epublib.domain.EpubBook
import me.ag2s.epublib.domain.LazyResource
import me.ag2s.epublib.epub.EpubWriter
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/**
 * EPUB 导出专用的延迟资源与输出生命周期边界。
 *
 * 资源只保存打开来源的工厂，FileDoc/URI 的授权及存在性在实际写入时校验。
 * 写入失败或取消时清理本次目标；不缓存附件，也不接管已完成的其它分卷。
 */
internal object EpubExportResources {
    /** 保持 href 对应的 media type 推断，直到写 ZIP 时才打开来源。 */
    fun lazyResource(href: String, open: () -> InputStream): LazyResource =
        LazyResource({ open() }, href)

    /**
     * 写入完整 EPUB；调用方提供输出创建、失败删除及协程取消检查。
     * 删除失败附在原异常上，避免将不完整的文件报告为成功。
     */
    fun write(
        book: EpubBook,
        writer: EpubWriter = EpubWriter(),
        openOutput: () -> OutputStream,
        deleteOutput: () -> Boolean,
        checkActive: () -> Unit,
    ) {
        try {
            checkActive()
            openOutput().buffered().use { output ->
                val checkedOutput = object : OutputStream() {
                    private var failed = false

                    private fun checkBeforeWrite() {
                        if (failed) return
                        try {
                            checkActive()
                        } catch (failure: Throwable) {
                            // ZIP 收尾仍可能写出尾部，避免再次抛同一取消实例而触发自抑制异常。
                            failed = true
                            throw failure
                        }
                    }

                    override fun write(value: Int) {
                        checkBeforeWrite()
                        output.write(value)
                    }

                    override fun write(bytes: ByteArray, offset: Int, length: Int) {
                        checkBeforeWrite()
                        output.write(bytes, offset, length)
                    }

                    override fun flush() = output.flush()

                    // ZIP 关闭压缩器时只刷新；底层输出统一由外层 use 关闭一次。
                    override fun close() = flush()
                }
                writer.write(book, checkedOutput)
            }
            checkActive()
        } catch (failure: Throwable) {
            try {
                if (!deleteOutput()) {
                    throw IOException("EPUB 导出失败，未能删除不完整文件")
                }
            } catch (cleanupFailure: Throwable) {
                if (cleanupFailure !== failure) failure.addSuppressed(cleanupFailure)
            }
            throw failure
        }
    }
}
