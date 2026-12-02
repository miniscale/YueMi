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
 * Identity of one native presentation, even when a lifecycle restart reopens the same file path.
 * Deliberately uses reference equality so Compose cannot retain a terminally released decoder.
 */
internal class AppImagePreviewSession(val file: File, val animated: Boolean) {
    // onRelease detaches only; keep ownership until the loader has drained native readers.
    var viewer: AppTiledImageView? = null
    var animatedViewer: AppAnimatedImageView? = null
}

/** A borrowed original, or a session-owned link/snapshot. Closing never deletes borrowed files. */
internal class ImagePreviewFileLease(
    val file: File,
    private val dispose: () -> Unit = {},
) : Closeable {
    private val closed = AtomicBoolean(false)

    override fun close() {
        if (closed.compareAndSet(false, true)) dispose()
    }
}

/** Native readers must terminate before deleting the link or clearing the producing request. */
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
 * Pins cache bytes at a session-owned path without copying when [link] succeeds.
 *
 * Call on IO with a destination already owned by the caller's lease. [link] returns false only
 * when hard links are unavailable; a cancellable streaming fallback then preserves original bytes.
 * The caller must close its lease even if this function throws before publishing the file.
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

/** Classifies without interpreting source-rule suffixes or losing encoded URI characters. */
internal fun imagePreviewSourceKind(source: String): ImagePreviewSourceKind = when {
    source.startsWith("https://", true) || source.startsWith("http://", true) -> ImagePreviewSourceKind.NETWORK
    source.startsWith("data:", true) -> ImagePreviewSourceKind.DATA
    source.startsWith("content://", true) -> ImagePreviewSourceKind.CONTENT
    source.startsWith("file://", true) -> ImagePreviewSourceKind.FILE_URI
    else -> ImagePreviewSourceKind.LOCAL
}
