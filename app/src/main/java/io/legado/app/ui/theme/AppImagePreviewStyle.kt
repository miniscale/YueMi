package io.legado.app.ui.theme

import androidx.compose.ui.graphics.Color

/**
 * Fixed photo-overlay contrast tokens: images can contain either light or dark backgrounds.
 * Keep the existing translucent dark circles and white glyphs independently of the page palette.
 */
internal object AppImagePreviewStyle {
    val buttonContainer = Color(0xFF333333)
    val buttonContent = Color.White
    const val containerAlpha = 0.72f
    const val emphasizedContainerAlpha = 0.90f
    const val disabledContentAlpha = 0.38f
}
