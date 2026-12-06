package io.legado.app.ui.debuglog

import android.app.Activity
import android.view.Gravity
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import io.legado.app.constant.AppLog
import io.legado.app.data.repository.debug.DebugEventCenter
import io.legado.app.data.repository.debug.FlowLogRecorder
import io.legado.app.data.repository.debug.RssExecutionRecorder
import io.legado.app.help.LifecycleHelp
import io.legado.app.help.config.AppConfig
import io.legado.app.ui.debuglog.components.DebugFloatingBall
import io.legado.app.ui.theme.LegadoTheme

/**
 * 在主线程管理当前 Activity 的调试球，视图与待挂载任务只能有一个宿主。
 *
 * 暂停时保留已挂载的视图并设为不可见，返回时复用 composition，避免切页
 * 反复创建与坐标初始化。待挂载任务仍在暂停时取消；宿主销毁或主动隐藏时同步释放。
 * 视图始终留在原宿主，不能跨 Activity 复用，以免持有旧主题、生命周期和点击目标。
 */
object DebugFloatingBallManager {
    private var isShowing = false
    private var isAttaching = false
    private var currentActivity: Activity? = null
    private var floatingBallView: ComposeView? = null
    private var showToken: Int = 0
    private var pendingRoot: ViewGroup? = null
    private var pendingShow: Runnable? = null
    private var hasLoggedShow = false
    private val retainedViews = mutableMapOf<Activity, ComposeView>()

    /** 开关更新可能早于本管理器收到 resume，使用全局生命周期记录补齐宿主。 */
    fun updateFloatingBallState(enabled: Boolean) {
        if (enabled) {
            hasLoggedShow = false
            DebugLogPanelDialog.resetLogFlags()
            (currentActivity ?: LifecycleHelp.getCurrentActivity())?.let { show(it) }
        } else {
            hide()
            FlowLogRecorder.clear()
            RssExecutionRecorder.clear()
            DebugEventCenter.clearSync()
        }
    }

