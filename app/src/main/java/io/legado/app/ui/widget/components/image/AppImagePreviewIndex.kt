package io.legado.app.ui.widget.components.image

/** Retain the displayed URL across reordering; if removed, use the nearest surviving position. */
internal fun paragraphPreviewIndex(
    imageUrls: List<String>,
    currentUrl: String,
    previousIndex: Int,
): Int {
    if (imageUrls.isEmpty()) return -1
    val matchingIndex = imageUrls.indexOf(currentUrl)
    return if (matchingIndex >= 0) matchingIndex else previousIndex.coerceIn(imageUrls.indices)
}
