package io.legado.app.ui.widget.components.image

/** Invalid/unready geometry never dismisses; image edges count as content, not blank space. */
internal fun paragraphImageIsOutside(
    sourceX: Float,
    sourceY: Float,
    sourceWidth: Int,
    sourceHeight: Int,
    quarterTurn: Boolean = false,
): Boolean {
    if (!sourceX.isFinite() || !sourceY.isFinite() || sourceWidth <= 0 || sourceHeight <= 0) return false
    val width = if (quarterTurn) sourceHeight else sourceWidth
    val height = if (quarterTurn) sourceWidth else sourceHeight
    return sourceX < 0f || sourceY < 0f || sourceX > width || sourceY > height
}
