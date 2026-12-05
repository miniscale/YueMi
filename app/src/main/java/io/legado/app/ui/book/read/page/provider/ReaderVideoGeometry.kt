package io.legado.app.ui.book.read.page.provider

/** 视频占位的内容区几何；不依赖远端元数据，真实画面由播放器按原比例 fit。 */
internal data class ReaderVideoGeometry(
    val height: Float,
    val spacingAfter: Float,
    val breakBefore: Boolean,
)

/**
 * 末尾视频吸收当前内容区的空白，中间视频最多分配半个视口，给后文留空间。
 * 封面比例不代表视频比例，因此不能缩小真实视频的可用占位空间。
 * 双页由调用方传入单列尺寸；滚动不依赖页内余量，卡片始终不超过一个视口。
 */
internal fun readerVideoGeometry(
    contentWidth: Float,
    contentHeight: Float,
    usedHeight: Float,
    paragraphSpacing: Float,
    terminal: Boolean,
    scrolling: Boolean,
): ReaderVideoGeometry {
    val pageHeight = contentHeight.coerceAtLeast(1f)
    val middleHeight = minOf((contentWidth * 16f / 9f).coerceAtLeast(1f), (pageHeight / 2f).coerceAtLeast(1f))
    if (scrolling) {
        return ReaderVideoGeometry(
            if (terminal) pageHeight else middleHeight,
            if (terminal) 0f else paragraphSpacing.coerceAtLeast(0f), false,
        )
    }
    val remaining = (pageHeight - usedHeight).coerceIn(0f, pageHeight)
    val breakBefore = usedHeight > 0f && remaining < middleHeight
    val available = if (breakBefore) pageHeight else remaining
    val height = if (terminal) available else middleHeight
    val spacing = if (terminal) 0f else paragraphSpacing.coerceIn(0f, (available - height).coerceAtLeast(0f))
    return ReaderVideoGeometry(height, spacing, breakBefore)
}

/** slot 内居中的真实画面边界，外侧保留阅读背景。 */
internal data class ReaderVideoFit(val left: Float, val top: Float, val width: Float, val height: Float)

/** 按像素宽高比和旋转后的显示尺寸等比缩放；无有效元数据时继续保留原占位。 */
internal fun fitReaderVideo(
    slotWidth: Float,
    slotHeight: Float,
    videoWidth: Int,
    videoHeight: Int,
    pixelWidthHeightRatio: Float = 1f,
    rotationDegrees: Int = 0,
): ReaderVideoFit? {
    if (!slotWidth.isFinite() || !slotHeight.isFinite() || slotWidth <= 0f || slotHeight <= 0f ||
        videoWidth <= 0 || videoHeight <= 0 || !pixelWidthHeightRatio.isFinite() || pixelWidthHeightRatio <= 0f
    ) return null
    var width = videoWidth.toFloat() * pixelWidthHeightRatio
    var height = videoHeight.toFloat()
    if (!width.isFinite()) return null
    if ((rotationDegrees % 180 + 180) % 180 == 90) {
        val unrotatedWidth = width
        width = height
        height = unrotatedWidth
    }
    val scale = minOf(slotWidth / width, slotHeight / height)
    val fittedWidth = width * scale
    val fittedHeight = height * scale
    return ReaderVideoFit((slotWidth - fittedWidth) / 2f, (slotHeight - fittedHeight) / 2f, fittedWidth, fittedHeight)
}
