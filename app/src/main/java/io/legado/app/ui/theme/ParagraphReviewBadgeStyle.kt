package io.legado.app.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** 段评文字徽章沿用来源身份色，与图片徽章一样不随页面强调色变化。 */
internal object ParagraphReviewBadgeStyle {
    // 参照图片勋章使用小圆角，不随通用按钮圆角设置变成胶囊。
    val shape = RoundedCornerShape(3.dp)
    val fontSize = 10.sp
    val lineHeight = 12.sp
    val letterSpacing = 0.sp
    val fanContainer = Color(0xFFFB8B58)
    val fanContent = Color(0xFF4B210D)
    val textContainer = Color(0xFFD8EAFE)
    val textContent = Color(0xFF183D64)
}
