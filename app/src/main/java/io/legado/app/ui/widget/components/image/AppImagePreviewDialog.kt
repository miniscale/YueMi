package io.legado.app.ui.widget.components.image

import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.view.Window
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import com.davemorrissey.labs.subscaleview.ImageSource
import com.davemorrissey.labs.subscaleview.SubsamplingScaleImageView
import io.legado.app.R
import io.legado.app.lib.theme.eInkGrayscale

/**
 * 在独立的 Compose 窗口中打开共享的透明图片预览。
 *
 * 现有 Fragment 对话框应在各自窗口内承载 [AppImagePreviewContent]。
 * [source] 适配原始文件或缓存快照，避免图像引擎依赖具体功能模块。
 */
@Composable
internal fun AppImagePreviewDialog(
    modifier: Modifier = Modifier,
    imageUrl: String,
    imageUrls: List<String> = listOf(imageUrl),
    source: AppImagePreviewSource? = null,
    onDismiss: () -> Unit,
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        val window = (LocalView.current.parent as? DialogWindowProvider)?.window
        SideEffect { window?.let(::configureAppImagePreviewWindow) }
        AppImagePreviewContent(modifier, imageUrl, imageUrls, source, onDismiss)
    }
}

/**
 * 共享图片显示区域，支持原图分块解码、有界动图和七个预览控件。
 *
 * 宿主负责关闭操作和窗口；生命周期停止时，必须先释放原生读取器，再释放文件租约。
 */
@Composable
internal fun AppImagePreviewContent(
    modifier: Modifier = Modifier,
    imageUrl: String,
    imageUrls: List<String> = listOf(imageUrl),
    source: AppImagePreviewSource? = null,
    onDismiss: () -> Unit,
) {
    val state = rememberAppImagePreviewState(imageUrl, imageUrls, source)
    val image = state.image
    BackHandler(onBack = onDismiss)
    Box(modifier = modifier.fillMaxSize().eInkGrayscale()) {
        // 背景点击层作为同级元素置于控件和图片视图之后，不会拦截它们的原生手势。
        Box(
            Modifier.fillMaxSize().combinedClickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onDoubleClick = {},
                onClick = onDismiss,
            ),
        )
        AppPreviewImage(image = image, onDismiss = onDismiss)
        AppImagePreviewCloseButton(
            modifier = Modifier.align(Alignment.TopEnd).safeDrawingPadding(),
            onClick = onDismiss,
        )
        AppImagePreviewToolbar(
            modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().safeDrawingPadding(),
            imageEnabled = image.file != null && !image.failed,
            hasPrevious = state.hasPrevious,
            hasNext = state.hasNext,
            playing = state.playing,
            failed = image.failed,
            onZoomIn = state::zoomIn,
            onZoomOut = state::zoomOut,
            onActualSize = state::actualSize,
            onReset = state::reset,
            onPrevious = state::previous,
            onTogglePlay = state::togglePlay,
            onNext = state::next,
        )
    }
}

/** 为 Compose 和 Fragment 宿主应用相同的透明沉浸式窗口策略。 */
internal fun configureAppImagePreviewWindow(window: Window) {
    val attributes = window.context.obtainStyledAttributes(
        intArrayOf(android.R.attr.backgroundDimAmount),
    )
    val dim = try {
        attributes.getFloat(0, window.attributes.dimAmount)
    } finally {
        attributes.recycle()
    }
    WindowCompat.setDecorFitsSystemWindows(window, false)
    window.statusBarColor = Color.TRANSPARENT
    window.navigationBarColor = Color.TRANSPARENT
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        window.isStatusBarContrastEnforced = false
        window.isNavigationBarContrastEnforced = false
    }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        window.attributes = window.attributes.apply {
            layoutInDisplayCutoutMode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            } else {
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
    }
    window.setBackgroundDrawableResource(android.R.color.transparent)
    window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
    window.setDimAmount(dim)
}

@Composable
private fun AppPreviewImage(
    image: AppPreviewImageState,
    onDismiss: () -> Unit,
) {
    val session = image.session
    val file = session?.file
    val description = stringResource(R.string.native_paragraph_review_image)
    Box(Modifier.fillMaxSize().clipToBounds(), contentAlignment = Alignment.Center) {
        if (file == null || image.failed) {
            Text(stringResource(if (image.failed) R.string.native_paragraph_review_failed else R.string.native_paragraph_review_loading))
        } else key(image.session) {
            if (image.animated) {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { viewContext ->
                        AppAnimatedImageView(viewContext, file, { image.fail(checkNotNull(session)) }).apply {
                            checkNotNull(session).animatedViewer = this
                            onOutsideImageClick = onDismiss
                            contentDescription = description
                        }
                    },
                    onRelease = { view ->
                        view.releaseImage()
                    },
                )
            } else {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { viewContext ->
                        AppTiledImageView(viewContext).apply {
                            checkNotNull(session).viewer = this
                            onOutsideImageClick = onDismiss
                            contentDescription = description
                            setOnImageEventListener(object : SubsamplingScaleImageView.DefaultOnImageEventListener() {
                                override fun onImageLoadError(e: Exception) { image.fail(checkNotNull(session)) }
                                override fun onTileLoadError(e: Exception) { image.fail(checkNotNull(session)) }
                            })
                            setImage(ImageSource.uri(Uri.fromFile(file)).tilingEnabled())
                        }
                    },
                    onRelease = { view ->
                        view.releaseImage()
                    },
                )
            }
        }
    }
}
