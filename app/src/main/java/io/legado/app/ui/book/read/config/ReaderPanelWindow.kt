package io.legado.app.ui.book.read.config

import android.graphics.Color
import android.os.Build
import android.view.View
import android.view.Window
import android.view.WindowInsets
import android.view.WindowManager
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import io.legado.app.help.config.ReadBookConfig
import io.legado.app.lib.theme.bottomBackground
import io.legado.app.utils.ColorUtils

/**
 * 阅读页底部浮动面板的独立窗口配置。
 *
 * Dialog 是独立 Window，不能依赖阅读 Activity 的系统栏配置自动传递；同步宿主的
 * 状态栏可见性与图标明暗，导航栏显示状态仍由阅读页设置单独决定。
 */
internal fun Window.configureReaderPanelWindow(hostWindow: Window?) {
    @Suppress("DEPRECATION")
    val hostLayoutFlags = hostWindow?.decorView?.systemUiVisibility?.and(
        View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
            View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
            View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or
            View.SYSTEM_UI_FLAG_FULLSCREEN or
            View.SYSTEM_UI_FLAG_IMMERSIVE or
            View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY,
    )

    if (hostLayoutFlags != null) {
        @Suppress("DEPRECATION")
        decorView.systemUiVisibility = hostLayoutFlags
    }
    WindowCompat.setDecorFitsSystemWindows(this, false)

    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        val attr = attributes
        // 保持浮动窗口对顶部和两侧的默认避让，仅让面板内容延伸到导航栏区域。
        attr.setFitInsetsSides(WindowInsets.Side.LEFT or WindowInsets.Side.TOP or WindowInsets.Side.RIGHT)
        attributes = attr
    }
    addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS)
    statusBarColor = hostWindow?.statusBarColor ?: Color.TRANSPARENT
    navigationBarColor = Color.TRANSPARENT
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        isStatusBarContrastEnforced = hostWindow?.isStatusBarContrastEnforced ?: false
        isNavigationBarContrastEnforced = false
    }

    val hostController = hostWindow?.let {
        WindowCompat.getInsetsController(it, it.decorView)
    }
    WindowCompat.getInsetsController(this, decorView).apply {
        hostController?.let {
            isAppearanceLightStatusBars = it.isAppearanceLightStatusBars
        }
        isAppearanceLightNavigationBars = ColorUtils.isColorLight(context.bottomBackground)
    }
    syncReaderPanelNavigationBar()
    ViewCompat.requestApplyInsets(decorView)
}

/** 同步阅读页底部面板的导航栏显示状态，不改变状态栏显示状态。 */
internal fun Window.syncReaderPanelNavigationBar() {
    WindowCompat.getInsetsController(this, decorView).apply {
        isAppearanceLightNavigationBars = ColorUtils.isColorLight(context.bottomBackground)
        if (ReadBookConfig.hideNavigationBar) {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.navigationBars())
        } else {
            show(WindowInsetsCompat.Type.navigationBars())
        }
    }
}
