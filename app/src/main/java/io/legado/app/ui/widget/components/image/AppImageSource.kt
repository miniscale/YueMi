package io.legado.app.ui.widget.components.image

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Rect
import android.graphics.drawable.Drawable
import android.os.Build
import com.bumptech.glide.Glide
import com.bumptech.glide.request.target.CustomTarget
import com.bumptech.glide.request.transition.Transition
import io.legado.app.help.glide.OkHttpModelLoader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * 宿主适配器负责定位书籍原图并为临时图片创建快照，避免控件直接依赖阅读器。
 * 两个回调都在 IO 线程运行。[snapshot] 必须写入独立字节，不能借出缓存中的 bitmap。
 */
internal class AppImagePreviewSource(
    val sourceOrigin: String? = null,
    val localFile: suspend (String) -> File? = { null },
    val snapshot: suspend (String, File) -> Boolean = { _, _ -> false },
)

/**
 * 在 [block] 执行期间持有会话所需的文件所有权。本地原图仅借用；Glide 缓存项通过硬链接固定
 * （不支持时复制），因为保留 File target 并不能阻止 Glide 磁盘 LRU 淘汰缓存文件。
 * [block] 结束或取消时，通过 [releaseReaders] 先释放原生解码器，再关闭文件租约。
 */
internal suspend fun <T> withAppImageFile(
    context: Context,
    url: String,
    source: AppImagePreviewSource? = null,
    releaseReaders: suspend () -> Unit = {},
    block: suspend (File) -> T,
): T {
    var lease: ImagePreviewFileLease? = null
    try {
        withContext(Dispatchers.IO) {
            val local = source?.localFile?.invoke(url)?.takeIf { it.isFile }
                ?: when (imagePreviewSourceKind(url)) {
                    ImagePreviewSourceKind.LOCAL -> File(url).takeIf { it.isFile }
                    ImagePreviewSourceKind.FILE_URI -> android.net.Uri.parse(url).path?.let(::File)?.takeIf { it.isFile }
                    else -> null
                }
            if (local != null) {
                lease = ImagePreviewFileLease(local)
            } else if (source != null) {
                val snapshot = File.createTempFile("image-preview-", ".png", context.cacheDir)
                lease = ImagePreviewFileLease(snapshot) { snapshot.delete() }
                if (!source.snapshot(url, snapshot)) {
                    lease?.close()
                    lease = null
                }
            }
        }
        lease?.let { return withImagePreviewLease(it, releaseReaders, block) }
        return withGlideImageFile(context, url, source?.sourceOrigin) { cached ->
            withContext(Dispatchers.IO) {
                val pinned = File.createTempFile("image-preview-", ".bin", context.cacheDir)
                lease = ImagePreviewFileLease(pinned) { pinned.delete() }
                pinImagePreviewFile(cached, pinned) { original, destination ->
                    try {
                        android.system.Os.link(original.path, destination.path)
                        true
                    } catch (_: android.system.ErrnoException) {
                        // 外置缓存卷可能不共享 inode 命名空间，也可能不支持硬链接。
                        false
                    }
                }
            }
            withImagePreviewLease(checkNotNull(lease), releaseReaders, block)
        }
    } finally {
        withContext(NonCancellable + Dispatchers.IO) { lease?.close() }
    }
}

private suspend fun <T> withGlideImageFile(
    context: Context,
    url: String,
    sourceOrigin: String?,
    block: suspend (File) -> T,
): T {
    val manager = Glide.with(context)
    var target: CustomTarget<File>? = null
    try {
        val file = suspendCancellableCoroutine { continuation ->
            val completed = AtomicBoolean(false)
            val requestTarget = object : CustomTarget<File>() {
                override fun onResourceReady(resource: File, transition: Transition<in File>?) {
                    if (completed.compareAndSet(false, true) && continuation.isActive) continuation.resume(resource)
                }
                override fun onLoadCleared(placeholder: Drawable?) {
                    if (completed.compareAndSet(false, true) && continuation.isActive) {
                        continuation.resumeWithException(IllegalStateException("App image load cleared"))
                    }
                }
                override fun onLoadFailed(errorDrawable: Drawable?) {
                    if (completed.compareAndSet(false, true) && continuation.isActive) {
                        continuation.resumeWithException(IllegalStateException("App image download failed"))
                    }
                }
            }
            target = requestTarget
            val model = when (imagePreviewSourceKind(url)) {
                ImagePreviewSourceKind.CONTENT, ImagePreviewSourceKind.FILE_URI -> android.net.Uri.parse(url)
                ImagePreviewSourceKind.LOCAL -> File(url)
                else -> url
            }
            manager.downloadOnly().load(model).apply {
                sourceOrigin?.let { set(OkHttpModelLoader.sourceOriginOption, it) }
            }.into(requestTarget)
        }
        return block(file)
    } finally {
        withContext(NonCancellable + Dispatchers.Main.immediate) { target?.let(manager::clear) }
    }
}

/** 仅供长图使用的例外路径：在 IO 线程解码顶部区域，避免生成覆盖全宽的超大 bitmap。 */
internal fun decodeAppPreview(file: File, targetWidth: Int, targetHeight: Int): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.absolutePath, bounds)
    val plan = paragraphImageRegion(bounds.outWidth, bounds.outHeight, targetWidth, targetHeight) ?: return null
    @Suppress("DEPRECATION")
    val decoder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        BitmapRegionDecoder.newInstance(file.absolutePath)
    } else {
        BitmapRegionDecoder.newInstance(file.absolutePath, false)
    } ?: return null
    return try {
        decoder.decodeRegion(Rect(0, 0, plan.right, plan.bottom), BitmapFactory.Options().apply {
            inSampleSize = plan.sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        })
    } finally {
        decoder.recycle()
    }
}

