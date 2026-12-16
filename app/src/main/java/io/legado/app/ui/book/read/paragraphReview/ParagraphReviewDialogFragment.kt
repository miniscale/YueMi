package io.legado.app.ui.book.read.paragraphReview

import android.animation.ValueAnimator
import android.app.Dialog
import android.content.DialogInterface
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.animation.AnimationUtils
import android.widget.Toast
import androidx.activity.addCallback
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.core.animation.doOnEnd
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat.AccessibilityActionCompat
import androidx.core.view.doOnPreDraw
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import io.legado.app.R
import io.legado.app.base.BaseDialogFragment
import io.legado.app.constant.AppLog
import io.legado.app.domain.gateway.ParagraphReviewGateway
import io.legado.app.help.config.AppConfig
import io.legado.app.help.config.ParagraphReviewMotion
import io.legado.app.model.ChapterReviewEntry
import io.legado.app.model.ParagraphReviewNavigator
import io.legado.app.model.ParagraphReviewLegacyHost
import io.legado.app.ui.theme.AppDimens
import io.legado.app.ui.theme.LegadoTheme
import io.legado.app.ui.book.read.paragraphReview.components.ChapterReviewNavigation
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * 阅读页上的只读段评面板。arguments 只保存进程内 token，不复制书源脚本或登录数据。
 *
 * 手工 Factory 沿用现有 ParagraphReviewActivity 的 gateway 边界；本次仅替换窗口宿主，
 * 不扩展依赖注入或协议。窗口使用 BottomSheetDialog，让阅读页保留在面板后方。
 */
class ParagraphReviewDialogFragment : BaseDialogFragment(R.layout.dialog_recycler_view) {
    private var token: String? = null
    private var retained = false
    private var gateway: ParagraphReviewGateway? = null
    private var diagnosticContext = ""
    private var settingsLocator by mutableStateOf<io.legado.app.domain.model.ParagraphReviewLocator?>(null)
    private var chapterEntries by mutableStateOf(emptyList<ChapterReviewEntry>())
    private var switching by mutableStateOf(false)
    private var observedSheetContainer: View? = null
    private val displayState by lazy { ParagraphReviewDisplayState(requireContext()) }
    private var panelTop by mutableIntStateOf(0)
    private val scrim = ColorDrawable(Color.BLACK).apply { alpha = 0 }
    private var scrimHost: View? = null
    private val scrimLayoutListener = View.OnLayoutChangeListener { host, _, _, _, _, _, _, _, _ ->
        scrim.setBounds(0, 0, host.width, host.height)
    }
    private var transition: ValueAnimator? = null
    private var closing = false
    private var opened = false
    private var progress = 0f
    private val windowLayoutListener = View.OnLayoutChangeListener { _, _, top, _, bottom, _, oldTop, _, oldBottom ->
        if (bottom - top != oldBottom - oldTop) applySheetHeight(bottom - top)
    }
    private val viewModel by viewModels<ParagraphReviewViewModel> {
        val pageDiagnosticContext = diagnosticContext
        object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T =
                ParagraphReviewViewModel(checkNotNull(gateway)) { message, error ->
                    AppLog.put("AppTag.ParagraphReview: $pageDiagnosticContext $message", error)
                } as T
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 禁用 Material 自带的返回隐藏动画，避免它先收起面板再开始计算关闭时长。
        isCancelable = false
        opened = savedInstanceState != null
        closing = savedInstanceState?.getBoolean(STATE_CLOSING) == true
        token = arguments?.getString(ParagraphReviewNavigator.EXTRA_TOKEN)
        token?.let { key ->
            ParagraphReviewNavigator.retain(key)?.let { locator ->
                retained = true
                settingsLocator = locator
                diagnosticContext = locator.diagnosticContext("load")
                gateway = ParagraphReviewNavigator.gateway(key)
            }
        }
        // 在 Fragment 创建时触发 ViewModel 的首屏加载，早于 Compose 组合。
        if (gateway != null) viewModel
    }

