package io.legado.app.ui.widget.components.image

/** PhotoView's multiplier is relative to its fitted base, not to decoded Drawable pixels. */
internal fun paragraphDrawableActualSizeScale(drawableWidth: Int, baseWidth: Float): Float? {
    if (drawableWidth <= 0 || !baseWidth.isFinite() || baseWidth <= 0f) return null
    return (drawableWidth / baseWidth).takeIf { it.isFinite() && it > 0f }
}
