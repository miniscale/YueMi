package io.legado.app.ui.debuglog

import android.app.Activity
import android.app.Application
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.lifecycle.HasDefaultViewModelProviderFactory
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import io.legado.app.constant.AppLog
import io.legado.app.ui.theme.LegadoTheme

/**
 * 在实际宿主 decorView 上展示调试面板，与悬浮球共享一个覆盖层入口。
 *
 * 面板拥有独立的 ViewModelStore；关闭、转移或挂载失败时同步销毁 composition 并清空
 * store，避免 Activity 仍存活时日志 ViewModel 的收集协程继续运行。
 */
object DebugLogPanelDialog {
    private var dialogView: ComposeView? = null
    private var panelOwner: ViewModelStoreOwner? = null
    private var isShowing = false
    private var currentActivity: Activity? = null
    private var hasLoggedShow = false
    private var hasLoggedDismiss = false

    /** 重置日志标记，由 DebugFloatingBallManager 在开启功能时调用。 */
    fun resetLogFlags() {
        hasLoggedShow = false
        hasLoggedDismiss = false
    }

    /** 只匹配同一 Activity 实例，避免 resume 将悬浮球覆盖到面板之上。 */
    fun isShowingFor(activity: Activity): Boolean = isShowing && currentActivity === activity

    /** 新宿主接管时先释放旧面板，不在旧页面恢复悬浮球。 */
    fun show(activity: Activity) {
        if (activity.isFinishing || activity.isDestroyed || isShowingFor(activity)) return
        clearPanel()
        val rootView = activity.window.decorView as? ViewGroup ?: return
        DebugFloatingBallManager.suspendForPanel()
        try {
            val owner = PanelViewModelStoreOwner(activity.application)
            panelOwner = owner
            val composeView = createComposeView(activity, owner)
            dialogView = composeView
            currentActivity = activity
            composeView.id = View.generateViewId()
            rootView.addView(composeView, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            ))
            isShowing = true
            if (!hasLoggedShow) {
                AppLog.putReaderDebug("DebugLogPanelDialog: show() success")
                hasLoggedShow = true
            }
        } catch (e: Exception) {
            clearPanel()
            if (!hasLoggedShow) {
                AppLog.putReaderDebug("DebugLogPanelDialog: show() exception - ${e.message}")
                hasLoggedShow = true
            }
        }
    }

    /** 先同步释放资源，再通知同一前台宿主恢复悬浮球。 */
    fun dismiss() {
        val activity = currentActivity
        clearPanel()
        if (activity != null && !activity.isFinishing && !activity.isDestroyed) {
            DebugFloatingBallManager.onPanelDismissed(activity)
        }
    }

    fun onActivityDestroyed(activity: Activity) {
        if (currentActivity === activity || dialogView?.context === activity) clearPanel()
    }

    private fun clearPanel() {
        val view = dialogView
        val owner = panelOwner
        dialogView = null
        panelOwner = null
        currentActivity = null
        isShowing = false
        try {
            try {
                (view?.parent as? ViewGroup)?.removeView(view)
            } finally {
                view?.disposeComposition()
            }
        } catch (e: Exception) {
            if (!hasLoggedDismiss) {
                AppLog.putReaderDebug("DebugLogPanelDialog: cleanup exception - ${e.message}")
                hasLoggedDismiss = true
            }
        } finally {
            owner?.viewModelStore?.clear()
        }
    }

    private fun createComposeView(activity: Activity, owner: ViewModelStoreOwner): ComposeView {
        val view = ComposeView(activity)
        try {
            view.setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindow)
            view.setContent {
                LegadoTheme {
                    CompositionLocalProvider(LocalViewModelStoreOwner provides owner) {
                        DebugLogPanelContent(onDismiss = {
                            if (panelOwner === owner && isShowingFor(activity)) dismiss()
                        })
                    }
                }
            }
            return view
        } catch (e: Exception) {
            view.disposeComposition()
            throw e
        }
    }

    private class PanelViewModelStoreOwner(application: Application) :
        ViewModelStoreOwner, HasDefaultViewModelProviderFactory {
        override val viewModelStore = ViewModelStore()
        override val defaultViewModelProviderFactory = ViewModelProvider.AndroidViewModelFactory(application)
    }

    @Composable
    private fun DebugLogPanelContent(onDismiss: () -> Unit) {
        val focusManager = LocalFocusManager.current

        // decorView 覆盖层不会自动处理返回事件。
        BackHandler(enabled = true) {
            onDismiss()
        }

        DisposableEffect(Unit) {
            focusManager.clearFocus()
            onDispose {
                focusManager.clearFocus()
            }
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
        ) {
            DebugLogScreen(
                onDismiss = onDismiss,
                modifier = Modifier.fillMaxSize()
            )
        }
    }
}
