package io.legado.app.lib.prefs

import android.view.Gravity
import android.view.Window
import android.view.WindowManager
import io.legado.app.R
import io.legado.app.help.config.AppConfig
import io.legado.app.utils.dpToPx

/** 在弹窗 onStart 后装配墨水屏窗口，保留各类偏好弹窗自身的内容与染色时序。 */
internal fun Window.applyPreferenceEInkStyle() {
    if (!AppConfig.isEInkMode) return
    clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
    val attr = attributes
    attr.dimAmount = 0.0f
    attr.windowAnimations = 0
    attributes = attr
    setBackgroundDrawableResource(R.color.transparent)
    when (attr.gravity) {
        Gravity.TOP -> decorView.setBackgroundResource(R.drawable.bg_eink_border_bottom)
        Gravity.BOTTOM -> decorView.setBackgroundResource(R.drawable.bg_eink_border_top)
        else -> {
            val padding = 2.dpToPx()
            decorView.setPadding(padding, padding, padding, padding)
            decorView.setBackgroundResource(R.drawable.bg_eink_border_dialog)
        }
    }
}
