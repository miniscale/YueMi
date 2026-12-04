package io.legado.app.ui.widget.components.image

/** 重排后按当前 URL 定位；找不到时将原索引限制在有效范围，列表为空则返回 -1。 */
internal fun paragraphPreviewIndex(
    imageUrls: List<String>,
    currentUrl: String,
    previousIndex: Int,
): Int {
    if (imageUrls.isEmpty()) return -1
    val matchingIndex = imageUrls.indexOf(currentUrl)
    return if (matchingIndex >= 0) matchingIndex else previousIndex.coerceIn(imageUrls.indices)
}
