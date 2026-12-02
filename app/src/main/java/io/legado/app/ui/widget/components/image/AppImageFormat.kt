package io.legado.app.ui.widget.components.image

/** BMP has no region decoder; preserve Glide support through the bounded drawable surface. */
internal fun paragraphImageNeedsDrawable(header: ByteArray): Boolean =
    paragraphImageIsAnimated(header) || (header.size >= 2 && header[0] == 0x42.toByte() && header[1] == 0x4d.toByte())

/** GIF lacks region decoding; extended WebP marks animation in its first VP8X chunk. */
internal fun paragraphImageIsAnimated(header: ByteArray): Boolean {
    fun matches(offset: Int, text: String): Boolean =
        header.size >= offset + text.length && text.indices.all { header[offset + it].toInt() == text[it].code }
    return matches(0, "GIF8") ||
        (header.size >= 21 && matches(0, "RIFF") && matches(8, "WEBP") &&
            matches(12, "VP8X") && header[20].toInt() and 0x02 != 0)
}

/**
 * Glide's GIF decoder retains source-sized frame arrays even with a small target. Bound both
 * that allocation and the retained encoded buffer before starting any animated decoder.
 */
internal fun paragraphAnimationWithinBudget(width: Int, height: Int, encodedBytes: Long): Boolean =
    width > 0 && height > 0 && width.toLong() * height <= 4L * 1024 * 1024 &&
        encodedBytes in 1..(16L * 1024 * 1024)
