package io.legado.app.ui.widget.components.image

import java.io.Closeable
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * 标识一次原生显示会话，即使生命周期重启后重新打开相同路径的文件，也视为不同会话。
 * 有意使用引用相等判断，避免 Compose 保留已彻底释放的解码器。
 */
internal class AppImagePreviewSession(val file: File, val animated: Boolean) {
    // onRelease 只分离视图；须等加载器排空原生读取器后才能释放文件所有权。
    var viewer: AppTiledImageView? = null
    var animatedViewer: AppAnimatedImageView? = null
}

/** 表示借用的原图，或由会话持有的链接/快照；关闭时不会删除借用文件。 */
internal class ImagePreviewFileLease(
    val file: File,
    private val dispose: () -> Unit = {},
) : Closeable {
    private val closed = AtomicBoolean(false)

    override fun close() {
        if (closed.compareAndSet(false, true)) dispose()
    }
}

/** 删除链接或清除产生该文件的请求前，必须先终止原生读取器。 */
internal suspend fun <T> withImagePreviewLease(
    lease: ImagePreviewFileLease,
    releaseReaders: suspend () -> Unit,
    block: suspend (File) -> T,
): T = try {
    block(lease.file)
} finally {
    withContext(NonCancellable) {
        try { releaseReaders() } finally {
            withContext(Dispatchers.IO) { lease.close() }
        }
    }
}

/**
 * 将缓存字节固定到会话持有的路径；[link] 成功时无需复制。
 *
 * 应在 IO 线程调用，且目标文件必须已归调用方的租约所有。[link] 仅在无法创建硬链接时返回 false；
 * 随后通过可取消的流式复制回退，并保留原始字节。即使本函数在发布文件前抛出异常，调用方也必须关闭租约。
 */
internal suspend fun pinImagePreviewFile(
    original: File,
    destination: File,
    link: (File, File) -> Boolean,
) {
    currentCoroutineContext().ensureActive()
    check(destination.delete() || !destination.exists())
    if (link(original, destination)) return
    currentCoroutineContext().ensureActive()
    original.inputStream().use { input ->
        destination.outputStream().use { output ->
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            while (true) {
                currentCoroutineContext().ensureActive()
                val count = input.read(buffer)
                if (count < 0) break
                output.write(buffer, 0, count)
            }
        }
    }
}

internal enum class ImagePreviewSourceKind { NETWORK, DATA, CONTENT, FILE_URI, LOCAL }

/** 分类来源时不解析书源规则后缀，也不丢失 URI 中经过编码的字符。 */
internal fun imagePreviewSourceKind(source: String): ImagePreviewSourceKind = when {
    source.startsWith("https://", true) || source.startsWith("http://", true) -> ImagePreviewSourceKind.NETWORK
    source.startsWith("data:", true) -> ImagePreviewSourceKind.DATA
    source.startsWith("content://", true) -> ImagePreviewSourceKind.CONTENT
    source.startsWith("file://", true) -> ImagePreviewSourceKind.FILE_URI
    else -> ImagePreviewSourceKind.LOCAL
}