    /** 将覆盖层所有权转交给 [activity]；同一宿主的重复请求保持幂等。 */
    fun show(activity: Activity) {
        if (!AppConfig.debugLogFloatingBall || activity.isFinishing || activity.isDestroyed) return
        if (currentActivity !== activity) {
            currentActivity?.let { onActivityPaused(it) }
            currentActivity = activity
        }
        if (DebugLogPanelDialog.isShowingFor(activity) || isShowing || isAttaching) return
        retainedViews.remove(activity)?.let { view ->
            if (view.parent != null) {
                view.visibility = android.view.View.VISIBLE
                floatingBallView = view
                isShowing = true
                return
            }
            releaseView(view)
        }

        isAttaching = true
        val token = ++showToken
        val root = activity.window.decorView as? ViewGroup
        if (root == null) {
            clearPendingShow(token, null)
            return
        }
        var view: ComposeView? = null
        try {
            val composeView = createComposeView(activity)
            view = composeView
            floatingBallView = composeView
            val callback = Runnable {
                if (!validateShowToken(token, activity)) {
                    // hide/转移已释放旧视图，不能让过期回调清掉新任务。
                    clearPendingShow(token, composeView)
                    return@Runnable
                }
                pendingRoot = null
                pendingShow = null
                try {
                    check(composeView.parent == null) { "View already has a parent" }
                    root.addView(composeView, FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        FrameLayout.LayoutParams.MATCH_PARENT
                    ).apply { gravity = Gravity.TOP or Gravity.START })
                    isShowing = true
                    isAttaching = false
                } catch (e: Exception) {
                    logShowFailure(e)
                    clearPendingShow(token, composeView)
                }
            }
            pendingRoot = root
            pendingShow = callback
            if (!root.post(callback)) clearPendingShow(token, composeView)
        } catch (e: Exception) {
            logShowFailure(e)
            clearPendingShow(token, view)
        }
    }

    /** 主动隐藏时释放所有宿主的缓存，关闭开关后不保留 composition。 */
    fun hide() {
        showToken++
        cancelPendingShow()
        val view = floatingBallView
        floatingBallView = null
        isShowing = false
        isAttaching = false
        releaseView(view)
        val retained = retainedViews.values.toList()
        retainedViews.clear()
        retained.forEach(::releaseView)
    }

    fun onActivityResumed(activity: Activity) {
        if (AppConfig.debugLogFloatingBall) {
            if (currentActivity !== activity) {
                currentActivity?.let { onActivityPaused(it) }
                currentActivity = activity
            }
            if (!DebugLogPanelDialog.isShowingFor(activity)) show(activity)
        }
    }

    fun onActivityPaused(activity: Activity) {
        if (currentActivity !== activity) return
        showToken++
        cancelPendingShow()
        val view = floatingBallView
        floatingBallView = null
        if (isShowing && view?.parent != null) {
            // 不 detach，保留 composition；透明页面覆盖时也不能显示或接收点击。
            view.visibility = android.view.View.INVISIBLE
            retainedViews.put(activity, view)?.let(::releaseView)
        } else {
            releaseView(view)
        }
        isShowing = false
        isAttaching = false
        currentActivity = null
    }

    fun onActivityDestroyed(activity: Activity) {
        if (currentActivity === activity) {
            onActivityPaused(activity)
        }
        releaseView(retainedViews.remove(activity))
    }

    fun onPanelDismissed(activity: Activity) {
        if (currentActivity === activity) show(activity)
    }

    /** 过期回调不能清理后续 show 的视图或 pending 状态。 */
    internal fun clearPendingShow(token: Int, view: ComposeView?) {
        if (token != showToken || floatingBallView !== view) return
        cancelPendingShow()
        isAttaching = false
        isShowing = false
        floatingBallView = null
        releaseView(view)
    }

    private fun cancelPendingShow() {
        pendingShow?.let { pendingRoot?.removeCallbacks(it) }
        pendingShow = null
        pendingRoot = null
    }

    private fun releaseView(view: ComposeView?) {
        if (view == null) return
        try {
            try {
                (view.parent as? ViewGroup)?.removeView(view)
            } finally {
                view.disposeComposition()
            }
        } catch (e: Exception) {
            AppLog.putReaderDebug("DebugFloatingBall: cleanup failed - ${e.message}")
        }
    }

    private fun validateShowToken(token: Int, activity: Activity): Boolean =
        token == showToken && currentActivity === activity &&
            AppConfig.debugLogFloatingBall && !activity.isFinishing && !activity.isDestroyed &&
            !DebugLogPanelDialog.isShowingFor(activity)

    private fun logShowFailure(e: Exception) {
        if (!hasLoggedShow) {
            AppLog.putReaderDebug("DebugFloatingBall: show() failed - ${e.message}")
            hasLoggedShow = true
        }
    }

    private fun createComposeView(activity: Activity): ComposeView {
        val view = ComposeView(activity)
        try {
            view.setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindow)
            view.setContent {
                LegadoTheme { DebugFloatingBallContent(activity) }
            }
            return view
        } catch (e: Exception) {
            releaseView(view)
            throw e
        }
    }

    @Composable
    private fun DebugFloatingBallContent(activity: Activity) {
        Box(modifier = Modifier.fillMaxSize()) {
            DebugFloatingBall(onClick = { openPanel(activity) })
        }
    }

    /** 点击绑定创建球的实际宿主，过期 composition 不得操作新页面。 */
    private fun openPanel(activity: Activity) {
        if (currentActivity !== activity || !isShowing || activity.isFinishing || activity.isDestroyed) return
        hide()
        try {
            DebugLogPanelDialog.show(activity)
        } catch (e: Exception) {
            AppLog.putReaderDebug("DebugFloatingBall: 打开调试日志面板失败 - ${e.message}")
        }
        if (!DebugLogPanelDialog.isShowingFor(activity)) show(activity)
    }
}