    @Suppress("DEPRECATION")
    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog =
        object : BottomSheetDialog(requireContext(), theme) {
            override fun onAttachedToWindow() {
                super.onAttachedToWindow()
                // Material 挂载时会重设系统栏避让，保持状态栏透明以透出阅读页。
                window?.let { window ->
                    WindowCompat.setDecorFitsSystemWindows(window, false)
                    window.statusBarColor = Color.TRANSPARENT
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        window.isStatusBarContrastEnforced = false
                    }
                }
            }

            override fun dispatchTouchEvent(event: MotionEvent): Boolean =
                closing || super.dispatchTouchEvent(event)

            override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
                if (keyCode != KeyEvent.KEYCODE_ESCAPE) return super.onKeyDown(keyCode, event)
                closePanel()
                return true
            }
        }.apply {
            // 与非原生段评保持一致：独立弹窗也继承阅读页的系统栏沉浸状态和布局范围。
            window?.let { window ->
                window.decorView.systemUiVisibility = activity?.window?.decorView?.systemUiVisibility ?: 0
                window.addFlags(WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS)
                window.setWindowAnimations(0)
                window.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            }
            onBackPressedDispatcher.addCallback(this) { closePanel() }
        }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View = ComposeView(requireContext()).apply {
        setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
    }

    override fun onFragmentCreated(view: View, savedInstanceState: Bundle?) {
        // BaseDialogFragment 给根 View 预设主题底色；清掉它，让 Compose 的上圆角露出阅读页。
        view.setBackgroundColor(Color.TRANSPARENT)
        if (gateway == null) return
        (view as ComposeView).setContent {
            LegadoTheme {
                ParagraphReviewRoute(
                    // ComposeView 只覆盖底部面板，扣除面板上方已经避开的区域。底部由列表处理。
                    modifier = Modifier.consumeWindowInsets(WindowInsets(top = panelTop))
                        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)),
                    viewModel = viewModel,
                    locator = settingsLocator,
                    chapterNavigation = { ready, showOverview, showContinuousNavigation, showChapterOverview ->
                        ChapterReviewNavigation(
                            entries = chapterEntries,
                            currentId = settingsLocator?.paragraphId.orEmpty(),
                            busy = switching || !ready,
                            showOverview = showOverview,
                            showContinuousNavigation = showContinuousNavigation,
                            showChapterOverview = showChapterOverview,
                            onShowOverview = { viewModel.onAction(ParagraphReviewAction.ShowChapterOverview) },
                            onDismissOverview = { viewModel.onAction(ParagraphReviewAction.DismissChapterOverview) },
                            onSelect = ::switchParagraph,
                        )
                    },
                    onBack = { closePanel() },
                    onLegacy = { closePanel(openLegacy = true) },
                    onGestureDismiss = { closePanel(direction = it) },
                    onFirstPageResolved = { if (!closing) transition?.end() },
                    displayState = displayState,
                    onHeightChanged = { observedSheetContainer?.let { applySheetHeight(it.height) } },
                )
            }
        }
    }

    private fun switchParagraph(entry: ChapterReviewEntry) {
        viewModel.onAction(ParagraphReviewAction.DismissChapterOverview)
        val key = token ?: return
        if (closing || switching || chapterEntries.none { it === entry }) return
        val epoch = viewModel.uiState.value.dataEpoch
        switching = true
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val next = ParagraphReviewNavigator.switchParagraph(key, entry) {
                    !closing && lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) &&
                        viewModel.uiState.value.dataEpoch == epoch && chapterEntries.any { it === entry }
                }
                if (next != null) {
                    settingsLocator = next.first
                    viewModel.switchParagraph(next.second)
                } else if (!closing && isResumed) {
                    Toast.makeText(requireContext(), R.string.chapter_review_switch_failed, Toast.LENGTH_SHORT).show()
                }
            } finally {
                switching = false
            }
        }
    }

    override fun onStart() {
        super.onStart()
        if (gateway == null || closing) {
            // 进程重建后 token 不可恢复，退场中重建也不能重放书源操作。
            dismissAllowingStateLoss()
            return
        }
        val bottomDialog = dialog as? BottomSheetDialog ?: return
        bottomDialog.window?.apply {
            setBackgroundDrawableResource(android.R.color.transparent)
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        }
        // 弹窗与阅读页是两个窗口，系统栏或兼容运行环境下的可用高度可能不同。
        // 跟随面板自己的布局容器，既能响应旋转和多窗，也不会借用阅读页的坐标系。
        val sheet = bottomDialog.findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)
            ?: return
        val container = sheet.parent as? View ?: return
        // 弹窗只负责接收外部点击，遮罩由下方的阅读窗口绘制。
        bottomDialog.findViewById<View>(com.google.android.material.R.id.touch_outside)
            ?.setOnClickListener { closePanel() }
        bottomDialog.behavior.apply {
            isHideable = false
            isDraggable = false
            state = BottomSheetBehavior.STATE_EXPANDED
        }
        stopObservingWindow()
        attachScrim()
        observedSheetContainer = container
        container.addOnLayoutChangeListener(windowLayoutListener)
        // 首次尚未布局时等待监听回调，不用物理屏幕高度代替弹窗的实际可用高度。
        applySheetHeight(container.height)
        sheet.doOnPreDraw {
            if (closing || observedSheetContainer !== container) return@doOnPreDraw
            // Material 在首次布局时重置无障碍操作，需等布局完成后再接管关闭。
            ViewCompat.replaceAccessibilityAction(sheet, AccessibilityActionCompat.ACTION_DISMISS, null) { _, _ ->
                closePanel()
                true
            }
            // 缓存命中可能早于首次布局，此时不再把已经就绪的列表移出屏幕。
            if (opened || viewModel.uiState.value.firstPageResolved) {
                renderProgress(sheet, 1f)
            } else {
                animatePanel(sheet)
            }
            opened = true
        }
    }

    private fun closePanel(openLegacy: Boolean = false, direction: ParagraphReviewDismiss? = null) {
        if (closing) {
            // 手势退场时再次按返回，直接结束本次退场。
            if (direction == null && !openLegacy) transition?.end()
            return
        }
        closing = true
        cancelTransition()
        if (openLegacy && token?.let(ParagraphReviewNavigator::openLegacy) != true) {
            Toast.makeText(requireContext(), R.string.native_paragraph_review_reader_closed, Toast.LENGTH_SHORT).show()
        }
        val sheet = dialog?.findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)
        if (direction == null || sheet == null || progress == 0f) {
            dismissAllowingStateLoss()
            return
        }
        animatePanel(sheet, direction)
    }

    /** 入场从底部滑入，手势退场沿对应方向从当前帧滑出，遮罩同步淡出。 */
    private fun animatePanel(sheet: View, direction: ParagraphReviewDismiss? = null) {
        val opening = direction == null
        val durationMs = ParagraphReviewMotion.durationMs(
            opening = opening,
            animationsEnabled = !AppConfig.isEInkMode && ValueAnimator.areAnimatorsEnabled(),
            closeMs = AppConfig.paragraphReviewCloseDurationMs,
        )
        if (durationMs == 0L) {
            if (opening) renderProgress(sheet, 1f) else dismissAllowingStateLoss()
            return
        }
        val startProgress = progress
        val startY = sheet.translationY
        if (opening) renderProgress(sheet, 0f)
        val animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = durationMs
            interpolator = AnimationUtils.loadInterpolator(
                sheet.context,
                if (opening) android.R.interpolator.linear_out_slow_in else android.R.interpolator.fast_out_linear_in,
            )
            addUpdateListener {
                val fraction = it.animatedFraction
                val visible = if (opening) fraction else startProgress * (1f - fraction)
                if (direction == ParagraphReviewDismiss.RIGHT) {
                    // 入场未结束时固定当前纵坐标，避免右滑先跳回顶部或斜向退场。
                    sheet.translationX = (observedSheetContainer?.width ?: sheet.width) * fraction
                    sheet.translationY = startY
                    renderScrim(visible)
                } else {
                    renderProgress(sheet, visible)
                }
            }
            doOnEnd {
                transition = null
                if (!opening) dismissAllowingStateLoss()
            }
        }
        transition = animator
        animator.start()
    }

    private fun renderProgress(sheet: View, value: Float) {
        sheet.translationX = 0f
        sheet.translationY = sheet.height * (1f - value)
        renderScrim(value)
    }

    /** 部分设备会在状态栏下方裁切弹窗背景，直接覆盖阅读页的完整绘制区域。 */
    private fun attachScrim() {
        if (AppConfig.isEInkMode || scrimHost != null) return
        val host = requireActivity().window.decorView
        scrimHost = host
        scrim.setBounds(0, 0, host.width, host.height)
        host.overlay.add(scrim)
        host.addOnLayoutChangeListener(scrimLayoutListener)
    }

    private fun detachScrim() {
        val host = scrimHost ?: return
        host.removeOnLayoutChangeListener(scrimLayoutListener)
        host.overlay.remove(scrim)
        scrimHost = null
    }

    private fun renderScrim(value: Float) {
        progress = value
        scrim.alpha = if (AppConfig.isEInkMode) 0 else (255 * AppDimens.paragraphReviewSheetDimAmount * value).roundToInt()
    }

    private fun cancelTransition() {
        transition?.apply {
            removeAllListeners()
            cancel()
        }
        transition = null
    }

    private fun applySheetHeight(availableHeight: Int) {
        if (availableHeight <= 0) return
        val bottomDialog = dialog as? BottomSheetDialog ?: return
        val sheet = bottomDialog.findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)
            ?: return
        val panelHeight = displayState.display.panelHeight(availableHeight)
        panelTop = availableHeight - panelHeight
        if (sheet.layoutParams.height != panelHeight) {
            sheet.layoutParams = sheet.layoutParams.apply {
                width = ViewGroup.LayoutParams.MATCH_PARENT
                height = panelHeight
            }
        }
        sheet.setBackgroundColor(Color.TRANSPARENT)
        // 阴影由卡片自己控制；窗口宿主保持透明，墨水屏也不产生额外阴影。
        sheet.elevation = 0f
        bottomDialog.behavior.apply {
            isFitToContents = true
            maxHeight = panelHeight
            peekHeight = panelHeight
        }
    }

    override fun onResume() {
        super.onResume()
        // 配置重建保留 token，但旧 Activity 已销毁；只绑定仍展示同一章节的阅读宿主。
        val host = activity as? ParagraphReviewLegacyHost
        if (host != null) token?.let { key ->
            if (ParagraphReviewNavigator.rebind(key, host)) {
                viewLifecycleOwner.lifecycleScope.launch {
                    chapterEntries = ParagraphReviewNavigator.chapterEntries(key)
                }
            } else chapterEntries = emptyList()
        }
        // 基类的墨水屏 ON_START 回调可能重设根背景和 padding；圆角统一交给 Compose。
        view?.apply {
            setBackgroundColor(Color.TRANSPARENT)
            setPadding(0, 0, 0, 0)
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(STATE_CLOSING, closing)
    }

    override fun onStop() {
        transition?.end()
        detachScrim()
        stopObservingWindow()
        super.onStop()
    }

    override fun onDismiss(dialog: DialogInterface) {
        // 立即关闭时不能等到 Fragment 事务执行后才恢复阅读页亮度。
        detachScrim()
        super.onDismiss(dialog)
    }

    override fun onDestroyView() {
        cancelTransition()
        detachScrim()
        stopObservingWindow()
        super.onDestroyView()
    }

    private fun stopObservingWindow() {
        observedSheetContainer?.removeOnLayoutChangeListener(windowLayoutListener)
        observedSheetContainer = null
    }

    override fun onDestroy() {
        if (retained) {
            token?.let { ParagraphReviewNavigator.release(it, activity?.isChangingConfigurations == true) }
            retained = false
        }
        super.onDestroy()
    }

    companion object {
        const val TAG = "ParagraphReviewDialog"
        private const val STATE_CLOSING = "paragraphReviewClosing"

        /** Navigator 持有进程内 opaque token；面板启动后由 ViewModel 加载首屏并处理失败回退。 */
        fun newInstance(token: String) = ParagraphReviewDialogFragment().apply {
            arguments = Bundle().apply { putString(ParagraphReviewNavigator.EXTRA_TOKEN, token) }
        }
    }
}
