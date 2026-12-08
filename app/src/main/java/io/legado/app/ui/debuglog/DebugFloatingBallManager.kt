package io.legado.app.ui.debuglog

import android.app.Activity
import android.content.Context
import android.graphics.Rect
import android.os.Build
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.AbstractComposeView
import androidx.compose.ui.platform.AndroidUiDispatcher
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import io.legado.app.constant.AppLog
import io.legado.app.data.repository.debug.DebugEventCenter
import io.legado.app.data.repository.debug.FlowLogRecorder
import io.legado.app.data.repository.debug.RssExecutionRecorder
import io.legado.app.help.LifecycleHelp
import io.legado.app.help.config.AppConfig
import io.legado.app.ui.debuglog.components.DebugFloatingBall
import io.legado.app.ui.theme.LegadoTheme
import kotlinx.coroutines.launch

/**
 * 主线程上的应用内共享调试球，只保留一个视图、composition 和拖动位置。
 *
 * 视图使用 Application Context；独立 owner 和显式 Recomposer 不跟随任一 Activity
 * 销毁或窗口 detach，避免切页重建首帧和泄漏旧宿主。页面只提供挂载点和当前点击目标，
 * pause 停止交互，stop 移出窗口；关闭功能才销毁 owner、composition 和 Recomposer。
 */
object DebugFloatingBallManager {
    private var isShowing = false
    private var currentActivity: Activity? = null
    private var attachedActivity: Activity? = null
    private var floatingBallView: AbstractComposeView? = null
    private var compositionOwner: BallCompositionOwner? = null
    private var hasLoggedShow = false
    private var interactive by mutableStateOf(false)
    private val pausedGestureExclusions = mutableMapOf<View, List<Rect>>()

    /** 开关更新可能早于本管理器收到 resume，使用全局生命周期记录补齐宿主。 */
    fun updateFloatingBallState(enabled: Boolean) {
        if (enabled) {
            hasLoggedShow = false
            DebugLogPanelDialog.resetLogFlags()
            val activity = currentActivity ?: LifecycleHelp.getCurrentActivity()?.takeIf {
                // 全局记录不会在 pause 清空，后台开启功能不能重新挂到最后一个旧页面。
                (it as? LifecycleOwner)?.lifecycle?.currentState == Lifecycle.State.RESUMED
            }
            activity?.let { show(it) }
        } else {
            hide()
            FlowLogRecorder.clear()
            RssExecutionRecorder.clear()
            DebugEventCenter.clearSync()
        }
    }

