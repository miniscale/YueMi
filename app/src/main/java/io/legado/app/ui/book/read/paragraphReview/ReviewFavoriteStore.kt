package io.legado.app.ui.book.read.paragraphReview

import android.content.Context
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING

/**
 * 段评收藏的应用私有文件存储。
 *
 * 读写均为阻塞磁盘 IO，调用方应在 IO 调度器串行调用。保存先完整写入同目录临时文件并同步，
 * 再原子替换正式文件：IO 失败会抛给调用方且保留旧快照；读取遇到损坏或超限文件返回空列表。
 */
internal class ReviewFavoriteStore internal constructor(private val file: File) {
    constructor(context: Context) : this(File(context.filesDir, FILE_NAME))

    private val lock = Any()

    /** 返回文件中的有效快照；损坏条目和重复主键由 codec 收敛，不抛出解析异常。 */
    fun load(): List<ReviewFavorite> {
        synchronized(lock) {
            if (!file.isFile || file.length() > ReviewFavoriteLimits.MAX_SERIALIZED_BYTES) return emptyList()
            val raw = try {
                file.readText(Charsets.UTF_8)
            } catch (_: IOException) {
                return emptyList()
            }
            return ReviewFavoriteCodec.decode(raw)
        }
    }

    /**
     * 整体替换收藏快照。
     *
     * @throws IllegalArgumentException 快照字段无效、数量或体积超限
     * @throws IOException 无法创建目录、写入或原子发布文件
     */
    fun save(favorites: List<ReviewFavorite>) {
        synchronized(lock) {
            val bytes = ReviewFavoriteCodec.encode(favorites).toByteArray(Charsets.UTF_8)
            val parent = file.absoluteFile.parentFile ?: throw IOException("收藏文件缺少父目录")
            if (!parent.isDirectory && !parent.mkdirs() && !parent.isDirectory) {
                throw IOException("无法创建收藏目录")
            }
            val staging = File.createTempFile(".review-favorites-", ".tmp", parent)
            try {
                FileOutputStream(staging).use { output ->
                    output.write(bytes)
                    output.flush()
                    output.fd.sync()
                }
                Files.move(staging.toPath(), file.absoluteFile.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
            } finally {
                staging.delete()
            }
        }
    }

    companion object {
        internal const val FILE_NAME = "paragraph_review_favorites.json"
    }
}
