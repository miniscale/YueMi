package io.legado.app.ui.debuglog

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntSize

/** 调试球坐标策略：负 X 是左侧半隐藏的合法位置，缺失坐标必须单独表示。 */
internal object DebugBallPosition {
    fun restore(x: Int?, y: Int?, default: Offset): Offset =
        if (x != null && y != null) Offset(x.toFloat(), y.toFloat()) else default

    /** 半隐藏只影响外观，完整触摸区域始终留在窗口内。 */
    fun touchPosition(position: Offset, container: IntSize, ballSize: Float): Offset {
        val maxX = (container.width - ballSize).coerceAtLeast(0f)
        val maxY = (container.height - ballSize).coerceAtLeast(0f)
        return Offset(position.x.coerceIn(0f, maxX), position.y.coerceIn(0f, maxY))
    }

    /** 窗口缩小时仍保留至少半个球可见，纵向始终留在可操作区域。 */
    fun constrain(position: Offset, container: IntSize, ballSize: Float): Offset {
        val maxX = (container.width - ballSize).coerceAtLeast(0f)
        val maxY = (container.height - ballSize).coerceAtLeast(0f)
        val half = if (container.width >= ballSize) ballSize / 2f else 0f
        return Offset(position.x.coerceIn(-half, maxX + half), position.y.coerceIn(0f, maxY))
    }
}
