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
 * Host adapters resolve book originals and snapshot ephemeral images without coupling widgets to readers.
 * Both callbacks run on IO. [snapshot] must write independent bytes; it must never lend a cached bitmap.
 */
internal class AppImagePreviewSource(
    val sourceOrigin: String? = null,
    val localFile: suspend (String) -> File? = { null },
    val snapshot: suspend (String, File) -> Boolean = { _, _ -> false },
)

/**
 * Holds session ownership through [block]. Local originals are borrowed; Glide cache entries are
 * hard-linked (copy fallback) because keeping a File target alive does not pin Glide's disk LRU.
 * The caller must release native decoders before returning from [block].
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
                        // External cache volumes may not share an inode namespace or support links.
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

/** Long-image-only exception: decode the top region on IO, never a full-width giant bitmap. */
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

