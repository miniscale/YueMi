package io.legado.app.model

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File

/**
 * Keeps one complete PNG and one render fingerprint per native source, regardless of style changes.
 *
 * Call on IO. A temporary image is published only after rendering succeeds; stale/missing keys force
 * regeneration. Serialization prevents concurrent previews from pairing pixels with another key.
 */
internal object NativeReviewImageCache {
    private val lock = Mutex()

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
            // Invalidate first: an interrupted publish can never leave new pixels under an old key.
            check(!keyFile.exists() || keyFile.delete())
            if (!staging.renameTo(file)) {
                // Some filesystems cannot replace an existing target. The missing key forces retry
                // if publication fails after removal; partial pixels are never treated as a hit.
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
