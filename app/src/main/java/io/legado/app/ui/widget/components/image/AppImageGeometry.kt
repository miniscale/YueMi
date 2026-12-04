package io.legado.app.ui.widget.components.image

internal data class AppImageRegion(val right: Int, val bottom: Int, val sampleSize: Int)

/** 即使源图极大也限制解码后的两条边长；使用 Long/Double 运算避免溢出。 */
internal fun paragraphImageRegion(sourceWidth: Int, sourceHeight: Int, targetWidth: Int, targetHeight: Int): AppImageRegion? {
    if (sourceWidth <= 0 || sourceHeight <= 0 || targetWidth <= 0 || targetHeight <= 0) return null
    val regionHeight = (sourceWidth.toDouble() * targetHeight / targetWidth)
        .toLong().coerceIn(1L, sourceHeight.toLong()).toInt()
    val ratio = maxOf(1, sourceWidth / targetWidth, regionHeight / targetHeight)
    var sample = 1
    while (sample <= ratio / 2) sample *= 2
    while ((sourceWidth + sample - 1L) / sample > 2048 || (regionHeight + sample - 1L) / sample > 2048) sample *= 2
    return AppImageRegion(sourceWidth, regionHeight, sample)
}

internal fun paragraphImagePreviewHeight(availableWidthDp: Float, maxHeightDp: Float): Float? {
    if (!availableWidthDp.isFinite() || !maxHeightDp.isFinite() || availableWidthDp <= 0f || maxHeightDp <= 0f) return null
    return minOf(availableWidthDp / 1.6f, maxHeightDp).coerceAtLeast(1f)
}

internal data class AppImageZoom(
    val fitScale: Float,
    val minScale: Float,
    val maxScale: Float,
    val doubleTapScale: Float,
    val initialScale: Float,
    val initialCenterY: Float,
)

/** SSIV 缩放值表示源图像素到视图像素的比例；小图初始不放大，长条图初始按便于阅读的比例显示。 */
internal fun paragraphImageZoom(sourceWidth: Int, sourceHeight: Int, viewWidth: Int, viewHeight: Int): AppImageZoom? {
    if (sourceWidth <= 0 || sourceHeight <= 0 || viewWidth <= 0 || viewHeight <= 0) return null
    val widthScale = viewWidth.toFloat() / sourceWidth
    val fit = minOf(widthScale, viewHeight.toFloat() / sourceHeight, 1f)
    val widthFit = minOf(widthScale, 1f)
    val longStrip = sourceHeight.toDouble() * widthFit > viewHeight.toDouble() * 2
    val initial = if (longStrip) widthFit else fit
    val centerY = if (longStrip) viewHeight / (2f * initial) else sourceHeight / 2f
    val max = maxOf(4f, initial * 4f)
    val doubleTap = maxOf(initial * 2.5f, widthScale).coerceAtMost(max)
    return AppImageZoom(fit, fit * 0.5f, max, doubleTap, initial, centerY)
}
