package io.legado.app.ui.widget.components

import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.DialogWindowProvider

/** 关闭 M3 底部面板独立窗口在三键导航栏上的系统对比度遮罩。 */
@Composable
internal fun DisableModalBottomSheetNavigationBarContrast() {
    val dialogWindow = (LocalView.current.parent as? DialogWindowProvider)?.window
    SideEffect {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            dialogWindow?.isNavigationBarContrastEnforced = false
        }
    }
}
