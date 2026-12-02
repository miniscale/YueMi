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
 * Opens the shared transparent image preview in its own Compose window.
 *
 * Existing Fragment dialogs must host [AppImagePreviewContent] in their own window instead.
 * [source] adapts original files or cache snapshots without coupling the engine to a feature.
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
 * Shared image surface with tiled originals, bounded animations and the seven preview controls.
 *
 * The host owns dismissal and its window; lifecycle stops release native readers before file leases.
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
        // A sibling behind the controls/viewers cannot intercept their native gestures.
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

/** Applies the same edge-to-edge transparent window policy to Compose and Fragment hosts. */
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
