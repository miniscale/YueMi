package io.legado.app.ui.widget.components.image

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntSize
import io.legado.app.R
import io.legado.app.ui.widget.components.AppImage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Long-image exception: Glide supplies cached bytes; only a bounded top region is decoded on IO. */
@Composable
internal fun AppLongImagePreview(url: String, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    var size by remember(url) { mutableStateOf(IntSize.Zero) }
    var preview by remember(url) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(url, size) {
        if (size.width <= 0 || size.height <= 0) return@LaunchedEffect
        try {
            withAppImageFile(context, url) { file ->
                preview = withContext(Dispatchers.IO) {
                    decodeAppPreview(file, size.width, size.height)?.asImageBitmap()
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // Unsupported region formats retain the safe full-image thumbnail below.
        }
    }
    Box(modifier.onSizeChanged { size = it }) {
        AppImage(Modifier.fillMaxSize(), url, null,
            placeholderRes = R.drawable.ic_image, errorRes = R.drawable.image_loading_error,
            contentScale = ContentScale.Fit)
        preview?.let { bitmap ->
            Image(bitmap, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop,
                alignment = Alignment.TopCenter)
        }
    }
}