    /** 在当前窗口同步接管共享球，不排队创建第二个视图或重置 composition。 */
    fun show(activity: Activity) {
        if (!AppConfig.debugLogFloatingBall || activity.isFinishing || activity.isDestroyed) return
        currentActivity = activity
        if (DebugLogPanelDialog.isShowingFor(activity)) {
            suspendForPanel()
            return
        }
        val root = activity.window.decorView as? ViewGroup ?: return
        try {
            val view = floatingBallView ?: createComposeView(activity.applicationContext).also {
                floatingBallView = it
            }
            if (view.parent !== root) {
                pausedGestureExclusions.clear()
                (view.parent as? ViewGroup)?.removeView(view)
                root.addView(view, FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT
                ))
            }
            restoreGestureExclusion()
            attachedActivity = activity
            view.visibility = View.VISIBLE
            view.isEnabled = true
            interactive = true
            isShowing = true
            compositionOwner?.resume()
        } catch (e: Exception) {
            hide()
            if (!hasLoggedShow) {
                AppLog.putReaderDebug("DebugFloatingBall: show() failed - ${e.message}")
                hasLoggedShow = true
            }
        }
    }

    /** 关闭功能时同步释放应用级资源，不清除用户保存的坐标。 */
    fun hide() {
        val view = floatingBallView
        val owner = compositionOwner
        try {
            try {
                suspendForPanel()
            } finally {
                floatingBallView = null
                compositionOwner = null
                try {
                    view?.disposeComposition()
                } finally {
                    owner?.destroy()
                }
            }
        } catch (e: Exception) {
            AppLog.putReaderDebug("DebugFloatingBall: cleanup failed - ${e.message}")
        }
    }

    /** 面板遮住球时只暂停、detach，关闭面板后仍复用同一个 composition。 */
    fun suspendForPanel() {
        pauseInteraction()
        isShowing = false
        attachedActivity = null
        pausedGestureExclusions.clear()
        floatingBallView?.let { (it.parent as? ViewGroup)?.removeView(it) }
    }

    fun onActivityResumed(activity: Activity) {
        currentActivity = activity
        if (AppConfig.debugLogFloatingBall) show(activity)
    }

    fun onActivityPaused(activity: Activity) {
        if (currentActivity !== activity) return
        currentActivity = null
        // 保留离场窗口末帧，下一页 resume 将直接搬走；不在 pause 制造空白帧。
        pauseInteraction()
    }

    /** 旧页面迟到的 stop 不能移除已被新页面接管的视图。 */
    fun onActivityStopped(activity: Activity) {
        if (attachedActivity === activity && currentActivity !== activity) suspendForPanel()
    }

    fun onActivityDestroyed(activity: Activity) {
        if (currentActivity === activity) onActivityPaused(activity)
        onActivityStopped(activity)
    }

    fun onPanelDismissed(activity: Activity) {
        if (currentActivity === activity) show(activity)
    }

    /** 点击始终解析当前 resumed 宿主，不把 Activity 捕获进长期存活的 composition。 */
    internal fun openPanel() {
        val activity = currentActivity ?: return
        if (!isShowing || activity.isFinishing || activity.isDestroyed) return
        suspendForPanel()
        try {
            DebugLogPanelDialog.show(activity)
        } catch (e: Exception) {
            AppLog.putReaderDebug("DebugFloatingBall: 打开调试日志面板失败 - ${e.message}")
        }
        if (!DebugLogPanelDialog.isShowingFor(activity)) show(activity)
    }

    private fun pauseInteraction() {
        interactive = false
        floatingBallView?.let { view ->
            // dispatchTouchEvent 的同步门禁不等待重组，同时清理 AndroidComposeView 的手势排除。
            view.isEnabled = false
            clearGestureExclusion(view)
        }
        compositionOwner?.pause()
    }

    private fun clearGestureExclusion(view: View) {
        // Android 9 没有系统手势排除 API，也不需要清理对应区域。
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val rects = view.systemGestureExclusionRects
            if (rects.isNotEmpty()) pausedGestureExclusions[view] = rects.map { Rect(it) }
            view.systemGestureExclusionRects = emptyList()
        }
        if (view is ViewGroup) {
            for (index in 0 until view.childCount) clearGestureExclusion(view.getChildAt(index))
        }
    }

    private fun restoreGestureExclusion() {
        // 同宿主 pause/resume 可能合并在一帧内，Compose 不一定重新布局排除节点。
        // 同步恢复原区域，真正 detach 时丢弃快照，由新窗口的布局重新计算。
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            pausedGestureExclusions.forEach { (view, rects) -> view.systemGestureExclusionRects = rects }
        }
        pausedGestureExclusions.clear()
    }

    private fun createComposeView(context: Context): AbstractComposeView {
        val owner = BallCompositionOwner()
        compositionOwner = owner
        return object : AbstractComposeView(context) {
            override fun dispatchTouchEvent(event: MotionEvent): Boolean =
                isEnabled && super.dispatchTouchEvent(event)

            override fun setEnabled(enabled: Boolean) {
                if (!enabled && isEnabled) {
                    // 先取消旧手势再关输入门禁，避免共享的按压或拖动状态滞留到下一页。
                    val now = SystemClock.uptimeMillis()
                    val cancel = MotionEvent.obtain(now, now, MotionEvent.ACTION_CANCEL, 0f, 0f, 0)
                    try {
                        super.dispatchTouchEvent(cancel)
                    } finally {
                        cancel.recycle()
                    }
                }
                super.setEnabled(enabled)
            }

            @Composable
            override fun Content() {
                LegadoTheme {
                    DebugFloatingBall(onClick = { openPanel() }, isInteractive = interactive)
                }
            }
        }.apply {
            // owner 边界放在视图自身，ComposeViewContext 不会沿树缓存 Activity 的 decor/owner。
            setViewTreeLifecycleOwner(owner)
            setViewTreeSavedStateRegistryOwner(owner)
            setViewTreeViewModelStoreOwner(owner)
            setParentCompositionContext(owner.recomposer)
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnLifecycleDestroyed(owner.lifecycle))
        }
    }

    /** 有明确关闭边界的 UI owner；运行任务全部由 lifecycleScope 管理。 */
    private class BallCompositionOwner : SavedStateRegistryOwner, ViewModelStoreOwner {
        override val lifecycle = LifecycleRegistry(this)
        private val savedStateController = SavedStateRegistryController.create(this)
        override val savedStateRegistry get() = savedStateController.savedStateRegistry
        override val viewModelStore = ViewModelStore()
        val recomposer: Recomposer

        init {
            savedStateController.performAttach()
            savedStateController.performRestore(null)
            lifecycle.currentState = Lifecycle.State.CREATED
            val uiContext = AndroidUiDispatcher.Main + lifecycleScope.coroutineContext
            recomposer = Recomposer(uiContext)
            recomposer.pauseCompositionFrameClock()
            lifecycleScope.launch(uiContext) {
                try {
                    recomposer.runRecomposeAndApplyChanges()
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    AppLog.putReaderDebug("DebugFloatingBall: composition failed - ${e.message}")
                    hide()
                }
            }
        }

        fun resume() {
            lifecycle.currentState = Lifecycle.State.RESUMED
            recomposer.resumeCompositionFrameClock()
        }

        fun pause() {
            lifecycle.currentState = Lifecycle.State.CREATED
            recomposer.pauseCompositionFrameClock()
        }

        fun destroy() {
            lifecycle.currentState = Lifecycle.State.DESTROYED
            recomposer.cancel()
            viewModelStore.clear()
        }
    }
}
