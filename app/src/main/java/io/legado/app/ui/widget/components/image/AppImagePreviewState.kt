package io.legado.app.ui.widget.components.image

import android.content.Context
import android.graphics.BitmapFactory
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import io.legado.app.ui.theme.AppDimens
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File

/**
 * 仅在会话内有效的图库状态。URL 变化时替换 [image]，因此已取消的加载器只能释放自己持有的
 * 原生查看器和文件，不能误释放之后选中的新图片。外部请求的图片 URL 变化时，调用方应重新创建此状态持有者。
 */
internal class AppImagePreviewState(imageUrl: String, imageUrls: List<String>) {
    private var gallery by mutableStateOf(imageUrls)
    private var currentIndex by mutableIntStateOf(paragraphPreviewIndex(imageUrls, imageUrl, 0))
    var image by mutableStateOf(AppPreviewImageState())
        private set
    var playing by mutableStateOf(false)
        private set
    val currentUrl: String get() = gallery[currentIndex]
    val hasPrevious: Boolean get() = currentIndex > 0
    val hasNext: Boolean get() = currentIndex < gallery.lastIndex

    fun updateGallery(imageUrls: List<String>) {
        if (gallery == imageUrls) return
        val previousUrl = currentUrl
        val nextIndex = paragraphPreviewIndex(imageUrls, previousUrl, currentIndex)
        gallery = imageUrls
        currentIndex = nextIndex
        if (currentUrl != previousUrl) image = AppPreviewImageState()
        stop()
    }

    fun stop() { playing = false }

    fun togglePlay() {
        if (hasNext && !image.failed) playing = !playing
    }

    fun previous() { moveTo(currentIndex - 1) }
    fun next() { moveTo(currentIndex + 1) }

    fun advance() {
        if (!playing || image.failed) {
            stop()
            return
        }
        if (hasNext) moveTo(currentIndex + 1, autoplay = true) else stop()
    }

    private fun moveTo(index: Int, autoplay: Boolean = false) {
        if (index !in gallery.indices) return
        if (index != currentIndex) {
            currentIndex = index
            image = AppPreviewImageState()
        }
        playing = autoplay && hasNext
    }

    fun zoomIn() { image.viewer?.zoomIn(); image.animatedViewer?.zoomIn() }
    fun zoomOut() { image.viewer?.zoomOut(); image.animatedViewer?.zoomOut() }
    fun actualSize() { image.viewer?.actualSize(); image.animatedViewer?.actualSize() }

    fun reset() {
        if (image.failed) {
            stop()
            image = AppPreviewImageState()
        } else {
            image.viewer?.resetZoom()
            image.animatedViewer?.resetZoom()
        }
    }
}

/** 原生资源归当前显示的 URL 所有；删除其持有的文件前必须先释放这些资源。 */
internal class AppPreviewImageState {
    var session by mutableStateOf<AppImagePreviewSession?>(null)
        private set
    val file: File? get() = session?.file
    val animated: Boolean get() = session?.animated == true
    var failed by mutableStateOf(false)
        private set
    val viewer: AppTiledImageView? get() = session?.viewer
    val animatedViewer: AppAnimatedImageView? get() = session?.animatedViewer

    fun fail() { failed = true }

    fun fail(expected: AppImagePreviewSession) {
        if (session === expected) fail()
    }

    /** 在 Main 上运行；取消或失败前，文件租约始终覆盖所有原生读取器的使用期。 */
    suspend fun load(context: Context, imageUrl: String, source: AppImagePreviewSource? = null) {
        failed = false
        var loadingSession: AppImagePreviewSession? = null
        try {
            withAppImageFile(context, imageUrl, source, releaseReaders = { releaseReaders(loadingSession) }) { original ->
                val animated = withContext(Dispatchers.IO) {
                    val header = ByteArray(30)
                    val count = original.inputStream().use { it.read(header) }
                    val signature = header.copyOf(count.coerceAtLeast(0))
                    val needsDrawable = paragraphImageNeedsDrawable(signature)
                    if (paragraphImageIsAnimated(signature)) {
                        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                        BitmapFactory.decodeFile(original.path, bounds)
                        check(paragraphAnimationWithinBudget(bounds.outWidth, bounds.outHeight, original.length())) {
                            "Image animation exceeds safe decode budget"
                        }
                    }
                    needsDrawable
                }
                session = AppImagePreviewSession(original, animated).also { loadingSession = it }
                snapshotFlow { failed }.first { it }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            failed = true
        }
    }

    private suspend fun releaseReaders(owned: AppImagePreviewSession?) {
        if (owned == null) return
        withContext(Dispatchers.Main.immediate) {
            if (session === owned) session = null
            owned.viewer?.releaseImage()
            owned.animatedViewer?.releaseImage()
        }
        try {
            owned.viewer?.drainAndRecycle()
        } finally {
            owned.viewer = null
            owned.animatedViewer = null
        }
    }
}

@Composable
internal fun rememberAppImagePreviewState(
    imageUrl: String,
    imageUrls: List<String>,
    source: AppImagePreviewSource? = null,
): AppImagePreviewState {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val gallery = remember(imageUrls, imageUrl) {
        imageUrls.toList().ifEmpty { listOf(imageUrl) }
    }
    val state = remember(imageUrl, source) { AppImagePreviewState(imageUrl, gallery) }
    LaunchedEffect(state, gallery) { state.updateGallery(gallery) }
    DisposableEffect(owner, state) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) state.stop()
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
    val image = state.image
    val currentUrl = state.currentUrl
    LaunchedEffect(owner, image, currentUrl) {
        owner.repeatOnLifecycle(Lifecycle.State.STARTED) { image.load(context, currentUrl, source) }
    }
    LaunchedEffect(owner, state.playing, image, image.file, image.failed) {
        if (image.failed || !state.hasNext) state.stop()
        if (state.playing && image.file != null && !image.failed) {
            owner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                delay(AppDimens.paragraphPreviewSlideIntervalMillis)
                if (state.image === image) state.advance()
            }
        }
    }
    return state
}
