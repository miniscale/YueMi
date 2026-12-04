package io.legado.app.ui.widget.components.image

/** BMP 与检测到的动图走受尺寸限制的 Drawable 路径，以保留 Glide 的格式支持。 */
internal fun paragraphImageNeedsDrawable(header: ByteArray): Boolean =
    paragraphImageIsAnimated(header) || (header.size >= 2 && header[0] == 0x42.toByte() && header[1] == 0x4d.toByte())

/** 将 GIF 统一按动图处理；WebP 仅在首个 VP8X 块含动画标志时识别为动图。 */
internal fun paragraphImageIsAnimated(header: ByteArray): Boolean {
    fun matches(offset: Int, text: String): Boolean =
        header.size >= offset + text.length && text.indices.all { header[offset + it].toInt() == text[it].code }
    return matches(0, "GIF8") ||
        (header.size >= 21 && matches(0, "RIFF") && matches(8, "WEBP") &&
            matches(12, "VP8X") && header[20].toInt() and 0x02 != 0)
}

/**
 * 在启动 Glide 动图解码前校验预算：宽高为正，原图不超过 4 × 1024 × 1024 像素，
 * 编码数据为 1 字节至 16 MiB，避免仅缩小目标尺寸仍保留过大的帧数组与编码缓冲区。
 */
internal fun paragraphAnimationWithinBudget(width: Int, height: Int, encodedBytes: Long): Boolean =
    width > 0 && height > 0 && width.toLong() * height <= 4L * 1024 * 1024 &&
        encodedBytes in 1..(16L * 1024 * 1024)
