package io.legado.app.ui.theme

import androidx.compose.ui.graphics.Color

/**
 * 图片叠加控件使用固定的对比度样式值，因为图片背景可能为浅色或深色。
 * 保留现有的半透明深色圆形背景和白色图标，不随页面配色变化。
 */
internal object AppImagePreviewStyle {
    val buttonContainer = Color(0xFF333333)
    val buttonContent = Color.White
    const val containerAlpha = 0.72f
    const val emphasizedContainerAlpha = 0.90f
    const val disabledContentAlpha = 0.38f
}
